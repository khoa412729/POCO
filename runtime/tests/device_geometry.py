"""Exercise paging and activity changes on an independently sized ADB display."""
import sys
import time
from device_ui import PKG, Session, assert_geometry, vb


def verify(serial, width, height):
    with Session() as session:
        call = session.call
        host = call("ui-current")["package"]
        # On a locked phone the lock screen has the focus while the main screen keeps its app.
        main = vb.activities(serial).get(0)
        assert PKG not in (host, main)
        with vb.VirtualSession(serial, PKG, width=width, height=height) as display:
            params = {"package": PKG, "display_id": display.did, "include_text": True}
            checked = unavailable = 0

            def read(**extra):
                nonlocal checked
                data = call("observe", {**params, **extra})
                assert data["package"] == PKG and data["snapshot"]
                assert_geometry(data, display)
                checked += 1
                return data

            def wait_for(label, next_action=None):
                nonlocal unavailable
                end = time.monotonic() + 7
                previous = None
                since = None
                while time.monotonic() < end:
                    try:
                        frame = read()
                        present = any(node["text"] == label for node in frame["nodes"])
                        if present and next_action is None:
                            return frame
                        # Inspect every transition frame, but do not press a control
                        # while it is moving. Match the integrated UI test's settle time.
                        hits = [n for n in frame["nodes"] if n.get("text") == next_action
                                and n["enabled"] and n["clickable"]]
                        if present and len(hits) == 1:
                            node = hits[0]
                            current = (frame["window"], frame["geometry"], node["bounds"])
                            if previous != current:
                                previous, since = current, time.monotonic()
                            elif time.monotonic() - since >= 0.35:
                                return frame
                        else:
                            previous = None
                    except RuntimeError as error:
                        if str(error) not in ("Requested window unavailable", "Window geometry unavailable"):
                            raise
                        unavailable += 1
                        previous = None
                    time.sleep(0.04)
                raise AssertionError("Secondary screen did not appear")

            wait_for("Trang chủ", "Cài đặt")
            call("click", {**params, "text": "Cài đặt"})
            wait_for("Quyền Android", "Công cụ")
            page = read(page_size=1)
            assert page["has_more"] and page["next_offset"] == 1
            next_page = read(page_snapshot=page["snapshot"], page_offset=1)
            for key in ("snapshot", "geometry", "window", "total_nodes"):
                assert next_page[key] == page[key]
            assert next_page["page_offset"] == 1
            assert next_page["nodes"][0]["id"] != page["nodes"][0]["id"]
            assert len(next_page["nodes"]) + 1 == page["total_nodes"]
            print("Verified page continuity", display.did, width, height, flush=True)

            # Start polling as soon as navigation is dispatched.
            call("click", {**params, "text": "Công cụ"})
            wait_for("Ứng dụng và tệp", "Cài đặt")
            call("click", {**params, "text": "Cài đặt"})
            wait_for("Quyền Android", "Công cụ")
            response = session.response("open-fixture", params)
            assert response["status"] == "DISPATCHED"
            wait_for("POCO TEST LAB")
            assert display.check().get(0) == main
            print("Verified transition samples", checked, "temporary unavailability", unavailable)
        assert call("ui-current")["package"] == host
        assert params["display_id"] not in vb.displays(serial)
        print("Physical foreground preserved and secondary display released")


if __name__ == "__main__":
    verify(sys.argv[1], int(sys.argv[2]), int(sys.argv[3]))
