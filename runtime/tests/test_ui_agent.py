"""Offline contract checks for ui_agent.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from ui_agent import Agent

class UiAgentTests(unittest.TestCase):
    def test_contract(self):
        calls=[]
        def fake(a,p=None):
            calls.append(a)
            if a=="ui-current":return {"package":"test.app"}
            if a=="observe":return {"package":"test.app","snapshot":"abc","nodes":[{"id":"n1","text":"Open"}]}
            return {"performed":True}
        a=Agent("test.app",fake,lambda _:None)
        a.open();assert "ui-open" not in calls
        a.act("click",a.select("Open"));assert calls[-1]=="act"
        try:a.act("click","n1");assert False
        except RuntimeError:pass
        a.observe(True)
        a.act("click","n1",effect="delete");assert calls[-1]=="act"
        a.observe(True)
        a.act("tap_xy",effect="send",x=1,y=2);assert calls[-1]=="act"
        try:a.select("Missing");assert False
        except RuntimeError:pass

if __name__=="__main__":unittest.main()
