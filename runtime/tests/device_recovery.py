"""Live POCO recovery. Rebind only the already-enabled POCO service, with restoration."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import shlex
import time
import uuid

from device_production import CLOCK, TAB, TITLE, Session, matches, observe, current_tab, tap, vb
from universal_runtime import CommandError


def wait_for(read, predicate, timeout=8):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        result = read()
        if predicate(result):
            return result
        time.sleep(.12)
    raise AssertionError("Recovery state not observed")


def cycle_binding(serial, session, check):
    key = "enabled_accessibility_services"
    component = "com.mobilemcp.pro/com.mobilemcp.pro.service.MobileAccessibilityService"

    def read():
        return vb.adb(serial, "shell", "settings get secure " + key).strip()

    def write(value):
        vb.adb(serial, "shell", "settings put secure " + key + " " + shlex.quote(value))

    def health():
        core = session.call("core")
        assert core["listener"]["state"] == "RUNNING"
        return core["accessibility"]

    before = health()
    original = read()
    names = original.split(":")
    assert before["bound"] and before["enabled"] and names.count(component) == 1
    without = ":".join(x for x in names if x != component)
    try:
        write(without)
        wait_for(health, lambda x: not x["bound"] and not x["enabled"])
        assert session.call("ping")["pong"]
        check()
    finally:
        now = read()
        # Preserve any concurrent changes to other services.
        if now == without:
            write(original)
        elif component not in now.split(":"):
            write(component if now in ("", "null") else now + ":" + component)
    after = wait_for(health, lambda x: x["bound"] and x["window_available"] and x["enabled"])
    assert read() == original and after["generation"] > before["generation"]
    print("Accessibility rebind", before["generation"], "->", after["generation"], "settings restored")


def lifecycle(serial, session, display, cancel):
    frame = observe(session, display, lambda f: bool(matches(f, TAB, "Bấm giờ")))
    original, = [n["text"] for n in matches(frame, TAB) if n["selected"]]
    tap(display, matches(frame, TAB, "Bấm giờ")[0])
    watch = observe(session, display, lambda f: current_tab(f, "Bấm giờ"))
    title, = matches(watch, TITLE, "Bấm giờ")
    timer, = matches(watch, TAB, "Hẹn giờ")
    params = dict(package=CLOCK, display_id=display.did, view_id=title["view_id"])
    steps = [dict(action="assert", timeout_ms=20000, post=dict(params, label=label))
             for label in ("Bấm giờ", "Hẹn giờ")]
    identity = dict(job_id=uuid.uuid4().hex)
    plan = dict(identity, budget_ms=26000, steps=steps)

    def status():
        try:
            return session.call("job-status", identity)
        except CommandError as error:
            if not isinstance(error.data, dict) or error.data.get("job_id") != identity["job_id"]:
                raise
            if error.data.get("state") not in ("NOT_FOUND", "CANCELLED"):
                raise
            return error.data

    def offline():
        current = status()
        assert current["state"] == "RUNNING" and current["receipts"] == before["receipts"]
        assert session.call("capability", {"op": "jobs"})["active"] == 1
        if cancel:
            assert session.call("job-cancel", identity)["cancel_requested"]
            wait_for(status, lambda j: j["state"] == "CANCELLED")

    assert session.call("capability", {"op": "jobs"})["active"] == 0
    with Session() as worker, ThreadPoolExecutor(1) as executor:
        job = executor.submit(worker.response, "job-run", plan)
        try:
            before = wait_for(status, lambda j: j.get("active_step") == 1)
            assert before["state"] == "RUNNING" and len(before["receipts"]) == 1
            cycle_binding(serial, session, offline)
            if not cancel:
                assert status()["state"] == "RUNNING"
                tap(display, timer)
            # Job cancellation is a non-success command response on some builds.
            final = wait_for(status, lambda j: j["state"] != "RUNNING")
            if cancel:
                failure = job.exception()
                assert isinstance(failure, CommandError) and failure.status == "PARTIAL" and failure.data == final
                assert final["state"] == "CANCELLED" and final["next_step"] == 1
                assert final["receipts"] == before["receipts"]
            else:
                assert job.result()["data"] == final
                assert final["state"] == "DONE" and final["next_step"] == 2
                assert len(final["receipts"]) == 2 and all(r["post_observed"] for r in final["receipts"])
                assert final["receipts"][0] == before["receipts"][0]
            assert final["plan_sha256"] == before["plan_sha256"]
            print("Job", final["state"], "receipts", len(final["receipts"]))
        finally:
            if not job.done() and status()["state"] == "RUNNING":
                session.call("job-cancel", identity)
    current = observe(session, display, lambda f: current_tab(f, "Bấm giờ" if cancel else "Hẹn giờ"))
    if not current_tab(current, original):
        tap(display, matches(current, TAB, original)[0])
        observe(session, display, lambda f: current_tab(f, original))


def recovery(serial, session, display):
    prior = display.did
    child = display.worker
    child.terminate()
    child.wait(timeout=5)
    assert display.needs_recreation()
    replacement, receipt = vb.preflight_recovery(display)
    try:
        assert receipt["old_display"] == prior and receipt["new_display"] == replacement.did != prior
        assert receipt["replayed_actions"] == 0 and receipt["ui_state_preserved"] is False
        observe(session, replacement, lambda f: bool(matches(f, TAB, "Bấm giờ")))
        assert replacement.check().get(0) == display.host
        print("Transport recreated", prior, "->", replacement.did, "zero replay, fresh observation")
    finally:
        replacement.close()
    return replacement.did


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("serial")
    parser.add_argument("mode", choices=["rebind", "cancel", "adb", "embedded"])
    args = parser.parse_args()
    if args.mode == "embedded":
        from functools import partial
        from surface_display import displays
        factory = partial(vb.VirtualSession, embedded=True)
    else:
        factory = vb.VirtualSession
        displays = lambda: vb.displays(args.serial)
    with Session() as session:
        host = vb.activities(args.serial).get(0)
        baseline = displays()
        with factory(args.serial, CLOCK) as display:
            print("display", display.did, args.mode)
            assert display.check().get(0) == host
            if args.mode in ("rebind", "cancel"):
                lifecycle(args.serial, session, display, args.mode == "cancel")
                assert display.check().get(0) == host
            else:
                recovery(args.serial, session, display)
        assert vb.activities(args.serial).get(0) == host
        assert displays() == baseline
        print("PASS")
