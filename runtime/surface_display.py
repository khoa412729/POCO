"""Own or attach to one Android secondary display through the selected shell."""
from contextlib import contextmanager, ExitStack
import fcntl
import hashlib
import json
from pathlib import Path
import re
import selectors
import shlex
import subprocess
import time

from local_vision import image_dimensions, png_to_jpeg

BASE = Path(__file__).resolve().parent
TERMINAL = ("node", str(BASE / "poco-terminal.cjs"), "-c")
# Some Android 16 builds print only `Resumed:` for a display whose activity is
# resumed without holding top focus. The global `ResumedActivity:` line is not read.
ACTIVITY_QUERY = "dumpsys activity activities | grep -E '^Display #|topResumedActivity=|^ *Resumed: ActivityRecord'"


def shell(command, timeout=12, *, read_only=False, transport=TERMINAL, binary=False):
    """A lost shell reply is retryable for observations only."""
    end = time.monotonic() + timeout
    while True:
        try:
            p = subprocess.run([*transport, command], stdin=subprocess.DEVNULL,
                               capture_output=True, timeout=max(.01, end - time.monotonic()))
            if p.returncode:
                raise RuntimeError("Shell operation failed: " + p.stderr.decode(errors="replace")[-200:])
            return p.stdout if binary else p.stdout.decode(errors="replace").strip()
        except (RuntimeError, OSError, subprocess.TimeoutExpired):
            if not read_only or time.monotonic() + .3 >= end:
                raise
            time.sleep(.3)


def available():
    try:
        return shell("id -u", timeout=4, read_only=True) == "2000"
    except (OSError, RuntimeError, subprocess.TimeoutExpired):
        return False


def displays(transport=TERMINAL):
    ids = shell("cmd display get-displays -i", read_only=True, transport=transport)
    return {int(x) for x in ids.splitlines() if x.isdigit()}


def resumed_tasks(raw):
    """Index resumed activities by logical display, independent of global focus."""
    display = None
    result = {}
    for line in raw.splitlines():
        if match := re.match(r"^\s*Display #(\d+)\b", line):
            display = int(match[1])
        elif re.match(r"^\s*\S*ResumedActivity:", line):
            display = None  # global focus summary, after the per-display sections
        if display is None:
            continue
        if activity := re.search(r"topResumedActivity=ActivityRecord\{\S+ u\d+ (\S+) t(\d+)", line):
            result[display] = (activity[1], int(activity[2]))
        # The resumed list is top-first: keep its first entry, as TerminalVm does.
        elif display not in result and (activity := re.match(r"^\s*Resumed: ActivityRecord\{\S+ u\d+ (\S+) t(\d+)", line)):
            result[display] = (activity[1], int(activity[2]))
    return result


def parse_activities(raw):
    return {k: v[0].split("/", 1)[0] for k, v in resumed_tasks(raw).items()}


def activities(transport=TERMINAL):
    return parse_activities(shell(ACTIVITY_QUERY, read_only=True, transport=transport))


def virtual_surfaces(raw):
    return {int(s) for s in re.findall(r"^Display (\d+) \(Virtual display\):", raw, re.M)}


def startup_context(package, transport):
    query = (
        "id -u; echo DISPLAY_IDS; cmd display get-displays -i; echo ACTIVITIES; " + ACTIVITY_QUERY +
        "; echo COMPONENT; cmd package resolve-activity --brief -a android.intent.action.MAIN"
        " -c android.intent.category.LAUNCHER -p " + shlex.quote(package) +
        "; echo SURFACES; dumpsys SurfaceFlinger --display-id; echo APK; pm path com.mobilemcp.pro | head -1"
    )
    raw = shell(query, read_only=True, transport=transport)
    uid, ids, acts, resolved, surfaces, path = re.split(
        r"\n(?:DISPLAY_IDS|ACTIVITIES|COMPONENT|SURFACES|APK)\n", raw)
    if uid.strip() != "2000":
        raise RuntimeError("Shell identity unavailable")
    components = [x for x in resolved.splitlines() if re.fullmatch(re.escape(package) + r"/[A-Za-z0-9_.$]+", x)]
    if len(components) != 1:
        raise RuntimeError("Launcher component not resolved")
    return ({int(x) for x in ids.splitlines() if x.isdigit()}, parse_activities(acts),
            components[0], virtual_surfaces(surfaces), path.removeprefix("package:"))


@contextmanager
def secondary_display(transport, apk, geometry, before, timeout=25, *, controls=False):
    """Use the installed scrcpy helper. The calling shell owns its lifetime.

    ADB owns Terminal during an APK replacement so stdin survives the app restart.
    Only the explicitly requested interactive mode accepts scrcpy touch packets.
    """
    if not apk.startswith("/data/app/") or not re.fullmatch(r"[1-9]\d*x[1-9]\d*/[1-9]\d*", geometry):
        raise ValueError("Missing installed APK or display geometry")
    q = shlex.quote(apk)
    command = f"CLASSPATH={q} app_process /system/bin com.mobilemcp.pro.shell.SecondaryDisplayMain {q} {geometry}"
    if controls:
        command += " touch"
    with subprocess.Popen([*transport, command], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL) as proc:
        try:
            with selectors.DefaultSelector() as sel:
                sel.register(proc.stdout, selectors.EVENT_READ)
                if not sel.select(timeout):
                    raise RuntimeError("Display startup timed out")
                match = re.fullmatch(rb"DISPLAY_ID=([1-9]\d*)( TOUCH)?", proc.stdout.readline().strip())
            if not match or int(match[1]) in before:
                raise RuntimeError("New display identity unavailable")
            yield int(match[1]), proc, bool(match[2])
        finally:
            try:
                proc.stdin.close()
            except BrokenPipeError:
                pass
            try:
                proc.wait(timeout=8)
            except subprocess.TimeoutExpired:
                proc.terminate()
                try:
                    proc.wait(timeout=8)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()


class SurfaceDisplay:
    """A logical display, its specific SurfaceFlinger capture target and an app."""
    def __init__(self, display_id, surface_id, package, transport=TERMINAL):
        self.did, self.sid, self.package = int(display_id), int(surface_id), package
        if self.did <= 0 or self.sid <= 0:
            raise ValueError("Select an isolated display")
        self.transport = transport
        self.geometry = None

    def check(self):
        query = ACTIVITY_QUERY + "; echo SURFACES; dumpsys SurfaceFlinger --display-id; echo GEOMETRY; wm size -d " + str(self.did)
        raw = shell(query, read_only=True, transport=self.transport)
        activity, surfaces, geo = re.split(r"\n(?:SURFACES|GEOMETRY)\n", raw)
        self.activities = parse_activities(activity)
        if self.activities.get(self.did) != self.package or self.activities.get(0) == self.package:
            raise RuntimeError("Secondary target changed")
        if self.sid not in virtual_surfaces(surfaces):
            raise RuntimeError("Selected virtual surface unavailable")
        sizes = re.findall(r"(?:Physical|Override) size: (\d+)x(\d+)", geo)
        if not sizes:
            raise RuntimeError("Display geometry unavailable")
        self.geometry = tuple(map(int, sizes[-1]))
        return self.geometry

    def capture(self):
        geometry = self.check()
        data = shell(f"screencap -d {self.sid} -p", timeout=25, transport=self.transport, binary=True)
        if image_dimensions(data) != geometry or self.check() != geometry:
            raise RuntimeError("Surface geometry changed")
        return data

    def jpeg(self):
        return png_to_jpeg(self.capture())

    def input(self, source, command, *args):
        self.check()
        return shell(shlex.join(["input", source, "-d", str(self.did), command, *map(str, args)]),
                     transport=self.transport)

    def input_geometry(self):
        previous = self.geometry
        current = self.check()
        if current != previous:
            raise RuntimeError("Display geometry changed; reobserve before input")
        return current

    def tap(self, x, y):
        w, h = self.input_geometry()
        if not (0 <= x < w and 0 <= y < h):
            raise ValueError("Point outside display")
        return shell(f"input touchscreen -d {self.did} tap {int(x)} {int(y)}", transport=self.transport)

    def swipe(self, x, y, ex, ey, duration=500):
        w, h = self.input_geometry()
        if not (0 <= x < w and 0 <= ex < w and 0 <= y < h and 0 <= ey < h and duration > 0):
            raise ValueError("Invalid swipe")
        return shell(f"input touchscreen -d {self.did} swipe {int(x)} {int(y)} {int(ex)} {int(ey)} {int(duration)}",
                     transport=self.transport)

    def save(self, path):
        p = Path(path)
        data = self.capture()
        p.parent.mkdir(parents=True, exist_ok=True)
        if p.suffix.lower() in (".jpg", ".jpeg"):
            data = png_to_jpeg(data)
        p.write_bytes(data)
        return {"file": str(p), "display_id": self.did, "dimensions": image_dimensions(data),
                "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data)}


class ManagedSurfaceSession:
    """Create and attest a single target with either paired ADB or embedded shell."""
    def __init__(self, package, width=2756, height=1268, dpi=520, *, transport=TERMINAL, controls=False):
        self.package = package
        self.width, self.height, self.dpi = int(width), int(height), int(dpi)
        self.transport, self.controls = transport, controls
        self.scope = ExitStack()
        self.display = self.worker = None

    def __enter__(self):
        with open(BASE / "surface-startup.lock", "a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            return self._start()

    def _start(self):
        self.before, initial, component, surfaces, apk = startup_context(self.package, self.transport)
        self.host = initial.get(0)
        if self.host == self.package:
            raise RuntimeError("Target active on physical display")
        try:
            geometry = f"{self.width}x{self.height}/{self.dpi}"
            did, self.worker, self.touch = self.scope.enter_context(
                secondary_display(self.transport, apk, geometry, self.before, controls=self.controls))
            # Logical IDs and SurfaceFlinger IDs are separate namespaces.
            current = shell("dumpsys SurfaceFlinger --display-id", read_only=True, transport=self.transport)
            new = virtual_surfaces(current) - surfaces
            if len(new) != 1:
                raise RuntimeError("Cannot associate new virtual surface")
            display = SurfaceDisplay(did, new.pop(), self.package, self.transport)
            output = shell(f"am start -W --display {did} -a android.intent.action.MAIN "
                           "-c android.intent.category.LAUNCHER -n " + shlex.quote(component),
                           transport=self.transport)
            if re.search(r"^(?:Error:|Exception )", output, re.M):
                raise RuntimeError("Android rejected secondary launch")
            until = time.monotonic() + 15
            while time.monotonic() < until:
                try:
                    # An app may request a different orientation on launch.
                    display.check()
                    self.display = display
                    return display
                except RuntimeError:
                    time.sleep(.2)
            raise RuntimeError("Target display geometry unavailable")
        except BaseException:
            self.close()
            raise

    def close(self):
        self.scope.close()

    def __exit__(self, *args):
        self.close()


def main():
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("display_id", type=int)
    parser.add_argument("surface_id", type=int)
    parser.add_argument("package")
    sub = parser.add_subparsers(dest="op", required=True)
    sub.add_parser("capture").add_argument("path")
    for op, fields in (("tap", ("x", "y")), ("swipe", ("x", "y", "ex", "ey"))):
        cmd = sub.add_parser(op)
        for field in fields:
            cmd.add_argument(field, type=int)
    args = parser.parse_args()
    display = SurfaceDisplay(args.display_id, args.surface_id, args.package)
    if args.op == "capture":
        print(json.dumps(display.save(args.path), ensure_ascii=False))
    elif args.op == "tap":
        display.tap(args.x, args.y)
    else:
        display.swipe(args.x, args.y, args.ex, args.ey)


if __name__ == "__main__":
    main()
