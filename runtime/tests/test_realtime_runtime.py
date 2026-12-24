"""Offline contract checks for realtime_runtime.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from realtime_runtime import observe_rate,perception_route,phrase_matches,production_status,scoped_label_anchor,stats,valid,visual_switch_tab

class RealtimeRuntimeTests(unittest.TestCase):
    def test_contract(self):
        FIXTURE="com.mobilemcp.pro"
        g={"window_bounds_verified":True,"display_id":0}
        f={"package":FIXTURE,"window":1,"geometry":g,"nodes":[{"text":"POCO_READY"},{"text":"POCO_TEST_BUTTON","id":"1","enabled":True,"clickable":True,"class":"android.widget.Button"}]}
        assert valid(f,FIXTURE,1)==f
        for bad in (dict(f,package="other.app"),dict(f,window=2),dict(f,geometry={})):
            try:valid(bad,FIXTURE,1);assert False
            except RuntimeError:pass
        assert stats([.01,.02,.03])["median_ms"]==20
        core={"protocol":1,"general_ui":True,"window_screenshot":True,
              "window_geometry":True,"verified_edit":True}
        def status_for(override=None,pong=True):
            return production_status(lambda op:dict(core,**(override or {})) if op=="core" else {"pong":pong})
        assert status_for()["verified"] and set(status_for()["checks"])=={"protocol","ping","general_ui","window_screenshot","window_geometry","verified_edit"}
        assert not status_for(pong=False)["verified"]
        assert not status_for({"window_geometry":False})["verified"]
        w1={"text":"Mạng","confidence":95,"bounds":[10,10,50,30],"line":[1,1,1,1],"position":1}
        w2={"text":"di","confidence":90,"bounds":[55,10,72,30],"line":[1,1,1,1],"position":2}
        w3={"text":"động","confidence":88,"bounds":[77,10,120,30],"line":[1,1,1,1],"position":3}
        ws=[w1,w2,w3]
        assert phrase_matches(ws,"Mạng di động",200,100)==[{"bounds":[10,10,120,30],"confidence":88}]
        assert not phrase_matches([w1,w3],"Mạng động",200,100)
        assert not phrase_matches([w1,dict(w2,line=[1,1,1,2]),w3],"Mạng di động",200,100)
        assert not phrase_matches([w1,dict(w2,confidence=69),w3],"Mạng di động",200,100)
        assert len(phrase_matches(ws+[dict(w,line=[1,1,1,2]) for w in ws],"Mạng di động",200,100))==2
        assert not phrase_matches([w1,dict(w2,bounds=[150,10,166,30])],"Mạng di",200,100)
        for seconds in (0,-1,float("inf"),float("nan"),True):
            try:observe_rate(None,FIXTURE,seconds,True);assert False
            except ValueError:pass
        geo={"window_bounds_verified":True,"display_id":0,"display_size":[100,100],"window_bounds":[0,0,100,100],"root_bounds":[0,0,100,100]}
        f={"geometry":geo,"nodes":[{"view_id":"test.app:id/word","class":"TextView","text":"brand name","bounds":[10,10,80,30]},{"view_id":"test.app:id/word","class":"TextView","text":"another","bounds":[10,40,80,60]}]}
        assert scoped_label_anchor(f,"test.app:id/word","brand name")==("TextView","test.app:id/word",(10,10,80,30))
        for bad in (dict(f,nodes=f["nodes"]+[f["nodes"][0]]),dict(f,nodes=[dict(f["nodes"][0],editable=True)]),dict(f,nodes=[dict(f["nodes"][0],bounds=[10,10,120,30])])):
            try:scoped_label_anchor(bad,"test.app:id/word","brand name");assert False
            except RuntimeError:pass
        try:visual_switch_tab(None,"other.app","A","A");assert False
        except ValueError:pass
        pf={"geometry":geo,"nodes":[{"class":"android.view.SurfaceView"}]}
        assert perception_route(pf,"auto")=="visual"
        assert perception_route(dict(pf,nodes=[{"clickable":True}]),"auto")=="semantic"
        assert perception_route(pf,"semantic")=="semantic"

if __name__=="__main__":unittest.main()
