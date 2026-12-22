"""Offline contract checks for unified_runtime.py."""
import sys,unittest
from pathlib import Path
import json
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import agent_gateway as gw,autonomous_runtime as ar,realtime_runtime as rr
from unified_runtime import BASE,advance,catalog,check,dependencies,guard,new,result_verified,validate

class UnifiedRuntimeTests(unittest.TestCase):
    def test_contract(self):
        import tempfile
        def step(i,op,**args):return {"id":i,"op":op,"args":args}
        plan=[step("meta","stream_status"),step("ready","runtime_status"),step("inspect","inspect_app",package="test.app")]
        calls=[]
        def fake(c,op,args):
            calls.append(op)
            return {"action_authorized":False} if op=="stream_status" else {"verified":True,"checks":{}} if op=="runtime_status" else {"geometry_verified":True}
        def allow(c,op):return True
        with tempfile.TemporaryDirectory(dir=BASE) as td:
            p=Path(td)/"c.json";d=new(plan);ar.atomic(p,d)
            d,out=advance(None,plan,d,p,limit=1,dispatch=fake,gate=allow);assert d["state"]=="PAUSED" and calls==["stream_status"]
            d,out=advance(None,plan,json.loads(p.read_text()),p,dispatch=fake,gate=allow);assert d["state"]=="DONE" and len(calls)==3
            advance(None,plan,d,p,dispatch=fake,gate=allow);assert len(calls)==3
            assert "test.app" not in p.read_text()
            try:check(d,plan[:2]);assert False
            except RuntimeError:pass
            for state in ("BLOCKED","IN_FLIGHT"):
                bad=new(plan);bad["state"]=state;ar.atomic(p,bad)
                try:advance(None,plan,bad,p,dispatch=fake,gate=allow);assert False
                except RuntimeError:assert len(calls)==3
            d=new(plan);ar.atomic(p,d);d,out=advance(None,plan,d,p,dispatch=fake,gate=lambda c,op:False);assert d["state"]=="PAUSED" and d["next"]==0
            d=new(plan);ar.atomic(p,d);d,out=advance(None,plan,d,p,dispatch=lambda *a:{"action_authorized":True},gate=allow);assert d["state"]=="PAUSED" and d["next"]==0
            d=new(plan);ar.atomic(p,d);d,out=advance(None,plan,d,p,dispatch=lambda *a:(_ for _ in ()).throw(RuntimeError("private content")),gate=allow)
            assert d["state"]=="PAUSED" and "private content" not in p.read_text()
            refs=[step("find","find_file",name="a.txt"),step("read","read_text_file",name={"from":"find","field":"name"})]
            assert dependencies(refs,1)=={("find","name")}
            producer=lambda c,op,args:dict(name="a.txt",size=1)
            d=new(refs,"test");ar.atomic(p,d)
            pause,_=advance(None,refs,d,p,limit=1,dispatch=producer,gate=allow)
            assert pause["state"]=="PAUSED" and "a.txt" not in p.read_text()
            consumer=lambda c,op,args:dict(text=args["name"])
            done,out=advance(None,refs,json.loads(p.read_text()),p,dispatch=consumer,gate=allow)
            assert done["state"]=="DONE" and out["read"]["text"]=="a.txt" and "sealed" not in done
            assert not result_verified("visual_switch_tab",{"verified":False})
            assert not result_verified("open_text_file",{"content_verified":False})
            assert not result_verified("sample_ui",{"frames":1,"stored_frames":0})
            try:validate([step("bad","send")]);assert False
            except ValueError:pass
            assert len(catalog()["capabilities"])==len(gw.SCHEMA)
            # Active capture blocks navigation even if a historical receipt exists.
            from unittest.mock import patch
            with patch.object(rr,"production_status",return_value={"live_projection":True,"verified":False}):
                assert guard(None,"navigate")==False and guard(None,"stream_status")==True

if __name__=="__main__":unittest.main()
