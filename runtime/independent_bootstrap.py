"""Open the configured POCO app via paired ADB and verify its authenticated listener."""
import argparse
from contextlib import ExitStack
import json
import time

from poco_connect import android_client
import virtual_backend as vb

PKG = "com.mobilemcp.pro"


def run(serial, *, virtual=False, timeout=45):
    target = vb.resolve_target(serial)
    with android_client(target) as call, ExitStack() as scope:
        def ready():
            if (call("ping") or {}).get("pong") is not True:
                return False
            core = call("core") or {}
            return core.get("listener", {}).get("state") == "RUNNING"

        if ready():
            return {"status": "ALREADY_RUNNING", "ping": True, "launched": False}
        start = time.monotonic()
        # MainActivity.onCreate now opens the saved connection. The old Start
        # Server button has become a disconnect control. Never tap it or try
        # to operate the secured first-enrollment dialog.
        if virtual:
            display = scope.enter_context(vb.VirtualSession(target, PKG))
            display.check()
            did = display.did
        else:
            output = vb.adb(target, "shell", "am start -W -n " + PKG + "/.MainActivity", timeout=20)
            if "Error:" in output or vb.activities(target).get(0) != PKG:
                raise RuntimeError("POCO activity launch unverified")
            did = 0
        while time.monotonic() - start < timeout:
            if ready():
                return {"status": "PASS", "ping": True, "launched": True, "display_id": did,
                        "elapsed_ms": round((time.monotonic()-start)*1000)}
            time.sleep(.4)
        raise RuntimeError("POCO opened but authenticated startup was not observed. Check existing enrollment.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--virtual", action="store_true")
    args = parser.parse_args()
    print(json.dumps(run(args.serial, virtual=args.virtual)))
