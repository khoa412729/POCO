"""app_session: short text steps over the existing session protocol. A scripted app stands in for the phone."""
import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import threading
import unittest
from unittest.mock import MagicMock, Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import app_session as apps
import unified_runtime as runtime
import virtual_backend as vb


def node(i, bounds, text="", **more):
    return dict({"id": f"n{i}", "class": "android.widget.TextView", "bounds": bounds, "text": text, "enabled": True}, **more)


ROW = [node(1, [0, 0, 700, 100], **{"class": "android.widget.LinearLayout"}, clickable=True),
       node(2, [20, 10, 300, 50], "Wi-Fi"), node(3, [20, 55, 300, 90], "Đang tắt"),
       node(4, [600, 20, 690, 80], checkable=True, clickable=True, view_id="app:id/switch")]


class Phone:
    """Answers the session's operations from a list of pages."""
    def __init__(self, *pages):
        self.pages, self.sent, self.refuse = list(pages), [], []

    def __call__(self, request):
        op = request["op"]
        if op != "observe":
            self.sent.append(request)
        if op == "observe":
            nodes = self.pages[0] if len(self.pages) == 1 else self.pages.pop(0)
            return {"ok": True, "result": {"package": "app", "snapshot": f"s{len(self.pages)}", "nodes": nodes,
                                           "geometry": {"display_size": [720, 1280]}}}
        if self.refuse:
            return self.refuse.pop(0)
        return {"ok": True, "result": {"display": 9, "elapsed_ms": 5, "receipts": [{}]}}


def session(*pages):
    app = apps.App.__new__(apps.App)
    app.package, app.frame, app.phone = "app", None, Phone(*pages)
    app.send = app.phone
    return app


def run(app, *steps):
    out = []
    return apps.perform(app, steps, out.append), "\n".join(out)


class Reading(unittest.TestCase):
    def test_a_row_is_shown_by_its_words(self):
        self.assertEqual(apps.describe(ROW), ['n2 160,30 "Wi-Fi" press', 'n3 160,72 "Đang tắt" press',
                                              'n4 645,50 "(TextView)" press off #switch'])

    def test_what_a_web_page_keeps_outside_the_window_is_counted_not_listed(self):
        page = [node(1, [0, 0, 720, 1200], **{"class": "android.webkit.WebView"}, clickable=True),
                node(2, [0, 10, 300, 40], "Trên màn hình"), node(3, [0, 1200, 300, 1200], "Bên dưới")]
        passed, out = run(session(page), "look")
        self.assertIn("1 items, 1 more outside", out)
        self.assertIn('"Trên màn hình"', out)
        self.assertNotIn("press", out)  # The page itself is clickable; its text is not a button.
        self.assertIn("Bên dưới", run(session(page), "text")[1])

    def test_a_moving_page_is_read_as_it_is(self):
        app = session(ROW)
        def send(request, phone=app.phone):
            if request.get("settled"):
                return {"ok": False, "error": "Stable app window not verified; no action"}
            return phone(request)
        app.send = send
        self.assertTrue(run(app, "look")[0])


class Acting(unittest.TestCase):
    def test_a_text_presses_its_row(self):
        app = session(ROW)
        self.assertTrue(run(app, "tap wi-fi")[0])
        self.assertEqual(app.phone.sent[-1]["params"]["node"], "n1")

    def test_two_texts_of_one_row_are_one_target_and_two_rows_are_not(self):
        twice = ROW + [node(5, [0, 200, 700, 300], "Wi-Fi", clickable=True)]
        app = session(twice)
        passed, out = run(app, 'tap Wi-Fi', "look")
        self.assertFalse(passed)
        self.assertIn("add #1, #2", out)
        self.assertEqual(app.phone.sent, [])  # Nothing was pressed, and the next step did not run.
        self.assertTrue(run(app, 'tap "Wi-Fi#2"')[0])
        self.assertEqual(app.phone.sent[-1]["params"]["node"], "n5")

    def test_a_button_inside_a_button_with_the_same_words_is_one_control(self):
        tab = [node(1, [0, 0, 180, 80], "Hẹn giờ", clickable=True), node(2, [40, 50, 140, 70], "Hẹn giờ", clickable=True)]
        app = session(tab)
        self.assertEqual(len(apps.describe(tab)), 1)
        self.assertTrue(run(app, 'tap "Hẹn giờ"')[0])
        self.assertEqual(app.phone.sent[-1]["params"]["node"], "n1")

    def test_a_button_goes_before_a_title_with_the_same_words(self):
        # The Clock on its timer page: the title, then the chosen tab, whose texts only its row can press.
        row = node(3, [540, 1200, 720, 1280], clickable=True, **{"class": "android.widget.LinearLayout"})
        page = [node(1, [40, 90, 200, 150], "Hẹn giờ"), row, node(4, [560, 1210, 700, 1250], "Hẹn giờ", selected=True),
                node(5, [570, 1230, 690, 1270], "Hẹn giờ", selected=True)]
        app = session(page)
        self.assertTrue(run(app, "tap 'Hẹn giờ'")[0])
        self.assertEqual(app.phone.sent[0]["params"]["node"], "n3")
        # Two plain texts, or two buttons, still need an answer.
        self.assertIn("Several match", run(session([page[0], node(6, [40, 300, 200, 350], "Hẹn giờ")]), "tap 'Hẹn giờ'")[1])
        other = node(7, [0, 400, 720, 480], "Hẹn giờ", clickable=True)
        self.assertIn("Several match", run(session([*page, other]), "tap 'Hẹn giờ'")[1])

    def test_text_without_a_button_is_touched_where_it_stands(self):
        app = session([node(1, [0, 100, 200, 140], "Chơi")])
        self.assertTrue(run(app, "tap Chơi")[0])
        self.assertEqual(app.phone.sent, [{"op": "tap", "x": 100, "y": 120}])

    def test_an_item_without_words_is_named_the_way_look_shows_it(self):
        plain = node(5, [0, 200, 90, 290], clickable=True, **{"class": "android.widget.Button"})
        for target, item in (("#switch", "n4"), ("(TextView)", "n4"), ("(Button)", "n5"), ("(Button)#1", "n5")):
            app = session([*ROW, plain])
            self.assertTrue(run(app, "tap " + target)[0], target)
            self.assertEqual(app.phone.sent[0]["params"]["node"], item)
        # Words on the page still go first.
        self.assertEqual(apps.find([*ROW, node(6, [0, 300, 90, 390], "#switch")], "#switch")[0]["id"], "n6")

    def test_words_without_quotes_and_points(self):
        page = [node(1, [0, 0, 100, 100], "Hẹn giờ", clickable=True), node(2, [100, 0, 200, 100], "Hẹn", clickable=True),
                node(3, [200, 0, 300, 100], "\u202d128×3,5", clickable=True)]
        app = session(page)
        self.assertTrue(run(app, "tap Hẹn giờ")[0])
        self.assertEqual(app.phone.sent[-1]["params"]["node"], "n1")
        self.assertTrue(run(app, "tap 10,20 Hẹn 30,40")[0])
        self.assertEqual([(r["x"], r["y"]) for r in app.phone.sent[-3:]], [(10, 20), (150, 50), (30, 40)])
        self.assertIn('"128×3,5"', run(app, "look 128×3,5")[1])
        self.assertIn("1 items", run(app, "look Hẹn giờ")[1])
        self.assertTrue(run(app, "wait Hẹn giờ 2", "scroll down Hẹn giờ")[0])
        out = run(app, "wait Hẹn sau 0")[1]
        self.assertIn("Did not appear: Hẹn sau", out)
        self.assertIn("The page has: Hẹn giờ | Hẹn | 128×3,5", out)
        self.assertIn("The page has: Hẹn giờ", run(app, "tap Khác")[1])

    def test_a_keypad_is_read_once(self):
        app = session([node(i, [i * 100, 0, i * 100 + 50, 50], str(i), clickable=True) for i in range(5)])
        self.assertTrue(run(app, "tap 1 2 1")[0])
        self.assertEqual([(s["op"], s["x"]) for s in app.phone.sent], [("tap", 125), ("tap", 225), ("tap", 125)])

    def test_a_refused_stale_item_is_found_again_once(self):
        moved = [dict(n, id="n7") if n["id"] == "n1" else n for n in ROW]
        app = session(ROW, moved)
        app.phone.refuse = [{"ok": False, "error": "Node changed", "code": "NODE_CHANGED"}]
        self.assertTrue(run(app, "tap Wi-Fi")[0])
        self.assertEqual([s["params"]["node"] for s in app.phone.sent], ["n1", "n7"])

    def test_an_uncertain_action_is_never_sent_again(self):
        app = session(ROW)
        app.phone.refuse = [{"ok": False, "error": "x", "state": "REOBSERVE_REQUIRED", "action_dispatched": None}]
        passed, out = run(app, "tap Wi-Fi", "tap Wi-Fi")
        self.assertFalse(passed)
        self.assertIn("may have reached the app", out)
        self.assertEqual(len(app.phone.sent), 1)

    def test_typing_is_read_back(self):
        empty = [node(1, [0, 0, 700, 80], hint="Tìm kiếm", editable=True, view_id="app:id/q")]
        filled = [dict(empty[0], text="Bưởi Năm Roi")]
        app = session(empty, filled)
        self.assertTrue(run(app, 'type "Tìm kiếm" "Bưởi Năm Roi"')[0])
        self.assertEqual(app.phone.sent[-1]["params"]["effect"], "edit")
        self.assertFalse(run(session(empty), 'type - "Bưởi Năm Roi"')[0])

    def test_text_outside_the_window_is_scrolled_to_and_not_touched_at_the_edge(self):
        web = node(1, [0, 0, 720, 1200], scrollable=True)
        before = [web, node(2, [0, 0, 100, 50], "Trên"), node(3, [0, 1200, 300, 1200], "Dưới")]
        after = [web, node(2, [0, 0, 100, 0], "Trên"), node(3, [0, 600, 300, 640], "Dưới")]
        app = session(before, after)
        self.assertTrue(run(app, "scroll down Dưới")[0])
        self.assertEqual([r["params"]["action"] for r in app.phone.sent], ["scroll_forward"])
        for step in ("tap Dưới", "tap Trên Dưới", "hold Dưới"):
            app = session(before)
            passed, out = run(app, step)
            self.assertFalse(passed)
            self.assertIn("outside the window", out)
            self.assertEqual(app.phone.sent, [])

    def test_of_equal_texts_the_one_in_the_window_is_meant(self):
        far = [node(2, [0, 1200, 300, 1200], "Xem"), node(3, [0, 1200, 90, 1200], "Xem")]
        self.assertIn("outside the window", run(session(far), "tap Xem")[1])
        app = session([node(1, [0, 0, 100, 100], "Xem"), *far])
        self.assertTrue(run(app, "tap Xem")[0])
        self.assertEqual((app.phone.sent[-1]["x"], app.phone.sent[-1]["y"]), (50, 50))

    def test_a_refused_raw_operation_stops_the_rest(self):
        app = session([node(1, [0, 0, 100, 50], "Nút", clickable=True)])
        app.phone.refuse = [{"ok": False, "error": "Point outside the display"}]
        passed, out = run(app, '{"op":"tap","x":9999,"y":1}', "tap Nút")
        self.assertFalse(passed)
        self.assertIn("Point outside the display", out)
        self.assertEqual([r["op"] for r in app.phone.sent], ["tap"])
        self.assertTrue(run(session(ROW), '{"op":"status"}')[0])

    def test_scrolling_stops_at_the_end_of_a_list(self):
        page = [node(1, [0, 0, 700, 1200], scrollable=True), node(2, [0, 0, 100, 50], "A")]
        after = [page[0], node(3, [0, 0, 100, 50], "B")]
        self.assertTrue(run(session(page, after), "scroll down B")[0])
        app = session(page)
        app.phone.refuse = [{"ok": False, "error": "Android rejected action", "code": "ACTION_REJECTED"}]
        self.assertIn("Reached the end without B", run(app, "scroll down B")[1])
        self.assertTrue(run(session(page, after, after), "text all")[1].endswith("A\nB"))

    def test_pages_of_a_list_are_joined_without_losing_equal_rows(self):
        first = ["Báo thức", "05:30", "Một lần", "06:00", "Một lần", "Thêm"]
        second = ["Báo thức", "06:00", "Một lần", "06:00", "Một lần", "06:30", "Thêm"]
        self.assertEqual(apps.join(first, first, second),
                         ["Báo thức", "05:30", "Một lần", "06:00", "Một lần", "06:00", "Một lần", "06:30", "Thêm"])
        self.assertEqual(apps.join(["A", "B"], ["A", "B"], ["C", "D"]), ["A", "B", "C", "D"])

    def test_a_chain_is_one_job_on_the_phone(self):
        app = session(ROW)
        self.assertTrue(run(app, 'chain "Wi-Fi => Mạng đã lưu"')[0])
        step, = app.phone.sent[-1]["plan"]["steps"]
        self.assertEqual((step["target"], step["post"]), ({"label": "Wi-Fi"}, {"label": "Mạng đã lưu"}))
        self.assertFalse(run(app, 'chain "Wi-Fi"')[0])

    def test_wrong_steps_are_named(self):
        self.assertIn("Unknown step: fly", run(session(ROW), "fly")[1])
        self.assertIn("Wrong number of values", run(session(ROW), "key")[1])


class Hosting(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        patcher = patch.object(apps, "FOLDER", Path(self.folder.name))
        patcher.start()
        self.addCleanup(patcher.stop)

    def ask(self, package, steps, **more):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            passed = apps.client(package, steps, **more)
        return passed, out.getvalue()

    def test_socket_denial_is_not_a_missing_session(self):
        for stage in ("create", "connect"):
            with self.subTest(stage=stage), patch.object(apps.socket, "socket") as factory, \
                    patch.object(apps.time, "sleep") as sleep:
                target = factory if stage == "create" else factory.return_value.connect
                target.side_effect = PermissionError(1, "Operation not permitted")
                ok, text = self.ask("app", ["look"])
                self.assertFalse(ok)
                self.assertIn("socket access denied", text)
                self.assertNotIn("No open session", text)
                sleep.assert_not_called()
                if stage == "connect":
                    factory.return_value.close.assert_called_once()

    def test_steps_from_separate_calls_reach_one_session(self):
        app = session(ROW)
        app.ready, app.child, app.close = {"state": "READY"}, Mock(), Mock(return_value="CLOSED")
        app.child.poll.side_effect = [None, None, 0]
        with patch.object(apps, "App", return_value=app), contextlib.redirect_stdout(io.StringIO()):
            worker = threading.Thread(target=apps.host, args=("app",))
            worker.start()
            first, second = self.ask("app", ["tap Wi-Fi"]), self.ask("app", ["look", "close"])
            worker.join(5)
        self.assertTrue(first[0] and second[0])
        self.assertIn("CLOSED", second[1])
        self.assertEqual(list(Path(self.folder.name).iterdir()), [])

    def test_the_caller_learns_why_an_app_did_not_open(self):
        with patch.object(apps, "App", side_effect=apps.StepFailed("Target active on physical display")):
            with self.assertRaises(apps.StepFailed):
                apps.host("app")
        self.assertIn("Target active", self.ask("app", ["look"])[1])
        self.assertIn("No open session", self.ask("app", ["look"], patience=0)[1])


class Knowledge(unittest.TestCase):
    def test_skill_context_also_gives_the_entry_guide_of_this_phone(self):
        with tempfile.TemporaryDirectory() as home, patch.object(Path, "home", return_value=Path(home)):
            skills = Path(home) / "AI-Workspace/Knowledge/Skills"
            self.assertNotIn("poco", runtime.device_context(True))
            (skills / "poco").mkdir(parents=True)
            (skills / "poco/SKILL.md").write_text("Máy POCO", encoding="utf8")
            self.assertEqual(runtime.device_context(True)["poco"], "Máy POCO")
            self.assertNotIn("poco", runtime.device_context())

            fallback = Path(home) / "AI-Workspace/Repositories/Fundamentals/ai-skills/local/poco/SKILL.md"
            fallback.parent.mkdir(parents=True)
            (skills / "poco/SKILL.md").rename(fallback)
            self.assertEqual(runtime.device_context(True)["poco"], "Máy POCO")

    def test_every_step_is_in_the_help(self):
        for name in (n[3:] for n in vars(apps.App) if n.startswith("do_")):
            self.assertRegex(apps.__doc__, rf"(?m)^  {name} ")


class Protocol(unittest.TestCase):
    def serve(self, *lines, size=None):
        display = MagicMock(did=9, transport="embedded_local", sdk_controls=False)
        display.check.return_value = {0: "other"}
        out = io.StringIO()
        with patch.object(vb, "VirtualSession", return_value=display) as made, \
                patch.object(vb, "preflight_recovery", side_effect=lambda s: (s, None)), \
                patch.object(vb.surface, "displays", return_value={0}), \
                patch.object(runtime.rt, "Session"), \
                patch.object(runtime.rt, "settled_content", return_value={"nodes": ["settled"]}) as settled, \
                patch.object(sys, "stdin", io.StringIO("\n".join(json.dumps(x) for x in lines) + "\n")), \
                contextlib.redirect_stdout(out):
            runtime.serve_virtual("paired", "pkg", local=True, size=size)
        return made, settled, [json.loads(x) for x in out.getvalue().splitlines()]

    def test_a_settled_observation_uses_the_one_settle_loop(self):
        _, settled, replies = self.serve({"op": "observe", "settled": True})
        self.assertEqual(replies[1]["result"], {"nodes": ["settled"]})
        self.assertEqual(settled.call_args.args[0].display_id, 9)

    def test_a_session_can_have_the_phones_own_size(self):
        self.assertEqual(self.serve(size=(1268, 2756, 520))[0].call_args.args, ("paired", "pkg", 1268, 2756, 520))
        self.assertEqual(self.serve()[0].call_args.args, ("paired", "pkg"))
        with patch.object(runtime, "serve_virtual") as serve, \
                patch.object(sys, "argv", ["x", "--auto-session", "paired", "pkg", "1268x2756/520"]):
            runtime.main()
        self.assertEqual(serve.call_args.kwargs["size"], (1268, 2756, 520))
        with patch.object(sys, "argv", ["x", "--auto-session", "paired", "pkg", "big"]), self.assertRaises(ValueError):
            runtime.main()


if __name__ == "__main__":
    unittest.main()
