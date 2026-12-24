#!/usr/bin/env python3
"""Look at the ways into POCO, or restart one, from inside Debian.

Used by the "POCO rescue" workflow. The repository and its logs are public, so
this prints states only: no address, serial, session link or command.
"""
import argparse
from pathlib import Path
import subprocess
import sys
import time

UNIT = "poco-claude-remote.service"
RUNTIME = Path.home() / "AI-Workspace/Runtime/POCO-Agent"


def systemctl(verb, unit, *_):
    if verb != "show":
        return subprocess.run(["sudo", "-n", "systemctl", verb, unit], check=True, timeout=60)
    text = subprocess.run(["systemctl", "show", "-p", "ActiveState,SubState,NRestarts", unit],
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


def claude_up():
    state = systemctl("show", UNIT)
    print(f"Claude Remote Control: {state.get('ActiveState', 'unknown')} ({state.get('SubState', 'unknown')}), "
          f"{state.get('NRestarts', '?')} automatic restarts")
    return (state.get("ActiveState"), state.get("SubState")) == ("active", "running")


def desktop_commander(ask, action="status"):
    return ask("capability", op="computing", action=action).get("rdc_phase", "unknown")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("status", "claude", "desktop-commander"))
    action = parser.parse_args(argv).action

    if action == "claude":
        systemctl("restart", UNIT)
        time.sleep(10)
        return 0 if claude_up() else 1

    ask, link = phone(repair=action == "desktop-commander")
    if action == "status":
        claude_up()
    if not ask:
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
