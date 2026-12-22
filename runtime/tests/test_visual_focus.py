"""Offline contract checks for visual_focus.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from visual_focus import mapping,roi_for,unique

class VisualFocusTests(unittest.TestCase):
    def test_contract(self):
        f={"geometry":{"window_bounds_verified":True,"display_id":0,"window_bounds":[100,200,500,800]}}
        d={"coordinate_mapping_verified":True,"image_bounds_screen":[100,200,500,800],"width":400,"height":600}
        assert mapping(f,d)==[100,200,500,800]
        assert roi_for([200,350,400,650],[100,200,500,800])==(.25,.25,.75,.75)
        for bad in ({**d,"coordinate_mapping_verified":False},{**d,"width":399}):
            try:mapping(f,bad);assert False
            except RuntimeError:pass
        try:roi_for([0,0,100,200],[100,200,500,800]);assert False
        except RuntimeError:pass
        try:unique({"nodes":[{},{}]},lambda n:True);assert False
        except RuntimeError:pass

if __name__=="__main__":unittest.main()
