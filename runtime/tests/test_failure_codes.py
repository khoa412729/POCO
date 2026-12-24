"""Callers decide by the app's short code; an older app's sentence still works."""
import contextlib,io,json,sys,subprocess,unittest
from pathlib import Path
from unittest.mock import MagicMock,Mock,patch
BASE=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(BASE))
import ui_agent as u
import universal_runtime as rt
import unified_runtime as unified
import poco_connect as link
import vision_agent as vision
import realtime_runtime as live
import agent_gateway as gw
import surface_display
import virtual_backend as vb

def refused(code,message="câu khác",**data):
    return rt.CommandError({"ok":False,"status":"FAILED","code":code,"error":message,"data":data or None})

class FailureCodes(unittest.TestCase):
    def test_code_comes_first_and_sentences_are_the_fallback(self):
        self.assertEqual(u.failure_code(refused("NODE_CHANGED")),"NODE_CHANGED")
        self.assertEqual(u.failure_code(RuntimeError("Node changed")),"NODE_CHANGED")
        self.assertEqual(u.failure_code(rt.CommandError({"error":"Requested window unavailable"})),"WINDOW_UNAVAILABLE")
        self.assertEqual(u.failure_code(RuntimeError("Window screenshot unavailable (code 3)")),"SCREENSHOT_INTERVAL")
        self.assertIsNone(u.failure_code(RuntimeError("Something else")))
    def test_no_module_compares_an_app_sentence(self):
        app=(BASE.parent/"app/src/main/kotlin/com/mobilemcp/pro/model/FailureCode.kt").read_text()
        for sentence,code in u.OLD_SENTENCES.items():
            self.assertIn(code,app)
            for file in BASE.glob("*.py"):
                if file.name!="ui_agent.py":self.assertNotIn('"%s"'%sentence,file.read_text(),file.name)
    def test_one_shot_command_keeps_status_code_and_data(self):
        reply=json.dumps({"ok":False,"status":"FAILED","code":"INVALID_ARGUMENT","error":"Invalid argument: x","data":{"argument":"x"}})
        with patch.object(u.subprocess,"run",return_value=subprocess.CompletedProcess([],1,"",reply)):
            with self.assertRaises(u.CommandError) as caught:u.invoke("act",{})
        self.assertEqual((caught.exception.code,caught.exception.status,caught.exception.data["argument"]),
                         ("INVALID_ARGUMENT","FAILED","x"))
        with patch.object(u.subprocess,"run",return_value=subprocess.CompletedProcess([],1,"","Timeout; outcome uncertain\n")):
            with self.assertRaisesRegex(RuntimeError,"outcome uncertain"):u.invoke("act",{})
    def test_missing_window_is_a_status_not_a_crash(self):
        opened=[]
        def app(action,params=None):
            if action=="ui-current":
                if not opened:raise refused("WINDOW_UNAVAILABLE")
                return {"package":"test.app"}
            opened.append(action);return {}
        with patch.object(rt,"settled_window"):rt.open_app("test.app",app)
        self.assertEqual(opened,["ui-open"])
    def test_screenshot_waits_out_only_its_own_interval(self):
        frame={"window":1,"snapshot":"s","geometry":{}}
        for code,pause in (("SCREENSHOT_INTERVAL",.35),("SCREENSHOT_TIMEOUT",.8)):
            slept=[];shots=[]
            def call(action,params=None):
                shots.append(action)
                if len(shots)==1:raise refused(code)
                return {"image":"/9j/"}
            agent=Mock(display_id=None);agent.observe.return_value=frame
            with patch.object(vision.u,"Agent",return_value=agent),patch.object(vision.u,"window_geometry",return_value=True):
                vision.capture("test.app",call,slept.append)
            self.assertEqual(slept,[pause])

class NativeAnswers(unittest.TestCase):
    """A chain that stopped tells the caller at which step and why, on every way in."""
    STOPPED={"ok":False,"status":"PARTIAL","code":"DEADLINE","error":"Step 2 of 3 (click) was not sent: no match for its target on screen",
             "data":{"state":"FAILED","active_step":1,"phase":"PREPARED","matches":0}}
    def test_session_line_carries_the_receipt(self):
        session=MagicMock(did=3);out=io.StringIO()
        lines='{"op":"job-run","plan":{"job_id":"a","steps":[]}}\n{"op":"close"}\n'
        with patch.object(vb,"VirtualSession",return_value=session), \
             patch.object(vb,"preflight_recovery",return_value=(session,None)), \
             patch.object(surface_display,"displays",return_value={0}), \
             patch.object(rt,"Session") as native,patch.object(sys,"stdin",io.StringIO(lines)),contextlib.redirect_stdout(out):
            native.return_value.__enter__.return_value.call.side_effect=u.CommandError(self.STOPPED)
            unified.serve_virtual("paired","pkg",local=True)
        answer=json.loads(out.getvalue().splitlines()[1])
        self.assertEqual({k:answer[k] for k in ("ok","status","code","error","data")},self.STOPPED)
    def native(self,mode,argument):
        out=io.StringIO()
        with patch.object(sys,"argv",["x",mode,argument]),patch.object(u,"invoke",side_effect=u.CommandError(self.STOPPED)), \
             contextlib.redirect_stdout(out),self.assertRaises(SystemExit) as ended:unified.main()
        self.assertEqual(ended.exception.code,1)
        return json.loads(out.getvalue())
    def test_native_modes_answer_with_json_not_a_traceback(self):
        for mode,argument in (("--native-run",'{"job_id":"a"}'),("--native-status","a"),("--native-cancel","a"),("--native-cap",'{"op":"device"}')):
            self.assertEqual(self.native(mode,argument),self.STOPPED,mode)
    def test_a_long_sentence_is_kept_whole(self):
        reply={"ok":False,"code":"X","error":"a"*300}
        with patch.object(u.subprocess,"run",return_value=subprocess.CompletedProcess([],1,"",json.dumps(reply))):
            with self.assertRaises(u.CommandError) as caught:u.invoke("act",{})
        self.assertEqual(str(caught.exception),"a"*300)

class WrongWords(unittest.TestCase):
    def test_a_wrong_value_is_told_the_right_ones(self):
        import execution_engine as ex
        with self.assertRaisesRegex(ValueError,"settings.wifi"):ex.invoke(None,"wifi")
        with self.assertRaisesRegex(ValueError,"auto, semantic or visual"):live.perception_route({},"ocr")
        with self.assertRaisesRegex(ValueError,"auto, semantic or visual"):live.locate_label(None,"a.b","x","ocr")

class PlanWords(unittest.TestCase):
    def test_every_plan_state_is_one_of_the_shared_words(self):
        def word(state,next=0,rows=(),**extra):
            return unified.plan_status({"state":state,"next":next,"results":[{"status":s} for s in rows],**extra})
        self.assertEqual(word("DONE",2,["PASS","OBSERVED"]),"COMPLETED")
        self.assertEqual(word("DONE",2,["PASS","DISPATCHED"]),"DISPATCHED")
        self.assertEqual(word("PAUSED",1,["PASS"],action_dispatched=False),"PARTIAL")
        self.assertEqual(word("PAUSED",action_dispatched=False),"FAILED")
        self.assertEqual(word("PAUSED"),"PENDING")
        for state in ("READY","IN_FLIGHT","BLOCKED"):self.assertEqual(word(state),"PENDING")
    def test_app_and_debian_commands_have_one_shape(self):
        app=(BASE.parent/"app/src/main/kotlin/com/mobilemcp/pro/service/CommandCatalog.kt").read_text()
        describe=app[app.index("fun describe()"):]
        shared={"op","category","read_only","args","via"}
        for key in shared:self.assertIn('"%s" to'%key,describe)
        for row in unified.catalog()["capabilities"]:self.assertLessEqual(shared,set(row))

class Restore(unittest.TestCase):
    def test_refused_restore_is_reported_with_its_reason(self):
        state={"autonomous":True,"wifi":True,"auto_reconnect":True,"last_restore":"denied","native_adb":False,"embedded_shell":False}
        def call(command,params=None):
            if (params or {}).get("action")=="restore":raise refused("RESTORE_DENIED",**state)
            if command=="core":return {"version":"1"}
            return {"connectivity":state}
        report=link.inspect(call,restore=True)
        self.assertEqual(report["last_restore"],"denied")
        self.assertEqual(report["restore_error"],"RESTORE_DENIED")
    def test_restore_without_an_answer_still_fails(self):
        with self.assertRaises(RuntimeError):
            link.inspect(Mock(side_effect=RuntimeError("Connection closed; outcome uncertain")),restore=True)

class UnreadablePage(unittest.TestCase):
    """A page nobody can read does not hold back a step that opens its own app."""
    def setUp(self):
        self.core={"protocol":2,"general_ui":True,"verified_edit":True,"window_geometry":True,"window_screenshot":True,
                   "accessibility":{"bound":True,"locked":True,"window_available":True}}
    def call(self,action,params=None):
        if action=="ui-current":raise refused("WINDOW_UNAVAILABLE")
        return {"core":self.core,"ping":{"pong":True},"apps":{"apps":[{"package":"test.app"}]}}[action]
    def test_plan_starts_an_operation_that_opens_its_app(self):
        for op in ("navigate","navigate_tab_auto","discover_navigation","open_text_file","prepare_local_search","perceive",
                   "inspect_app","discover_app","extract_visible_text","explore_label","sample_ui"):
            with self.subTest(op):self.assertTrue(unified.guard(self.call,op))
        for op in ("read_foreground_text","edit_focused_text","locate_label"):
            with self.subTest(op),self.assertRaisesRegex(unified.InteractionUnavailable,"NO_ACCESSIBLE_WINDOW"):unified.guard(self.call,op)
    def test_tab_navigation_and_inspection_go_on_to_open_it(self):
        import adaptive_navigation as nav
        nav.ready(self.call)
        opened=Mock(frame={"nodes":[]})
        with patch.object(gw.rt,"open_app",return_value=opened) as start:
            self.assertIs(gw.stable_screen(self.call,"test.app"),opened.frame)
        start.assert_called_once()

class AppReadiness(unittest.TestCase):
    """The app decides what is ready; Debian passes that on instead of working it out again."""
    def core(self,screen,**access):
        return {"protocol":2,"general_ui":True,"verified_edit":True,"window_geometry":True,"window_screenshot":True,
                "accessibility":{"bound":False,"locked":False,"window_available":False,**access},
                "readiness":{"state":"PARTIALLY_CONNECTED","title":"Partially Connected","parts":{"screen":screen}}}
    def test_reason_is_the_apps_code(self):
        for screen,reason in (({"state":"needs_owner","code":"ACCESSIBILITY_DISABLED"},"ACCESSIBILITY_DISABLED"),
                              ({"state":"starting","code":"ACCESSIBILITY_UNBOUND"},"ACCESSIBILITY_UNBOUND")):
            core=self.core(screen)
            call=lambda action,params=None:{"core":core,"ping":{"pong":True}}[action]
            self.assertEqual(live.production_status(call)["app"],core["readiness"])
            self.assertEqual(gw.interaction_status(call)["reason"],reason)
            with self.assertRaisesRegex(unified.InteractionUnavailable,reason):unified.guard(call,"inspect_app")
    def test_window_and_lock_words_stay_the_same(self):
        for code,access,reason in (("WINDOW_UNAVAILABLE",{},"NO_ACCESSIBLE_WINDOW"),("DEVICE_LOCKED",{"locked":True},"DEVICE_LOCKED")):
            core=self.core({"state":"ready","code":code},bound=True,**access)
            def call(action,params=None):
                if action=="ui-current":raise refused("WINDOW_UNAVAILABLE")
                return {"core":core,"ping":{"pong":True}}[action]
            self.assertEqual(gw.interaction_status(call)["reason"],reason)
    def test_connection_report_carries_the_apps_report(self):
        report={"state":"READY","title":"Ready","parts":{}}
        self.assertEqual(link.snapshot({"readiness":report},{})["readiness"],report)
        self.assertIsNone(link.snapshot({},{})["readiness"])
