"""Verify a lab job and the text of the lab screenshot on the app's own screens."""
from pathlib import Path
import sys
import time
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import native_bridge as bridge
from universal_runtime import Session
import virtual_backend as vb
from device_ui import says

PKG = "com.mobilemcp.pro"


def check_console(call, display, name, job_id, digest):
    params = {"package": PKG, "display_id": display.did}

    def wait(label, timeout=10):
        end = time.monotonic() + timeout
        previous = None
        since = None
        while time.monotonic() < end:
            try:
                frame = call("observe", {**params, "include_text": True})
                assert frame["geometry"]["display_id"] == display.did
                assert display.did > 0 and frame["geometry"]["window_bounds_verified"] is True
                assert frame["geometry"]["display_size"] == [display.width, display.height]
                l, t, r, b = frame["geometry"]["window_bounds"]
                hits = [n for n in frame["nodes"] if says(n["text"], label) and
                        l <= n["bounds"][0] < r and t <= n["bounds"][1] < b]
                if len(hits) == 1:
                    current = (frame["window"], hits[0]["bounds"])
                    if previous != current:
                        previous, since = current, time.monotonic()
                    elif time.monotonic() - since >= 0.4:
                        return frame, hits[0]
                else:
                    previous = None
            except RuntimeError as exc:
                if "unavailable" not in str(exc).lower():
                    raise
                previous = None
            time.sleep(0.1)
        raise AssertionError("Missing console control " + label)

    def reach(seen, what, timeout=20, grace=1.2):
        """Scroll until it shows: the lists above it grow with the work going on."""
        start = time.monotonic()
        last = None
        while time.monotonic() - start < timeout:
            try:
                frame = call("observe", {**params, "include_text": True})
                found = [n for n in frame["nodes"] if seen(n)]
                if found:
                    return frame, found
                pages = [n for n in frame["nodes"] if n.get("scrollable") and n.get("enabled")]
                # A page that is only just opening gets a moment before it is scrolled.
                if pages and time.monotonic() - start > grace:
                    page = max(pages, key=lambda n: (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]))
                    call("act", {**params, "snapshot": frame["snapshot"], "node": page["id"],
                                 "action": "scroll_forward", "effect": "navigate"})
            except RuntimeError as exc:
                last = exc  # It moved between the look and the touch, or is at its end: look again.
            time.sleep(0.4)
        raise AssertionError(f"Not found by scrolling: {what} ({last})")

    def tap(label):
        reach(lambda n: says(n["text"], label), label)
        frame, text = wait(label)
        # A row is touched through its words: act on the smallest control around them.
        x, y = text["bounds"][:2]
        around = [n for n in frame["nodes"] if n.get("clickable") and n.get("enabled")
                  and n["bounds"][0] <= x < n["bounds"][2] and n["bounds"][1] <= y < n["bounds"][3]]
        node = min(around, key=lambda n: (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]))
        call("act", {**params, "snapshot": frame["snapshot"], "node": node["id"],
                     "action": "click", "effect": "navigate"})

    def words(*markers, timeout=15):
        """The screen says every one of these, ignoring case."""
        end = time.monotonic() + timeout
        text = ""
        while time.monotonic() < end:
            try:
                frame = call("observe", {**params, "include_text": True})
                text = " ".join(n["text"] for n in frame["nodes"]).casefold()
                if all(marker.casefold() in text for marker in markers):
                    return
            except RuntimeError as exc:
                if "unavailable" not in str(exc).lower():
                    raise
            time.sleep(0.2)
        raise AssertionError("Expected result missing from screen")

    tap("Tiến trình")
    reach(lambda n: n["text"] == "Tiến trình nhiều bước", "the list of jobs")
    for attempt in range(8):
        # Work starting or ending moves the field; putting the same number in again changes nothing.
        frame, (field, *_) = reach(lambda n: n.get("editable") and n.get("enabled"), "the search field")
        try:
            call("act", {**params, "snapshot": frame["snapshot"], "node": field["id"],
                         "action": "set_text", "effect": "edit", "text": job_id})
            break
        except RuntimeError:
            if attempt == 7:
                raise
            time.sleep(0.3)
    reach(lambda n: n.get("editable") and n["text"] == job_id, "the number in the search field")
    # The whole number fits one job, so the others leave the list.
    end = time.monotonic() + 10
    while True:
        frame, done = reach(lambda n: n["text"].startswith("Xong cả"), "the finished job")
        if len(done) == 1:
            break
        assert time.monotonic() < end, len(done)
        time.sleep(0.3)
    print("The job is found by its number and shown as finished")
    tap("Công cụ")
    tap("Tệp")
    tap(name)
    tap("Kiểm mã SHA-256")
    words(name, digest)
    tap("Đóng")
    print("Displayed checksum matches original image")
    tap(name)
    tap("Đọc chữ trong ảnh")
    words("POCO", "TEST")
    tap("Đóng")
    print("Recognized lab text visible")


def run(serial, lab, job_id):
    with Session() as session:
        call = session.call
        host = call("ui-current")["package"]
        assert host != PKG
        assert call("job-status", {"job_id": job_id})["state"] == "DONE"
        name = "poco-" + uuid.uuid4().hex + ".jpg"
        item = bridge._push(call, lab, name)["file"]
        try:
            with vb.VirtualSession(serial, PKG) as display:
                print("Secondary display", display.did)
                check_console(call, display, name, job_id, item["sha256"])
        finally:
            removed = call("capability", {"op": "file_remove", "name": name,
                                         "sha256": item["sha256"], "confirmed": True})
            assert removed["verified"]
        assert call("ui-current")["package"] == host
        print("Temporary image removed and physical foreground unchanged")


if __name__ == "__main__":
    run(sys.argv[1], Path(sys.argv[2]), sys.argv[3])
