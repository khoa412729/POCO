import unittest
from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import universal_runtime as rt
from unittest.mock import patch
class LearnedWorkflow(unittest.TestCase):
 def test_transient_observation(self):
  class A:
   n=0
   def observe(self,include_text):
    self.n+=1
    if self.n==1:raise rt.CommandError({"error":"Requested window unavailable"})
    return {"window":1,"geometry":{"display_id":0,"window_bounds_verified":True,"window_bounds":[0,0,10,10],"display_size":[10,10]},"nodes":[{"id":"x"}]}
  a=A()
  self.assertEqual(rt.settled_window(a,True)["window"],1)
  self.assertGreaterEqual(a.n,3)
 def test_content_key_waits_for_controls_that_still_move(self):
  geometry={"display_id":0,"window_bounds_verified":True,"window_bounds":[0,0,10,10],"display_size":[10,10]}
  class A:
   def __init__(self):self.tops=[4,2,0,0,0]
   def observe(self,_):return {"window":1,"geometry":geometry,"nodes":[{"clickable":True,"bounds":[0,self.tops.pop(0),9,9]}]}
  with patch.object(rt.time,"sleep",lambda _:None):
   a=A();self.assertEqual((rt.settled_content(a)["nodes"][0]["bounds"][1],a.tops),(0,[0]))
   # The window alone looks settled at the second frame, while the control still moves.
   a=A();self.assertEqual(rt.settled_window(a,hold=0)["nodes"][0]["bounds"][1],2)
   a=A()
   with self.assertRaisesRegex(RuntimeError,"^gone$"):rt.settled_window(a,predicate=lambda f:False,timeout=0,error="gone")
 def test_unrelated_error_not_replayed(self):
  class A:
   def observe(self,_):raise rt.CommandError({"error":"Node changed"})
  with self.assertRaisesRegex(rt.CommandError,"Node changed"):rt.settled_window(A())
if __name__=="__main__":unittest.main()
