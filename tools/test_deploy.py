import contextlib
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import deploy


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.receipt = Path(tmp.name) / "verify.receipt"
        self.apk = Path(tmp.name) / "poco.apk"
        self.apk.write_bytes(b"candidate")
        self.digest = hashlib.sha256(self.apk.read_bytes()).hexdigest()
        self.base = "/data/app/poco/base.apk"
        self.dev = deploy.Device("paired", None, .05)
        self.activity = {0: ("foreground/.One", 20), 81: (deploy.TERMINAL, 7)}
        self.dev.activity = lambda: self.activity.copy()
        self.dev.displays = lambda: set(self.activity)
        self.commands = []

        def shell(cmd, *args):
            self.commands.append((cmd, *args))
            if cmd == "am display move-stack":
                src = next(k for k, v in self.activity.items() if v[1] == int(args[0]))
                self.activity[int(args[1])] = self.activity.pop(src)
            return {"wm size -d": "Physical size: 480x800",
                    "wm density -d": "Physical density: 160",
                    "dumpsys package": "versionCode=128 versionName=5.2.9-poco",
                    "dumpsys activity services": "isForeground=true"}.get(cmd, "")
        self.dev.shell = shell

        def call(command, **params):
            if command == "core":
                return dict(version="5.2.9-poco", version_code=128, listener=dict(state="RUNNING"))
            if params.get("prepare_display"):
                return dict(display_id=84)
            return dict(terminal=dict(display_id=81 if 81 in self.activity else None), runtime_ready=True)
        self.call = Mock(side_effect=call)
        self.dev.client = lambda: contextlib.nullcontext(self.call)
        self.dev.installed = Mock(return_value=(self.base, self.digest))

    def test_display_identity_includes_task_not_just_package(self):
        raw = """Display #0 (activities):
  topResumedActivity=ActivityRecord{a u0 example/.App t20}
Display #81 (activities):
  topResumedActivity=ActivityRecord{b u0 com.android.virtualization.terminal/.MainActivity t7}
  mLastPausedActivity=ActivityRecord{c u0 other/.App t100}"""
        self.assertEqual(deploy.tasks(raw)[81], (deploy.TERMINAL, 7))
        with self.assertRaises(RuntimeError):
            self.dev.move(7, 81, 0)
        with self.assertRaises(RuntimeError):
            self.dev.move(20, 81, 88)
        self.assertFalse(self.commands)

    def test_resumed_list_is_read_when_top_resumed_is_absent(self):
        raw = """Display #0 (activities from top to bottom):
    * Hist  #0: ActivityRecord{a u0 com.android.virtualization.terminal/.MainActivity t768}
    Resumed: ActivityRecord{a u0 com.android.virtualization.terminal/.MainActivity t768}
Display #14 (activities from top to bottom):
    topResumedActivity=ActivityRecord{b u0 example/.App t20}
    Resumed: ActivityRecord{c u0 other/.App t21}
  ResumedActivity: ActivityRecord{d u0 global/.App t99}"""
        self.assertEqual(deploy.tasks(raw), {0: (deploy.TERMINAL, 768), 14: ("example/.App", 20)})
        # Several resumed task areas: the first entry is the top-most.
        raw = """Display #3 (activities from top to bottom):
    Resumed: ActivityRecord{a u0 com.android.virtualization.terminal/.MainActivity t5}
    Resumed: ActivityRecord{b u0 lower/.App t6}
Display #4 (activities from top to bottom):
    Resumed: ActivityRecord{c u0 lower/.App t8}
    topResumedActivity=ActivityRecord{d u0 example/.App t7}"""
        self.assertEqual(deploy.tasks(raw), {3: (deploy.TERMINAL, 5), 4: ("example/.App", 7)})

    def test_same_digest_and_check_do_not_reinstall(self):
        with patch.object(subprocess, "run") as run:
            for check in (False, True):
                self.dev.release(self.apk, check, self.receipt, "abc")
                self.assertIn("APK_INSTALLED_SHA256=" + self.digest, self.receipt.read_text())
                self.assertIn("POCO_AUTHENTICATED=true", self.receipt.read_text())
            run.assert_not_called()

    def test_read_only_mismatch_preserves_receipt(self):
        self.receipt.write_text("retained")
        self.dev.installed.return_value = (self.base, "f" * 64)
        with patch.object(subprocess, "run") as run, self.assertRaises(RuntimeError):
            self.dev.release(self.apk, True, self.receipt, "abc")
        self.assertEqual(self.receipt.read_text(), "retained")
        run.assert_not_called()

    def test_missing_install_reply_checks_bytes_and_returns_existing_task(self):
        def install(cmd, **kwargs):
            self.assertEqual(self.activity[82], (deploy.TERMINAL, 7))
            self.assertIn("POCO_INSTALL=install_intent", self.receipt.read_text())
            raise subprocess.TimeoutExpired(cmd, 1)
        self.dev.installed.side_effect = [(self.base, "a" * 64)] + [(self.base, self.digest)] * 2
        with patch.object(subprocess, "run", side_effect=install) as run, \
                patch.object(deploy, "secondary_display", return_value=contextlib.nullcontext((82, None, False))):
            self.dev.release(self.apk, False, self.receipt, "abc")
        run.assert_called_once()
        self.assertEqual(self.activity, {0: ("foreground/.One", 20), 84: (deploy.TERMINAL, 7)})
        self.assertIn("POCO_TERMINAL_HANDOFF=returned", self.receipt.read_text())

    def test_install_rechecks_the_stage_pin_after_display_handoff(self):
        self.dev.installed.return_value = (self.base, "a" * 64)
        self.call.side_effect = lambda *args, **kw: dict(terminal=dict(display_id=81))

        @contextlib.contextmanager
        def change(*args):
            self.apk.write_bytes(b"other")
            yield True

        with patch.object(subprocess, "run") as run, patch.object(self.dev, "preserve_guest", change):
            for msg in ["at installation", "before installation"]:
                with self.assertRaisesRegex(RuntimeError, msg):
                    self.dev.release(self.apk, False, self.receipt, "abc", self.digest)
            run.assert_not_called()
        self.assertFalse(self.receipt.exists())

    def test_unverified_install_does_not_replay(self):
        self.dev.installed.return_value = (self.base, "a" * 64)
        self.call.side_effect = lambda *args, **kw: dict(terminal=dict(display_id=81))
        with patch.object(subprocess, "run") as run, \
                patch.object(deploy, "secondary_display", return_value=contextlib.nullcontext((82, None, False))), \
                self.assertRaisesRegex(RuntimeError, "Install not verified"):
            self.dev.release(self.apk, False, self.receipt, "abc")
        run.assert_called_once()
        self.assertIn("POCO_INSTALL=install_intent", self.receipt.read_text())
        self.assertEqual(self.activity[81], (deploy.TERMINAL, 7))

    def test_stale_managed_display_leaves_user_terminal_untouched(self):
        self.activity.pop(81)
        raw = """Display #0 (activities from top to bottom):
    * Hist  #0: ActivityRecord{aaaa u0 com.android.virtualization.terminal/.MainActivity t518}
Display #81 (activities from top to bottom):
    mLastFocusedRootTask=Task{bbbb #453 type=standard A=com.android.virtualization.terminal}
    * ActivityRecord{aaaa u0 com.android.virtualization.terminal/.MainActivity t518}"""
        self.assertEqual(deploy.terminal_task_displays(raw), {0})
        with patch.object(self.dev, "shell", return_value=raw), patch.object(deploy, "secondary_display") as helper:
            with self.dev.preserve_guest(self.base, dict(terminal=dict(display_id=81)), self.call) as moved:
                self.assertFalse(moved)
            helper.assert_not_called()

    def test_absent_resumed_activity_is_not_proof_of_empty_display(self):
        self.activity.pop(81)
        with self.assertRaisesRegex(RuntimeError,"managed VM display"):
            with self.dev.preserve_guest(self.base, dict(terminal=dict(display_id=81)), self.call):
                self.fail("Should not install without knowing the task location")
