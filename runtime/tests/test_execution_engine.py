"""Offline contract checks for execution_engine.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from execution_engine import SEARCH,dismiss_reviewed_overlay,invoke,selector,settings_goals,xiaomi_ad_overlay

class ExecutionEngineTests(unittest.TestCase):
    def test_contract(self):
        assert selector("google_files",{"editable":True,"showing_hint":True,"view_id":SEARCH["google_files"][0]+":id/search_bar"})
        assert not selector("chrome",{"editable":True,"view_id":SEARCH["chrome"][1]})
        assert not selector("filemanager_plus",{"clickable":True,"view_id":"wrong"})
        assert {"settings.home","settings.wifi","settings.bluetooth"}<=settings_goals()
        try:invoke(None,"settings.missing");assert False
        except ValueError:pass
        pkg=SEARCH["xiaomi_files"][0]
        frame={"package":pkg,"geometry":{"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,100,200],"display_size":[100,200]},"nodes":[{"view_id":pkg+":id/columbus_privacy_ad_os","text":"QC"},{"view_id":"__mimg","class":"android.widget.ImageButton"}]}
        assert xiaomi_ad_overlay(frame)
        for bad in ({**frame,"truncated":True},{**frame,"sensitive_fields_omitted":True},{**frame,"package":"other.app"},{**frame,"nodes":frame["nodes"]+[{"editable":True}]},{**frame,"nodes":frame["nodes"][:1]}):assert not xiaomi_ad_overlay(bad)
        frame["window"]=7
        dest={**frame,"window":8,"nodes":[{"view_id":"android:id/input","editable":True,"focused":True,"showing_hint":True}]}
        class FakeOverlay:
            def __init__(self):self.pkg=pkg;self.actions=[]
            def act(self,action):self.actions.append(action)
        def settle(a,include_text,predicate):
            z=dest if a.actions else frame
            if not predicate(z):raise RuntimeError("State not verified")
            return z
        ready=lambda z:len(z["nodes"])==1 and z["nodes"][0].get("view_id")=="android:id/input"
        a=FakeOverlay();assert dismiss_reviewed_overlay(a,frame,xiaomi_ad_overlay,ready,settle)==(dest,1) and a.actions==["back"]
        a=FakeOverlay()
        try:dismiss_reviewed_overlay(a,{**frame,"truncated":True},xiaomi_ad_overlay,ready,settle);assert False
        except RuntimeError:assert not a.actions
        a=FakeOverlay()
        try:dismiss_reviewed_overlay(a,frame,xiaomi_ad_overlay,lambda z:False,settle);assert False
        except RuntimeError:assert a.actions==["back"]
        a=FakeOverlay()
        def changed(a,include_text,predicate):raise RuntimeError("State changed")
        try:dismiss_reviewed_overlay(a,frame,xiaomi_ad_overlay,ready,changed);assert False
        except RuntimeError:assert not a.actions

if __name__=="__main__":unittest.main()
