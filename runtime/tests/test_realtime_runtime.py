"""Offline contract checks for realtime_runtime.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import ui_agent as u
from realtime_runtime import observe_active_stream,observe_rate,perception_route,phrase_matches,production_status,scoped_label_anchor,stats,stream_signal,valid,visual_switch_tab

class RealtimeRuntimeTests(unittest.TestCase):
    def test_contract(self):
        FIXTURE="com.mobilemcp.pro"
        g={"window_bounds_verified":True,"display_id":0}
        f={"package":FIXTURE,"window":1,"geometry":g,"nodes":[{"text":"POCO_READY"},{"text":"POCO_TEST_BUTTON","id":"1","enabled":True,"clickable":True,"class":"android.widget.Button"}]}
        assert valid(f,FIXTURE,1)==f
        for bad in (dict(f,truncated=True),dict(f,sensitive_fields_omitted=True),dict(f,package="other.app"),dict(f,window=2),dict(f,geometry={})):
            try:valid(bad,FIXTURE,1);assert False
            except RuntimeError:pass
        assert stats([.01,.02,.03])["median_ms"]==20
        core={"protocol":1,"general_ui":True,"window_screenshot":True,
              "window_geometry":True,"verified_edit":True,"projection_benchmark":{"state":"IDLE"}}
        def status_for(override=None,pong=True):
            return production_status(lambda op:dict(core,**(override or {})) if op=="core" else {"pong":pong})
        assert status_for()["verified"] and not status_for()["production_streaming_verified"]
        assert not status_for({"projection_benchmark":{"state":"RUNNING"}})["verified"]
        assert not status_for({"projection_benchmark":{}})["verified"]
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
        m={"state":"RUNNING","frames":10,"changedPairs":8,"stablePairs":1,"scopeChecks":40,"elapsedMs":900,"actions":0,"savedFrames":0,"transmittedFrames":0}
        pc={"production_projection_revision":2,"production_projection":m}
        assert stream_signal(pc)["decision"]=="WAIT_FOR_SESSION_END" and not stream_signal(pc)["action_authorized"]
        assert stream_signal(dict(pc,production_projection=dict(m,state="DONE")))["historical"]
        assert not status_for(pc)["verified"] and status_for(pc)["live_projection"]
        assert status_for(dict(pc,production_projection=dict(m,state="DONE")))["verified"]
        assert not status_for(dict(pc,production_projection={"state":"UNKNOWN"}))["verified"]
        for bad in (dict(m,actions=1),dict(m,transmittedFrames=1),dict(m,frames=99),dict(m,state="UNKNOWN"),dict(m,frames=True)):
            try:stream_signal(dict(pc,production_projection=bad));assert False
            except RuntimeError:pass
        try:observe_active_stream(lambda op:dict(pc,production_projection=dict(m,state="DONE")));assert False
        except RuntimeError:pass
        import unittest.mock as um
        ticks=[0]
        def tick():return ticks[0]
        def pause(s):ticks[0]+=s
        def advance(op):
            count=int(ticks[0]*10)
            return dict(pc,production_projection=dict(m,frames=10+count,changedPairs=8+count,elapsedMs=900+int(ticks[0]*1000)))
        with um.patch("realtime_runtime.now",tick),um.patch("time.sleep",pause):
            result=observe_active_stream(advance,1);assert result["new_frames"]>=9 and not result["action_authorized"]
        try:visual_switch_tab(None,"other.app","A","A");assert False
        except ValueError:pass
        pf={"geometry":geo,"nodes":[{"class":"android.view.SurfaceView"}]}
        assert perception_route(pf,"auto")=="visual"
        assert perception_route(dict(pf,nodes=[{"clickable":True}]),"auto")=="semantic"
        assert perception_route(pf,"semantic")=="semantic"
        try:perception_route(dict(pf,truncated=True),"auto");assert False
        except RuntimeError:pass

if __name__=="__main__":unittest.main()
