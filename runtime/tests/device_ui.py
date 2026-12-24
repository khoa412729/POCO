"""POCO acceptance on a secondary display. No physical input or messaging."""
from pathlib import Path
import base64, os, sys, tempfile, time, uuid
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import virtual_backend as vb
from universal_runtime import Session
import native_vision, native_bridge as bridge
PKG="com.mobilemcp.pro"

def says(text, label):
    """The tab for running work adds a count while something runs: "Tiến trình · 1"."""
    return text == label or text.startswith(label + " · ")

def assert_geometry(data, display):
    geo = data["geometry"]
    assert display.did > 0 and geo["display_id"] == display.did, (display.did, geo)
    assert geo["window_bounds_verified"] is True, geo
    assert geo["display_size"] == [display.width, display.height], geo
    assert geo["rotation"] in (0, 1, 2, 3), geo
    for field in ("window_bounds", "root_bounds"):
        left, top, right, bottom = geo[field]
        assert left < right and top < bottom, geo

def verify_image(call, raw):
    # Use the same pixels for all OCR paths. Keep images out of the repository.
    with tempfile.TemporaryDirectory() as folder:
        source=Path(folder)/(uuid.uuid4().hex+".jpg")
        source.write_bytes(raw)
        item=bridge._push(call,source,source.name)["file"]
        try:
            result=call("capability",{"op":"image_ocr","name":source.name})
            print("ML Kit",len(result["words"]),"words",flush=True)
            assert "POCO" in result["text"] and "TEST" in result["text"]
        finally:
            removed=call("capability",{"op":"file_remove","name":source.name,"sha256":item["sha256"],"confirmed":True})
            assert removed["verified"]
    for lang in ("eng","vie","eng+vie"):
        words=native_vision.ocr(raw,lang)["words"]
        text=" ".join(w["text"] for w in words)
        print("OCR",lang,len(words),"words",text[:90],flush=True)
        assert "POCO" in text and "TEST" in text

def test_ui(serial,embedded=False):
    factory=vb.VirtualSession
    if embedded:
        from functools import partial
        factory=partial(vb.VirtualSession, embedded=True)
    with Session() as session:
        call=session.call
        host=call("ui-current")["package"]
        # On a locked phone the lock screen has the focus while the main screen keeps its app.
        main=vb.activities(serial).get(0)
        assert PKG not in (host,main)
        with factory(serial,PKG) as z:
            print("display",z.did,"embedded",embedded,flush=True)
            params={"display_id":z.did,"package":PKG}
            observations = 0
            unavailable = 0
            def wait(predicate,timeout=7,of=lambda n:True):
                """Until the screen shows it and the nodes in question have stopped moving."""
                nonlocal observations, unavailable
                end=time.monotonic()+timeout
                previous=None;since=None
                while time.monotonic()<end:
                    try:
                        frame=call("observe",{**params,"include_text":True})
                        assert frame["geometry"]["display_id"]==z.did
                        assert_geometry(frame, z)
                        observations += 1
                        left,top,right,bottom=frame["geometry"]["window_bounds"]
                        visible=[n for n in frame["nodes"] if left<=n["bounds"][0]<right and top<=n["bounds"][1]<bottom]
                        geometry=[(n["view_id"],n["bounds"]) for n in visible if of(n)]
                        if predicate(visible):
                            if previous!=geometry or since is None:since=time.monotonic()
                            elif time.monotonic()-since>=.35:return frame
                            previous=geometry
                        else:previous=since=None
                    except RuntimeError as exc:
                        if "unavailable" not in str(exc).lower():raise
                        unavailable += 1
                        previous=since=None
                    time.sleep(.1)
                raise AssertionError("Expected secondary screen not observed")
            def visible(label):
                return wait(lambda nodes:any(n["text"]==label for n in nodes))
            def tap(label):
                # The page of running work changes all the time, so only the control has to stand still.
                f=wait(lambda nodes:any(says(n["text"],label) for n in nodes),of=lambda n:says(n["text"],label))
                # The count can change between the look and the touch, so touch the control that was seen.
                node,=[n for n in f["nodes"] if says(n["text"],label) and n.get("clickable") and n.get("enabled")]
                return call("act",{**params,"snapshot":f["snapshot"],"node":node["id"],"action":"click","effect":"navigate"})
            visible("Trang chủ")
            assert call("ui-current")["package"]==host
            print("home visible",flush=True)
            if (screen_dir := os.getenv("POCO_SCREEN_DIR") or os.getenv("NOVA_SCREEN_DIR")):
                # Only the home screen and a lab screen containing test text.
                z.check()
                Path(screen_dir,"home.png").write_bytes(vb.png(z.frame()[1]))
            for label,expected in [("Tiến trình","Đang chạy"),("Công cụ","Ứng dụng và tệp"),("Cài đặt","Quyền Android")]:
                tap(label)
                # Running work pushes the lists down at any moment: the title and the first section must be there, not still.
                wait(lambda nodes:any(n["view_id"].endswith("/pageTitle") and n["text"]==label for n in nodes)
                     and any(n["text"]==expected for n in nodes),of=lambda n:False)
                print(label,"visible",flush=True)
            tap("Trang chủ")
            response=session.response("open-fixture",params)
            assert response["status"]=="DISPATCHED"
            visible("POCO TEST LAB")
            assert call("find",{**params,"text":"POCO_TEST_BUTTON"})["count"]==1
            job_id=uuid.uuid4().hex
            selector=lambda label:{**params,"label":label}
            steps=[{"action":"assert","post":selector("POCO_READY")},
                   {"action":"click","target":selector("POCO_TEST_BUTTON"),"effect":"navigate","post":selector("POCO_CLICK_OK")}]
            receipt=call("job-run",{"job_id":job_id,"steps":steps})
            assert receipt["state"]=="DONE" and all(row["post_observed"] for row in receipt["receipts"])
            assert call("job-status",{"job_id":job_id})["state"]=="DONE"
            assert job_id in {r["job_id"] for r in call("capability",{"op":"job_list"})["items"]}
            print("job verified",job_id,flush=True)
            f=visible("POCO_CLICK_OK")
            editor,=[n for n in f["nodes"] if n["editable"]]
            call("act",{**params,"action":"focus_input","node":editor["id"],"snapshot":f["snapshot"],"effect":"edit"})
            wait(lambda ns:any(n.get("focused") and n.get("editable") for n in ns))
            marker="Kiểm thử tiếng Việt"
            call("set-text",{**params,"text":marker})
            assert call("focus",params)["element"]["text"]==marker
            call("type-text",{**params,"text":" 123"})
            assert call("focus",params)["element"]["text"]==marker+" 123"
            print("unicode readback verified",flush=True)
            shot=call("screenshot",params)
            assert_geometry(shot, z)
            raw=base64.b64decode(shot["image"],validate=True)
            if (screen_dir := os.getenv("POCO_SCREEN_DIR") or os.getenv("NOVA_SCREEN_DIR")):
                Path(screen_dir,"lab.jpg").write_bytes(raw)
            call("set-text",{**params,"text":""})
            wait(lambda ns:any(n.get("editable") and (n["showing_hint"] or not n["text"]) for n in ns))
            assert z.check().get(0)==main
            print("verified observations",observations,"temporary unavailability",unavailable,flush=True)
        assert call("ui-current")["package"]==host
        print("foreground unchanged",flush=True)
        try:
            call("observe", params)
        except RuntimeError as exc:
            assert "unavailable" in str(exc).lower(), str(exc)
        else:
            raise AssertionError("Observation succeeded after closing the secondary display")
        print("removed display unavailable",flush=True)
        verify_image(call,raw)
if __name__=="__main__":
    test_ui(sys.argv[1],"--embedded" in sys.argv)
