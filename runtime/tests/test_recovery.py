"""Recovery at a request boundary never implies dispatch or a verified UI state."""
import contextlib
import io
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import MagicMock, Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import surface_display as local
import unified_runtime as runtime
import universal_runtime as rt
import virtual_backend as vb


class RecoveryTests(unittest.TestCase):
    def test_auto_session_does_not_take_physical_app(self):
        with patch.object(vb,"physical_foreground",return_value="pkg"), \
             patch.object(vb,"adb") as adb:
            with self.assertRaisesRegex(RuntimeError,"physical display"):
                vb.choose_backend("selected","pkg")
            adb.assert_not_called()

    def test_missing_adb_can_use_embedded(self):
        with patch.object(vb, "physical_foreground", return_value="other"), \
             patch.object(vb, "adb", side_effect=FileNotFoundError), \
             patch.object(vb, "enrolled_serial", return_value=None), \
             patch.object(vb, "local_identity", return_value="selected"), \
             patch.object(local, "available", return_value=True):
            route = vb.choose_backend("selected", "pkg")
        self.assertEqual(route["transport"], "embedded_local")
        self.assertEqual(route["backend"], "virtual")

    def test_explicit_other_device_never_falls_back_to_this_phone(self):
        with patch.object(vb, "physical_foreground", return_value="other"), \
             patch.object(vb, "adb", side_effect=FileNotFoundError), \
             patch.object(vb, "enrolled_serial", return_value="POCO"), \
             patch.object(vb, "local_identity", return_value="POCO"), \
             patch.object(local, "available", return_value=True):
            with self.assertRaisesRegex(RuntimeError, "Neither paired ADB"):
                vb.choose_backend("another-phone", "pkg")

    def test_cached_endpoint_names_the_enrolled_phone(self):
        with patch.object(vb, "enrolled_serial", return_value="POCO"), \
             patch.object(vb.link, "config_dir") as cfg:
            cfg.return_value.__truediv__.return_value.read_text.return_value = "10.0.0.2:41234\n"
            self.assertEqual(vb.expected_identity("10.0.0.2:41234"), "POCO")
            self.assertEqual(vb.expected_identity("10.0.0.9:5555"), "10.0.0.9:5555")
            self.assertEqual(vb.expected_identity("paired"), "POCO")

    def test_paired_alias_prefers_embedded_shell(self):
        with patch.object(vb, "physical_foreground", return_value="other"), \
             patch.object(vb, "enrolled_serial", return_value="POCO"), \
             patch.object(vb, "local_identity", return_value="POCO"), \
             patch.object(local, "available", return_value=True), \
             patch.object(vb, "resolve_target") as resolve:
            route = vb.choose_backend("paired", "pkg")
        self.assertEqual(route["transport"], "embedded_local")
        resolve.assert_not_called()

    def test_paired_alias_uses_adb_without_embedded_shell(self):
        with patch.object(vb, "physical_foreground", return_value="other"), \
             patch.object(local, "available", return_value=False), \
             patch.object(vb, "resolve_target", return_value="10.0.0.2:41234"):
            self.assertEqual(vb.choose_backend("paired", "pkg")["transport"], "paired_adb")

    def test_paired_alias_rejects_embedded_shell_of_another_phone(self):
        with patch.object(vb, "physical_foreground", return_value="other"), \
             patch.object(vb, "enrolled_serial", return_value="POCO"), \
             patch.object(vb, "local_identity", return_value="OTHER"), \
             patch.object(local, "available", return_value=True), \
             patch.object(vb, "resolve_target", side_effect=RuntimeError("down")):
            with self.assertRaisesRegex(RuntimeError, "Neither paired ADB"):
                vb.choose_backend("paired", "pkg")

    @staticmethod
    def adb_session(auto, selected="paired"):
        session = vb.VirtualSession(selected, "pkg", auto=auto)
        session.serial, session.argv = "10.0.0.2:41234", ("adb",)
        return session

    def test_auto_session_switches_to_embedded_when_adb_is_lost(self):
        session = self.adb_session(auto=True)
        fresh = Mock(transport="embedded_local")
        with patch.object(vb, "ensure_paired_transport", side_effect=RuntimeError("Paired transport not restored")), \
             patch.object(vb, "embedded_serves", return_value=True), \
             patch.object(vb.link, "paired_target") as paired, \
             patch.object(vb.VirtualSession, "recover", return_value=(fresh, {"replayed_actions": 0})) as recover:
            replacement, receipt = vb.preflight_recovery(session)
        recover.assert_called_once_with(embedded=True)
        paired.assert_not_called()
        self.assertIs(replacement, fresh)
        self.assertTrue(receipt["transport_reconnected"])
        self.assertEqual(receipt["replayed_actions"], 0)

    def test_explicit_transport_survives_a_dropped_first_connection(self):
        states = iter([RuntimeError("device not found"), "device\n"])
        def adb(*args, **kwargs):
            state = next(states)
            if isinstance(state, Exception):
                raise state
            return state
        replies = ["failed to connect to 10.0.0.2:41234", "connected to 10.0.0.2:41234"]
        with patch.object(vb, "adb", side_effect=adb), patch.object(vb.link.time, "sleep"), \
             patch.object(vb.link, "adb_output", side_effect=lambda *a: replies.pop(0)):
            self.assertTrue(vb.ensure_paired_transport("10.0.0.2:41234"))
        self.assertEqual(replies, [])

    def test_explicit_session_keeps_its_transport(self):
        session = self.adb_session(auto=False, selected="10.0.0.2:41234")
        with patch.object(vb, "ensure_paired_transport", side_effect=RuntimeError("Selected transport unavailable")), \
             patch.object(vb, "embedded_serves", return_value=True) as serves, \
             patch.object(vb.VirtualSession, "recover") as recover:
            with self.assertRaisesRegex(RuntimeError, "Selected transport unavailable"):
                vb.preflight_recovery(session)
        serves.assert_not_called()
        recover.assert_not_called()

    def test_auto_embedded_session_falls_back_to_paired_adb(self):
        session = vb.VirtualSession("paired", "pkg", embedded=True, auto=True)
        with patch.object(vb.VirtualSession, "needs_recreation", side_effect=RuntimeError("Shell operation failed")), \
             patch.object(vb, "resolve_target", return_value="10.0.0.2:41234") as resolve, \
             patch.object(vb.VirtualSession, "recover", return_value=(Mock(), {})) as recover:
            _, receipt = vb.preflight_recovery(session)
        resolve.assert_called_once_with("paired")
        recover.assert_called_once_with(embedded=False)
        self.assertTrue(receipt["transport_reconnected"])

    def test_auto_embedded_session_with_dead_worker_and_shell_uses_adb(self):
        session = vb.VirtualSession("paired", "pkg", embedded=True, auto=True)
        with patch.object(vb.VirtualSession, "needs_recreation", return_value=True), \
             patch.object(vb.surface, "available", return_value=False), \
             patch.object(vb, "resolve_target", return_value="10.0.0.2:41234") as resolve, \
             patch.object(vb.VirtualSession, "recover", return_value=(Mock(), {})) as recover:
            _, receipt = vb.preflight_recovery(session)
        resolve.assert_called_once_with("paired")
        recover.assert_called_once_with(embedded=False)
        self.assertTrue(receipt["transport_reconnected"])

    def test_auto_embedded_session_with_live_shell_stays_embedded(self):
        session = vb.VirtualSession("paired", "pkg", embedded=True, auto=True)
        with patch.object(vb.VirtualSession, "needs_recreation", return_value=True), \
             patch.object(vb.surface, "available", return_value=True), \
             patch.object(vb, "resolve_target") as resolve, \
             patch.object(vb.VirtualSession, "recover", return_value=(Mock(), {})) as recover:
            _, receipt = vb.preflight_recovery(session)
        resolve.assert_not_called()
        recover.assert_called_once_with(embedded=True)
        self.assertFalse(receipt["transport_reconnected"])

    def test_local_session_does_not_switch_to_adb(self):
        session = vb.VirtualSession(None, "pkg", embedded=True)
        with patch.object(vb.VirtualSession, "needs_recreation", side_effect=RuntimeError("Shell operation failed")), \
             patch.object(vb, "resolve_target") as resolve:
            with self.assertRaisesRegex(RuntimeError, "Shell operation failed"):
                vb.preflight_recovery(session)
        resolve.assert_not_called()

    def test_recover_on_other_transport_checks_old_display_there(self):
        session = self.adb_session(auto=True)
        session.did = 7
        entered = []

        def enter(new):
            entered.append(new)
            new.did = 9
            return new
        with patch.object(vb.surface, "displays", return_value={0}) as displays, \
             patch.object(vb.VirtualSession, "__enter__", enter):
            new, receipt = session.recover(embedded=True)
        displays.assert_called_with(vb.surface.TERMINAL)
        self.assertTrue(new.embedded and new.auto)
        self.assertEqual(receipt, {"old_display": 7, "new_display": 9, "replayed_actions": 0,
                                   "ui_state_preserved": False, "transport": "embedded_local",
                                   "previous_transport": "paired_adb"})

    def test_lost_display_owner_during_input_reports_uncertain_dispatch(self):
        session = MagicMock(did=3)
        session.tap.side_effect = [ValueError("coordinate"), RuntimeError("Virtual session unavailable")]
        session.transport = "paired_adb"
        session.needs_recreation.return_value = True
        response = io.StringIO()
        commands = '{"op":"tap","x":-1,"y":0}\n{"op":"tap","x":12,"y":24}\n{"op":"tap","x":12,"y":24}\n{"op":"close"}\n'
        with patch.object(vb, "VirtualSession", return_value=session), \
             patch.object(vb, "preflight_recovery", return_value=(session, None)), \
             patch.object(local, "displays", return_value={0}), \
             patch.object(sys, "stdin", io.StringIO(commands)), contextlib.redirect_stdout(response):
            runtime.serve_virtual("selected", "pkg")
        lines = list(map(json.loads, response.getvalue().splitlines()))
        lost = lines[2]
        self.assertEqual(lost["state"], "REOBSERVE_REQUIRED")
        self.assertIsNone(lost["action_dispatched"])
        self.assertTrue(lost["outcome_uncertain"])
        # A request rejected before dispatch stays a plain error.
        self.assertEqual(lines[1], {"ok": False, "error": "coordinate"})
        self.assertFalse(lines[3]["action_dispatched"])
        self.assertEqual(session.tap.call_count, 2)

    def test_unreadable_request_is_a_plain_error(self):
        session = MagicMock(did=3)
        response = io.StringIO()
        with patch.object(vb, "VirtualSession", return_value=session), \
             patch.object(local, "displays", return_value={0}), \
             patch.object(sys, "stdin", io.StringIO('not json\n{"op":"close"}\n')), \
             contextlib.redirect_stdout(response):
            runtime.serve_virtual("selected", "pkg")
        self.assertEqual(json.loads(response.getvalue().splitlines()[1]), {"ok": False, "error": "Expecting value: line 1 column 1 (char 0)"})

    def test_display_replaced_before_explicit_action(self):
        original = MagicMock(did=3)
        fresh = Mock(did=5)
        receipt = {"old_display": 3, "new_display": 5, "replayed_actions": 0}
        response = io.StringIO()
        commands = '{"op":"tap","x":12,"y":24}\n{"op":"close"}\n'
        with patch.object(vb, "VirtualSession", return_value=original), \
             patch.object(vb, "preflight_recovery", return_value=(fresh, receipt)), \
             patch.object(local, "displays", return_value={0}), \
             patch.object(sys, "stdin", io.StringIO(commands)), contextlib.redirect_stdout(response):
            runtime.serve_virtual("selected", "pkg")
        ready, result, closed = map(json.loads, response.getvalue().splitlines())
        self.assertEqual(ready["display"], 3)
        self.assertEqual(result["state"], "REOBSERVE_REQUIRED")
        self.assertFalse(result["action_dispatched"])
        self.assertEqual(result["recovery"], receipt)
        self.assertEqual(closed["display"], 5)
        original.tap.assert_not_called()
        fresh.tap.assert_not_called()

    def test_dead_helper_restarts_before_next_action(self):
        session = rt.Session()
        session.p = Mock()
        session.p.poll.return_value = 1
        with patch.object(session, "_close"), patch.object(session, "_start"), \
             patch.object(session, "_exchange", side_effect=[
                 {"data": {"pong": True}}, RuntimeError("outcome uncertain")]) as send:
            with self.assertRaisesRegex(RuntimeError, "outcome uncertain"):
                session.call("act", {"node": "test"})
        self.assertEqual([c.args[0] for c in send.call_args_list], ["ping", "act"])

    def test_failed_receipt_preserves_partial_state(self):
        data = dict(job_id="test", state="CANCELLED", next_step=1)
        response = dict(error="CANCELLED", status="PARTIAL", data=data, ok=False)
        session = rt.Session()
        session.p = Mock()
        session.p.poll.return_value = None
        session.p.stdout.readline.return_value = json.dumps(response)
        with patch.object(rt.select, "select", return_value=([session.p.stdout], [], [])):
            with self.assertRaises(rt.CommandError) as caught:
                session.call("job-status", {"job_id": "test"})
        self.assertEqual(caught.exception.status, "PARTIAL")
        self.assertEqual(caught.exception.data, data)

    def running(self, *, embedded=False, auto=True):
        s = vb.VirtualSession("paired", "pkg", sdk_controls=True, embedded=embedded, auto=auto)
        s.serial = "paired" if embedded else "old"
        s.argv = local.TERMINAL if embedded else vb.transport(s.serial)
        s.did, s.seq = 7, 12
        s.owner = Mock()
        s.worker = s.owner.worker
        s.worker.poll.return_value = None
        s.display = local.SurfaceDisplay(7, 77, "pkg", s.argv)
        return s

    def test_live_display_is_revalidated_and_reused_after_adb_loss(self):
        s = self.running()
        with patch.object(vb, "adb", side_effect=FileNotFoundError), \
             patch.object(vb, "embedded_serves", return_value=True), \
             patch.object(local, "displays", return_value={0, 7}), \
             patch.object(local.SurfaceDisplay, "check", return_value=(720, 1280)), \
             patch.object(vb.link, "paired_target") as adb:
            new, receipt = vb.preflight_recovery(s)
            self.assertTrue(receipt["transport_reconnected"])
            self.assertIs(new, s)
            self.assertEqual((new.display.did, new.display.sid, new.seq), (7, 77, 12))
            self.assertEqual(new.display.transport, local.TERMINAL)
            self.assertEqual(new.owner.transport, local.TERMINAL)
            self.assertEqual(receipt["previous_transport"], "paired_adb")
            self.assertEqual(receipt["transport"], "embedded_local")
            self.assertTrue(receipt["display_reused"])
            self.assertEqual(receipt["replayed_actions"], 0)
            self.assertEqual(vb.preflight_recovery(new), (new, None))
            new.owner.close.assert_not_called()
            adb.assert_not_called()

    def test_dead_adb_owner_is_recreated_on_shell(self):
        s = self.running()
        s.worker.poll.return_value = 1
        owner = MagicMock()
        owner.__enter__.return_value = Mock(did=9, geometry=(720, 1280))
        with patch.object(vb, "ensure_paired_transport", side_effect=RuntimeError("offline")), \
             patch.object(vb, "embedded_serves", return_value=True), \
             patch.object(local, "displays", return_value={0}) as displays, \
             patch.object(local, "ManagedSurfaceSession", return_value=owner):
            new, receipt = vb.preflight_recovery(s)
            self.addCleanup(new.close)
            s.owner.close.assert_called_once()
            displays.assert_called_once_with(local.TERMINAL)
            self.assertTrue(new.auto and new.embedded)
            self.assertEqual((new.seq, new.package, new.requested), (12, "pkg", s.requested))
            self.assertEqual((receipt["old_display"], receipt["new_display"]), (7, 9))
            self.assertFalse(receipt.get("display_reused") or receipt["ui_state_preserved"])
            self.assertEqual(receipt["replayed_actions"], 0)

    def test_changed_target_never_adopted(self):
        s = self.running()
        with patch.object(vb, "ensure_paired_transport", side_effect=RuntimeError("offline")), \
             patch.object(vb, "embedded_serves", return_value=True), \
             patch.object(local, "displays", return_value={0, 7}), \
             patch.object(local.SurfaceDisplay, "check", side_effect=RuntimeError("changed")):
            with self.assertRaisesRegex(RuntimeError, "changed"):
                vb.preflight_recovery(s)
            self.assertEqual(s.display.transport, vb.transport("old"))
            self.assertFalse(s.embedded)
            s.owner.close.assert_not_called()

    def test_recovery_blocks_input_until_successful_observation(self):
        s = self.running(embedded=True)
        s.__enter__ = Mock(return_value=s)
        s.check = Mock(return_value={0: "home"})
        s.tap = Mock(return_value={"actions": 1})
        receipt = {"old_display": 5, "new_display": 7, "replayed_actions": 0}
        output = io.StringIO()
        ops = ["status", "tap", "observe", "tap", "observe", "tap", "close"]
        commands = "".join(json.dumps(dict(op=op, x=5, y=9))+"\n" for op in ops)
        with patch.object(vb, "VirtualSession", return_value=s), \
             patch.object(vb, "preflight_recovery", side_effect=[(s, receipt)]+[(s, None)]*5), \
             patch.object(local, "displays", return_value={0}) as displays, \
             patch.object(rt, "Session") as session, \
             patch.object(sys, "stdin", io.StringIO(commands)), contextlib.redirect_stdout(output):
            session.return_value.__enter__.return_value.call.side_effect = [
                RuntimeError("window unavailable"), {"package": "pkg", "snapshot": "new",
                                                    "geometry": {"display_id": 7}}]
            runtime.serve_virtual("paired", "pkg", local=True)
        ready, status, blocked, error, again, observed, sent, closed = map(json.loads, output.getvalue().splitlines())
        self.assertTrue(status["reobserve_required"])
        self.assertFalse(error["ok"])
        for item in (blocked, again):
            self.assertFalse(item["action_dispatched"])
            self.assertEqual(item["state"], "REOBSERVE_REQUIRED")
        self.assertTrue(observed["ok"] and sent["ok"])
        s.tap.assert_called_once()
        displays.assert_called_once_with(local.TERMINAL)

    def test_reassigned_explicit_endpoint_cannot_switch_phones(self):
        for embedded in (False, True):
            s = self.running(embedded=embedded)
            s.selected = "192.0.2.7:41234"
            s.identity = "original"
            with patch.object(vb, "resolve_target", return_value=s.selected), \
                 patch.object(vb, "local_identity", return_value="other"), \
                 patch.object(vb, "adb_identity", return_value="other"):
                with self.assertRaisesRegex(RuntimeError, "same device"):
                    s.recover(embedded=not embedded)
            s.owner.close.assert_not_called()

    def test_preflight_failure_is_not_uncertain_input(self):
        session = MagicMock(did=3)
        output = io.StringIO()
        with patch.object(vb, "VirtualSession", return_value=session), \
             patch.object(vb, "preflight_recovery", side_effect=RuntimeError("offline")), \
             patch.object(local, "displays", return_value={0}), \
             patch.object(sys, "stdin", io.StringIO('{"op":"key","key":"KEYCODE_BACK"}\n')), \
             contextlib.redirect_stdout(output):
            runtime.serve_virtual("paired", "pkg")
        error = json.loads(output.getvalue().splitlines()[1])
        self.assertIs(error["action_dispatched"], False)
        self.assertNotIn("outcome_uncertain", error)
        session.key.assert_not_called()
