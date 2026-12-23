"""End-to-end explicit and auto virtual session recovery using a private ADB server on POCO."""
import json
import os
from pathlib import Path
import re
import select
import socket
import subprocess
import sys
import time
from types import SimpleNamespace

from device_production import CLOCK, TAB, Session, assert_geometry, matches, vb


# Someone using the phone during the run changes this too; look at the event log before blaming the runtime.
MAIN_SCREEN = "Another app came to the main screen during the run"


def exercise(serial, env, daemon, host, auto):
    def run(*args):
        return subprocess.run(["adb", *args], env=env, capture_output=True, timeout=10)

    time.sleep(1)
    assert daemon.poll() is None
    assert run("-s", serial, "get-state").returncode != 0
    # Startup must reconnect the selected endpoint on this server.
    program = Path(__file__).resolve().parents[1] / "unified_runtime.py"
    mode = "--auto-session" if auto else "--virtual-session"
    client = subprocess.Popen([sys.executable, str(program), mode, serial, CLOCK],
                              env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL, text=True, bufsize=1)

    def read():
        assert select.select([client.stdout], [], [], 40)[0], "Client response timeout"
        return json.loads(client.stdout.readline())

    def request(op, **args):
        client.stdin.write(json.dumps(dict(op=op, **args)) + "\n")
        client.stdin.flush()
        return read()

    def clock(display):
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            response = request("observe", params=dict(include_text=True))
            if not response["ok"]:
                assert "unavailable" in response["error"].lower()
            else:
                frame = response["result"]
                assert_geometry(frame, SimpleNamespace(did=display, width=720, height=1280))
                assert frame["package"] == CLOCK and frame["snapshot"]
                hits = matches(frame, TAB, "Hẹn giờ")
                if len(hits) == 1:
                    return hits[0]["bounds"]
            time.sleep(.15)
        raise AssertionError("Clock tab not observed")

    try:
        ready = read()
        assert ready["state"] == "READY" and ready["backend"] == "virtual"
        assert ready["route"]["transport"] == "paired_adb"
        first = ready["display"]
        l, t, r, b = clock(first)
        assert vb.activities(serial).get(0) == host, MAIN_SCREEN
        assert daemon.poll() is None
        assert run("disconnect", serial).returncode == 0
        assert run("-s", serial, "get-state").returncode != 0
        assert vb.adb(serial, "get-state").strip() == "device"
        response = request("tap", x=(l+r)//2, y=(t+b)//2)
        # A recovery that fails has an error and no state; keep that answer in the failure.
        assert response.get("state") == "REOBSERVE_REQUIRED" and response["action_dispatched"] is False, response
        receipt = response["recovery"]
        assert receipt["transport_reconnected"] and receipt["replayed_actions"] == 0
        assert receipt["old_display"] == first and receipt["new_display"] != first
        if auto:
            assert receipt["previous_transport"] == "paired_adb"
            assert receipt["transport"] == "embedded_local"
            status = request("status")
            assert status["reobserve_required"] and status["result"]["transport"] == "embedded_local"
            again = request("tap", x=(l+r)//2, y=(t+b)//2)
            assert again["state"] == "REOBSERVE_REQUIRED" and again["action_dispatched"] is False
        clock(receipt["new_display"])
        assert not request("status").get("reobserve_required")
        assert vb.activities(serial).get(0) == host, MAIN_SCREEN
        closed = request("close")
        assert closed["state"] == "CLOSED"
        assert first not in closed["remaining_displays"] and receipt["new_display"] not in closed["remaining_displays"]
        assert client.wait(timeout=10) == 0
        print(mode, receipt["transport"], first, "->", receipt["new_display"], "no action dispatched, fresh Clock verified")
    finally:
        client.stdin.close()
        try:
            client.wait(timeout=20)
        except subprocess.TimeoutExpired:
            client.terminate()
            client.wait(timeout=5)
        client.stdout.close()


def run(serial, auto=False):
    assert re.fullmatch(r"(?:[0-9]{1,3}\.){3}[0-9]{1,3}:[0-9]+", serial)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    assert port != 5037
    with Session() as session:
        host = vb.activities(serial).get(0)
        baseline = vb.displays(serial)
        address = "tcp:localhost:" + str(port)
        env = dict(os.environ, ADB_MDNS_AUTO_CONNECT="0")
        env.pop("ADB_SERVER_SOCKET", None)
        daemon = subprocess.Popen(["adb", "-L", address, "nodaemon", "server"], env=env,
                                  stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            exercise(serial, dict(env, ADB_SERVER_SOCKET=address), daemon, host, auto)
        finally:
            if daemon.poll() is None:
                daemon.terminate()
                daemon.wait(timeout=8)
        assert vb.activities(serial).get(0) == host, MAIN_SCREEN
        assert vb.displays(serial) == baseline, "Displays differ from the start; another session may have opened one"
        print("PASS")


if __name__ == "__main__":
    run(sys.argv[1], auto="--auto" in sys.argv[2:])
