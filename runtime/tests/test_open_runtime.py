"""The runtime does not hold back work that Android and the screen allow."""
import json,sys,tempfile,time,unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import adaptive_navigation as nav
import adaptive_task as at
import agent_gateway as gw
import autonomous_runtime as ar
import input_runtime as ir
import reliability_runtime as rel
import semantic_explore as explore
import ui_agent as u
import unified_runtime as ur
import universal_runtime as rt
import vision_agent as vision
import visual_focus as vf

PKG="test.app"
GEO={"display_id":0,"rotation":0,"display_width":1080,"display_height":2400,"display_size":[1080,2400],"window_bounds":[0,0,1080,2400],
     "root_bounds":[0,0,1080,2400],"window_bounds_verified":True}
def node(i,**kw):
    return dict({"id":"n%d"%i,"class":"android.widget.TextView","bounds":[0,100*i,1080,100*i+90],"enabled":True},**kw)
def frame(*nodes,**kw):
    return dict({"package":PKG,"window":7,"snapshot":"s","geometry":GEO,"nodes":list(nodes)},**kw)
def step(i,op,**args):return {"id":i,"op":op,"args":args}
CORE={"accessibility":{"bound":True,"locked":True,"window_available":True},"protocol":2,"general_ui":True,"verified_edit":True,
      "window_geometry":True,"window_screenshot":True}

class Pages(unittest.TestCase):
    def test_a_page_too_long_to_read_whole_can_still_be_used(self):
        f=frame(node(1,text="Xin chào",view_id=PKG+":id/a"),truncated=True)
        self.assertTrue(rt.geometry_valid(f))
        self.assertEqual(rel.visible_text(f,lambda n:n["id"]=="n1"),"Xin chào")
        ok=node(2,text="OK",view_id=PKG+":id/ok",clickable=True)
        calls=[]
        def call(action,params=None):
            if action=="ui-current":return {"package":PKG}
            if action=="act":calls.append(params);return {"performed":"click"}
            return frame(ok,truncated=True)
        self.assertTrue(gw.dispatch(call,"dispatch_control",dict(package=PKG,view_id=PKG+":id/ok",label="OK"))["dispatch_verified"])
        self.assertEqual(len(calls),1)
    def test_a_search_box_does_not_stop_scrolling(self):
        f=frame(node(1,editable=True),node(2,scrollable=True,**{"class":"android.webkit.WebView"}),
                node(5,scrollable=True,bounds=[0,500,1080,2400]))
        self.assertEqual(explore.scope(f,PKG)["id"],"n5")
    def test_a_label_shown_twice_is_found(self):
        f=frame(node(1,text="Pin"),node(2,text="Pin"))
        self.assertTrue(explore.match(f,"Pin"))

class Plans(unittest.TestCase):
    def test_effect_and_confirmation_need_not_be_declared(self):
        gw.validate([step("tap","dispatch_control",package=PKG,view_id=PKG+":id/ok",label="Dòng 1\nDòng 2")])
        gw.validate([step("tap","dispatch_control",package=PKG,view_id=PKG+":id/ok",label="OK",effect="anything",confirmed=False)])
        with self.assertRaises(ValueError):gw.validate([step("tap","dispatch_control",package=PKG,label="OK")])
    def test_the_action_names_its_own_effect(self):
        sent=[]
        def call(action,params=None):
            if action=="act":sent.append(params);return {}
            return frame(node(1,editable=True))
        for action,effect in (("set_text","edit"),("select_text","edit"),("commit_input","edit"),("input_key","edit"),
                              ("focus_input","edit"),("copy_text","copy"),("click","navigate")):
            a=u.Agent(PKG,call);a.observe();a.act(action,"n1");self.assertEqual(sent[-1]["effect"],effect)
    def test_no_time_limit_unless_the_owner_sets_one(self):
        plan=[step("a","find_file",name="a.txt"),step("b","find_file",name="b.txt")]
        with tempfile.TemporaryDirectory() as td:
            p=Path(td)/"r.json";d=ur.new(plan);p.write_text(json.dumps(d))
            clock=iter(range(0,10**9,10**6))
            with patch.object(ur.time,"monotonic",lambda:next(clock)):
                done,_=ur.advance(None,plan,d,p,gate=lambda *_:True,dispatch=lambda c,op,args:{"name":args["name"],"size":1})
            self.assertEqual(done["state"],"DONE")
    def test_screen_streaming_does_not_hold_a_plan(self):
        core=dict(CORE,production_projection={"state":"RUNNING"},production_projection_revision=1)
        call=lambda action,params=None:{"core":core,"ping":{"pong":True},"ui-current":{"package":PKG}}[action]
        self.assertTrue(ur.guard(call,"locate_label"))
    def test_no_window_at_all_does_not_stop_a_step_that_opens_its_app(self):
        core=dict(CORE,accessibility=dict(CORE["accessibility"],window_available=False))
        call=lambda action,params=None:{"core":core,"ping":{"pong":True}}[action]
        self.assertTrue(ur.guard(call,"navigate"))
        nav.ready(call)
    def test_an_unfinished_edit_does_not_lock_everything_else(self):
        call=lambda action,params=None:{"core":CORE,"ping":{"pong":True},"ui-current":{"package":PKG}}[action]
        with tempfile.TemporaryDirectory() as td:
            (Path(td)/"visual-focus-pending.json").write_text("{}")
            with patch.object(ur,"BASE",Path(td)),patch.object(u,"BASE",Path(td)):
                self.assertTrue(ur.guard(call,"dispatch_control"))
                nav.ready(call)
    def test_a_stopped_plan_continues_when_asked(self):
        plan=[step("tap","dispatch_control",package=PKG,view_id=PKG+":id/ok",label="OK"),step("b","find_file",name="b.txt")]
        done={"package":PKG,"dispatch_verified":True,"outcome_verified":False}
        for lost in (RuntimeError("lost"),KeyboardInterrupt()):
            with tempfile.TemporaryDirectory() as td,self.subTest(type(lost).__name__):
                p=Path(td)/"r.json";d=ur.new(plan);p.write_text(json.dumps(d))
                def gone(*_):raise lost
                try:ur.advance(None,plan,d,p,gate=lambda *_:True,dispatch=gone)
                except KeyboardInterrupt:pass
                stopped=json.loads(p.read_text());self.assertIn(stopped["state"],("BLOCKED","IN_FLIGHT"))
                final,_=ur.advance(None,plan,stopped,p,gate=lambda *_:True,
                                   dispatch=lambda c,op,a:done if op=="dispatch_control" else {"name":"b.txt","size":1})
                self.assertEqual(final["state"],"DONE")

class Branches(unittest.TestCase):
    def test_any_yes_or_no_answer_can_decide(self):
        look=step("look","verify_file",name="a.txt",sha256="0"*64)
        at.validate({"stages":[{"id":"a","plan":[look],"then":{"if":{"step":"look","field":"matched"},"true":"b","false":"c"}},
            {"id":"b","plan":[look],"then":{"finish":"COMPLETED_PATH","require":["look"]}},
            {"id":"c","plan":[look],"then":{"finish":"DEFERRED"}}]})

class Files(unittest.TestCase):
    def test_a_file_in_a_subfolder(self):
        with tempfile.TemporaryDirectory() as td:
            (Path(td)/"Zalo").mkdir();(Path(td)/"Zalo"/"a.md").write_text("một")
            self.assertEqual(rel.find_local_file(td,"Zalo/a.md").read_text(),"một")
            gw.validate([step("r","read_text_file",name="Zalo/a.md")])

class Editors(unittest.TestCase):
    def test_a_filled_search_box_is_emptied(self):
        text={"v":"cũ"};sent=[]
        def call(action,params=None):
            if action=="act":sent.append(params["action"]);text["v"]=params["text"];return {}
            return frame(node(1,editable=True,focused=True,text=text["v"],view_id=PKG+":id/q"))
        with patch.object(time,"sleep"):e=vf.get_editor(u.Agent(PKG,call))
        self.assertEqual((sent,text["v"],e.view_id),(["set_text"],"",PKG+":id/q"))
    def test_any_character_can_be_typed(self):
        self.assertEqual(ir.edit_payload("","a\rb\u0007","all")[0],"a\rb\u0007")

class Settings(unittest.TestCase):
    """Settings may be open anywhere; navigation starts from there."""
    PAGES={"home":["Cài đặt","Giới thiệu điện thoại","Wi-Fi","Bluetooth"],"wifi":["Wi-Fi","Tăng tốc mạng","Mạng đã lưu"],
           "saved":["Mạng đã lưu","Quán cà phê"],"tips":["Mẹo"]}
    def go(self,stack,goal):
        import graph_runner as gr
        sent=[]
        def call(action,params=None):
            if action=="ui-open":stack[:]=["home"];return {}
            if not stack:raise u.CommandError({"code":"WINDOW_UNAVAILABLE","error":"none"})
            if action=="ui-current":return {"package":gr.settings_graph()["package"]}
            if action=="act":
                sent.append(params["action"])
                stack.pop() if params["action"]=="back" else stack.append("wifi")
                return {}
            return dict(frame(*[node(i+1,text=x,clickable=True) for i,x in enumerate(self.PAGES[stack[-1]])]),package=gr.settings_graph()["package"])
        clock=iter(i/10 for i in range(10**6))
        a=u.Agent(gr.settings_graph()["package"],call,sleep=lambda _:None)
        with patch.object(time,"sleep"),patch.object(time,"monotonic",lambda:next(clock)):
            a.observe(True);return gr.run(gr.settings_graph(),a,goal,sleep=lambda _:None),sent
    def test_a_wifi_page_without_new_networks_is_known(self):
        result,sent=self.go(["home","wifi"],"home");self.assertEqual((result["status"],sent),("PASS",["back"]))
    def test_an_unknown_page_is_left_behind(self):
        result,sent=self.go(["home","wifi","saved"],"home");self.assertEqual((result["state"],sent),("home",["back","back"]))
        result,_=self.go(["tips"],"wifi");self.assertEqual((result["status"],result["state"]),("PASS","wifi"))

if __name__=="__main__":unittest.main()
