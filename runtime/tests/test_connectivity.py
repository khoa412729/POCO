"""Verify POCO's Android/guest signals without an attached device."""
import os
from contextlib import nullcontext
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import poco_connect as link


class ConnectivityTest(unittest.TestCase):
    def test_companion_environment_keeps_transport_without_session_or_loader_state(self):
        import ui_agent as ui
        import unified_runtime as runtime
        import universal_runtime as sessions
        fixture = dict(PATH="/tools", LANG="C", POCO_ANDROID_SOCKET="fixture.sock",
                       POCO_TRANSPORT_TIMEOUT_SECONDS="21", NODE_OPTIONS="dummy", NODE_PATH="dummy",
                       LD_PRELOAD="dummy", DUMMY_SESSION="dummy", GITHUB_TOKEN="dummy")
        with patch.dict(os.environ, fixture, clear=True), \
                patch.object(link.subprocess, "run") as run, patch.object(link.subprocess, "Popen") as popen:
            run.return_value = Mock(returncode=0, stdout='{"ok":true,"data":{}}')
            expected = dict(PATH="/tools", LANG="C", POCO_ANDROID_SOCKET="fixture.sock",
                            POCO_TRANSPORT_TIMEOUT_SECONDS="21")
            ui.invoke("ping")
            self.assertEqual(run.call_args.kwargs["env"], expected)
            sessions.Session()._start()
            self.assertEqual(popen.call_args.kwargs["env"], expected)
            with patch.object(link, "android_socket", return_value=nullcontext("private.sock")):
                with link.android_client("fixture") as call:
                    self.assertEqual(call("ping"), {})
                self.assertEqual(run.call_args.kwargs["env"], dict(expected, POCO_ANDROID_SOCKET="private.sock"))
            runtime.crypt("seal", {"id":"fixture","digest":"test","next":0}, {})
            self.assertEqual(run.call_args.kwargs["env"], {"PATH":"/tools", "LANG":"C"})
            self.assertEqual(os.environ["DUMMY_SESSION"], "dummy")

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.config = Path(tmp.name)
        (self.config / "device.serial").write_text("enrolled\n")
        self.cache = self.config / "device.endpoint"
        self.cache.write_text("192.0.2.1:1234\n")

    def test_connect_only_the_live_local_endpoint(self):
        st = dict(connected=True, auto_reconnect=True, endpoint="192.0.2.1:9999")
        self.assertIsNone(link.local_target(st))
        for address in ("127.0.0.1:40000", "[::1]:43001", "[fe80::1%wlan0]:1"):
            self.assertEqual(link.local_target(dict(st, local_endpoint=address)), address)
        st["local_endpoint"] = "127.0.0.1:40000"
        self.assertIsNone(link.local_target(dict(st, auto_reconnect=False)))
        self.assertIsNone(link.local_target(dict(st, connected=False)))
        for value in ("bad", "127.0.0.1:0", "-h:123", "[::1]:65536", "[::1:22", "::1]:80",
                      "192.0.2.1:1\n", "[192.0.2.1]:1", None):
            self.assertIsNone(link.local_target(dict(st, local_endpoint=value)))

    def test_repair_prefers_rotated_verified_port(self):
        live = "192.0.2.1:49000"
        attached = {"192.0.2.1:1234"}
        def adb(*args):
            if args[0] == "connect":
                attached.add(args[1])
            if args[0] == "-s" and args[1] in attached:
                return "device" if args[2] == "get-state" else "enrolled"
            return ""
        with patch.object(link, "adb_output", side_effect=adb):
            self.assertEqual(link.paired_target(self.config, dict(
                local_endpoint=live, connected=True, auto_reconnect=True)), live)
        self.assertEqual(self.cache.read_text(), live + "\n")
        self.assertEqual(self.cache.stat().st_mode & 0o777, 0o600)

    def test_dropped_new_connection_is_tried_again(self):
        # adb accepted the socket, lost it before the phone answered and gave no reason.
        replies = ["failed to connect to 192.0.2.1:1234", "connected to 192.0.2.1:1234"]
        attached = []
        def adb(*args):
            if args[0] == "connect":
                reply = replies.pop(0)
                if reply.startswith("connected"):
                    attached.append(args[1])
                return reply
            if args[0] == "-s" and args[1] in attached:
                return "device" if args[2] == "get-state" else "enrolled"
            return ""
        with patch.object(link, "adb_output", side_effect=adb), patch.object(link.time, "sleep"):
            self.assertEqual(link.paired_target(self.config), "192.0.2.1:1234")
        self.assertEqual(replies, [])

    def test_refused_port_is_not_tried_again(self):
        refused = "failed to connect to '192.0.2.1:1234': Connection refused"
        with patch.object(link, "adb_output", return_value=refused) as run:
            self.assertEqual(link.connect("192.0.2.1:1234"), refused)
        run.assert_called_once()

    def test_connect_stops_after_its_attempts(self):
        dropped = "failed to connect to 192.0.2.1:1234"
        with patch.object(link, "adb_output", return_value=dropped) as run, patch.object(link.time, "sleep"):
            self.assertEqual(link.connect("192.0.2.1:1234", attempts=3), dropped)
        self.assertEqual(run.call_count, 3)

    def test_never_overwrites_cache_on_unverified_device(self):
        def adb(*args):
            if args[0] == "devices":
                return "other device\nusb offline"
            if args[0] == "mdns":
                return "adb-foreign-id _adb-tls-connect._tcp 192.0.2.1:99"
            if args[0] == "-s":
                return "device" if args[2] == "get-state" else "someone-else"
            return ""
        with patch.object(link, "adb_output", side_effect=adb) as run:
            with self.assertRaises(RuntimeError):
                link.paired_target(self.config)
        self.assertEqual([c.args for c in run.call_args_list if c.args[0] == "connect"],
                         [("connect", "192.0.2.1:1234")])
        self.assertEqual(self.cache.read_text(), "192.0.2.1:1234\n")

    def test_repair_accepts_matching_mdns_after_stale_cache(self):
        def adb(*args):
            if args[0] == "mdns":
                return "adb-enrolled-server _adb-tls-connect._tcp. 192.0.2.1:2222"
            if args[0] == "-s" and args[1].endswith(":2222"):
                return "device" if args[2] == "get-state" else "enrolled"
            return ""
        with patch.object(link, "adb_output", side_effect=adb):
            self.assertEqual(link.paired_target(self.config), "192.0.2.1:2222")

    def linked(self, code):
        """Run a command through the paired link with a stand-in adb that records its arguments."""
        log = self.config / "adb.log"
        adb = self.config / "adb"
        adb.write_text(f'#!/bin/sh\necho "$@" >> {log}\n')
        adb.chmod(0o700)
        with patch.dict(os.environ, PATH=f"{self.config}:{os.environ['PATH']}"), \
                patch.object(link, "paired_target", return_value="phone"):
            result = link.run([sys.executable, "-c", code])
        return result, log.read_text().splitlines()

    def test_run_gives_one_command_a_private_android_socket(self):
        seen = self.config / "socket"
        result, calls = self.linked(
            f"import os,pathlib; pathlib.Path({str(seen)!r}).write_text(os.environ['POCO_ANDROID_SOCKET'])")
        socket = seen.read_text()
        self.assertEqual(result, 0)
        self.assertEqual(calls, [f"-s phone forward --no-rebind localfilesystem:{socket} tcp:8765",
                                 f"-s phone forward --remove localfilesystem:{socket}"])
        self.assertFalse(Path(socket).parent.exists())

    def test_run_returns_the_commands_own_result_and_still_removes_the_socket(self):
        result, calls = self.linked("raise SystemExit(7)")
        self.assertEqual((result, len(calls)), (7, 2))
        result, calls = self.linked("import os; os.kill(os.getpid(), 15)")
        self.assertEqual((result, calls[-1].split()[3]), (143, "--remove"))

    def test_binder_and_rdc_remain_visible_without_adb(self):
        call = Mock(side_effect=[dict(version="current", listener=dict(state="RUNNING")),
                                 dict(connectivity=dict(native_adb=False, embedded_shell=True),
                                      computing=dict(rdc_phase="connected"))])
        with patch.object(link, "adb_output") as run:
            result = link.inspect(call)
            self.assertFalse(result["native_adb"])
            self.assertTrue(result["embedded_shell"])
            self.assertEqual(result["rdc_phase"], "connected")
            self.assertIsNone(result["debian_state"])
            self.assertEqual(call.call_count, 2)
            run.assert_not_called()

    def test_explicit_restore_waits_for_binder_after_transport(self):
        phases = iter(["requested", "rearming", "refresh_requested", "verified", "verified"])
        seen = []
        def call(action, params=None):
            if action == "core":
                return dict(version="v", listener=dict(state="RUNNING"))
            if params["op"] == "connectivity":
                phase = next(phases)
                seen.append(params.get("action"))
                return dict(autonomous=True, auto_reconnect=True, wifi=True, last_restore=phase,
                            native_adb=phase == "verified", embedded_shell=len(seen) >= 5)
            return dict(connectivity=dict(native_adb=True, embedded_shell=True))
        with patch.object(link.time, "sleep"):
            result = link.inspect(call, restore=True)
        self.assertEqual(seen, ["restore", None, None, None, None])
        self.assertTrue(result["native_adb"] and result["embedded_shell"])
