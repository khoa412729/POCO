"""POCO: one authorized POCO-only Accessibility cycle, real Clock, no physical input."""
from concurrent.futures import ThreadPoolExecutor
import uuid

from device_recovery import cycle_binding, wait_for
from device_production import CLOCK, TAB, matches, observe, vb
from universal_runtime import CommandError, Session
from poco_connect import local_target


def rejected(call, action, params):
    try:
        call(action, params)
    except CommandError as exc:
        return exc
    raise AssertionError("Unexpected success for " + action)


def verify():
    with Session() as s, Session() as worker, ThreadPoolExecutor(1) as pool:
        call = s.call
        serial = local_target(call("capability", {"op": "adb_status"}))
        assert serial and call("capability", {"op": "jobs"})["active"] == 0
        host = call("ui-current", {"display_id": 0})["package"]
        baseline = vb.displays(serial)
        with vb.VirtualSession(serial, CLOCK) as display:
            assert display.check().get(0) == host
            frame = observe(s, display, lambda f: bool(matches(f, TAB, "Hẹn giờ")))
            timer, = matches(frame, TAB, "Hẹn giờ")
            target = dict(package=CLOCK, display_id=display.did)
            post = dict(target, view_id=timer["view_id"], label=timer["text"])

            def plan(timeout=10000):
                return dict(job_id=uuid.uuid4().hex, steps=[
                    dict(action="assert", post=post, timeout_ms=timeout)])

            def active():
                return call("capability", {"op": "jobs"})["active"] == 1

            original = plan()
            receipt = call("job-run", original)
            assert receipt["state"] == "DONE" and len(receipt["receipts"]) == 1
            pending = plan()
            future = None

            def offline():
                nonlocal future
                # Native discovery, validation and same-plan retrieval are not UI work.
                assert any(a["package"] == CLOCK for a in call("apps")["apps"])
                assert call("capability", {"op": "embedded_shell_probe"})["outcome_verified"]
                assert call("capability", {"op": "computing"})["runtime_ready"]
                assert call("job-run", original) == receipt
                err = rejected(call, "job-run", dict(original, steps=[]))
                assert err.code == "INVALID_ARGUMENT" and err.data == dict(argument="steps")
                print("Discovery, shell, computing, cached receipt and validation passed")
                for action in ("ui-current", "observe", "window-shot", "act"):
                    err = rejected(call, action, target)
                    assert err.status == "FAILED" and err.data == dict(
                        code="ACCESSIBILITY_DISABLED", enabled=False, bound=False, action_dispatched=False)
                print("Disabled UI requests rejected before dispatch")
                # Re-open only the existing, explicitly isolated Clock task.
                launch = s.response("ui-open", target)
                assert launch["status"] == "DISPATCHED"
                assert launch["data"]["display_id"] == display.did > 0
                assert launch["data"]["foreground_verified"] is False
                assert display.check().get(0) == host
                expired = rejected(call, "job-run", plan(400))
                assert expired.data["reason"] == "ACCESSIBILITY_DISABLED"
                assert expired.data["phase"] == "PREPARED" and expired.data["receipts"] == []
                print("Secondary launch and job deadline passed")
                cancel = plan()
                waiting = pool.submit(worker.call, "job-run", cancel)
                wait_for(active, bool)
                assert call("job-cancel", {"job_id": cancel["job_id"]})["cancel_requested"]
                failure = waiting.exception(timeout=5)
                assert isinstance(failure, CommandError) and failure.data["state"] == "CANCELLED"
                assert failure.data["receipts"] == []
                print("Cancellation while unbound passed")
                future = pool.submit(worker.call, "job-run", pending)
                wait_for(active, bool)
                status = call("job-status", {"job_id": pending["job_id"]})
                assert status["phase"] == "PREPARED" and status["receipts"] == []
                assert not future.done()

            cycle_binding(serial, s, offline)
            final = future.result(timeout=12)
            assert final["state"] == "DONE" and len(final["receipts"]) == 1
            assert final["receipts"][0]["post_observed"] and not final["receipts"][0]["dispatch_ack"]
            assert call("job-run", pending) == final
            assert display.check().get(0) == host
            print("Pending job completed on fresh binding, exactly one verified receipt")
        assert vb.displays(serial) == baseline
        assert call("ui-current", {"display_id": 0})["package"] == host
        assert not active()
        print("PASS")


if __name__ == "__main__":
    verify()
