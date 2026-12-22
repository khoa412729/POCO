"""Bounded semantic viewport exploration, no arbitrary clicks or raw text export."""
import hashlib,json,time
import universal_runtime as rt,realtime_runtime as rr,adaptive_navigation as nav
CLASSES={"androidx.recyclerview.widget.RecyclerView","android.widget.ListView","android.widget.ScrollView","androidx.core.widget.NestedScrollView"}
def scope(f,pkg):
    if f.get("package")!=pkg or not rt.geometry_valid(f) or any(n.get("editable") for n in f["nodes"]):
        raise RuntimeError("Unverified or editing viewport")
    candidates=[n for n in f["nodes"] if n.get("scrollable") and n.get("enabled") and n.get("class") in CLASSES and not n.get("editable") and not n.get("checkable") and rr.contains(f["geometry"]["window_bounds"],n.get("bounds",[]))]
    if len(candidates)!=1:raise RuntimeError("Scrollable viewport absent or ambiguous")
    return candidates[0]
SETTINGS="com.android.settings"
SETTINGS_LIST=SETTINGS+":id/scroll_headers"
def settings_home(f):
    if f.get("package")!=SETTINGS or not rt.geometry_valid(f):return False
    try:n=scope(f,SETTINGS)
    except RuntimeError:return False
    if n.get("view_id")!=SETTINGS_LIST or n.get("class")!="androidx.recyclerview.widget.RecyclerView":return False
    # The collapsing title changes resource ID, but is still an exact title.
    titles=[q for q in f["nodes"] if q.get("text")=="Cài đặt" and q.get("view_id") in {SETTINGS+":id/action_bar_title",SETTINGS+":id/action_bar_title_expand"}]
    return len(titles)==1 and not any(q.get("editable") for q in f["nodes"])
def scroll_action(f,n,direction):
    # HyperOS home uses a collapsing header; a backward accessibility
    # action can report accepted without movement. Choose a distinct,
    # reviewed vertical gesture *before* dispatch, not after an uncertain action.
    if direction=="backward" and settings_home(f):
        l,t,r,b=n["bounds"];w=r-l;h=b-t
        if w<120 or h<320:raise RuntimeError("Viewport too small")
        x=int(l+w*.50);y=int(t+h*.22);end_y=int(t+h*.82)
        root=f["geometry"].get("root_bounds",[])
        if not rr.contains(root,[x,y,x+1,end_y+1]):raise RuntimeError("Gesture outside verified root")
        return "swipe_xy",None,{"x":x,"y":y,"end_x":x,"end_y":end_y}
    return "scroll_"+direction,n["id"],{}
def binding(n):
    # Named semantic container can resize when a collapsing header scrolls.
    # Unnamed containers still require exact geometry to remain identifiable.
    vid=n.get("view_id")
    return (n.get("class"),vid) if vid else (n.get("class"),vid,tuple(n["bounds"]))
def signature(f,n):
    # Internal ephemeral state only; exclude snapshot/node IDs.
    data=[tuple(q.get(k) for k in ("class","view_id","text","description","bounds")) for q in f["nodes"] if rr.contains(n["bounds"],q.get("bounds",[]))]
    return hashlib.sha256(json.dumps(data,ensure_ascii=False).encode()).digest()
def match(f,label):
    hits=rr.semantic_matches(f,label)
    if len(hits)>1:raise RuntimeError("Ambiguous label")
    return len(hits)==1
def explore(c,pkg,label,direction):
    if direction not in {"forward","backward"}:raise ValueError("Unsupported direction")
    nav.ready(c);a=rt.open_app(pkg,c,include_text=True);f=a.frame
    def safe(z):
        if z.get("package")!=pkg or not rt.geometry_valid(z) or any(n.get("editable") for n in z["nodes"]):raise RuntimeError("Unverified or editing viewport")
        return z
    def result(found,actions,reason):
        return {"package":pkg,"verified":True,"matched":found,"actions":actions,"status":reason,"read_only":True,"stored_frames":0}
    f=safe(f)
    if match(f,label):
        z=safe(a.observe(True))
        if z["window"]!=f["window"] or z["geometry"]!=f["geometry"] or not match(z,label):raise RuntimeError("Label changed")
        return result(True,0,"ALREADY_VISIBLE")
    n=scope(f,pkg);key=binding(n);window=f["window"];geometry=f["geometry"]
    from autonomous_runtime import owner_count,owner_time
    cap=owner_count("MAX_SCROLLS")
    end=time.monotonic()+owner_time()
    i=0;seen=set()
    while (cap is None or i<cap) and time.monotonic()<end:
        nav.ready(c)
        z=safe(a.observe(True));nz=scope(z,pkg)
        if z["window"]!=window or z["geometry"]!=geometry or binding(nz)!=key:raise RuntimeError("Viewport changed; no action")
        if match(z,label):return result(True,i,"FOUND")
        before=signature(z,nz)
        if before in seen:return result(False,i,"VIEWPORT_CYCLE")
        seen.add(before)
        # One freshly grounded accessibility scroll; a rejected or uncertain
        # action terminates, without blind retries or coordinate fallback.
        action,node,args=scroll_action(z,nz,direction)
        a.act(action,node,**args)
        i+=1
        def changed(q):
            safe(q)
            if q["window"]!=window or q["geometry"]!=geometry:raise RuntimeError("Viewport changed after scroll")
            nq=scope(q,pkg)
            if binding(nq)!=key:raise RuntimeError("Viewport identity changed")
            return signature(q,nq)!=before
        # Geometry may settle before the list animation ends. Verify stable
        # content for a bounded interval, never dispatch during settling.
        deadline=min(end,time.monotonic()+6);last=None;stable_since=None;f=None
        while time.monotonic()<deadline:
            q=safe(a.observe(True))
            if changed(q):
                sig=signature(q,scope(q,pkg));now=time.monotonic()
                if sig!=last:stable_since=now
                elif stable_since is not None and now-stable_since>=.45:
                    f=q;break
                last=sig
            else:last=None;stable_since=None
            time.sleep(.18)
        if f is None:raise RuntimeError("Viewport content not settled; no further action")
        if match(f,label):
            z=safe(a.observe(True))
            if z["window"]!=window or z["geometry"]!=geometry or binding(scope(z,pkg))!=key or not match(z,label):raise RuntimeError("Label changed")
            return result(True,i,"FOUND")
    return result(False,i,"LIMIT_REACHED" if cap is not None and i>=cap else "TIME_BUDGET")

def restore_settings_top(a):
    if a.pkg!=SETTINGS:raise RuntimeError("Settings scope required")
    f=rt.settled_window(a,True)
    if not settings_home(f):raise RuntimeError("Settings home unverified")
    result=explore(a.call,SETTINGS,"Giới thiệu điện thoại","backward")
    if not result["matched"]:raise RuntimeError("Settings top not reached")
    f=rt.settled_window(a,True,lambda z:settings_home(z) and match(z,"Giới thiệu điện thoại") and match(z,"Wi-Fi"))
    return result["actions"],f
