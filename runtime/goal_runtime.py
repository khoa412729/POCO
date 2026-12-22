"""Bounded goal planning and verified reversible tab exploration; no arbitrary UI actions."""
import sys,json,time,fcntl,unicodedata,re
import ui_agent as u,universal_runtime as rt,adaptive_runtime as ad,execution_engine as ex,autonomous_runtime as ar
BASE=u.BASE
TABS={
 "gallery":("com.miui.gallery",{"photos":"Ảnh","collections":"Bộ sưu tập"}),
 "calculator":("com.miui.calculator",{"standard":"Máy tính","conversion":"Chuyển đổi"})
}
ALIASES={
 "mở ảnh":"gallery.photos","mở bộ sưu tập":"gallery.collections",
 "mở máy tính":"calculator.standard","mở chuyển đổi đơn vị":"calculator.conversion",
 "mở giới thiệu điện thoại":"settings.about","mở wifi":"settings.wifi",
 "mở bluetooth":"settings.bluetooth","mở cài đặt":"settings.home",
}
GOALS=set(ALIASES.values())
def norm(s):return " ".join(unicodedata.normalize("NFC",s).casefold().split())
within_owner_count=ar.count_ok
def plan(text):
    if not isinstance(text,str) or not within_owner_count(len(text),"MAX_GOAL_CHARS"):raise ValueError("Invalid request")
    parts=re.split(r"\s*(?:;|\brồi\b|\bsau đó\b)\s*",norm(text))
    if not within_owner_count(len(parts),"MAX_GOALS"):raise ValueError("Plan exceeds budget")
    # All clauses must be recognized before any action.
    if any(p not in ALIASES for p in parts):raise ValueError("Unsupported or ambiguous goal; no execution")
    return [ALIASES[p] for p in parts]
def tab_target(group,label,n):
    if group=="gallery":return n.get("description")==label and n.get("clickable") and not n.get("view_id")
    return n.get("text")==label and not n.get("view_id")
def state_of(group,f):
    pkg,tabs=TABS[group]
    if f.get("package")!=pkg or f.get("sensitive_fields_omitted") or f.get("truncated"):return None
    selected=[]
    for state,label in tabs.items():
        hits=[n for n in f["nodes"] if tab_target(group,label,n)]
        if len(hits)!=1:return None
        if hits[0].get("selected"):selected.append(state)
    if len(selected)!=1:return None
    state=selected[0];labels={n.get("text") for n in f["nodes"]}
    if group=="gallery" and state=="collections" and not {"Album","Camera","Tất cả ảnh"}<=labels:return None
    if group=="calculator" and state=="conversion" and not {"Độ dài","Diện tích","Thời gian"}<=labels:return None
    if group=="calculator" and state=="standard" and not {"0","1","2"}<=labels:return None
    return state
def move(a,group,goal):
    f=ad.stable(a);source=state_of(group,f)
    if source is None:raise RuntimeError("Unknown screen; no navigation")
    if source==goal:return {"status":"ALREADY_DONE","from":source,"to":goal,"actions":0}
    label=TABS[group][1][goal]
    # Only public tab controls. Never select an album item, file, conversion value or ad.
    ex.navigate_control(a,lambda n:tab_target(group,label,n))
    for _ in range(8):
        time.sleep(.2);f=a.observe(True)
        if state_of(group,f)==goal:return {"status":"PASS","from":source,"to":goal,"actions":1}
    raise RuntimeError("Tab destination not verified")
def tab_goal(c,goal):
    group,state=goal.split(".",1);pkg,_=TABS[group]
    a=rt.open_app(pkg,c);current=state_of(group,ad.stable(a))
    if current is None:raise RuntimeError("Unknown screen")
    return move(a,group,state)
def execute(c,goals):
    """Translate the existing Vietnamese aliases to the ordinary typed plan."""
    import unified_runtime as ur
    if not within_owner_count(len(goals),"MAX_GOALS") or any(g not in GOALS for g in goals):
        raise ValueError("Invalid plan")
    steps=[{"id":f"goal_{i}","op":"navigate","args":{"goal":goal}} for i,goal in enumerate(goals)]
    checkpoint,path=ur.create_checkpoint(steps,"goal_alias")
    receipt,_=ur.advance(c,steps,checkpoint,path)
    return {**receipt,"results":[{**row,"goal":goals[i]} for i,row in enumerate(receipt["results"])]}
if __name__=="__main__":
    if len(sys.argv)==3 and sys.argv[1]=="--plan":print(json.dumps(plan(sys.argv[2]),ensure_ascii=False))
    elif len(sys.argv)==3 and sys.argv[1]=="--execute":
        goals=plan(sys.argv[2])
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            with rt.Session() as s:
                if not u.compatible(s.call("core")) or not s.call("ping").get("pong"):raise RuntimeError("Core mismatch")
                print(json.dumps(execute(s.call,goals),ensure_ascii=False))
    else:sys.exit("Use --plan TEXT or --execute TEXT")
