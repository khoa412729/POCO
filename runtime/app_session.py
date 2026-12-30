#!/usr/bin/env python3
"""Drive one app on its own hidden display with short text steps, across many separate calls.

A client of `unified_runtime.py --auto-session`; it adds no route of its own. `open` holds the
session, `do` sends steps to it from any later call, `run` does both in one call:

  python3 app_session.py open PACKAGE [WIDTHxHEIGHT/DPI]     needs Android; stays until `close`
  python3 app_session.py do PACKAGE STEP [STEP ...]          needs only the open session
  python3 app_session.py run PACKAGE STEP [STEP ...]         open, do, close; needs Android
  python3 app_session.py list

Each STEP is one shell argument. TARGET is a text on the screen, an id such as n12 from the last
`look`, or a point X,Y. "TEXT#2" is the second of several equal texts. An item without words goes
by what `look` shows for it, such as "(Button)" or "#view_id".

  look [FILTER]            what is on the page, one line per item, once it stands still
  text [all]               only the words, in reading order; `all` scrolls to the end
  tap TARGET [TARGET ...]  several targets are touched in turn without reading the page again
  hold TARGET              long press
  chain "TARGET => TEXT" ...  known presses the phone makes by itself, each once TEXT shows; fastest
  type TARGET "TEXT"       replace a field's text and read it back; `-` is the only field
  go URL                   open a link or deep link in this app, on the same display
  key back|enter|NAME      any Android KEYCODE_ name
  scroll down|up [TEXT]    one page, or until TEXT is on the page
  wait TEXT [SECONDS]
  ocr [L,T,R,B]            words in the picture, for games and other pages without readable items
  shot FILE.png|.jpg
  {"op":...}               any raw operation of the session
  close

Steps run in order and stop at the first that fails; the exit code is then 1.
"""
from difflib import SequenceMatcher
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import unicodedata
import uuid

BASE = Path(__file__).resolve().parent
FOLDER = Path(tempfile.gettempdir()) / f"poco-apps-{os.getuid()}"
WORDS = ("text", "description", "hint")
POINT = re.compile(r"\d+,\d+")
DIRECTION_MARKS = re.compile("[\u200e\u200f\u202a-\u202e\u2066-\u2069]")  # Unseen; the Calculator adds them.


class StepFailed(Exception):
    pass


def norm(value):
    return " ".join(unicodedata.normalize("NFC", DIRECTION_MARKS.sub("", str(value or ""))).casefold().split())


def label(node):
    return next((" ".join(DIRECTION_MARKS.sub("", str(node[k])).split()) for k in WORDS if node.get(k)), "")


def marks_of(node):
    """What `look` shows for an item without words: its kind, and its id in the app."""
    return "(" + str(node.get("class", "")).rsplit(".", 1)[-1] + ")", "#" + str(node.get("view_id") or "").rsplit("/", 1)[-1]


def center(node):
    left, top, right, bottom = node["bounds"]
    return (left + right) // 2, (top + bottom) // 2


def area(node):
    left, top, right, bottom = node["bounds"]
    return (right - left) * (bottom - top)


def holds(outer, inner):
    a, b = outer["bounds"], inner["bounds"]
    return a[0] <= b[0] and a[1] <= b[1] and a[2] >= b[2] and a[3] >= b[3]


def press_target(nodes, node):
    """The smallest pressable item around a text. The text itself is often only a label in a row."""
    around = [n for n in nodes if n.get("clickable") and n.get("enabled", True) and holds(n, node)
              and (n is node or not str(n.get("class")).endswith("WebView"))]
    return min(around, key=area, default=None)


def within(node, other):
    """The other item is a button with the same words around this one: the same control twice."""
    return (other is not node and other.get("clickable") and label(other) == label(node) and holds(other, node)
            and area(other) > area(node))


def visible(node):
    """A web page also lists what is outside the window, flattened onto its edge."""
    left, top, right, bottom = node["bounds"]
    return right - left > 2 and bottom - top > 2


def spot(node):
    """Where to touch an item. What lies outside the window has only a point on its edge."""
    if not visible(node):
        raise StepFailed(f'"{label(node)}" is outside the window; scroll to it first')
    return center(node)


def describe(nodes):
    """One line per item that says something or can be used; plain containers are left out."""
    lines = []
    for node in filter(visible, nodes):
        said = label(node)
        useful = node.get("editable") or node.get("checkable") or node.get("clickable") and not any(
            label(n) and n is not node and holds(node, n) for n in nodes)
        around = press_target(nodes, node)
        repeated = said and not node.get("checkable") and any(within(node, n) for n in nodes)
        if not said and not useful or repeated:
            continue
        marks = []
        if node.get("editable"):
            marks.append("field")
        elif around:
            marks.append("press")
        if node.get("checkable"):
            marks.append("on" if node.get("checked") else "off")
        marks += [k for k in ("selected", "focused") if node.get(k)]
        if not node.get("enabled", True):
            marks.append("disabled")
        kind, where = marks_of(node)
        lines.append(" ".join([node["id"], "%d,%d" % center(node), json.dumps(said or kind, ensure_ascii=False),
                               *marks] + ([where] if where != "#" else [])))
    return lines


def find(nodes, target):
    """The items a target means: the exact text first, then a text that contains it, then the marks of `look`."""
    if re.fullmatch(r"n\d+", target):
        return [n for n in nodes if n["id"] == target]
    text, _, position = target.rpartition("#")
    if not text or not position.isdigit():
        text, position = target, None
    wanted = norm(text)
    hits = [n for n in nodes if wanted in [norm(n.get(k)) for k in WORDS]]
    if not hits:
        hits = [n for n in nodes if any(wanted in norm(n.get(k)) for k in WORDS)]
    if not hits:
        hits = [n for n in nodes if wanted == norm(marks_of(n)[1]) or not label(n) and wanted == norm(marks_of(n)[0])]
    if position:
        return hits[int(position) - 1:int(position)]
    return hits


def instead(nodes, most=15):
    """What a page does say, for a step that did not find its words."""
    said = list(dict.fromkeys(label(n)[:50] for n in nodes if label(n) and visible(n)))
    return ("\nThe page has: " + " | ".join(said[:most]) + (" | ..." if len(said) > most else "")) if said else ""


def join(read, before, page):
    """Add the next page of a list to what was read. Equal rows stay; the overlap is counted once."""
    same = zip(before, page)
    top = next((i for i, (a, b) in enumerate(same) if a != b), min(len(before), len(page)))
    room = min(len(before), len(page)) - top
    foot = next((i for i in range(room) if before[-1 - i] != page[-1 - i]), room)
    old, new = before[top:len(before) - foot], page[top:len(page) - foot]
    end = len(read) - foot
    # The end of one page is the start of the next. Failing that, take the longest part they share.
    for size in range(min(len(old), len(new)), 0, -1):
        if old[-size:] == new[:size]:
            return read[:end] + new[size:] + read[end:]
    shared = SequenceMatcher(None, old, new, autojunk=False).find_longest_match()
    kept = shared.a + shared.size if shared.size else len(old)
    return read[:end - len(old) + kept] + new[shared.b + shared.size:] + read[end:]


class App:
    """One open session: sends operations and remembers the last page it read."""
    def __init__(self, package, size=None):
        command = [sys.executable, str(BASE / "unified_runtime.py"), "--auto-session", "paired", package]
        errors = tempfile.TemporaryFile("w+")
        self.child = subprocess.Popen(command + ([size] if size else []), text=True,
                                      stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=errors)
        first = self.child.stdout.readline()
        if not first:
            self.child.wait()
            errors.seek(0)
            reason = errors.read().strip().splitlines()
            raise StepFailed(reason[-1] if reason else "The session did not start")
        self.ready = json.loads(first)
        self.package, self.frame = package, None

    def send(self, request):
        try:
            self.child.stdin.write(json.dumps(request) + "\n")
            self.child.stdin.flush()
            line = self.child.stdout.readline()
        except OSError:
            line = ""
        if not line:
            raise StepFailed("The session ended. A step in progress may have reached the app; open it again and look")
        reply = json.loads(line)
        if reply.get("recovery"):
            self.frame = None
        return reply

    def ask(self, op, **fields):
        reply = self.send({"op": op, **fields})
        if reply.get("ok"):
            return reply["result"]
        if reply.get("state") == "REOBSERVE_REQUIRED":
            sent = reply.get("action_dispatched") is not False
            raise StepFailed("The display was opened again" + (
                " and this step may have reached the app" if sent else "; this step was not sent") + ". Look first")
        error = StepFailed(reply.get("error") or json.dumps(reply))
        error.code = reply.get("code")
        raise error

    def page(self, settled=True):
        params = {"include_text": True}
        for last in (False, True):
            try:
                self.frame = self.ask("observe", params=params, **({"settled": True} if settled and not last else {}))
                return self.frame
            except StepFailed as error:
                # A page that never stands still is read as it is.
                if last or not settled or "not verified" not in str(error):
                    raise

    def act(self, action, node, **more):
        """Act on an item of the last page. A page that moved on is read once more for the same item."""
        def same(n):
            return [n.get(k) for k in ("class", "view_id", "editable", *WORDS)]
        for retry in (False, True):
            frame, self.frame = self.frame, None
            try:
                return self.ask("act", params=dict(more, snapshot=frame["snapshot"], node=node["id"], action=action,
                                                   effect="edit" if action == "set_text" else "navigate"))
            except StepFailed as error:
                if retry or getattr(error, "code", None) not in {
                        "OBSERVATION_CHANGED", "GEOMETRY_CHANGED", "NODE_GONE", "NODE_CHANGED"}:
                    raise
                again = [n for n in self.page()["nodes"] if same(n) == same(node)]
                if len(again) > 1:
                    again = [n for n in again if n["bounds"] == node["bounds"]]
                if len(again) != 1:
                    raise StepFailed("The page changed and the item is gone or no longer unique. Look again") from error
                node = again[0]

    def close(self):
        if self.child.poll() is None:
            try:
                self.child.stdin.write('{"op":"close"}\n')
                self.child.stdin.close()
            except OSError:
                pass
        rest = self.child.stdout.read().strip()
        self.child.wait()
        return rest

    # Steps

    def one(self, target, press=True):
        nodes = (self.frame or self.page())["nodes"]
        hits = find(nodes, target)
        # Two texts of one row mean the same row.
        found = {}
        for node in hits:
            at = press and press_target(nodes, node) or node
            found.setdefault(at["id"], at)
        found = {i: n for i, n in found.items() if not any(within(n, other) for other in found.values())}
        # What is in the window goes before what a web page keeps outside it.
        found = {i: n for i, n in found.items() if visible(n)} or found
        # A title often repeats the words of the button that is meant.
        if press:
            found = {i: n for i, n in found.items() if n.get("clickable")} or found
        if len(found) > 1 and not any(map(visible, found.values())):
            spot(hits[0])
        if len(found) != 1:
            raise StepFailed("Several match; add #1, #2 or use an id:\n" + "\n".join(describe(hits)) if hits
                             else "Not on this page: " + target + instead(nodes))
        return next(iter(found.values()))

    def step(self, words):
        name, *args = words
        method = getattr(self, "do_" + name, None)
        if not method:
            raise StepFailed("Unknown step: " + name)
        try:
            return method(*args)
        except TypeError as error:
            if "positional argument" in str(error):
                raise StepFailed("Wrong number of values for " + name) from None
            raise

    def do_look(self, *only):
        frame = self.page()
        lines = [x for x in describe(frame["nodes"]) if norm(" ".join(only)) in norm(x)]
        width, height = frame["geometry"]["display_size"]
        outside = sum(1 for n in frame["nodes"] if label(n) and not visible(n))
        more = f", {outside} more outside the window (`text` has them)" if outside else ""
        more += ", more than were read" if frame.get("truncated") else ""
        return "\n".join([f"{frame['package']} {width}x{height}, {len(lines)} items{more}", *lines])

    def words(self):
        result = []
        for node in self.page()["nodes"]:
            said = label(node)
            # A row often repeats the words of its parts.
            if said and not (result and (said == result[-1] or len(said) > 3 and said in result[-1])):
                result.append(said)
        return result

    def do_text(self, extent=None):
        read = page = self.words()
        while extent == "all" and self.turn("down"):
            before, page = page, self.words()
            read = join(read, before, page)
        return "\n".join(read)

    def do_tap(self, target, *more):
        # Words without quotes that are one text on the page mean that text.
        whole = norm(" ".join((target, *more)))
        if more and any(whole == norm(n.get(k)) for n in (self.frame or self.page())["nodes"] for k in WORDS):
            return self.press(whole)
        if more:
            # Several buttons of one page, such as a keypad: read once, then touch each in turn.
            points = [tuple(map(int, t.split(","))) if POINT.fullmatch(t) else spot(self.one(t))
                      for t in (target, *more)]
            for x, y in points:
                self.press("%d,%d" % (x, y))
            return f"{len(points)} touches"
        return self.press(target)

    def press(self, target, action="click"):
        if POINT.fullmatch(target):
            x, y = map(int, target.split(","))
            self.frame = None
            if action == "click":
                self.ask("tap", x=x, y=y)
            else:
                self.ask("swipe", x1=x, y1=y, x2=x, y2=y, duration=700)
            return f"{x},{y}"
        node = self.one(target)
        if not node.get("clickable"):
            return self.press("%d,%d" % spot(node), action)
        self.act(action, node)
        return json.dumps(label(node) or target, ensure_ascii=False)

    def do_chain(self, *links):
        steps = []
        for link in links:
            target, arrow, shows = (part.strip() for part in link.partition("=>"))
            if not (target and arrow and shows):
                raise StepFailed('Write each link as "TARGET => TEXT that then shows"')
            steps.append({"action": "click", "target": {"label": target}, "post": {"label": shows}})
        self.frame = None
        receipt = self.ask("job-run", plan={"job_id": uuid.uuid4().hex, "steps": steps})
        return f"{len(receipt['receipts'])} of {len(steps)} shown, {receipt['elapsed_ms']} ms on the phone"

    def do_hold(self, target, *more):
        return self.press(" ".join((target, *more)), "long_click")

    def do_type(self, target, text):
        nodes = (self.frame or self.page())["nodes"]
        fields = [n for n in nodes if n.get("editable")]
        if target != "-":
            fields = [n for n in find(nodes, target) if n.get("editable")]
        if len(fields) != 1:
            raise StepFailed(f"{len(fields)} fields match {target}")
        field = fields[0]
        self.act("set_text", field, text=text)
        after = [n for n in self.page()["nodes"] if n.get("editable") and n.get("view_id") == field.get("view_id")]
        if not any(norm(n.get("text")) == norm(text) for n in after):
            raise StepFailed("The field does not show the text. Look before typing again")
        return "the field shows the text"

    def do_go(self, url):
        import ui_agent
        self.frame = None
        display = self.ask("status")["display"]
        try:
            ui_agent.invoke("capability", {"op": "intent_view", "url": url, "package": self.package,
                                           "display_id": display})
        except RuntimeError as error:
            raise StepFailed(str(error)) from None
        return url

    def do_key(self, name):
        self.frame = None
        self.ask("key", key=name if name.startswith("KEYCODE_") else "KEYCODE_" + name.upper())
        return name

    def turn(self, direction):
        """Scroll the largest list by one page. False when it is already at the end."""
        frame = self.frame or self.page()
        before = [(label(n), n["bounds"]) for n in frame["nodes"]]
        lists = [n for n in frame["nodes"] if n.get("scrollable") and "ViewPager" not in str(n.get("class"))]
        action = {"down": "scroll_forward", "up": "scroll_backward"}.get(direction)
        if not action:
            raise StepFailed("Scroll down or up; use a raw swipe for anything else")
        if lists:
            try:
                self.act(action, max(lists, key=area))
            except StepFailed as error:
                if getattr(error, "code", None) != "ACTION_REJECTED":
                    raise
                return False
        else:
            width, height = frame["geometry"]["display_size"]
            low, high = int(height * .75), int(height * .3)
            start, end = (low, high) if direction == "down" else (high, low)
            self.frame = None
            self.ask("swipe", x1=width // 2, y1=start, x2=width // 2, y2=end, duration=500)
        return [(label(n), n["bounds"]) for n in self.page()["nodes"]] != before

    def do_scroll(self, direction, *words):
        target = " ".join(words)
        while not (target and any(map(visible, find((self.frame or self.page())["nodes"], target)))):
            moved = self.turn(direction)
            if not target:
                return direction if moved else "already at the end"
            if not moved:
                raise StepFailed("Reached the end without " + target)
        return "found " + target

    def do_wait(self, target, *more):
        seconds = 15.0
        if more and re.fullmatch(r"\d+(\.\d+)?", more[-1]):
            *more, seconds = *more[:-1], float(more[-1])
        target = " ".join((target, *more))
        until = time.monotonic() + seconds
        while True:
            try:
                if find(self.page(settled=False)["nodes"], target):
                    return "found " + target
            except StepFailed as error:
                if getattr(error, "code", None) not in {"WINDOW_UNAVAILABLE", "GEOMETRY_UNAVAILABLE"}:
                    raise
            if time.monotonic() > until:
                raise StepFailed("Did not appear: " + target + instead(self.frame["nodes"] if self.frame else []))
            time.sleep(.5)

    def picture(self):
        return Path(self.ask("frame")["path"])

    def do_ocr(self, region=None):
        import local_vision
        import native_vision
        image = local_vision.decode(self.picture().read_bytes(), 1)
        width, height = image[:2]
        left, top, right, bottom = map(int, region.split(",")) if region else (0, 0, width, height)
        found = native_vision.region_ocr(image, (left / width, top / height, right / width, bottom / height),
                                         lang="eng+vie", psm=11, timeout=60, tsv=True)[0]
        return "\n".join("%d,%d %s" % (left + (b[0] + b[2]) // 2, top + (b[1] + b[3]) // 2, text)
                         for text, b, _ in native_vision.lines(native_vision.words(found, True)))

    def do_shot(self, path):
        from local_vision import png_to_jpeg
        target, source = Path(path).expanduser(), self.picture()
        if target.suffix.lower() in (".jpg", ".jpeg"):
            target.write_bytes(png_to_jpeg(source.read_bytes()))
        else:
            shutil.copyfile(source, target)
        return f"{target} {target.stat().st_size} bytes"


def perform(app, steps, write):
    """Run steps in order. True when all passed."""
    for step in steps:
        started = time.monotonic()
        try:
            if step.lstrip().startswith("{"):
                app.frame = None
                reply = app.send(json.loads(step))
                out = json.dumps(reply, ensure_ascii=False)
                if reply.get("ok") is False:
                    raise StepFailed(out)
                name = "raw"
            else:
                words = shlex.split(step)
                name, out = words[0], app.step(words)
        except (StepFailed, ValueError, IndexError) as error:
            write(f"FAILED {step}: {error}")
            return False
        took = round(time.monotonic() - started, 1)
        write(f"[{name} {took}s] {out}" if "\n" not in out else f"[{name} {took}s]\n{out}")
    return True


def host(package, size=None):
    """Hold the session and serve one caller at a time until a caller says close."""
    FOLDER.mkdir(mode=0o700, exist_ok=True)
    address, failure = FOLDER / package, FOLDER / (package + ".failed")
    failure.unlink(missing_ok=True)
    try:
        app = App(package, size)
    except StepFailed as error:
        failure.write_text(str(error))
        raise
    try:
        address.unlink(missing_ok=True)
        with socket.socket(socket.AF_UNIX) as server:
            server.bind(str(address))
            server.listen()
            print(json.dumps(app.ready), flush=True)
            while app.child.poll() is None:
                caller, _ = server.accept()
                with caller, caller.makefile("rw", encoding="utf-8") as pipe:
                    def write(text):
                        try:
                            pipe.write(json.dumps({"out": text}) + "\n")
                            pipe.flush()
                        except OSError:
                            pass  # The caller left; its steps still finish.
                    steps = json.loads(pipe.readline() or "[]")
                    closing = "close" in steps
                    passed = perform(app, steps[:steps.index("close")] if closing else steps, write)
                    if closing:
                        write("[close] " + app.close())
                    try:
                        pipe.write(json.dumps({"passed": passed}) + "\n")
                    except OSError:
                        pass
    finally:
        address.unlink(missing_ok=True)
        app.close()


def client(package, steps, patience=30):
    """Send steps to an open session. Waits for one that is still starting."""
    until = time.monotonic() + patience
    while True:
        link = None
        try:
            link = socket.socket(socket.AF_UNIX)
            link.connect(str(FOLDER / package))
            break
        except OSError as exc:
            if link is not None:
                link.close()
            if isinstance(exc, PermissionError):
                print(f"Session socket access denied for {package}: {exc}. "
                      "Check client permissions or use the existing Desktop Commander session.")
                return False
            failure = FOLDER / (package + ".failed")
            if failure.exists():
                print(f"{package} did not open: {failure.read_text()}")
                failure.unlink()
                return False
            if time.monotonic() > until:
                print(f"No open session for {package}. Start one with: app_session.py open {package}")
                return False
            time.sleep(.3)
    passed = False
    with link, link.makefile("rw", encoding="utf-8") as pipe:
        pipe.write(json.dumps(steps) + "\n")
        pipe.flush()
        for line in pipe:
            reply = json.loads(line)
            passed = reply.get("passed", passed)
            if "out" in reply:
                print(reply["out"], flush=True)
    return passed


def main(argv):
    mode, args = (argv[0], argv[1:]) if argv else (None, [])
    if mode == "list" and not args:
        print("\n".join(sorted(p.name for p in FOLDER.glob("*") if p.is_socket())) or "No open sessions")
    elif mode == "open" and len(args) in (1, 2):
        host(*args)
    elif mode == "do" and len(args) > 1:
        return client(args[0], args[1:])
    elif mode == "run" and len(args) > 1:
        app = App(args[0])
        try:
            return perform(app, args[1:], lambda text: print(text, flush=True))
        finally:
            app.close()
    else:
        print(__doc__)
        return False
    return True


if __name__ == "__main__":
    try:
        sys.exit(0 if main(sys.argv[1:]) else 1)
    except StepFailed as failure:
        print("FAILED " + str(failure))
        sys.exit(1)
