"""Verify the live Android connection from Debian via POCO exec-android."""
import argparse
import subprocess
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import poco_connect as poco
from universal_runtime import Session


def verify(previous_boot, embedded):
    with Session() as session:
        def capability(op):
            return session.call("capability", {"op": op})
        status = poco.inspect(session.call)
        assert status["rdc_phase"] == "connected" and status["listener"] == "RUNNING"
        assert status["accessibility"]["bound"]
        state = capability("connectivity")
        if previous_boot is not None:
            assert state["boot_count"] > previous_boot
            assert state["bootstrap_event"] == "boot"
        if not embedded:
            assert status["native_adb"] and capability("adb_probe")["outcome_verified"]
            if previous_boot is not None:
                assert status["adb_endpoint_synced"], "Debian ADB endpoint is not synchronized"
                config = poco.config_dir()
                cached = poco.endpoint((config / "device.endpoint").read_text().strip())
                native = poco.local_target(capability("adb_status"))
                assert cached and cached == native, "Cached Debian ADB endpoint differs from the native connection"
                serial = (config / "device.serial").read_text().strip()
                assert poco.matched(cached, serial), "Debian ADB did not verify the enrolled device"
        assert status["embedded_shell"] and capability("embedded_shell_probe")["outcome_verified"]
        uid = subprocess.check_output(["node", str(poco.BASE / "poco-terminal.cjs"),
                                       "-c", "id -u"], stdin=subprocess.DEVNULL, timeout=20, text=True)
        assert uid.strip() == "2000"
        assert capability("computing")["runtime_ready"]
        print(status, "boot", state["boot_count"], "event", state["bootstrap_event"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--previous-boot", type=int)
    parser.add_argument("--embedded", action="store_true")
    args = parser.parse_args()
    verify(args.previous_boot, args.embedded)
