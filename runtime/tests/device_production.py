"""POCO / HyperOS acceptance on secondary displays using the installed Clock and Settings."""
import argparse
import base64
import json
from pathlib import Path
import re
import subprocess
import time

from device_ui import Session, assert_geometry, vb
from ui_agent import WINDOW_UNAVAILABLE, failure_code

CLOCK = "com.android.deskclock"
SETTINGS = "com.android.settings"
TAB = "miuix_navigation_bar_item_label_view"
TITLE = "action_bar_title_expand"


def matches(frame, name, label=None):
    return [n for n in frame["nodes"] if n["view_id"].endswith("/" + name)
            and (label is None or n["text"] == label)]


def observe(session, display, predicate, timeout=9):
    end = time.monotonic() + timeout
    previous = None
    while time.monotonic() < end:
        try:
            frame = session.call("observe", dict(package=display.package, display_id=display.did, include_text=True))
        except RuntimeError as error:
            if failure_code(error) not in WINDOW_UNAVAILABLE:
                raise
            previous = None
        else:
            assert_geometry(frame, display)
            assert frame["package"] == display.package and frame["snapshot"]
            if not frame["truncated"] and not frame["sensitive_fields_omitted"] and predicate(frame):
                key = frame["window"], frame["geometry"], [(n["view_id"], n["bounds"]) for n in frame["nodes"]]
                if previous != key:
                    previous, since = key, time.monotonic()
                elif time.monotonic() - since >= .35:
                    return frame
            else:
                previous = None
        time.sleep(.12)
    raise AssertionError("Expected app state was not stable")


def tap(display, node):
    l, t, r, b = node["bounds"]
    assert 0 <= l < r <= display.width and 0 <= t < b <= display.height and node["enabled"]
    result = display.tap((l+r)//2, (t+b)//2)
    assert result["display"] == display.did


def current_tab(frame, label):
    return (len(matches(frame, TITLE, label)) == 1 and
            [n["text"] for n in matches(frame, TAB) if n["selected"]] == [label])


def shots(session, display, frame):
    params = dict(package=display.package, display_id=display.did, snapshot=frame["snapshot"])
    result = session.call("window-shot", params)
    assert_geometry(result, display)
    assert result["geometry"] == frame["geometry"] and result["coordinate_mapping_verified"]
    raw = base64.b64decode(result["image"], validate=True)
    assert raw.startswith(b"\xff\xd8") and raw.endswith(b"\xff\xd9")
    # Use the unpaced native transport to exercise Android's capture interval.
    # Return only metadata, with no screen pixels or user content in the log.
    script = """
    const {connect,identity}=require('./poco-android.cjs');
    (async()=>{
      const client=await connect(identity());
      try{
        for(let i=0;i<4;i++){
          const {data}=await client.execute("window-shot",JSON.parse(process.argv[1]));
          const {image,...info}=data;
          const jpg=Buffer.from(image,'base64');
          if(jpg.readUInt16BE(0)!==0xffd8 || jpg.readUInt16BE(jpg.length-2)!==0xffd9)throw Error("JPEG");
          console.log(JSON.stringify(info));
        }
      }finally{client.close()}
    })().catch(e=>{console.error(e.message);process.exitCode=1});
    """
    log = subprocess.check_output(["node", "-e", script, json.dumps(params)],
                                  cwd=Path(__file__).resolve().parents[1], text=True, timeout=80)
    rows = [json.loads(line) for line in log.splitlines()]
    assert len(rows) == 4
    for row in rows:
        assert_geometry(row, display)
        assert row["geometry"] == frame["geometry"] and row["coordinate_mapping_verified"]
    print("Clock JPEGs", len(rows)+1, "retried", sum(r["capture_retried"] for r in [result, *rows]))


def clock(session, display):
    frame = observe(session, display, lambda f: len([n for n in matches(f, TAB) if n["selected"]]) == 1)
    original, = [n["text"] for n in matches(frame, TAB) if n["selected"]]
    for label in ["Bấm giờ", "Hẹn giờ", original]:
        if not current_tab(frame, label):
            node, = matches(frame, TAB, label)
            tap(display, node)
        frame = observe(session, display, lambda f: current_tab(f, label))
        if label == "Bấm giờ":
            assert matches(frame, "time")
            shots(session, display, frame)
        if label == "Hẹn giờ":
            assert all(matches(frame, field) for field in ["hour", "minute", "second"])
    print("Clock stopwatch, timer and original tab verified")


def settings(session, display, android_version):
    label = "Giới thiệu điện thoại"
    frame = observe(session, display, lambda f: len(matches(f, "title", label)) == 1)
    tap(display, matches(frame, "title", label)[0])
    frame = observe(session, display, lambda f: matches(f, "title", "Phiên bản Android") and
                    matches(f, "version_card_click_view"))
    assert any(re.match(re.escape(android_version) + r"(?:\s|$)", n["text"])
               for n in matches(frame, "summary") + matches(frame, "text_right"))
    up, = matches(frame, "up")
    tap(display, up)
    observe(session, display, lambda f: matches(f, "title", label))
    print("Settings Android release verified against getprop and returned to overview")


def run(serial, embedded):
    if embedded:
        from functools import partial
        from surface_display import activities, displays, shell
        factory = partial(vb.VirtualSession, embedded=True)
        main_app = lambda: activities().get(0)
        version = shell("getprop ro.build.version.release", read_only=True)
    else:
        factory = vb.VirtualSession
        displays = lambda: vb.displays(serial)
        main_app = lambda: vb.activities(serial).get(0)
        version = vb.adb(serial, "shell", "getprop ro.build.version.release").strip()
    assert version
    with Session() as session:
        # Not ui-current: on a locked phone the main window is System UI, above the same app.
        host = main_app()
        def cache_size():
            return session.call("core")["accessibility"]["cached_secondary_displays"]
        initial = cache_size()
        for pkg in (CLOCK, SETTINGS):
            with factory(serial, pkg) as display:
                print("display", display.did, pkg, "embedded", embedded)
                assert display.check().get(0) == host
                if pkg == CLOCK:
                    clock(session, display)
                else:
                    settings(session, display, version)
                assert display.check().get(0) == host
                assert cache_size() == initial + 1
            assert display.did not in displays()
            end = time.monotonic() + 3
            while cache_size() != initial and time.monotonic() < end:
                time.sleep(.1)
            assert cache_size() == initial
            assert main_app() == host
        print("PASS", session.call("core")["window_capture"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("serial")
    parser.add_argument("--embedded", action="store_true")
    args = parser.parse_args()
    run(args.serial, args.embedded)
