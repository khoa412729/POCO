"""Offline contract checks for graph_learning.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import graph_runner as gr
from graph_learning import GRAPH,commit,extend

class GraphLearningTests(unittest.TestCase):
    def test_contract(self):
        g={"states":{"home":["H"]},"edges":[]}
        q=extend(g,"new",["A","B"],"home","Open")
        assert len(q["edges"])==2 and len(g["edges"])==0
        assert gr.state_of(q,{"nodes":[{"text":"A"},{"text":"B"}]})=="new"
        assert gr.state_of(q,{"nodes":[{"text":"A"}]}) is None
        try:extend(g,"home",["A","B"],"home","Open");assert False
        except ValueError:pass
        try:commit(GRAPH,g,q,{"status":"FAIL"});assert False
        except ValueError:pass

if __name__=="__main__":unittest.main()
