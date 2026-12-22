"""Offline contract checks for goal_runtime.py."""
import sys,unittest
from pathlib import Path
import os
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from goal_runtime import plan,state_of

class GoalRuntimeTests(unittest.TestCase):
    def test_contract(self):
        assert plan("Mở ảnh; rồi mở bộ sưu tập".replace("; rồi"," rồi"))==["gallery.photos","gallery.collections"]
        assert plan("Mở máy tính sau đó mở chuyển đổi đơn vị")==["calculator.standard","calculator.conversion"]
        for t in ("xóa tệp","mở ảnh; gửi tin","mở ảnh;"):
            try:plan(t);assert False
            except ValueError:pass
        if os.environ.get("POCO_MAX_GOALS") is None:
            assert len(plan("; ".join(["mở ảnh"]*13)))==13
        def f(selected):
            return {"package":"com.miui.gallery","nodes":[{"description":"Ảnh","clickable":True,"selected":"photos" in selected},{"description":"Bộ sưu tập","clickable":True,"selected":"collections" in selected}]}
        assert state_of("gallery",f(["photos"]))=="photos"
        assert state_of("gallery",f(["photos","collections"])) is None
        assert state_of("gallery",f(["collections"])) is None
        assert state_of("gallery",{**f(["photos"]),"package":"other.app"}) is None

if __name__=="__main__":unittest.main()
