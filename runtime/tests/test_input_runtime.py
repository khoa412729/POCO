"""Offline contract checks for input_runtime.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from input_runtime import Editor,FIXTURE,LEGACY_READBACK_LIMIT,edit_payload,focused_edit

class InputRuntimeTests(unittest.TestCase):
    def test_contract(self):
        class MockEditor(Editor):
            def __init__(self,n):
                self.n=n;self.require_fixture=True;self.actions=0;self.a=self
            def focus(self):return self.n
            def stable_editor(self):return self.n
            def act(self,*a,**k):self.actions+=1
            def await_state(self,*a,**k):return self.n
        n={"id":"fixture","focused":True,"text":"Dòng 1\nDòng 2","selection_start":0,"selection_end":4}
        e=MockEditor(n);e.commit("Hàng","Hàng 1\nDòng 2");assert e.actions==1
        for node in (dict(n,selection_start=4,selection_end=4),dict(n,text="😀",selection_start=1,selection_end=1)):
            e=MockEditor(node)
            try:e.commit("Hàng","Hàng 1\nDòng 2");assert False
            except RuntimeError:assert e.actions==0
        class MockRoute(Editor):
            def __init__(self,err=None,changed=False,pkg=FIXTURE):
                self.a=self;self.pkg=pkg;self.require_fixture=True
                self.n=dict(n);self.err=err;self.changed=changed;self.native=0;self.fallback=0
            def stable_editor(self):return dict(self.n)
            def commit(self,t,target):
                self.native+=1
                if self.err:
                    if self.changed:self.n["text"]="changed"
                    raise RuntimeError(self.err)
                self.n.update(text=target,selection_start=4,selection_end=4)
                return {"native_readback_verified":True}
            def await_state(self,predicate,*args,**kwargs):
                assert predicate(self.n);return self.n
            def replace_selected_accessibility(self,t,original,selection):
                assert original==self.n["text"] and selection==(0,4)
                self.fallback+=1
                return {"method":"accessibility_selected_replace","verified":True}
        original=n["text"];selection=(0,4)
        e=MockRoute();assert e.commit_verified("Hàng",original,selection)["method"]=="native_commit" and (e.native,e.fallback)==(1,0)
        e=MockRoute("Native input readback unavailable; no dispatch");assert e.commit_verified("Hàng",original,selection)["native_preflight_rejected"] and (e.native,e.fallback)==(1,1)
        for err in ("Timeout; outcome uncertain","Native input and Accessibility disagree; no dispatch"):
            e=MockRoute(err)
            try:e.commit_verified("Hàng",original,selection);assert False
            except RuntimeError:assert (e.native,e.fallback)==(1,0)
        e=MockRoute("Native input readback unavailable; no dispatch",changed=True)
        try:e.commit_verified("Hàng",original,selection);assert False
        except RuntimeError:assert (e.native,e.fallback)==(1,0)
        e=MockRoute(pkg="com.other")
        try:e.commit_verified("Hàng",original,selection);assert False
        except RuntimeError:assert (e.native,e.fallback)==(0,0)
        assert edit_payload("A😀B","Việt","1:3")==("AViệtB",5)
        assert edit_payload("abc","x","all")==("x",1)
        assert edit_payload("abc","","1:2")==("ac",1)
        assert edit_payload("a"*600,"b"*600,"all")==("b"*600,600)
        try:edit_payload("","x"*600,"all",limit=LEGACY_READBACK_LIMIT);assert False
        except ValueError:pass
        for args in (("A😀B","x","1:2"),("abc","x","4:4"),("abc","\x00","all")):
            try:edit_payload(*args);assert False
            except ValueError:pass
        import tempfile,pathlib
        pkg="test.app";vid="test.app:id/editor"
        geo={"window_bounds_verified":True,"display_id":0,"display_size":[100,100],"window_bounds":[0,0,100,100],"root_bounds":[0,0,100,100]}
        def mock_run(*,before="abc",expected="abc",ambiguous=False,sensitive=False,truncated=False,wrong=False,uncertain=False,noop=False,transient=False,transient_changed=False):
            state={"text":before,"calls":0,"cursor":len(before),"observations":0}
            def call(op,params=None):
                if op=="ui-current":return {"package":"other.app" if wrong else pkg}
                if op=="observe":
                    n={"id":"n0","class":"android.widget.EditText","view_id":vid,"editable":True,"focused":True,"enabled":True,"text":state["text"],"bounds":[10,10,90,50],"input_actions":[2097152,131072],"selection_start":state["cursor"],"selection_end":state["cursor"]}
                    state["observations"]+=1
                    if transient and state["observations"]==1:n["input_actions"]=[]
                    if transient_changed and state["observations"]==2:n["text"]="other"
                    return {"package":pkg,"window":7,"snapshot":"s","geometry":geo,"nodes":[n]+([dict(n,id="n1")] if ambiguous else []),"truncated":truncated,"sensitive_fields_omitted":sensitive}
                assert op=="act";state["calls"]+=1
                if uncertain:raise RuntimeError("Timeout; outcome uncertain")
                if params["action"]=="set_text":state.update(text=params["text"],cursor=len(params["text"]))
                else:state["cursor"]=params["start"]
                return {"performed":True}
            with tempfile.TemporaryDirectory() as td:
                p=pathlib.Path(td)/"pending.json"
                try:r=focused_edit(call,pkg,vid,expected,"b" if noop else "Việt","1:2",pending=p)
                except RuntimeError:r={"status":"BLOCKED"}
                return r,state["calls"],p.exists(),state["text"]
        r,c,p,t=mock_run();assert r["verified"] and c==2 and not p and t=="aViệtc"
        r,c,p,t=mock_run(noop=True);assert r["status"]=="ALREADY_DONE" and c==0 and not p
        for k in ("ambiguous","sensitive","truncated","wrong"):
            r,c,p,t=mock_run(**{k:True});assert r["status"]=="BLOCKED" and c==0 and not p
        r,c,p,t=mock_run(expected="wrong");assert r["status"]=="BLOCKED" and c==0 and not p
        r,c,p,t=mock_run(uncertain=True);assert r["status"]=="BLOCKED" and c==1 and p
        r,c,p,t=mock_run(transient=True);assert r["verified"] and c==2 and not p and t=="aViệtc"
        r,c,p,t=mock_run(transient=True,transient_changed=True);assert r["status"]=="BLOCKED" and c==0 and not p

if __name__=="__main__":unittest.main()
