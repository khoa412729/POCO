"""Shared private checkpoints, optional owner settings and independent file processing."""
import json,os,uuid,hashlib
from pathlib import Path
def atomic(path,d,*,create=False):
    path=Path(path)
    tmp=path.with_name(path.name+"."+uuid.uuid4().hex+".tmp")
    try:
        with os.fdopen(os.open(tmp,os.O_WRONLY | os.O_CREAT | os.O_EXCL,0o600),"w") as f:
            json.dump(d,f,ensure_ascii=False,indent=2)
            f.write("\n");f.flush();os.fsync(f.fileno())
        if create:
            # Private checkpoints and their temp files live on the same guest filesystem.
            os.link(tmp,path)
            tmp.unlink()
        else:
            os.replace(tmp,path)
        fd=os.open(path.parent,os.O_RDONLY)
        try:os.fsync(fd)
        finally:os.close(fd)
    finally:
        tmp.unlink(missing_ok=True)

def run_independent_pipeline(items,produce,consume,*,workers=1,on_error=None):
    """Overlap producer and consumer work; failures do not cancel independent items.
    Producer returns the payload for its consumer, or None if not ready.
    The caller owns persistent receipts, resume and verification semantics.
    """
    from concurrent.futures import ThreadPoolExecutor
    results=[];futures=[]
    def failed(stage,item,error):
        results.append({"item":item,"stage":stage,"error":str(error)})
        if on_error:on_error(stage,item,error)
    with ThreadPoolExecutor(max_workers=workers) as pool:
        for item in items:
            try:
                payload=produce(item)
                if payload is not None:futures.append((item,pool.submit(consume,item,payload)))
            except Exception as error:failed("produce",item,error)
        for item,future in futures:
            try:results.append({"item":item,"stage":"consume","result":future.result()})
            except Exception as error:failed("consume",item,error)
    return results

def owner_count(name,default=None):
    raw=os.environ.get("POCO_"+name)
    if raw is None:return default
    n=int(raw)
    if n<1:raise ValueError("Owner count must be positive")
    return n
def owner_duration(name,default):
    import math
    t=float(os.environ.get("POCO_"+name,default))
    if not math.isfinite(t) or t<=0:raise ValueError("Owner time must be positive and finite")
    return t

def owner_time(default=90):
    return default if default is None and "POCO_BUDGET_SECONDS" not in os.environ else owner_duration("BUDGET_SECONDS",default)
def count_ok(n,name):
    cap=owner_count(name)
    return n>=1 and (cap is None or n<=cap)

def digest(value):
    raw=json.dumps(value,sort_keys=True,ensure_ascii=False,separators=(",",":"))
    return hashlib.sha256(raw.encode()).hexdigest()

def create_checkpoint(folder, document):
    """An interrupted write cannot publish a partial checkpoint."""
    folder=Path(folder)
    folder.mkdir(mode=0o700,parents=True,exist_ok=True)
    path=folder/(document["id"]+".json")
    atomic(path,document,create=True)
    return document,path

def load_checkpoint(folder,identifier):
    import re
    if not isinstance(identifier,str) or not re.fullmatch("[0-9a-f]{32}",identifier):
        raise ValueError("Invalid checkpoint ID")
    path=Path(folder)/(identifier+".json")
    doc=json.loads(path.read_text())
    if doc.get("id")!=identifier:raise RuntimeError("Checkpoint identity mismatch")
    return doc,path
