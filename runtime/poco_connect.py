"""POCO connection evidence and repair of the existing paired Debian ADB route."""
import argparse
import contextlib
import hashlib
import hmac
import ipaddress
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
import uuid

BASE = Path(__file__).resolve().parent


def node_environment(*, bridge=True):
    """Only for the fixed Debian companion helpers. General --run keeps the caller's environment."""
    names = ("PATH", "LANG", "LC_ALL", "LC_CTYPE", "TZ")
    if bridge:
        names += ("POCO_ANDROID_SOCKET", "NOVA_ANDROID_SOCKET", "POCO_TRANSPORT_TIMEOUT_SECONDS")
    return {k: os.environ[k] for k in names if k in os.environ}


def config_dir():
    root = Path(os.getenv("XDG_CONFIG_HOME") or Path.home() / ".config")
    new = root / "poco-release"
    old = root / "nova-release"
    return old if old.is_dir() and not new.exists() else new


def endpoint(value):
    if not isinstance(value, str):
        return None
    host, _, port = value.rpartition(":")
    if host.startswith("[") != host.endswith("]") or any(x.isspace() for x in host):
        return None
    try:
        address = ipaddress.ip_address(host.removeprefix("[").removesuffix("]"))
        if address.version == 4 and host.startswith("["):
            return None
        if not port.isascii() or not port.isdecimal() or not 1 <= int(port) <= 65535:
            return None
    except ValueError:
        return None
    return f"[{address}]:{port}" if address.version == 6 else f"{address}:{port}"


def local_target(status):
    if status.get("connected") and status.get("auto_reconnect"):
        return endpoint(status.get("local_endpoint"))
    return None


def adb_output(*args, timeout=8):
    try:
        p = subprocess.run(["adb", *args], stdin=subprocess.DEVNULL, capture_output=True,
                           text=True, timeout=timeout)
        return p.stdout.strip() if p.returncode == 0 else ""
    except (OSError, subprocess.TimeoutExpired):
        return ""


def connect(target, attempts=5):
    """Connect one endpoint. Debian's adb sometimes loses a new TLS connection during its
    handshake and says only "failed to connect to X"; the next try normally succeeds.
    A refused or unreachable port names its reason and is not tried again."""
    for attempt in range(attempts):
        if attempt:
            time.sleep(.2)
        reply = adb_output("connect", target)
        if reply != "failed to connect to " + target:
            break
    return reply


def connected_devices():
    for line in adb_output("devices").splitlines():
        fields = line.split()
        if len(fields) >= 2 and fields[1] == "device":
            yield fields[0]


def matched(target, serial):
    if not serial or not target:
        return False
    return (adb_output("-s", target, "get-state") == "device"
            and adb_output("-s", target, "shell", "getprop ro.serialno") == serial)


def save_endpoint(path, target):
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as f:
        f.write(target + "\n")
        f.flush()
        os.fsync(f.fileno())
    os.replace(f.name, path)


def paired_target(config=None, native=None):
    """Resolve only an enrolled serial, never scan the network or change pairing."""
    config = config or config_dir()
    serial = (config / "device.serial").read_text().strip()
    if not serial:
        raise ValueError("Missing paired device identity")
    cache = config / "device.endpoint"
    saved = endpoint(cache.read_text().strip()) if cache.is_file() else None
    known = set()

    def remember(target):
        if endpoint(target) and target != saved:
            save_endpoint(cache, target)
        return target

    live = local_target(native or {})
    if live:
        if not matched(live, serial):
            connect(live)
        if matched(live, serial):
            return remember(live)
        known.add(live)
    for target in connected_devices():
        if target in known:
            continue
        if matched(target, serial):
            return remember(target)
        known.add(target)
    candidates = [saved]
    for line in adb_output("mdns", "services").splitlines():
        fields = line.split()
        if (len(fields) == 3 and fields[0].startswith("adb-" + serial + "-")
                and fields[1].rstrip(".") == "_adb-tls-connect._tcp"):
            candidates.append(endpoint(fields[2]))
    for target in candidates:
        if not target or target in known:
            continue
        known.add(target)
        connect(target)
        if matched(target, serial):
            return remember(target)
    raise RuntimeError("Paired device unavailable. Ask POCO to restore it with poco_connect.py --request-restore, "
                       "or refresh the address with exec-android and poco_connect.py --connect.")


def restore_mac(token, rid, created):
    """Must match GuestAdbRestore.mac on Android."""
    message = f"poco-adb-restore|{rid}|{created}".encode()
    return hmac.new(token.encode(), message, hashlib.sha256).hexdigest()


def read_ack(config):
    try:
        fields = dict(line.split("=", 1) for line in (config / "adb-restore.ack").read_text().splitlines()
                      if "=" in line)
    except OSError:
        return None
    return fields


def request_restore(config=None, token=None, timeout=90, clock=time.time, sleep=time.sleep):
    """Ask POCO, over its guest observation, to re-enable Wireless debugging.

    Effective only if the owner delegated guest_restore in POCO. Writes one
    signed, single-use request, then waits for POCO's acknowledgement and the
    enrolled device to answer again over ADB.
    """
    config = config or config_dir()
    serial = (config / "device.serial").read_text().strip()
    if not serial:
        raise ValueError("Missing paired device identity")
    if any(matched(t, serial) for t in connected_devices()):
        return {"state": "ALREADY_CONNECTED"}
    token = token or (BASE / "droidpilot.token").read_text().strip()
    rid, created = uuid.uuid4().hex, int(clock())
    with tempfile.NamedTemporaryFile(mode="w", dir=config, prefix=".adb-restore.", delete=False) as f:
        os.fchmod(f.fileno(), 0o600)
        f.write(f"{rid} {created} {restore_mac(token, rid, created)}\n")
        f.flush()
        os.fsync(f.fileno())
    os.replace(f.name, config / "adb-restore.request")
    deadline = time.monotonic() + timeout
    ack = None
    while time.monotonic() < deadline:
        ack = read_ack(config)
        if ack and ack.get("id") == rid:
            break
        sleep(1)
    else:
        return {"state": "NO_ACK", "id": rid}
    if ack.get("result") not in ("requested", "refresh_requested", "verified"):
        return {"state": "REJECTED", "id": rid, "result": ack.get("result")}
    while time.monotonic() < deadline:
        for target in connected_devices():
            if matched(target, serial):
                return {"state": "CONNECTED", "id": rid, "result": ack["result"]}
        cached = config / "device.endpoint"
        saved = endpoint(cached.read_text().strip()) if cached.is_file() else None
        if saved:
            connect(saved)
        sleep(2)
    return {"state": "ACKNOWLEDGED_NOT_CONNECTED", "id": rid, "result": ack["result"]}


@contextlib.contextmanager
def android_socket(target):
    """A private socket to POCO's own listener over the paired ADB link. Opens no TCP listener."""
    with tempfile.TemporaryDirectory() as temp:
        socket = temp + "/android.sock"
        local = "localfilesystem:" + socket
        p = subprocess.run(["adb", "-s", target] + ["forward", "--no-rebind", local, "tcp:8765"],
                           capture_output=True, timeout=10)
        if p.returncode:
            raise RuntimeError("Paired ADB socket forwarding failed")
        try:
            yield socket
        finally:
            adb_output("-s", target, "forward", "--remove", local)


@contextlib.contextmanager
def android_client(target, runtime=BASE, timeout=20):
    # Reuse the authenticated companion without copying its token.
    with android_socket(target) as socket:
        def call(command, **params):
            cmd = ["node", str(runtime / "poco-android.cjs"), command, json.dumps(params)]
            try:
                p = subprocess.run(cmd, env=dict(node_environment(), POCO_ANDROID_SOCKET=socket),
                                   stdin=subprocess.DEVNULL, capture_output=True,
                                   text=True, timeout=timeout)
                reply = json.loads(p.stdout) if not p.returncode else {}
            except (subprocess.TimeoutExpired, json.JSONDecodeError):
                return None
            return reply.get("data") if reply.get("ok") else None
        yield call


def run(command):
    """Run one command with the Android socket that exec-android gives; return its exit code."""
    with android_socket(paired_target()) as socket:
        code = subprocess.run(command, env=dict(os.environ, POCO_ANDROID_SOCKET=socket)).returncode
    return code if code >= 0 else 128 - code


def snapshot(core, catalog):
    """Keep the independent signals, including disconnected and unknown values."""
    link = catalog.get("connectivity", {})
    computing = catalog.get("computing", {})
    vm = computing.get("terminal", {})
    return {
        "agent": "POCO", "version": core.get("version"), "version_code": core.get("version_code"),
        "listener": core.get("listener", {}).get("state"), "readiness": core.get("readiness"),
        "accessibility": core.get("accessibility"),
        "rdc_phase": computing.get("rdc_phase"), "rdc_diagnostic": computing.get("diagnostic"),
        "rdc_enabled": computing.get("enabled"), "enrollment_present": computing.get("enrollment_present"),
        "runtime_ready": computing.get("runtime_ready"),
        "debian_configured": computing.get("debian_configured"), "debian_state": vm.get("launch"),
        "debian_display": vm.get("display_id"), "debian_resume": vm.get("resume"),
        "adb_endpoint_synced": vm.get("adb_endpoint_synced"),
        **{k: link.get(k) for k in ("native_adb", "embedded_shell", "wifi", "wireless_debugging",
                                   "auto_reconnect", "autonomous", "last_restore", "restore_pending")},
    }


def inspect(call, *, repair=False, restore=False):
    def cap(op, **params):
        return call("capability", {"op": op, **params})
    refused = None
    if restore:
        try:
            state = cap("connectivity", action="restore")
        except RuntimeError as error:
            # Refused by Android or not set up: the answer still says where the connection stands.
            state = getattr(error, "data", None)
            if not state:
                raise
            refused = error.code
        # Two native discovery windows and the intervening recovery tick.
        until = time.monotonic() + 45
        while (state["autonomous"] and state["wifi"] and state["auto_reconnect"]
               and state["last_restore"] not in ("denied", "rejected", "off", "disconnected")
               and not (state["native_adb"] and state["embedded_shell"]) and time.monotonic() < until):
            time.sleep(.5)
            state = cap("connectivity")
    report = snapshot(call("core"), cap("catalog"))
    if refused:
        report["restore_error"] = refused
    if repair:
        paired_target(native=cap("adb_status"))
        report["debian_adb_verified"] = True
    return report


if __name__ == "__main__":
    from universal_runtime import Session
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--connect", action="store_true", help="Reconcile the previously paired Debian ADB endpoint")
    parser.add_argument("--restore", action="store_true", help="Request the Android device's configured Wireless ADB recovery")
    parser.add_argument("--request-restore", action="store_true",
                        help="Without ADB: ask POCO via the guest to re-enable Wireless debugging (owner-delegated)")
    parser.add_argument("--run", nargs=argparse.REMAINDER, metavar="COMMAND",
                        help="From a session inside Debian: run a command that needs Android, over the paired ADB link")
    args = parser.parse_args()
    if args.run:
        # A stopped caller must not leave its socket behind.
        signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))
        raise SystemExit(run(args.run))
    if args.request_restore:
        result = request_restore()
        print(json.dumps(result))
        raise SystemExit(0 if result["state"] in ("CONNECTED", "ALREADY_CONNECTED") else 1)
    with Session() as session:
        print(json.dumps(inspect(session.call, repair=args.connect, restore=args.restore)))
