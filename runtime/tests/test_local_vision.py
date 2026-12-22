"""Offline contract checks for local_vision.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from local_vision import compare,decode

class LocalVisionTests(unittest.TestCase):
    def test_contract(self):
        p=(4,4,bytes([0]*48));q=(4,4,bytes([255]*48))
        assert compare(p,p)["stable"]
        assert not compare(p,q)["stable"]
        assert compare(p,q,(0,0,.5,.5))["pixels"]==4
        assert not compare(p,(2,2,bytes(12)))["same_geometry"]
        try:decode(b"bad");assert False
        except ValueError:pass

if __name__=="__main__":unittest.main()
