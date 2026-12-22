"""Offline contract checks for universal_runtime.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from universal_runtime import RESTORED_CHILDREN,restore_parent,reviewed_child

class UniversalRuntimeTests(unittest.TestCase):
    def test_contract(self):
        p="com.android.settings";q="com.miui.securitycenter";vid,label,_,_=RESTORED_CHILDREN[(p,q)]
        f={"package":q,"geometry":{"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,100,200],"display_size":[100,200]},"nodes":[{"view_id":vid,"text":label}]}
        assert reviewed_child(f,p,q)
        for bad in ({**f,"truncated":True},{**f,"sensitive_fields_omitted":True},{**f,"package":"other.app"},{**f,"nodes":f["nodes"]*2},{**f,"nodes":f["nodes"]+[{"editable":True}]},{**f,"nodes":[{"view_id":vid,"text":"Other page"}]}):assert not reviewed_child(bad,p,q)
        assert not reviewed_child(f,"other.app",q)
        def no_call(*a,**k):raise AssertionError("Unexpected dispatch")
        try:restore_parent(p,no_call,"other.app");assert False
        except RuntimeError:pass

if __name__=="__main__":unittest.main()
