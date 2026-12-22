#!/usr/bin/env python3
"""Bounded read-only navigation graph. No state mutation, no blind replay."""
import ui_agent as u,universal_runtime as rt,json,time,sys,fcntl
from collections import deque
GRAPH=u.BASE/"recipes/settings-graph.json"
def settings_graph():
    return json.loads(GRAPH.read_text())
def has(f,labels):
    visible={n.get("text","") for n in f.get("nodes",[])}
    # "A|B": either label shows this page.
    return all(any(y in visible for y in x.split("|")) for x in labels)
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
        from semantic_explore import settings_about,settings_home
        if settings_home(f):return "home"
        if settings_about(f):return "about"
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
UNKNOWN_PAGE="No known navigation state"
MAX_BACK=5
def settled(g,a,expected=None,timeout=7):
    def known(f):
        state=state_of(g,f)
        if expected is not None and state not in (None,expected):raise RuntimeError("Navigation state changed")
        return state is not None
    return rt.settled_window(a,True,known,key=lambda f:(rt.window_key(f),state_of(g,f)),hold=0,timeout=timeout,error=UNKNOWN_PAGE)
def run(g,a,goal,sleep=time.sleep,*,source=None):
    if a.pkg!=g["package"] or goal not in g["states"]:raise ValueError("Invalid goal")
    if not getattr(a,"frame",None):a.open()
    actions=[];refreshes=0;viewport_actions=0
    while True:
        try:f=settled(g,a,source,4);break
        except RuntimeError as err:
            # The app was left on a page this map does not have. Go back, page by page.
            if str(err)!=UNKNOWN_PAGE or viewport_actions==MAX_BACK:raise
            viewport_actions+=1
            if getattr(a,"frame",None):a.act("back");sleep(.4)
            a.open()
    s=state_of(g,f)
    def result(status):
        return {"status":status,"state":s,"goal":goal,"actions":len(actions)+viewport_actions,"transitions":actions,"refreshes":refreshes}
    visited=set()
    while True:
        if s=="home" and g.get("package")=="com.android.settings" and not has(f,g["states"]["home"]):
            from semantic_explore import restore_settings_top
            n,f=restore_settings_top(a);viewport_actions+=n
            if state_of(g,f)!="home" or not has(f,g["states"]["home"]):return result("UNVERIFIED")
        if s==goal:return result("ALREADY_DONE" if not actions and not viewport_actions else "PASS")
        f=settled(g,a,s)
        if state_of(g,f)!=s:return result("STATE_CHANGED")
        if s in visited:return result("ROUTE_CYCLE")
        visited.add(s)
        e=route(g,s,goal)[0]
        if s=="home" and g.get("package")=="com.android.settings" and e["action"]=="click" and not has(f,[e["target"]]):
            from semantic_explore import explore
            found=explore(a.call,a.pkg,e["target"],"forward");viewport_actions+=found["actions"]
            if not found["matched"]:return result("TARGET_NOT_FOUND")
            f=settled(g,a,s)
        for attempt in range(2):
            try:
                if e["action"]=="click":a.act("click",target_node(f,e["target"]))
                elif e["action"]=="back":a.act("back")
                else:raise ValueError("Unsupported action")
                break
            except RuntimeError as err:
                # These codes are a pre-action rejection, not an uncertain execution.
                if attempt or u.failure_code(err) not in u.STALE_TARGET:raise
                refreshes+=1;f=settled(g,a,s)
                if state_of(g,f)!=s:return result("STATE_CHANGED")
        actions.append(s+"->"+e["to"])
        reached=False
        for i in range(6):
            sleep(.3);f=a.observe(True);observed=state_of(g,f)
            if observed==e["to"]:
                f=settled(g,a,observed);s=state_of(g,f);reached=s==observed;break
            if observed is not None and observed!=s:
                s=observed;return result("UNEXPECTED_TRANSITION")
        if not reached:s=state_of(g,f);return result("UNVERIFIED")
if __name__=="__main__":
    g=settings_graph()
    if len(sys.argv)!=2 or sys.argv[1] not in g["states"]:sys.exit("Use a state in "+", ".join(g["states"]))
    with open(u.BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        t=time.monotonic();out=run(g,u.Agent(g["package"]),sys.argv[1]);out["ms"]=round((time.monotonic()-t)*1000);print(json.dumps(out))
