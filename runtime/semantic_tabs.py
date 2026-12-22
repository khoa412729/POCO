"""Structural peer navigation; no arbitrary click API or application-specific routes."""
import re
import universal_runtime as rt,realtime_runtime as rr
# Identify tab peers from their current structure and selection, independent of locale.
LAYOUTS={"android.widget.FrameLayout","android.widget.LinearLayout","android.widget.RelativeLayout"}
def admitted(label):return isinstance(label,str) and bool(label.strip())
def groups(f,pkg):
    if f.get("package")!=pkg or not rt.geometry_valid(f):return []
    nodes=f["nodes"];window=f["geometry"]["window_bounds"]
    by={}
    for n in nodes:
        if n.get("class") not in LAYOUTS or not n.get("enabled") or n.get("checkable") or n.get("editable") or n.get("scrollable") or not rr.contains(window,n.get("bounds",[])):continue
        vid=n.get("view_id") or "";desc=n.get("description") or ""
        if re.fullmatch(re.escape(pkg)+r":id/tab_[A-Za-z0-9_]+",vid):
            family="resource_tab";label=desc;selected=n.get("selected") is True
            if n.get("text") not in ("",None,label):continue
        else:
            m=re.fullmatch(r"(Đã chọn|Chưa chọn|Selected|Not selected): (.+)",desc)
            if not m:continue
            family="described_tab";label=m.group(2);selected=m.group(1) in {"Đã chọn","Selected"}
        if not admitted(label) or (not selected and not n.get("clickable")):continue
        # A visible, independent exact label within the candidate container.
        b=n["bounds"]
        children=[q for q in nodes if q.get("id")!=n.get("id") and q.get("class")=="android.widget.TextView" and not q.get("editable") and not q.get("clickable") and q.get("text")==label and rr.contains(b,q.get("bounds",[]))]
        if len(children)!=1:continue
        by.setdefault((family,n["class"],b[1],b[3]),[]).append((n,label,selected))
    valid=[]
    for (family,cls,t,b),rows in by.items():
        rows.sort(key=lambda x:x[0]["bounds"][0]);labels=[x[1] for x in rows]
        from autonomous_runtime import count_ok
        if len(rows)<2 or not count_ok(len(rows),"MAX_PEER_TABS") or len(set(labels))!=len(labels) or sum(x[2] for x in rows)!=1:continue
        if family=="resource_tab" and len({x[0]["view_id"] for x in rows})!=len(rows):continue
        if any(rows[i-1][0]["bounds"][2]>rows[i][0]["bounds"][0] for i in range(1,len(rows))):continue
        # Reject partial groups: every same-row peer with the structural marker must be included.
        for n in nodes:
            if n.get("class")!=cls or len(n.get("bounds",[]))!=4 or n["bounds"][1]!=t or n["bounds"][3]!=b:continue
            desc=n.get("description") or "";vid=n.get("view_id") or ""
            marker=bool(re.fullmatch(re.escape(pkg)+r":id/tab_[A-Za-z0-9_]+",vid)) if family=="resource_tab" else bool(re.match(r"^(Đã chọn|Chưa chọn|Selected|Not selected): ",desc))
            if marker and not any(n.get("id")==q[0].get("id") for q in rows):break
        else:
            key=(family,cls,tuple((x[1],x[0].get("view_id") or "") for x in rows))
            valid.append((key,rows))
    return valid
def state(f,pkg):
    found=groups(f,pkg)
    if len(found)!=1:return None
    key,rows=found[0]
    return {"family":key[0],"selected":next(x[1] for x in rows if x[2]),"targets":[x[1] for x in rows]}
def move(a,expected,target):
    pkg=a.pkg
    f=a.observe(True);found=groups(f,pkg)
    if len(found)!=1 or state(f,pkg)!=expected:raise RuntimeError("Peer group changed before dispatch")
    key,rows=found[0]
    target_node=[n for n,label,selected in rows if label==target and not selected and n.get("clickable")]
    if len(target_node)!=1:raise RuntimeError("Peer target not unique")
    a.act("click",target_node[0]["id"])
    # A tab may replace its own Activity, so the window ID may change; the peer group may not.
    def arrived(z):
        new=groups(z,pkg)
        return len(new)==1 and new[0][0]==key and state(z,pkg)["selected"]==target
    rt.settled_window(a,True,arrived,timeout=6,hold=.35,error="Peer destination unverified; no replay")
    return {"status":"PASS","actions":1}
