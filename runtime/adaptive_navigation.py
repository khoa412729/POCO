"""Bounded adaptive navigation: infer current state, select reviewed peer, verify.
No arbitrary clicks, no state mutation outside reversible navigation, no replay."""
import time
import ui_agent as u, universal_runtime as rt, realtime_runtime as rr
import adaptive_runtime as ad, execution_engine as ex

CLOCK="com.android.deskclock"
CLOCK_LABELS=("Báo thức","Đồng hồ thế giới","Bấm giờ","Hẹn giờ")
CLOCK_ID=CLOCK+":id/miuix_navigation_bar_item_label_view"
# Layouts whose controls the generic reader in semantic_tabs does not match.
TABS={
 "gallery":("com.miui.gallery",{"photos":"Ảnh","collections":"Bộ sưu tập"}),
 "calculator":("com.miui.calculator",{"standard":"Máy tính","conversion":"Chuyển đổi"})
}
CONVERTER_PAGES={"Độ dài","Diện tích","Thời gian"}
PROFILES={p:(g,t) for g,(p,t) in TABS.items()}
def target_admitted(pkg,target):
    # Syntax is validated up front. Actual tab membership comes from the current app.
    return isinstance(target,str) and bool(target.strip())
def tab_target(group,label,n):
    if group=="gallery":return n.get("description")==label and n.get("clickable") and not n.get("view_id")
    return n.get("text")==label and not n.get("view_id")
def tab_state(group,f):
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
    if group=="calculator" and state=="conversion" and not CONVERTER_PAGES<=labels:return None
    if group=="calculator" and state=="standard" and not {"0","1","2"}<=labels:return None
    return state
def move_tab(a,group,goal):
    f=ad.stable(a);source=tab_state(group,f)
    if source is None:raise RuntimeError("Unknown screen; no navigation")
    if source==goal:return {"status":"ALREADY_DONE","from":source,"to":goal,"actions":0}
    label=TABS[group][1][goal]
    # Only public tab controls. Never select an album item, file, conversion value or ad.
    ex.navigate_control(a,lambda n:tab_target(group,label,n))
    for _ in range(8):
        time.sleep(.2);f=a.observe(True)
        if tab_state(group,f)==goal:return {"status":"PASS","from":source,"to":goal,"actions":1}
    raise RuntimeError("Tab destination not verified")
def converter_page(f):
    """A known unit page, opened from the calculator's conversion tab, hides both tabs."""
    pkg=TABS["calculator"][0];prefix=pkg+":id/"
    if f.get("package")!=pkg or f.get("sensitive_fields_omitted") or f.get("truncated"):return False
    titles=[n.get("text") for n in f["nodes"] if n.get("view_id")==prefix+"action_bar_title"]
    units=sum(bool(n.get("view_id")==prefix+"lyt_unit" and n.get("clickable")) for n in f["nodes"])
    return len(titles)==1 and titles[0] in CONVERTER_PAGES and units>=2
def tab_goal(c,goal):
    group,state=goal.split(".",1)
    a=rt.open_app(TABS[group][0],c)
    if converter_page(ad.stable(a)):
        a.act("back")
        for _ in range(10):
            time.sleep(.22)
            if tab_state("calculator",a.observe(True))=="conversion":break
        else:raise RuntimeError("Destination not verified")
    return move_tab(a,group,state)
def clock_group(f):
    if f.get("package")!=CLOCK or not rt.geometry_valid(f):return None
    nodes=[n for n in f["nodes"] if n.get("view_id")==CLOCK_ID and n.get("class")=="android.widget.TextView" and not n.get("editable") and not n.get("checkable") and n.get("enabled")]
    labels=[n.get("text") for n in nodes]
    if len(labels)<2 or not all(labels) or len(set(labels))!=len(labels):return None
    selected=[n["text"] for n in nodes if n.get("selected")]
    if len(selected)!=1:return None
    # Check each peer has a unique grounded semantic target.
    try:
        for target in labels:
            if target!=selected[0]:rr.tab_target(f,selected[0],target)
    except RuntimeError:return None
    return {"family":"semantic_peer","selected":selected[0],"targets":labels}
def classify(f,pkg):
    if f.get("package")!=pkg or not rt.geometry_valid(f):return None
    if pkg==CLOCK and (nav:=clock_group(f)):return nav
    if pkg in PROFILES:
        group,tabs=PROFILES[pkg];state=tab_state(group,f)
        if state is not None:return {"family":"reviewed_tab","selected":tabs[state],"targets":list(tabs.values())}
    import semantic_tabs as peer
    return peer.state(f,pkg)
def ready(c):
    if (u.BASE/"visual-focus-pending.json").exists():raise RuntimeError("Pending input recovery")
    if not rr.production_status(c)["available"]["semantic"]:raise RuntimeError("Runtime not ready")
    if not c("ui-current").get("package"):raise RuntimeError("Foreground unavailable")
def observe(c,pkg,*,open_app=True):
    ready(c)
    a=rt.open_app(pkg,c,include_text=True) if open_app else u.Agent(pkg,c)
    f=a.frame if open_app else rt.settled_window(a,True)
    one=classify(f,pkg)
    if one is None:return a,None
    # Fresh, independently observed navigation state. No saved text or image.
    z=rt.settled_window(a,True,lambda z:classify(z,pkg)==one)
    if z["window"]!=f["window"] or z["geometry"]!=f["geometry"]:raise RuntimeError("Navigation context changed")
    return a,one
def discover(c,pkg):
    a,nav=observe(c,pkg)
    return {"package":pkg,"verified":True,"supported":nav is not None,"navigation":nav,"read_only":True}
def navigate(c,pkg,target):
    if not target_admitted(pkg,target):raise ValueError("Empty navigation target")
    a,nav=observe(c,pkg)
    if nav is None or target not in nav["targets"]:raise RuntimeError("Navigation state unsupported")
    source=nav["selected"]
    if source==target:
        return {"package":pkg,"verified":True,"target":target,"backend":nav["family"],"actions":0,"status":"ALREADY_DONE"}
    ready(c)
    # Reverify state before using the reviewed transition primitive.
    if c("ui-current").get("package")!=pkg:raise RuntimeError("Foreground changed")
    z=a.observe(True)
    if classify(z,pkg)!=nav:raise RuntimeError("Navigation state changed before dispatch")
    if nav["family"]=="semantic_peer":
        r=rr.switch_tab(c,pkg,source,target)
    elif nav["family"]=="reviewed_tab":
        group,tabs=PROFILES[pkg]
        goal=next(k for k,v in tabs.items() if v==target)
        # Existing reviewed move; route has already been verified by v7 baseline.
        r=move_tab(a,group,goal)
    else:
        import semantic_tabs as peer
        r=peer.move(a,nav,target)
    if r.get("status") not in {"PASS","ALREADY_DONE"}:raise RuntimeError("Navigation result unverified")
    _,after=observe(c,pkg,open_app=False)
    if after is None or after["selected"]!=target:raise RuntimeError("Destination unverified; no replay")
    return {"package":pkg,"verified":True,"target":target,"backend":nav["family"],"actions":r["actions"],"status":r["status"]}
