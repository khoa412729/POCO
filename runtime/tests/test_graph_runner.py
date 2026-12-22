"""Offline contract checks for graph_runner.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from unittest.mock import patch
import graph_runner as gr
from graph_runner import has,run,target_node
GEOMETRY={"display_id":0,"window_bounds_verified":True,"window_bounds":[0,0,100,100],"display_size":[100,100]}

class GraphRunnerTests(unittest.TestCase):
    def test_contract(self):
        g={"package":"test.app","states":{"a":["A"],"b":["B"],"c":["C"]},"edges":[{"from":"a","to":"b","action":"click","target":"A"},{"from":"b","to":"c","action":"back"}]}
        class Fake:
            pkg="test.app"
            def __init__(self,s,mode="normal"):self.s=s;self.mode=mode;self.calls=0
            def open(self):pass
            def observe(self,_):return {"window":1,"geometry":GEOMETRY,"nodes":[{"id":"1","text":self.s.upper(),"clickable":True}]}
            def act(self,*args):
                self.calls+=1
                if self.mode=="stale" and self.calls==1:raise RuntimeError("Node changed")
                if self.mode=="timeout":raise RuntimeError("Timeout")
                self.s={"a":"b","b":"c"}[self.s]
        for start,count in [("a",2),("b",1),("c",0)]:
            a=Fake(start);out=run(g,a,"c",lambda _:None);assert out["actions"]==count and out["status"] in {"PASS","ALREADY_DONE"}
        clock=iter(range(100))
        with patch.object(gr.rt.time,"monotonic",lambda:next(clock)),patch.object(gr.rt.time,"sleep",lambda _:None):
            with self.assertRaisesRegex(RuntimeError,"No known navigation state"):run(g,Fake("x"),"c")
        a=Fake("a","stale");assert run(g,a,"c",lambda _:None)["refreshes"]==1
        a=Fake("a","timeout")
        try:run(g,a,"c",lambda _:None);assert False
        except RuntimeError:assert a.calls==1

    def test_settings_scrolls_to_a_row_below_the_fold(self):
        g=gr.settings_graph();P=g["package"]
        def row(text,**more):return dict({"id":text,"text":text,"clickable":True},**more)
        title=row("Cài đặt",view_id=P+":id/action_bar_title")
        class Fake:
            pkg=P;call=None;page="home";scrolled=False
            def open(self):pass
            def observe(self,_):
                rows={"home":[title,row("Giới thiệu điện thoại"),row("Wi-Fi")]+([row("Bluetooth")] if self.scrolled else []),
                      "bluetooth":[row(x) for x in g["states"]["bluetooth"]],
                      "about":[{"id":"card","view_id":P+":id/version_card_click_view","clickable":True}]}[self.page]
                return {"package":P,"window":1,"geometry":GEOMETRY,"nodes":rows}
            def act(self,action,node=None):self.page={"Bluetooth":"bluetooth","Giới thiệu điện thoại":"about"}[node]
        import semantic_explore as se
        def explore(call,pkg,label,direction):
            a.scrolled=True;return {"matched":True,"actions":1}
        a=Fake()
        with patch.object(se,"explore",explore):out=run(g,a,"bluetooth",lambda _:None)
        self.assertEqual((out["status"],out["actions"]),("PASS",2))
        # On a wide display the About page has no labels, only its version card.
        a=Fake();self.assertEqual(run(g,a,"about",lambda _:None)["status"],"PASS")
        a=Fake()
        with patch.object(se,"explore",lambda *_:{"matched":False,"actions":3}):out=run(g,a,"bluetooth",lambda _:None)
        self.assertEqual((out["status"],a.page),("TARGET_NOT_FOUND","home"))

    def test_label_target_uses_its_single_clickable_container(self):
        label={"text":"Wi-Fi","bounds":[10,10,40,20]}
        row={"id":"row","clickable":True,"bounds":[0,0,80,50]}
        self.assertTrue(has({"nodes":[label]},["Wi-Fi"]))
        self.assertFalse(has({"nodes":[label]},["Wi-Fi","Bluetooth"]))
        self.assertEqual(target_node({"nodes":[label,row]},"Wi-Fi"),"row")
        self.assertEqual(target_node({"nodes":[dict(label,id="n",clickable=True)]},"Wi-Fi"),"n")
        for nodes in ([],[label],[label,label,row],[label,row,dict(row,id="other")]):
            with self.assertRaises(RuntimeError):target_node({"nodes":nodes},"Wi-Fi")

if __name__=="__main__":unittest.main()
