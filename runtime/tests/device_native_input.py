"""Validate one Android IME edit and an exact Accessibility edit on an owned display."""
import fcntl
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import input_runtime as ir
import surface_display as surface
import ui_agent as ui
import universal_runtime as rt
import virtual_backend as vb


def wait_editor(agent, expected, selection=None):
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        try:
            frame = agent.observe(True)
        except RuntimeError as err:
            if ui.failure_code(err) not in ui.WINDOW_UNAVAILABLE:
                raise
            time.sleep(.12)
            continue
        assert frame["geometry"]["display_id"] == agent.display_id > 0
        assert not frame.get("sensitive_fields_omitted")
        nodes = [n for n in frame["nodes"] if n.get("editable") and n.get("hint") == ir.HINT]
        if len(nodes) == 1 and nodes[0].get("focused") and ir.geometry_ready(frame, nodes[0]):
            n = nodes[0]
            assert n.get("text_complete") is True
            if ir.value(n) == expected and (selection is None or
                    (n["selection_start"], n["selection_end"]) == selection):
                return n
        time.sleep(.12)
    raise AssertionError("No verified focused editor in the owned window")


def run(serial):
    transport = vb.transport(vb.resolve_target(serial)) if serial else surface.TERMINAL
    before, apps, _, _, apk = surface.startup_context(ir.FIXTURE, transport)
    host = apps[0]
    assert host != ir.FIXTURE
    with rt.Session() as session:
        core = session.call("core")
        assert core.get("native_input") and core["accessibility"]["bound"]
        # Launch only the input activity. Do not open the console or alter IME settings.
        with surface.secondary_display(transport, apk, "720x1280/240", before) as (did, _, _):
            result = session.call("open-fixture", {"input_lab": True, "display_id": did})
            assert result["display_id"] == did
            agent = ui.Agent(ir.FIXTURE, session.call, display_id=did)
            node = wait_editor(agent, "")
            original = "Dòng 1 😀\nDòng 2"
            assert surface.activities(transport)[0] == host
            ack = agent.act("set_text", node["id"], effect="edit", text=original)
            assert ack["display_id"] == did and ack["outcome_verified"]
            node = wait_editor(agent, original)
            agent.act("select_text", node["id"], effect="edit", start=0, end=4)
            node = wait_editor(agent, original, (0, 4))
            print("isolated Unicode set, selection and measured readback verified", flush=True)
            start = session.call("core")
            receipt = agent.act("commit_input", node["id"], effect="edit", text="Hàng")
            changed = "Hàng" + original[4:]
            node = wait_editor(agent, changed, (4, 4))
            end = session.call("core")
            assert receipt["native_readback_verified"] and receipt["accessibility_readback_verified"]
            assert receipt["outcome_verified"] and receipt["display_id"] == did
            assert end["native_dispatches"] == start["native_dispatches"] + 1
            assert end["native_postread_failures"] == start["native_postread_failures"]
            assert surface.activities(transport)[0] == host
            agent.act("set_text", node["id"], effect="edit", text="")
            wait_editor(agent, "")
            print("native commit once, exact cursor and both readbacks, cleared", flush=True)
    assert did not in surface.displays(transport)
    assert surface.activities(transport)[0] == host
    print("input display released, same physical foreground", flush=True)


if __name__ == "__main__":
    with (ui.BASE/"workflow.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        run(sys.argv[1] if len(sys.argv) > 1 else None)
