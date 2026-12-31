"""Offline contract, evidence and recovery tests."""
from pathlib import Path
import json, sys, tempfile, unittest
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import adaptive_task as at,agent_gateway as gw,ui_agent,unified_runtime as ur

def step(key,op,**args):
    return {"id":key,"op":op,"args":args}

class RebirthTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        (self.root/"checkpoint.cjs").write_bytes((ur.BASE/"checkpoint.cjs").read_bytes())
        for mod in (at,ur):
            patcher=patch.object(mod,"BASE",self.root)
            patcher.start()
            self.addCleanup(patcher.stop)

    def test_protocol_is_typed_and_release_independent(self):
        for protocol,expected in [(1,True),(2,True),(None,False),(True,False),("2",False),(999,False)]:
            self.assertIs(ui_agent.compatible({"version":"10.0-preview","protocol":protocol}),expected)
        self.assertFalse(ui_agent.compatible({"version":" ","protocol":2}))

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
        with patch.dict(access,bound=False):
            ready=ur.rr.production_status(call)
            self.assertTrue(ready["available"]["transport"])
            self.assertFalse(ready["available"]["semantic"])
            self.assertFalse(ready["verified"])
            self.assertEqual(gw.interaction_status(call)["reason"],"ACCESSIBILITY_UNBOUND")
            with self.assertRaisesRegex(ur.InteractionUnavailable,"ACCESSIBILITY_UNBOUND"):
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

    def test_dispatch_is_recorded_without_claiming_an_outcome(self):
        plan=[step("tap","dispatch_control",package="test.app",view_id="test.app:id/ok",label="OK",effect="navigate",confirmed=False)]
        d,p=ur.create_checkpoint(plan)
        with patch.object(ur.rr,"production_status",return_value={"verified":True}):
            d,_=ur.advance(lambda *a:{"package":"test.app"},plan,d,p,
                           dispatch=lambda *_:{"dispatch_verified":True,"outcome_verified":False})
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

    def test_an_interrupted_branch_continues_when_asked(self):
        graph={"stages":[{"id":"check","plan":[step("show","inspect_app",package="example.app")],"then":{"finish":"OBSERVATION_ONLY"}}]}
        d,p=at.create(graph)
        def interrupt(*_):raise SystemExit
        with self.assertRaises(SystemExit):at.execute(None,graph,d,p,gate=lambda *_:True,dispatch=interrupt)
        d,p=at.load(d["id"])
        blocked=at.execute(None,graph,d,p,gate=lambda *_:True,dispatch=lambda *_:self.fail("replayed"))
        self.assertEqual(blocked["state"],"BLOCKED")
        done=at.execute(None,graph,d,p,gate=lambda *_:True,dispatch=lambda *_:{"geometry_verified":True},
                        retry_checked=blocked["attempt"])
        self.assertEqual(done["state"],"DONE")
        self.assertNotIn("attempt",done)

    def test_uncertain_navigation_uses_only_the_matching_readback(self):
        plan=[step("go","navigate_tab_auto",package="example.app",target="History")]
        d,p=ur.create_checkpoint(plan)
        calls=[]
        def lost(*args):
            calls.append(args)
            raise TimeoutError
        kw=dict(gate=lambda *_:True,dispatch=lost)
        ur.advance(None,plan,d,p,**kw)
        for package,matched in (("other.app",True),("example.app",False),("example.app",True)):
            result=dict(package=package,matched=matched,read_only=True,verified=True)
            with patch.object(gw,"check_navigation_target",return_value=result) as check:
                d,out=ur.advance(None,plan,d,p,**kw)
                check.assert_called_once_with(None,"example.app","History")
            self.assertEqual(len(calls),1)
            if package!="example.app" or not matched:self.assertEqual(d["state"],"BLOCKED")
        self.assertEqual((d["state"],out["go"]["actions"]),("DONE",0))
        self.assertTrue(d["results"][0]["reconciled"])

    def test_old_in_flight_checkpoint_and_repeated_timeout_require_distinct_attempts(self):
        plan=[step("tap","dispatch_control",package="test.app",view_id="test.app:id/ok",label="OK")]
        d,p=ur.create_checkpoint(plan)
        d.update(state="IN_FLIGHT",active="tap")
        ur.ar.atomic(p,d)
        calls=[]
        def lost(*args):
            calls.append(args)
            raise TimeoutError
        kw=dict(gate=lambda *_:True,dispatch=lost)
        d,_=ur.advance(None,plan,d,p,**kw)
        self.assertEqual(calls,[])
        attempt=d["attempt"]
        d,_=ur.advance(None,plan,d,p,retry_checked=attempt,**kw)
        self.assertNotEqual(d["attempt"],attempt)
        with self.assertRaisesRegex(RuntimeError,"Retry"):
            ur.advance(None,plan,d,p,retry_checked=attempt,**kw)
        self.assertEqual(len(calls),1)

    def test_resume_cli_retry_is_explicit_and_preserves_original_plan(self):
        plan=[step("tap","dispatch_control",package="test.app",view_id="test.app:id/ok",label="OK")]
        d=ur.new(plan)
        args=["runtime","--resume",d["id"],json.dumps(plan)]
        for attempt in (None,"a"*32):
            argv=args if attempt is None else args+["--retry-checked",attempt]
            with patch.object(sys,"argv",argv), patch.object(ur,"run_plan",return_value=(d,{})) as run:
                ur.main()
                run.assert_called_once_with(plan,d["id"],retry_checked=attempt)
        with patch.object(sys,"argv",args+["--retry-checked","dummy"]), patch.object(ur,"run_plan") as run:
            with self.assertRaises(ValueError):ur.main()
            run.assert_not_called()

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
        self.assertEqual((uncertain["state"],uncertain["recovery"]),("BLOCKED","RECONCILE_BEFORE_RESUME"))

    def test_read_only_resume_does_not_generalize_to_opening_apps(self):
        self.assertFalse({"inspect_app","discover_navigation","prepare_local_search","perceive"} & ur.READ_ONLY)
        plan=[step("status","interaction_status")]
        d,p=ur.create_checkpoint(plan)
        def interrupt(*_):raise SystemExit
        with self.assertRaises(SystemExit):ur.advance(None,plan,d,p,gate=lambda *_:True,dispatch=interrupt)
        d,p=ur.load_checkpoint(d["id"])
        d,_=ur.advance(None,plan,d,p,gate=lambda *_:True,dispatch=lambda *_:dict(verified=True,available=True))
        self.assertEqual(d["state"],"DONE")

    def test_verified_navigation_is_not_replayed_when_the_next_check_pauses(self):
        plan=[step("go","navigate_tab_auto",package="example.app",target="History"),
              step("goal","check_navigation_target",package="example.app",target="History")]
        d,p=ur.create_checkpoint(plan)
        calls=[]
        def dispatch(c,op,args):
            calls.append(op)
            if op=="navigate_tab_auto":return dict(verified=True,actions=1,status="PASS")
            return dict(verified=True,read_only=True,matched=True)
        def gate(c,op):
            if op=="check_navigation_target":raise ur.InteractionUnavailable("NO_ACCESSIBLE_WINDOW")
            return True
        paused,_=ur.advance(None,plan,d,p,dispatch=dispatch,gate=gate)
        self.assertEqual((paused["state"],paused["next"]),("PAUSED",1))
        fresh,path=ur.load_checkpoint(d["id"])
        done,_=ur.advance(None,plan,fresh,path,dispatch=dispatch,gate=lambda *_:True)
        self.assertEqual(done["state"],"DONE")
        self.assertEqual(calls,["navigate_tab_auto","check_navigation_target"])

    def test_stable_screen_waits_until_a_loading_page_stops_growing(self):
        geometry={"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,720,1280],"display_size":[720,1280]}
        counts=[2,3,4];clock=iter(i/4 for i in range(100))
        def call(action,params=None):
            if action!="observe":return {"package":"com.example"}
            count=counts.pop(0) if len(counts)>1 else counts[0]
            return {"package":"com.example","snapshot":"s","window":1,"geometry":geometry,"nodes":[{"id":i} for i in range(count)]}
        with patch.object(gw.time,"sleep",lambda _:None),patch.object(gw.time,"monotonic",lambda:next(clock)):
            f=gw.stable_screen(call,"com.example")
        self.assertEqual((len(f["nodes"]),counts),(4,[4]))

    def test_stable_screen_also_waits_after_leaving_a_restored_child_page(self):
        geometry={"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,720,1280],"display_size":[720,1280]}
        parent,child="com.android.settings","com.miui.securitycenter"
        child_id,child_title,parent_id,parent_title=gw.rt.RESTORED_CHILDREN[(parent,child)]
        counts=[2,3,4,5,6,7];clock=iter(i/4 for i in range(200));state={"current":"com.example"}
        def call(action,params=None):
            if action=="apps":return {"apps":[{"package":parent}]}
            if action=="ui-open":state["current"]=child
            if action=="act":state["current"]=parent
            if action!="observe":return {"package":state["current"]}
            if state["current"]==child:nodes=[{"id":"c","view_id":child_id,"text":child_title}]
            else:nodes=[{"id":"p","view_id":parent_id,"text":parent_title}]+[{"id":i} for i in range(counts.pop(0) if len(counts)>1 else counts[0])]
            return {"package":state["current"],"snapshot":"s","window":1,"geometry":geometry,"nodes":nodes}
        with patch.object(gw.time,"sleep",lambda _:None),patch.object(gw.time,"monotonic",lambda:next(clock)):
            f=gw.stable_screen(call,parent)
        self.assertEqual((len(f["nodes"]),counts),(8,[7]))
