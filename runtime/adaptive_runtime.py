"""Stable observations and verified navigation. No destructive actions."""
import time,json
class OrderedPageSearch:
    """Semantic scroll planning for an ordered collection, independent of UI backend.
    Supply recognized catalog anchors; do not use animated full-frame hashes as page identity.
    """
    def __init__(self,target,*,direction=1,min_anchors=3):
        self.target=target;self.direction=direction;self.min_anchors=min_anchors
        self.previous=();self.repeats=0;self.visited=set()
    def next(self,labels,frame_key=None):
        page=tuple(sorted(set(labels)))
        self.repeats=self.repeats+1 if page and page==self.previous else 0
        self.previous=page;desired=self.direction
        inside=len(page)>=self.min_anchors and page[0]<=self.target<=page[-1]
        if len(page)>=self.min_anchors:
            if self.target<page[0]:desired=-1
            elif self.target>page[-1]:desired=1
        if self.repeats>=2:desired=-self.direction;self.repeats=0
        self.direction=desired
        key=(page,desired) if len(page)>=self.min_anchors else (frame_key,desired)
        if key in self.visited:inside=True
        self.visited.add(key)
        return {"page":page,"direction":desired,"small_step":inside,"target_visible":self.target in page}

def wait_transition(observe,destination,*,timeout,source=None,retry=None,retry_after=8,recovery_time=12,sleep=time.sleep,clock=time.monotonic):
    """Observe before retrying a caller-designated repeatable navigation action.
    No retry is inferred for an arbitrary action; destination is checked first.
    """
    end=clock()+timeout;retry_at=clock()+retry_after;retried=False;last=None
    while clock()<end:
        last=observe()
        if destination(last):return last
        if retry is not None and not retried and clock()>=retry_at and source is not None and source(last):
            retry(last);retried=True;end=max(end,clock()+recovery_time)
        sleep(.2)
    return None

def key(f):
    g=f.get("geometry",{})
    return (f["window"],json.dumps(g,sort_keys=True),tuple((n.get("class"),tuple(n.get("bounds",[])),n.get("text"),n.get("description")) for n in f["nodes"] if n.get("clickable")))
def stable(a,attempts=10):
    prev=None
    for _ in range(attempts):
        f=a.observe(True); k=key(f)
        if k==prev:return f
        prev=k;time.sleep(.2)
    raise RuntimeError("Window not stable")
