"""Offline contract checks for graph_runner.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from graph_runner import run

class GraphRunnerTests(unittest.TestCase):
    def test_contract(self):
        g={"package":"test.app","states":{"a":["A"],"b":["B"],"c":["C"]},"edges":[{"from":"a","to":"b","action":"click","target":"A"},{"from":"b","to":"c","action":"back"}]}
        class Fake:
            pkg="test.app"
            def __init__(self,s,mode="normal"):self.s=s;self.mode=mode;self.calls=0
            def open(self):pass
            def observe(self,_):return {"nodes":[{"id":"1","text":self.s.upper(),"clickable":True}]}
            def act(self,*args):
                self.calls+=1
                if self.mode=="stale" and self.calls==1:raise RuntimeError("Node changed; observe again")
                if self.mode=="timeout":raise RuntimeError("Timeout")
                self.s={"a":"b","b":"c"}[self.s]
        for start,count in [("a",2),("b",1),("c",0)]:
            a=Fake(start);out=run(g,a,"c",lambda _:None);assert out["actions"]==count and out["status"] in {"PASS","ALREADY_DONE"}
        assert run(g,Fake("x"),"c",lambda _:None)["status"]=="UNKNOWN_STATE"
        a=Fake("a","stale");assert run(g,a,"c",lambda _:None)["refreshes"]==1
        a=Fake("a","timeout")
        try:run(g,a,"c",lambda _:None);assert False
        except RuntimeError:assert a.calls==1

if __name__=="__main__":unittest.main()
