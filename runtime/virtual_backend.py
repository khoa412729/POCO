"""One secondary-display implementation for paired ADB and POCO embedded shell."""
import re
import math
import struct
import subprocess
import tempfile
import time
import zlib

import local_vision as lv
import poco_connect as link
import surface_display as surface


def adb(serial, *args, timeout=7):
    if serial == "paired":
        serial = link.paired_target()
    p = subprocess.run(["adb", "-s", serial, *args], stdin=subprocess.DEVNULL,
                       capture_output=True, text=True, timeout=timeout)
    if p.returncode:
        raise RuntimeError((p.stderr or p.stdout).strip()[:200])
    return p.stdout


def transport(serial):
    return ("adb", "-s", link.paired_target() if serial == "paired" else serial, "shell", "-T")


def displays(serial):
    return surface.displays(transport(serial))


def activities(serial):
    return surface.activities(transport(serial))


def png(rgb):
    w, h, b = rgb
    if len(b) != w * h * 3:
        raise ValueError("RGB geometry mismatch")
    def chunk(t, x):
        return struct.pack(">I", len(x)) + t + x + struct.pack(">I", zlib.crc32(t+x) & 0xffffffff)
    data = b"".join(b"\0" + b[y*w*3:(y+1)*w*3] for y in range(h))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(data, 3)) + chunk(b"IEND", b""))


def observe_editor(session, view_id, call=None, *, budget=None):
    import input_runtime as ir
    import ui_agent as ui
    session.check()
    agent = ui.Agent(session.package, call or ui.invoke, display_id=session.did, budget=budget)
    frame = agent.observe(True)
    if (not ui.window_geometry(frame.get("geometry", {})) or frame.get("truncated")
            or frame.get("sensitive_fields_omitted")):
        raise RuntimeError("Editor window unavailable or incomplete")
    nodes = [n for n in frame.get("nodes", []) if n.get("editable") and n.get("view_id") == view_id]
    if len(nodes) != 1 or not nodes[0].get("enabled") or not ir.complete_text(nodes[0]):
        raise RuntimeError("Editor absent, disabled, truncated or ambiguous")
    return frame, nodes[0]


def set_text(session, view_id, expected, text, call=None):
    import input_runtime as ir
    from ui_agent import invoke
    ir.edit_payload(expected, text, "all")
    t = time.monotonic()
    budget = ir.editor_budget(expected, text)
    frame, node = session.observe_editor(view_id, call, budget=budget)
    if ir.value(node) != expected:
        raise RuntimeError("Editor content differs from expected")
    if text == expected:
        return {"display": session.did, "method": "unchanged", "actions": 0, "outcome_verified": True}
    if ir.utf16_length(text) > budget.get("editor_units", node.get("edit_readback_capacity", 2000)):
        raise RuntimeError("Editor observation capacity insufficient")
    result = (call or invoke)("act", {"package": session.package, "display_id": session.did,
                                      "snapshot": frame["snapshot"], "node": node["id"], "action": "set_text",
                                      "effect": "edit", "text": text})
    # Always re-read the actual scoped editor, including on secondary displays.
    after, current = session.observe_editor(view_id, call, budget=budget)
    if (result.get("display_id", session.did) != session.did or result.get("performed") != "set_text"
            or after["window"] != frame["window"] or current.get("class") != node.get("class")
            or ir.value(current) != text):
        raise RuntimeError("Edit outcome unverified; do not replay")
    return {"display": session.did, "method": "accessibility", "actions": 1,
            "outcome_verified": True, "elapsed_ms": round((time.monotonic()-t)*1000)}


class VirtualSession:
    """Launch an app on the installed helper. No X server, local TCP listener or video decoder."""
    observe_editor = observe_editor
    set_text = set_text
    frame_backend = "android_surface"

    def __init__(self, serial, package, width=720, height=1280, dpi=240, *, sdk_controls=False, embedded=False,
                 auto=False):
        if not re.fullmatch(r"[a-zA-Z0-9_.]+", package):
            raise ValueError("package")
        if not embedded and (not isinstance(serial, str) or not serial):
            raise ValueError("explicit paired ADB device required")
        self.serial, self.package = serial, package
        self.selected = serial
        self.width, self.height, self.dpi = int(width), int(height), int(dpi)
        if min(self.width, self.height, self.dpi) <= 0:
            raise ValueError("geometry")
        self.requested = self.width, self.height, self.dpi
        self.transport = "embedded_local" if embedded else "paired_adb"
        self.embedded = embedded
        # An auto session may change transport between requests; explicit modes never do.
        self.auto = bool(auto)
        self.identity = None
        self.sdk_controls = bool(sdk_controls or embedded)
        self.did = self.owner = self.tmp = self.worker = None
        self.closed = False
        self.seq = 0

    def __enter__(self):
        if not self.embedded:
            self.serial = resolve_target(self.serial)
        if self.auto and self.selected != "paired":
            # Pin an explicit endpoint to the phone we actually reached. A cached
            # IP:port by itself is not evidence after a network change.
            actual = local_identity() if self.embedded else adb_identity(self.serial)
            if self.identity and actual != self.identity:
                raise RuntimeError("Selected device identity changed")
            self.identity = actual
        self.argv = surface.TERMINAL if self.embedded else transport(self.serial)
        try:
            self.owner = surface.ManagedSurfaceSession(self.package, *self.requested,
                                                       transport=self.argv, controls=self.sdk_controls)
            self.display = self.owner.__enter__()
            self.worker, self.did, self.host = self.owner.worker, self.display.did, self.owner.host
            self.width, self.height = self.display.geometry
            self.tmp = tempfile.TemporaryDirectory(prefix="poco-virtual-")
            return self
        except BaseException:
            self.close()
            raise

    def check(self):
        if self.closed or self.worker is None or self.worker.poll() is not None:
            raise RuntimeError("Virtual session unavailable")
        self.width, self.height = self.display.check()
        return self.display.activities

    def capture(self):
        data = self.display.capture()
        self.width, self.height = self.display.geometry
        self.seq += 1
        return self.seq, data

    def frame(self):
        seq, data = self.capture()
        return seq, lv.decode(data, scale=1)

    def _action(self, source, command, *args):
        t = time.monotonic()
        if command == "tap" and source == "touchscreen":
            self.display.tap(*args)
        elif command == "swipe":
            self.display.swipe(*args)
        else:
            self.display.input(source, command, *args)
        self.check()
        return {"display": self.did, "dispatch_ms": round((time.monotonic()-t)*1000), "outcome_verified": False}

    def _touch_packet(self, action, pointer, x, y):
        if not 0 <= x < self.width or not 0 <= y < self.height:
            raise ValueError("coordinate")
        return struct.pack(">BBQiiHHHII", 2, action, pointer, int(x), int(y), self.width, self.height,
                           0 if action == 1 else 65535, 0, 0)

    def _touch_sequence(self, events):
        previous = self.width, self.height
        self.check()
        if previous != (self.width, self.height):
            raise RuntimeError("Display geometry changed; reobserve before touch")
        if not self.owner.touch:
            raise RuntimeError("Installed display helper does not advertise touch control")
        # Validate the entire contact lifecycle before emitting the first down.
        active, packets = set(), []
        for action, pointer, x, y, delay in events:
            if action not in (0, 1, 2) or action == 0 and pointer in active or action != 0 and pointer not in active:
                raise ValueError("Unbalanced contact sequence")
            if not math.isfinite(delay) or delay < 0:
                raise ValueError("Invalid event timing")
            if action == 0:
                active.add(pointer)
            elif action == 1:
                active.remove(pointer)
            packets.append((self._touch_packet(action, pointer, x, y), delay))
        if active or not packets:
            raise ValueError("Incomplete contact sequence")
        t = time.monotonic()
        try:
            for packet, delay in packets:
                self.worker.stdin.write(packet)
                self.worker.stdin.flush()
                if delay:
                    time.sleep(delay)
        except (OSError, ValueError):
            self.close()
            raise RuntimeError("Touch delivery uncertain; session closed") from None
        self.check()
        return {"display": self.did, "dispatch_ms": round((time.monotonic()-t)*1000),
                "outcome_verified": False, "method": "scrcpy_touch"}

    def tap(self, x, y, source="touchscreen"):
        if source not in ("touchscreen", "mouse"):
            raise ValueError("source")
        if not (0 <= x < self.width and 0 <= y < self.height):
            raise ValueError("coordinate")
        if source == "touchscreen" and self.owner.touch:
            return self._touch_sequence([(0, 0, x, y, .05), (1, 0, x, y, 0)])
        return self._action(source, "tap", int(x), int(y))

    def key(self, key):
        if not re.fullmatch(r"KEYCODE_[A-Z0-9_]+", key):
            raise ValueError("keycode")
        return self._action("keyboard", "keyevent", key)

    def swipe(self, x1, y1, x2, y2, duration=300):
        if self.owner.touch:
            return self.direct_swipe(x1, y1, x2, y2, duration)
        return self._action("touchscreen", "swipe", x1, y1, x2, y2, duration)

    def direct_swipe(self, x1, y1, x2, y2, duration=300):
        if duration < 1:
            raise ValueError("duration")
        n = max(2, int(duration/16))
        events = [(0, 0, x1, y1, 0)]
        for i in range(1, n+1):
            events.append((2, 0, x1 + (x2-x1)*i/n, y1 + (y2-y1)*i/n, duration/n/1000))
        events.append((1, 0, x2, y2, 0))
        return self._touch_sequence(events)

    def pinch(self, x1, y1, x2, y2):
        w, h = self.width-1, self.height-1
        events = [(0, 0, x1, y1, .03), (0, 1, w-x1, h-y1, .06)]
        for i in range(1, 13):
            x = x1 + (x2-x1)*i/12
            y = y1 + (y2-y1)*i/12
            events.extend([(2, 0, x, y, 0), (2, 1, w-x, h-y, .025)])
        events.extend([(1, 1, w-x2, h-y2, .03), (1, 0, x2, y2, 0)])
        return self._touch_sequence(events)

    def sdk_text(self, text):
        if not isinstance(text, str) or not text or any(not 32 <= ord(c) <= 126 for c in text):
            raise ValueError("Use semantic set_text for Unicode")
        if "%s" in text:
            raise ValueError("Android input encodes spaces as %s. Use semantic set_text for literal %s")
        return self._action("keyboard", "text", text.replace(" ", "%s"))

    def needs_recreation(self):
        return (self.closed or self.did is None or self.worker.poll() is not None or
                self.did not in surface.displays(self.argv))

    def recover(self, embedded=None):
        """Retain an attested live display on a switch, otherwise recreate without replay."""
        embedded = self.embedded if embedded is None else bool(embedded)
        old, previous = self.did, self.transport
        argv = self.argv
        if embedded != self.embedded:
            target = self.selected if embedded else resolve_target(self.selected)
            if self.selected != "paired":
                actual = local_identity() if embedded else adb_identity(target)
                if not self.identity or actual != self.identity:
                    raise RuntimeError("Cannot verify the same device on the new transport")
            argv = surface.TERMINAL if embedded else transport(target)
            # A live owner still holds the display. Revalidate it through the new
            # command channel before swapping, keeping its original control pipe.
            if (not self.closed and self.worker is not None and self.worker.poll() is None
                    and old in surface.displays(argv)):
                probe = surface.SurfaceDisplay(old, self.display.sid, self.package, argv)
                geometry = probe.check()
                if self.worker.poll() is None:
                    self.display = self.owner.display = probe
                    self.owner.transport = self.argv = argv
                    self.width, self.height = geometry
                    self.serial, self.embedded = target, embedded
                    self.transport = "embedded_local" if embedded else "paired_adb"
                    return self, {"old_display": old, "new_display": old, "replayed_actions": 0,
                                  "display_reused": True, "ui_state_preserved": False,
                                  "previous_transport": previous, "transport": self.transport}
        self.close()
        until = time.monotonic() + 8
        while old is not None and old in surface.displays(argv):
            if time.monotonic() >= until:
                raise RuntimeError("Previous owned display still present")
            time.sleep(.2)
        new = VirtualSession(self.selected, self.package, *self.requested, sdk_controls=self.sdk_controls,
                             embedded=embedded, auto=self.auto)
        new.identity = self.identity
        new.__enter__()
        new.seq = self.seq
        receipt = {"old_display": old, "new_display": new.did, "replayed_actions": 0,
                   "ui_state_preserved": False, "transport": new.transport}
        if new.transport != self.transport:
            receipt["previous_transport"] = self.transport
        return new, receipt

    def close(self):
        if self.closed:
            return
        self.closed = True
        try:
            if self.owner:
                self.owner.close()
        finally:
            if self.tmp:
                self.tmp.cleanup()

    def __exit__(self, *args):
        self.close()


def physical_foreground(call=None):
    from ui_agent import invoke
    package = (call or invoke)("ui-current", {"display_id": 0}).get("package")
    if not isinstance(package, str) or not package:
        raise RuntimeError("Physical foreground unavailable")
    return package


def enrolled_serial():
    try:
        return (link.config_dir() / "device.serial").read_text().strip() or None
    except OSError:
        return None


def expected_identity(serial):
    """The device a target names: the enrolled phone for the alias or its cached endpoint."""
    enrolled = enrolled_serial()
    if serial == "paired":
        return enrolled
    try:
        cached = link.endpoint((link.config_dir() / "device.endpoint").read_text().strip())
    except OSError:
        cached = None
    return enrolled if enrolled and serial == cached else serial


def local_identity():
    try:
        return surface.shell("getprop ro.serialno", timeout=4, read_only=True) or None
    except (OSError, RuntimeError, subprocess.TimeoutExpired):
        return None


def adb_identity(serial):
    try:
        return adb(serial, "shell", "getprop", "ro.serialno", timeout=4).strip() or None
    except (OSError, RuntimeError, subprocess.TimeoutExpired):
        return None


def embedded_serves(serial):
    """The embedded shell always runs on this phone. Use it only for a target that is this phone."""
    if not surface.available():
        return False
    expected = expected_identity(serial)
    # Without an enrollment the alias can only mean this phone.
    return (serial == "paired" and expected is None) or (expected is not None and local_identity() == expected)


def choose_backend(serial, package):
    try:
        current = physical_foreground()
    except RuntimeError:
        # Accessibility can lack a primary window under keyguard. Each shell
        # independently checks the resumed tasks before creating a display.
        current = None
    if current == package:
        raise RuntimeError("Target is active on the physical display; use explicit physical mode if intended")
    route = {"backend": "virtual", "package": package, "reason": "preserve_physical_foreground"}
    # The enrolled phone prefers its own embedded shell; paired ADB is the fallback.
    if serial == "paired" and embedded_serves(serial):
        return dict(route, transport="embedded_local")
    try:
        resolve_target(serial)
        return dict(route, transport="paired_adb")
    except (OSError, RuntimeError, ValueError, subprocess.TimeoutExpired):
        if serial != "paired" and embedded_serves(serial):
            return dict(route, transport="embedded_local")
        raise RuntimeError("Neither paired ADB nor embedded shell is available") from None


class PhysicalSession:
    """Semantic operations on the explicitly selected foreground package."""
    observe_editor = observe_editor
    set_text = set_text

    def __init__(self, serial, package, call=None):
        self.serial, self.package, self.did, self.closed = serial, package, 0, False
        self.call = call

    def __enter__(self):
        self.check()
        return self

    def check(self):
        if self.closed or physical_foreground(self.call) != self.package:
            raise RuntimeError("Physical target changed; reobserve")
        return {0: self.package}

    def close(self):
        self.closed = True


def resolve_target(serial):
    """The paired alias follows the enrolled phone. Explicit targets stay explicit."""
    if serial == "paired":
        return link.paired_target()
    ensure_paired_transport(serial)
    return serial


def ensure_paired_transport(serial):
    try:
        if adb(serial, "get-state", timeout=3).strip() == "device":
            return False
    except (RuntimeError, subprocess.TimeoutExpired):
        pass
    if not link.endpoint(serial):
        raise RuntimeError("Selected transport unavailable")
    link.adb_output("connect", serial)
    if adb(serial, "get-state", timeout=4).strip() != "device":
        raise RuntimeError("Paired transport not restored")
    return True


def preflight_recovery(session):
    """Before a request: restore the transport, or switch an auto session to the other one."""
    reconnected, embedded = False, session.embedded
    previous = session.embedded
    if not session.embedded:
        try:
            reconnected = ensure_paired_transport(session.serial)
            if reconnected and session.auto and embedded_serves(session.selected):
                embedded = True
        except (OSError, RuntimeError, ValueError, subprocess.TimeoutExpired):
            if session.auto and embedded_serves(session.selected):
                embedded = True
            elif session.selected == "paired":
                session.serial = link.paired_target()
                session.argv = transport(session.serial)
                reconnected = True
            else:
                raise
    if embedded == session.embedded:
        switchable = session.auto and session.embedded
        try:
            if not reconnected and not session.needs_recreation():
                return session, None
            # A worker that died with its shell reports recreation without an error.
            lost = switchable and not surface.available()
        except (OSError, RuntimeError, subprocess.TimeoutExpired):
            if switchable:
                lost = True
            elif session.auto and embedded_serves(session.selected):
                embedded, lost = True, False
            else:
                raise
        if lost:
            # Embedded shell lost: paired ADB, if it reaches the same target, takes over.
            resolve_target(session.selected)
            embedded = False
    replacement, receipt = session.recover(embedded=embedded)
    receipt["transport_reconnected"] = reconnected or embedded != previous
    return replacement, receipt
