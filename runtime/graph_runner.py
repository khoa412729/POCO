#!/usr/bin/env python3
"""Bounded read-only navigation graph. No state mutation, no blind replay."""
import ui_agent as u,json,time,sys,fcntl
from collections import deque
GRAPH=u.BASE/"recipes/settings-graph.json"
def settings_graph():
    return json.loads(GRAPH.read_text())
def has(f,labels):
    visible={n.get("text","") for n in f.get("nodes",[])}
    return all(x in visible for x in labels)
def target_node(f,label):
    nodes=f.get("nodes",[])
    hits=[n for n in nodes if n.get("text")==label and n.get("enabled",True)]
    if len(hits)!=1:raise RuntimeError("Target absent or ambiguous")
    n=hits[0]
    if n.get("clickable"):return n["id"]
    b=n["bounds"]
    candidates=[q for q in nodes if q.get("clickable") and q.get("enabled",True) and q["bounds"][0]<=b[0] and q["bounds"][1]<=b[1] and q["bounds"][2]>=b[2] and q["bounds"][3]>=b[3]]
    if len(candidates)!=1:raise RuntimeError("Container absent or ambiguous")
    return candidates[0]["id"]
def state_of(g,f):
    hits=[k for k,v in g["states"].items() if has(f,v)]
    if len(hits)>1:return None
    if g.get("package")=="com.android.settings" and f.get("package")==g["package"] and not hits:
        from semantic_explore import settings_home
        if settings_home(f):return "home"
    return hits[0] if len(hits)==1 else None
def route(g,start,goal):
    q=deque([(start,[])]);seen={start}
    while q:
        s,p=q.popleft()
        if s==goal:return p
        for e in g["edges"]:
            if e["from"]==s and e["to"] not in seen:
                seen.add(e["to"]);q.append((e["to"],p+[e]))
    raise RuntimeError("No verified route")
def settled(g,a,sleep,expected=None):
    prev=None
    for _ in range(16):
        f=a.observe(True);geo=f.get("geometry")
        state=state_of(g,f)
        if expected is not None and state is not None and state!=expected:raise RuntimeError("Navigation state changed")
        if geo is None:return f  # Legacy/mock frames; server still enforces native guards.
        size=geo.get("display_size",[]);b=geo.get("window_bounds",[]);r=geo.get("root_bounds",[])
        valid=u.window_geometry(geo) and len(r)==4
        if valid:
            valid=0<=b[0]<b[2]<=size[0] and 0<=b[1]<b[3]<=size[1] and b[0]<=r[0]<r[2]<=b[2] and b[1]<=r[1]<r[3]<=b[3]
        key=(f.get("window"),geo,state)
        if valid and key==prev and state is not None and (expected is None or state==expected):return f
        prev=key if valid else None;sleep(.2)
    if expected is None and state is None and valid:return f
    raise RuntimeError("Navigation geometry or state not stable")
def run(g,a,goal,sleep=time.sleep,*,source=None):
    if a.pkg!=g["package"] or goal not in g["states"]:raise ValueError("Invalid goal")
    if not getattr(a,"frame",None):a.open()
    f=settled(g,a,sleep,source);s=state_of(g,f)
    actions=[];refreshes=0;viewport_actions=0
    def result(status):
        return {"status":status,"state":s,"goal":goal,"actions":len(actions)+viewport_actions,"transitions":actions,"refreshes":refreshes}
    visited=set()
    while True:
        if s=="home" and g.get("package")=="com.android.settings" and not has(f,g["states"]["home"]):
            from semantic_explore import restore_settings_top
            n,f=restore_settings_top(a);viewport_actions+=n
            if state_of(g,f)!="home" or not has(f,g["states"]["home"]):return result("UNVERIFIED")
        if s==goal:return result("ALREADY_DONE" if not actions and not viewport_actions else "PASS")
        if s is None:return result("UNKNOWN_STATE")
        f=settled(g,a,sleep,s)
        if state_of(g,f)!=s:return result("STATE_CHANGED")
        if s in visited:return result("ROUTE_CYCLE")
        visited.add(s)
        e=route(g,s,goal)[0]
        for attempt in range(2):
            try:
                if e["action"]=="click":a.act("click",target_node(f,e["target"]))
                elif e["action"]=="back":a.act("back")
                else:raise ValueError("Unsupported action")
                break
            except RuntimeError as err:
                # This exact server error is a pre-action rejection, not an uncertain execution.
                if attempt or str(err) not in {"Node changed; observe again","Window geometry changed; observe again","Observation expired; observe again"}:raise
                refreshes+=1;f=settled(g,a,sleep,s)
                if state_of(g,f)!=s:return result("STATE_CHANGED")
        actions.append(s+"->"+e["to"])
        reached=False
        for i in range(6):
            sleep(.3);f=a.observe(True);observed=state_of(g,f)
            if observed==e["to"]:
                f=settled(g,a,sleep,observed);s=state_of(g,f);reached=s==observed;break
            if observed is not None and observed!=s:
                s=observed;return result("UNEXPECTED_TRANSITION")
        if not reached:s=state_of(g,f);return result("UNVERIFIED")
if __name__=="__main__":
    g=settings_graph()
    if len(sys.argv)!=2 or sys.argv[1] not in g["states"]:sys.exit("Use a state in "+", ".join(g["states"]))
    with open(u.BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        t=time.monotonic();out=run(g,u.Agent(g["package"]),sys.argv[1]);out["ms"]=round((time.monotonic()-t)*1000);print(json.dumps(out))
