"""Offline contract checks for exploration_runtime.py."""
import sys,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import autonomous_runtime as ar
from exploration_runtime import BASE,PKG,PREFIX,new,recover,state,validate

class ExplorationRuntimeTests(unittest.TestCase):
    def test_contract(self):
        import tempfile
        base={"package":PKG,"nodes":[{"text":"Độ dài","view_id":PREFIX+"action_bar_title"},{"view_id":PREFIX+"lyt_unit","clickable":True},{"view_id":PREFIX+"lyt_unit","clickable":True}]}
        assert state(base)=="length"
        assert state({**base,"package":"other"}) is None
        assert state({**base,"truncated":True}) is None
        assert state({**base,"nodes":base["nodes"][:2]}) is None
        try:new(["send"]);assert False
        except RuntimeError:pass
        with tempfile.TemporaryDirectory(dir=BASE) as folder:
            from pathlib import Path
            p=Path(folder)/"test.json"
            d=new(["length","menu"]);d["state"]="IN_FLIGHT";d["active"]="length";ar.atomic(p,d)
            try:recover(d,p,lambda:"area");assert False
            except RuntimeError:assert d["next"]==0
            recover(d,p,lambda:"length");assert d["next"]==1 and d["results"][0]["actions"]==0
            try:recover(d,p,lambda:"length");assert False
            except RuntimeError:pass
            d["plan"][1]="time"
            try:validate(d);assert False
            except RuntimeError:pass

if __name__=="__main__":unittest.main()
