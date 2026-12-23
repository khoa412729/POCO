"""The eight shared primitives on ordinary files: write a folder, then find it in Android's file browser.

Uses only the files it creates under the shared Downloads folder, on a secondary display. The
physical screen is not touched. Run from Debian: python3 tests/device_primitives.py
"""
import hashlib
import importlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from adaptive_runtime import OrderedPageSearch, wait_transition
from autonomous_runtime import run_independent_pipeline
from execution_engine import stage_verified_files
from local_vision import png_to_jpeg
from native_vision import region_labels
from surface_display import ManagedSurfaceSession, SurfaceDisplay, shell
from universal_runtime import Session
from workflows.document_picker import heading_matches, locate_entry

SHARED = Path("/mnt/shared")
FILES = "com.google.android.documentsui"
VOLUME = "content://com.android.externalstorage.documents/root/primary"
NAMES = [word + ".txt" for word in (
    "Alfa Bravo Charlie Delta Echo Foxtrot Golf Hotel India Juliett Kilo Lima Mike November "
    "Oscar Papa Quebec Romeo Sierra Tango Uniform Victor Whiskey Xray Yankee Zulu").split()]
# Geometry chosen for this display only: the bar with the folder name, and the list under it.
WIDTH, HEIGHT, DPI = 1080, 1920, 320
BAR, LIST = (.08, .05, .8, .1), (0, .21, 1, 1)


def catalog():
    """Every advertised primitive must still resolve to real code or text."""
    out = subprocess.run([sys.executable, str(ROOT / "unified_runtime.py"), "--capabilities"],
                         capture_output=True, text=True, timeout=30, check=True).stdout
    listed = json.loads(out)["shared_runtime_primitives"]
    knowledge = Path(listed["knowledge"]).read_text()
    for name, target in listed.items():
        if name == "knowledge":
            continue
        first, *others = [part.strip() for part in target.split(" / ")]
        module, attribute = first.rsplit(".", 1)
        for item in (attribute, *others):
            assert callable(getattr(importlib.import_module(module), item)), (name, item)
            assert item in knowledge, (name, item, "missing from the guide")
    return len(listed)


def prepare(source, destination):
    def write(name, data):
        (source / name).write_bytes(data)
        return dict(name=name, size=len(data), sha256=hashlib.sha256(data).hexdigest())

    done = run_independent_pipeline(NAMES, lambda name: (name * 3 + "\n").encode(), write, workers=4)
    assert all("result" in item for item in done), done
    rows = [item["result"] for item in done]
    assert stage_verified_files(source, destination, rows)["match"]
    before = {p.name: p.stat().st_mtime_ns for p in destination.iterdir()}
    assert stage_verified_files(source, destination, rows)["match"]
    assert before == {p.name: p.stat().st_mtime_ns for p in destination.iterdir()}, "Verified copies were rewritten"
    return rows


def open_entry(display, name):
    """Tap one folder and wait for its own title. A tap the browser missed may be repeated."""
    def tap(image):
        point = locate_entry(image, name, roi=LIST)
        assert point, name + " not found"
        display.tap(int(point[0] * WIDTH), int(point[1] * HEIGHT))

    listed = wait_transition(display.jpeg, lambda image: locate_entry(image, name, roi=LIST), timeout=20)
    assert listed, name + " not listed"
    tap(listed)
    opened = wait_transition(display.jpeg, lambda image: heading_matches(image, name, roi=BAR), timeout=20,
                             source=lambda image: locate_entry(image, name, roi=LIST), retry=tap)
    assert opened, name + " did not open"


def find(display, target, seen):
    """Scroll an alphabetical list by what is on screen, not by a remembered position."""
    search = OrderedPageSearch(target.casefold())
    known = {name.casefold(): name for name in NAMES}
    for step in range(20):
        image = display.jpeg()
        labels = [text.strip().casefold() for text, _, _ in region_labels(image, LIST)]
        page = [text for text in labels if text in known]
        seen.update(known[text] for text in page)
        plan = search.next(page, hashlib.sha256(image).hexdigest())
        if plan["target_visible"]:
            return locate_entry(image, target, roi=LIST), step
        distance = 420 if plan["small_step"] else 1000
        middle = int(HEIGHT * .6)
        display.swipe(WIDTH // 2, middle + plan["direction"] * distance // 2,
                      WIDTH // 2, middle - plan["direction"] * distance // 2, 700)
        time.sleep(.6)
    raise AssertionError(target + " not found")


def main():
    started = time.monotonic()
    print("catalog", catalog(), "entries resolve", flush=True)
    with tempfile.TemporaryDirectory(prefix="poco-primitives-") as folder:
        destination = Path(tempfile.mkdtemp(prefix="AA primitives ", dir=SHARED))
        # Letters that OCR cannot confuse with digits.
        destination = destination.rename(SHARED / "AA primitives check")
        try:
            print("staged", len(prepare(Path(folder), destination)), "files, second pass reused them", flush=True)
            with ManagedSurfaceSession("com.android.settings", WIDTH, HEIGHT, DPI) as host:
                output = shell(f"am start -W --display {host.did} -a android.intent.action.VIEW -d {VOLUME}"
                               f" -t vnd.android.document/root -p {FILES}")
                assert "Status: ok" in output, output
                display = SurfaceDisplay(host.did, host.sid, FILES)
                wait_transition(lambda: display.check(), bool, timeout=15)
                open_entry(display, "Download")
                open_entry(display, destination.name)
                seen = set()
                for target in ("Uniform.txt", "Bravo.txt", "Zulu.txt"):
                    point, steps = find(display, target, seen)
                    assert point, target + " is ambiguous"
                    print("found", target, "after", steps, "scrolls", flush=True)
                # The accessibility tree and the picture must name the same row.
                with Session() as session:
                    frame = session.call("observe", dict(package=FILES, display_id=display.did, include_text=True))
                node = locate_entry(display.jpeg(), "Zulu.txt", frame=frame)
                assert node and abs(node[1] - point[1]) < .03, (node, point)
                assert seen == set(NAMES), sorted(set(NAMES) - seen)
                print("read back", len(seen), "names on display", display.did,
                      "| physical screen", display.activities.get(0), flush=True)
        finally:
            for path in destination.iterdir():
                path.unlink()
            destination.rmdir()
    print("PASS", round(time.monotonic() - started), "s")


if __name__ == "__main__":
    main()
