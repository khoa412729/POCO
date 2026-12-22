"""Offline contract, evidence and recovery tests."""
from pathlib import Path
import json, sqlite3, sys, tempfile, unittest, uuid
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import acc_mobile,adaptive_task as at,agent_gateway as gw,ui_agent,unified_runtime as ur,goal_agent as ga

def step(key,op,**args):
    return {"id":key,"op":op,"args":args}

class RebirthTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        (self.root/"checkpoint.cjs").write_bytes((ur.BASE/"checkpoint.cjs").read_bytes())
        for mod in (at,ur,ga):
            patcher=patch.object(mod,"BASE",self.root)
            patcher.start()
            self.addCleanup(patcher.stop)

    def test_protocol_is_typed_and_release_independent(self):
        with sqlite3.connect(":memory:") as db:
            for protocol,expected in [(1,"PASS"),(2,"PASS"),(None,"ERROR"),(True,"ERROR"),("2","ERROR"),(999,"ERROR")]:
                def fake(action):
                    return {"pong":True} if action=="ping" else {"version":"10.0-preview","protocol":protocol}
                result=acc_mobile.dispatch({"action":"health","id":uuid.uuid4().hex},db,fake)
                self.assertEqual(result["status"],expected)
            self.assertEqual(set(json.loads((ui_agent.BASE/"ACC-mobile-contract.json").read_text())["actions"]),acc_mobile.ACTIONS)

    def test_discovery_offline_and_connected(self):
        with patch.object(ur.rt,"Session",side_effect=RuntimeError("offline")):
            offline=ur.discover()
        self.assertFalse(offline["native"]["connected"])
        self.assertEqual(set(offline["aliases"]),set(ui_agent.COMMANDS))
        with patch.object(ur.rt,"Session") as session, patch.object(ur.rr,"production_status",return_value={"verified":False}):
            session.return_value.__enter__.return_value.call.side_effect=[
                {"protocol":2},{"operations":["device"],"jobs":{"actions":["assert"]}}]
            online=ur.discover()
        self.assertTrue(online["native"]["connected"])
        self.assertNotIn("list",online["native_jobs"])
        self.assertEqual(online["native_jobs"]["operations"],["assert"])
        self.assertFalse(online["native"]["readiness"]["verified"])

    def test_readiness_distinguishes_transport_semantics_and_capture(self):
        access={"bound":True,"locked":False,"window_available":True}
        core={"accessibility":access,"protocol":2,"general_ui":True,"verified_edit":True,
              "window_geometry":True,"window_screenshot":False}
        def call(action):
            return {"ping":{"pong":True},"core":core,"ui-current":{"package":"test.app"}}[action]
        ready=ur.rr.production_status(call)
        self.assertEqual(ready["available"],dict(transport=True,semantic=True,edit=True,visual=False))
        self.assertTrue(gw.interaction_status(call)["available"])
        self.assertTrue(ur.guard(call,"inspect_app"))
        # A locked screen is reported but no longer withholds capabilities.
        with patch.dict(access,{"locked":True}):
            locked=ur.rr.production_status(call)
            self.assertIs(locked["checks"]["unlocked"],False)
            self.assertEqual(locked["available"],ready["available"])
            self.assertEqual(locked["verified"],ready["verified"])
            self.assertTrue(gw.interaction_status(call)["available"])
            self.assertTrue(ur.guard(call,"inspect_app"))
        for key,value,reason in [("window_available",False,"NO_ACCESSIBLE_WINDOW"),
                                 ("bound",False,"ACCESSIBILITY_UNBOUND")]:
            with patch.dict(access,{key:value}):
                ready=ur.rr.production_status(call)
                self.assertTrue(ready["available"]["transport"])
                self.assertFalse(ready["available"]["semantic"])
                self.assertFalse(ready["verified"])
                self.assertEqual(gw.interaction_status(call)["reason"],reason)
                with self.assertRaisesRegex(ur.InteractionUnavailable,reason):
                    ur.guard(call,"inspect_app")

    def test_sealed_text_across_pause_and_tamper(self):
        pkg,vid=gw.LOCAL_SEARCH_APPS["google_files"]
        plan=[step("read","read_text_file",name="a.txt"),
              step("edit","edit_focused_text",package=pkg,view_id=vid,expected="",text={"from":"read","field":"text"},span="all")]
        d,p=ur.create_checkpoint(plan)
        calls=[]
        def dispatch(c,op,args):
            calls.append(op)
            if op=="read_text_file":return {"text":"Riêng tư"}
            self.assertEqual(args["text"],"Riêng tư")
            return {"verified":True}
        kw=dict(gate=lambda *_:True,dispatch=dispatch)
        ur.advance(None,plan,d,p,limit=1,**kw)
        self.assertNotIn("Riêng tư",p.read_text())
        bad=dict(d,sealed="AA"+d["sealed"])
        with self.assertRaises(RuntimeError):ur.advance(None,plan,bad,p,**kw)
        final,_=ur.advance(None,plan,json.loads(p.read_text()),p,**kw)
        self.assertEqual(final["state"],"DONE")
        self.assertNotIn("sealed",final)
        self.assertEqual(calls,["read_text_file","edit_focused_text"])

    def test_adapter_uses_same_checkpoint_and_dispatch_evidence(self):
        plan=[step("tap","dispatch_control",package="test.app",view_id="test.app:id/ok",label="OK",effect="navigate",confirmed=False)]
        with patch.object(gw,"dispatch",return_value={"dispatch_verified":True,"outcome_verified":False}):
            with patch.object(ur.rr,"production_status",return_value={"verified":True,"live_projection":False}):
                d,_=gw.run(lambda *a:{"package":"test.app"},plan,self.root/"checkpoint.json")
        self.assertEqual(d["results"][0]["status"],"DISPATCHED")
        self.assertFalse(d["results"][0]["outcome_verified"])

    def test_interruption_after_child_commit_does_not_replay(self):
        plan=[step("ready","interaction_status")]
        graph={"stages":[{"id":"check","plan":plan,"then":{"if":{"step":"ready","field":"available"},"true":"yes","false":"no"}},
                         {"id":"yes","plan":plan,"then":{"finish":"OBSERVATION_ONLY"}},
                         {"id":"no","plan":plan,"then":{"finish":"DEFERRED"}}]}
        d,p=at.create(graph)
        calls=[]
        def dispatch(*_):
            calls.append(True)
            return {"verified":True,"available":True}
        kw=dict(gate=lambda *_:True,dispatch=dispatch)
        with patch.object(at,"choose",side_effect=SystemExit):
            with self.assertRaises(SystemExit):at.execute(None,graph,d,p,**kw)
        d,p=at.load(d["id"])
        done=at.execute(None,graph,d,p,**kw)
        self.assertEqual(done["outcome"],"OBSERVATION_ONLY")
        self.assertFalse(done["goal_verified"])
        self.assertEqual(len(calls),2)
        self.assertEqual(at.execute(None,graph,done,p,**kw),done)
        self.assertEqual(len(calls),2)

    def test_uncertain_child_stays_blocked(self):
        graph={"stages":[{"id":"check","plan":[step("show","inspect_app",package="example.app")],"then":{"finish":"OBSERVATION_ONLY"}}]}
        d,p=at.create(graph)
        def interrupt(*_):raise SystemExit
        with self.assertRaises(SystemExit):at.execute(None,graph,d,p,gate=lambda *_:True,dispatch=interrupt)
        d,p=at.load(d["id"])
        self.assertEqual(at.execute(None,graph,d,p)["state"],"BLOCKED")

    def test_dispatch_requires_current_checkpoint_and_handles_only_proven_preflight(self):
        plan=[step("tap","dispatch_control",package="test.app",view_id="test.app:id/ok",
                   label="OK",effect="navigate",confirmed=False)]
        d,p=ur.create_checkpoint(plan)
        stale=json.loads(p.read_text())
        calls=[]
        def dispatch(*_):
            calls.append("tap")
            if len(calls)==1:raise ur.rt.CommandError({"error":"secret","data":{"action_dispatched":False}})
            return {"dispatch_verified":True,"outcome_verified":False}
        kw=dict(gate=lambda *_:True,dispatch=dispatch)
        paused,_=ur.advance(None,plan,d,p,**kw)
        self.assertEqual(paused["state"],"PAUSED")
        self.assertFalse(paused["action_dispatched"])
        self.assertNotIn("secret",p.read_text())
        with self.assertRaisesRegex(RuntimeError,"Stale"):ur.advance(None,plan,stale,p,**kw)
        done,_=ur.advance(None,plan,paused,p,**kw)
        self.assertEqual(done["state"],"DONE")
        self.assertNotIn("action_dispatched",done)
        self.assertEqual(calls,["tap","tap"])
        fresh,path=ur.create_checkpoint(plan)
        def lost(*_):raise TimeoutError
        uncertain,_=ur.advance(None,plan,fresh,path,gate=kw["gate"],dispatch=lost)
        self.assertEqual(uncertain["state"],"BLOCKED")
        with self.assertRaises(RuntimeError):ur.advance(None,plan,uncertain,path,**kw)

    def test_read_only_resume_does_not_generalize_to_opening_apps(self):
        self.assertFalse({"inspect_app","discover_navigation","prepare_local_search","perceive"} & ur.READ_ONLY)
        plan=[step("status","interaction_status")]
        d,p=ur.create_checkpoint(plan)
        def interrupt(*_):raise SystemExit
        with self.assertRaises(SystemExit):ur.advance(None,plan,d,p,gate=lambda *_:True,dispatch=interrupt)
        d,p=ur.load_checkpoint(d["id"])
        self.assertTrue(ur.resumable_read(d,plan))
        d,_=ur.advance(None,plan,d,p,gate=lambda *_:True,dispatch=lambda *_:dict(verified=True,available=True))
        self.assertEqual(d["state"],"DONE")

    def test_goal_resumes_child_after_navigation_without_replaying(self):
        task={"goals":[{"kind":"tab","package":"example.app","target":"History"}]}
        d,p=ga.create(task)
        calls=[]
        def dispatch(c,op,args):
            calls.append(op)
            if op=="interaction_status":return dict(verified=True,available=True)
            if op=="navigate_tab_auto":return dict(verified=True,actions=1,status="PASS")
            return dict(verified=True,read_only=True,matched="navigate_tab_auto" in calls)
        def gate(c,op):
            if op=="check_navigation_target" and "navigate_tab_auto" in calls:
                raise ur.InteractionUnavailable("DEVICE_LOCKED")
            return True
        paused=ga.advance(None,task,d,p,dispatch=dispatch,gate=gate)
        self.assertEqual(paused["state"],"PAUSED")
        saved=paused["active"]["children"][:]
        fresh,path=ga.load(d["id"])
        done=ga.advance(None,task,fresh,path,dispatch=dispatch,gate=lambda *_:True)
        self.assertEqual(done["state"],"DONE")
        self.assertEqual(done["receipts"][0]["children"],saved)
        self.assertEqual(calls,["interaction_status","check_navigation_target","navigate_tab_auto","check_navigation_target"])

    def test_parent_recovers_completed_child_and_does_not_repeat_inspection(self):
        task={"goals":[{"kind":"inspect","package":"example.app"}]}
        d,p=ga.create(task)
        calls=[]
        def dispatch(c,op,args):
            calls.append(op)
            return dict(verified=True,available=True,geometry_verified=True)
        save=ur.ar.atomic
        def crash_after_child(path,data,**kw):
            save(path,data,**kw)
            if data.get("source")=="goal" and data["state"]=="DONE":raise SystemExit
        with patch.object(ur.ar,"atomic",side_effect=crash_after_child):
            with self.assertRaises(SystemExit):ga.advance(None,task,d,p,dispatch=dispatch,gate=lambda *_:True)
        fresh,path=ga.load(d["id"])
        done=ga.advance(None,task,fresh,path,dispatch=dispatch,gate=lambda *_:True)
        self.assertEqual(done["state"],"DONE")
        self.assertEqual(calls,["interaction_status","inspect_app"])

    def test_stable_screen_waits_through_a_changing_first_frame(self):
        geometry={"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,720,1280],"display_size":[720,1280]}
        def frame(window,count):
            return {"window":window,"geometry":dict(geometry),"nodes":[{"id":i} for i in range(count)]}
        frames=[frame("w",3),frame("w",4),frame("w",4)]
        class Fake:
            def __init__(self):self.frame=frame("w",2)
            def observe(self,include_text=False):
                self.frame=frames.pop(0);return self.frame
        with patch.object(gw.rt,"open_app",lambda pkg,c,include_text=False:Fake()),patch.object(gw.time,"sleep",lambda _:None):
            f=gw.stable_screen(lambda action:{"package":"com.example"},"com.example")
        self.assertEqual(len(f["nodes"]),4)
        self.assertEqual(frames,[])
