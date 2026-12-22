"""Offline contract checks for vision_agent.py."""
import sys,unittest
from pathlib import Path
import base64
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from vision_agent import capture

class VisionAgentTests(unittest.TestCase):
    def test_contract(self):
        g={"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,100,200],"display_size":[100,200]}
        class CaptureMock:
            def __init__(self,error,changed=False):self.error=error;self.changed=changed;self.shots=0
            def __call__(self,action,p):
                if action=="observe":return {"package":"test.app","snapshot":"s","window":2 if self.changed and self.shots else 1,"geometry":g}
                self.shots+=1
                if self.shots==1:raise RuntimeError(self.error)
                return {"image":base64.b64encode(b"\xff\xd8x").decode()}
        c=CaptureMock("Window screenshot unavailable (code 1)");assert capture("test.app",c,lambda _:None)[2]==b"\xff\xd8x" and c.shots==2
        c=CaptureMock("Screenshot timeout");assert capture("test.app",c,lambda _:None)[2]==b"\xff\xd8x" and c.shots==2
        for c in (CaptureMock("Screenshot timeout",True),CaptureMock("Window screenshot unavailable (code 6)"),CaptureMock("Transport timeout; outcome uncertain"),CaptureMock("Window screenshot unavailable (code 1)",True)):
            try:capture("test.app",c,lambda _:None);assert False
            except RuntimeError:assert c.shots==1

if __name__=="__main__":unittest.main()
