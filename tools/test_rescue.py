"""The rescue actions, with stand-ins for systemd and the phone."""
import io
import sys
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import rescue


CONNECTED = """[2026-12-24T07:03:07.697Z] Serving /home/x · Spawn mode: same-dir
[2026-12-24T07:03:10.486Z] Connected · https://example.invalid/private
"""
CUT = CONNECTED + "[2026-12-24T07:04:08.730Z] Reconnecting · retrying in 47.4s · disconnected 0s\n"
BACK = CUT + "[2026-12-24T07:04:56.120Z] Reconnected after 47s\n"


class Phone:
    """Answers `computing` like the app: stop, then start, then connected after a few looks."""
    def __init__(self, phase="connected", looks=2):
        self.phase, self.looks, self.actions = phase, looks, []

    def __call__(self, command, **params):
        action = params.get("action", "status")
        self.actions.append(action)
        if action == "stop":
            self.phase = "stopped"
        elif action == "start":
            self.phase = "starting"
        elif self.phase == "starting":
            self.looks -= 1
            if self.looks <= 0:
                self.phase = "connected"
        return {"rdc_phase": self.phase, "enabled": True}


class RescueTest(unittest.TestCase):
    def run_action(self, action, phone=None, unit=None, link="CONNECTED", journal=CONNECTED):
        self.commands = []
        def systemctl(*args):
            self.commands.append(args)
            return unit or {"ActiveState": "active", "NRestarts": "0"}
        out = io.StringIO()
        with patch.object(rescue, "systemctl", systemctl), patch.object(rescue.time, "sleep"), \
                patch.object(rescue, "journal", lambda: journal), \
                patch.object(rescue, "phone", lambda repair: (phone, link if phone or link != "CONNECTED" else "UNAVAILABLE")), \
                redirect_stdout(out):
            code = rescue.main([action])
        return code, out.getvalue()

    def test_status_reports_both_ways_in_and_changes_nothing(self):
        phone = Phone()
        code, text = self.run_action("status", phone)
        self.assertEqual(code, 0)
        self.assertIn("Claude Remote Control: connected", text)
        self.assertIn("Desktop Commander: connected", text)
        self.assertEqual(phone.actions, ["status"])
        self.assertTrue(all(c[0] == "show" for c in self.commands))

    def test_a_running_server_without_a_network_is_not_called_connected(self):
        code, text = self.run_action("status", Phone(), journal=CUT)
        self.assertEqual(code, 0)
        self.assertIn("Claude Remote Control: reconnecting", text)
        self.assertEqual(self.run_action("claude", Phone(), journal=CUT)[0], 1)

    def test_a_server_that_found_its_way_back_is_connected(self):
        self.assertIn("Claude Remote Control: connected", self.run_action("status", Phone(), journal=BACK)[1])

    def test_a_stopped_server_reports_the_service_not_the_old_line(self):
        down = {"ActiveState": "inactive", "NRestarts": "0"}
        self.assertIn("Claude Remote Control: inactive", self.run_action("status", Phone(), down)[1])

    def test_session_links_are_never_printed(self):
        for text in (CONNECTED, CUT):
            self.assertNotIn("http", self.run_action("status", Phone(), journal=text)[1])

    def test_unrecognized_states_never_reach_public_logs(self):
        unit = {"ActiveState": "private-state", "NRestarts": "0\nprivate-counter"}
        _, text = self.run_action("status", Phone("private-phase"), unit=unit)
        self.assertNotIn("private", text)
        self.assertIn("unknown", text)
        self.assertNotIn("private", self.run_action("status", link="private-address")[1])
        self.assertIn("NO_ACK", self.run_action("status", link="NO_ACK")[1])

    def test_status_still_answers_without_the_phone(self):
        code, text = self.run_action("status")
        self.assertEqual(code, 0)
        self.assertIn("Android: not reachable from Debian (UNAVAILABLE)", text)

    def test_desktop_commander_is_switched_off_then_on_until_connected(self):
        phone = Phone(phase="offline")
        code, text = self.run_action("desktop-commander", phone)
        self.assertEqual((code, phone.actions[:2], phone.phase), (0, ["stop", "start"], "connected"))
        self.assertIn("Desktop Commander: connected", text)

    def test_desktop_commander_that_never_connects_fails(self):
        code, text = self.run_action("desktop-commander", Phone(looks=10**9))
        self.assertEqual(code, 1)
        self.assertIn("Desktop Commander: starting", text)

    def test_desktop_commander_needs_the_phone(self):
        self.assertEqual(self.run_action("desktop-commander")[0], 1)

    def test_claude_is_restarted_and_must_stay_up(self):
        self.assertEqual(self.run_action("claude", Phone())[0], 0)
        self.assertEqual(self.commands[0], ("restart", rescue.UNIT))
        down = {"ActiveState": "activating", "NRestarts": "1"}
        self.assertEqual(self.run_action("claude", Phone(), down)[0], 1)

    def test_an_earlier_run_does_not_count_as_connected(self):
        log = CONNECTED + f"Stopped {rescue.UNIT} - x\nStarted {rescue.UNIT} - x\nSpawn mode: same-dir\n"
        with patch.object(rescue.subprocess, "run") as run, \
                patch.object(rescue, "systemctl", lambda *_: {"ActiveState": "active", "NRestarts": "3"}):
            run.return_value.stdout = log
            self.assertEqual(rescue.claude_remote(), ("starting", "3"))
            run.return_value.stdout = log + CONNECTED
            self.assertEqual(rescue.claude_remote(), ("connected", "3"))

    def test_a_start_with_a_late_clock_is_read_from_this_boot_alone(self):
        # Over several boots journalctl lost the line that a boot wrote before its clock was set.
        def journalctl(command, **_):
            said = CONNECTED if "-b" in command else ""
            return Mock(stdout=f"Started {rescue.UNIT} - x\n" + said)
        with patch.object(rescue.subprocess, "run", journalctl), \
                patch.object(rescue, "systemctl", lambda *_: {"ActiveState": "active", "NRestarts": "0"}):
            self.assertEqual(rescue.claude_remote(), ("connected", "0"))

    def test_only_the_listed_actions_run(self):
        with self.assertRaises(SystemExit), patch("sys.stderr", io.StringIO()):
            rescue.main(["rm -rf /"])


if __name__ == "__main__":
    unittest.main()
