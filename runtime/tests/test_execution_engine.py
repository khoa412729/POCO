"""Offline contract checks for execution_engine.py."""
import sys,unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import execution_engine as ex
from execution_engine import SEARCH,invoke,selector,settings_goals

class ExecutionEngineTests(unittest.TestCase):
    def test_contract(self):
        assert selector("google_files",{"editable":True,"showing_hint":True,"view_id":SEARCH["google_files"][0]+":id/search_bar"})
        assert not selector("google_files",{"editable":True,"view_id":SEARCH["google_files"][1]})
        assert not selector("filemanager_plus",{"clickable":True,"view_id":"wrong"})
        assert {"settings.home","settings.wifi","settings.bluetooth"}<=settings_goals()
        try:invoke(None,"settings.missing");assert False
        except ValueError:pass

    def search(self,name,frames):
        """Open a search editor on scripted frames; return the action count and the controls used."""
        pkg,resource=SEARCH[name];used=[];frames=iter(frames)
        def click(a,match):used.append(next(n for n in a.frame["nodes"] if match(n)))
        def stable(a):a.frame={"package":pkg,"nodes":next(frames)};return a.frame
        with patch.object(ex.rt,"open_app",lambda p,c:SimpleNamespace(pkg=p)),patch.object(ex.rt,"settled_content",stable),\
             patch.object(ex,"navigate_control",click),patch.object(ex.vf,"get_editor",lambda a:SimpleNamespace(view_id=resource)):
            editor,actions=ex.search_editor(None,name)
        self.assertEqual(editor.view_id,resource)
        return actions,[n.get("view_id") for n in used]

    def test_a_refused_click_is_tried_once_more(self):
        row={"id":"1","text":"Downloads","clickable":True};match=lambda n:n.get("text")=="Downloads"
        def run(*answers):
            answers=list(answers);log=[]
            def act(action,node):
                log.append(action);answer=answers.pop(0)
                if answer:raise RuntimeError(answer)
            frame={"window":1,"nodes":[row]}
            with patch.object(ex.rt,"settled_content",lambda a:frame),patch.object(ex.rt,"geometry_valid",lambda f:True),\
                 patch.object(ex.vf,"guarded_tap",lambda a,m:log.append("visual tap")):
                try:ex.navigate_control(SimpleNamespace(act=act),match)
                except RuntimeError as e:log.append(str(e))
            return log
        self.assertEqual(run("Node changed",None),["click","click"])
        self.assertEqual(run("Android rejected action"),["click","visual tap"])
        self.assertEqual(run("Node changed","Node changed"),["click","click","Node changed"])
        # An unknown outcome is never repeated.
        self.assertEqual(run("Timeout"),["click","Timeout"])

    def test_search_routes(self):
        pkg,resource=SEARCH["filemanager_plus"]
        home=[{"text":"Downloads","view_id":pkg+":id/name"}]
        folder=[{"text":"Downloads","view_id":pkg+":id/title"},{"clickable":True,"view_id":pkg+":id/menu_search"}]
        editor={"editable":True,"focused":True,"showing_hint":True,"view_id":resource}
        self.assertEqual(self.search("filemanager_plus",[home,folder]),(2,[pkg+":id/name",pkg+":id/menu_search"]))
        self.assertEqual(self.search("filemanager_plus",[folder]),(1,[pkg+":id/menu_search"]))
        self.assertEqual(self.search("filemanager_plus",[[editor]]),(0,[]))
        with self.assertRaisesRegex(RuntimeError,"nonempty editor"):
            self.search("filemanager_plus",[[dict(editor,text="draft",showing_hint=False)]])
        pkg,_=SEARCH["google_files"]
        bar={"editable":True,"showing_hint":True,"view_id":pkg+":id/search_bar"}
        for landing in (bar,dict(bar,focused=True)):
            self.assertEqual(self.search("google_files",[[landing]]),(1,[pkg+":id/search_bar"]))

if __name__=="__main__":unittest.main()
