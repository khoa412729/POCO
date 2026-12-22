"""Offline contract checks for recipe_runner.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from recipe_runner import run,target_node

class RecipeRunnerTests(unittest.TestCase):
    def test_contract(self):
        r={"package":"test.app","effect":"navigate","max_actions":1,"start_markers":["Start"],"goal_markers":["Done"],"target":"Start"}
        class Fake:
            pkg="test.app"
            def __init__(self,mode):self.mode=mode;self.actions=0
            def open(self):pass
            def observe(self,_):
                labels=["Done"] if self.mode=="done" or self.actions else ["Start"] if self.mode=="start" else ["Unknown"]
                return {"nodes":[{"id":"n1","text":x,"clickable":True} for x in labels]}
            def act(self,*args):self.actions+=1
        for mode,status,count in [("done","ALREADY_DONE",0),("start","PASS",1),("unknown","UNKNOWN_STATE",0)]:
            a=Fake(mode);assert run(r,a,lambda _:None)=={"status":status,"actions":count}
        try:target_node({"nodes":[]},"x");assert False
        except RuntimeError:pass

if __name__=="__main__":unittest.main()
