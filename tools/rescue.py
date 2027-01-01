#!/usr/bin/env python3
"""Look at the ways into POCO, or restart one, from inside Debian.

Used by the "POCO rescue" workflow. The repository and its logs are public, so
this prints states only: no address, serial, session link or command.
"""
import argparse
from pathlib import Path
import re
import subprocess
import sys
import time

UNIT = "poco-claude-remote.service"
RUNTIME = Path.home() / "AI-Workspace/Runtime/POCO-Agent"


def systemctl(verb, unit, *_):
    if verb != "show":
        return subprocess.run(["sudo", "-n", "systemctl", verb, unit], check=True, timeout=60)
    text = subprocess.run(["systemctl", "show", "-p", "ActiveState,NRestarts", unit],
                          capture_output=True, text=True, timeout=20).stdout
    return dict(line.split("=", 1) for line in text.splitlines() if "=" in line)


def phone(repair):
    """How to ask the app, or None, and the state of Debian's link to Android."""
    sys.path.insert(0, str(RUNTIME))
    import poco_connect as link
    try:
        target = link.paired_target()
    except (OSError, ValueError, RuntimeError):
        if not repair:
            return None, "ADB_DISCONNECTED"
        state = link.request_restore()["state"]
        if state not in ("CONNECTED", "ALREADY_CONNECTED"):
            return None, state
        target = link.paired_target()

    def call(command, **params):
        with link.android_client(target) as ask:
            return ask(command, **params) or {}
    return call, "CONNECTED"


def journal():
    """What the server has logged since it last started. It holds session links: never print it."""
    text = subprocess.run(["sudo", "-n", "journalctl", "-b", "-u", UNIT, "-n", "500", "-o", "cat", "--no-pager"],
                          capture_output=True, text=True, timeout=20).stdout
    return text.rpartition(f"Started {UNIT}")[2]


def claude_remote():
    """The server's own last word on its connection. The process also runs without a network."""
    unit = systemctl("show", UNIT)
    state = unit.get("ActiveState", "unknown")
    if state == "active":
        said = re.findall(r"^\[[^]]+\] (Connected|Reconnected|Reconnecting|Disconnected)\b", journal(), re.M)
        state = said[-1].lower().replace("reconnected", "connected") if said else "starting"
    if state not in {"inactive", "activating", "deactivating", "failed", "starting", "connected",
                     "reconnecting", "disconnected"}:
        state = "unknown"
    restarts = unit.get("NRestarts", "?")
    return state, restarts if re.fullmatch("[0-9]+", restarts) else "?"


def report_claude():
    state, restarts = claude_remote()
    print(f"Claude Remote Control: {state}, {restarts} automatic restarts")
    return state == "connected"


def desktop_commander(ask, action="status"):
    phase = ask("capability", op="computing", action=action).get("rdc_phase")
    return phase if phase in ("connected", "connecting", "disconnected", "stopped", "starting", "failed",
                               "reconnecting", "offline", "unavailable", "disabled", "authenticated",
                               "preparing", "idle", "prepare_failed", "authorization", "exited", "retry_wait") else "unknown"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("status", "claude", "desktop-commander"))
    action = parser.parse_args(argv).action

    if action == "claude":
        systemctl("restart", UNIT)
        for _ in range(20):
            time.sleep(2)
            if claude_remote()[0] == "connected":
                break
        return 0 if report_claude() else 1

    ask, link = phone(repair=action == "desktop-commander")
    if action == "status":
        report_claude()
    if not ask:
        if link not in ("ADB_DISCONNECTED", "UNAVAILABLE", "NO_ACK", "REJECTED", "ACKNOWLEDGED_NOT_CONNECTED"):
            link = "UNKNOWN"
        print(f"Android: not reachable from Debian ({link})")
        return 0 if action == "status" else 1
    print("Android: reachable from Debian")
    if action == "desktop-commander":
        desktop_commander(ask, "stop")
        time.sleep(2)
        desktop_commander(ask, "start")
        for _ in range(20):
            time.sleep(2)
            if desktop_commander(ask) == "connected":
                break
    phase = desktop_commander(ask)
    print(f"Desktop Commander: {phase}")
    return 0 if action == "status" or phase == "connected" else 1


if __name__ == "__main__":
    raise SystemExit(main())
