"""Offline checks for the generic peer-tab move."""
import sys,unittest
from pathlib import Path
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import semantic_tabs as peer

PKG="com.example"
GEOMETRY={"display_id":0,"window_bounds_verified":True,"window_bounds":[0,0,100,100],"display_size":[100,100]}
def frame(selected,window=1):
    nodes=[]
    for i,name in enumerate(("One","Two")):
        box=[i*50,80,i*50+50,100]
        nodes+=[{"id":"tab%d"%i,"class":"android.widget.LinearLayout","enabled":True,"clickable":True,"bounds":box,
                 "description":("Selected: " if name==selected else "Not selected: ")+name},
                {"id":"label%d"%i,"class":"android.widget.TextView","text":name,"bounds":box}]
    return {"package":PKG,"window":window,"geometry":GEOMETRY,"nodes":nodes}

class SemanticTabsTests(unittest.TestCase):
    def move(self,*after):
        after=list(after);clicks=[]
        class App:
            pkg=PKG
            def observe(self,_):
                if not clicks:return frame("One")
                return after.pop(0) if len(after)>1 else after[0]
            def act(self,action,node):clicks.append((action,node))
        app=App();clock=iter(i/4 for i in range(200))
        with patch.object(peer.rt.time,"sleep",lambda _:None),patch.object(peer.rt.time,"monotonic",lambda:next(clock)):
            return peer.move(app,peer.state(frame("One"),PKG),"Two"),clicks

    def test_a_tab_may_replace_its_window(self):
        self.assertEqual(self.move(frame("One"),frame("Two",2)),({"status":"PASS","actions":1},[("click","tab1")]))

    def test_the_click_is_not_repeated(self):
        with self.assertRaisesRegex(RuntimeError,"Peer destination unverified; no replay"):self.move(frame("One"))

if __name__=="__main__":unittest.main()
