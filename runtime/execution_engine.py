"""Verified file staging, local search editors and reviewed Settings routes."""
import time
from pathlib import Path
from reliability_runtime import downloads_root,find_local_file,hash_local_file,publish_verified
import universal_runtime as rt,ui_agent as u,adaptive_runtime as ad,visual_focus as vf
import input_runtime as ir,graph_runner as gr
BASE=u.BASE
SEARCH={
 "google_files":("com.google.android.apps.nbu.files","com.google.android.apps.nbu.files:id/search_box"),
 "xiaomi_files":("com.mi.android.globalFileexplorer","android:id/input"),
 "filemanager_plus":("com.alphainventor.filemanager","com.alphainventor.filemanager:id/edit"),
 "chrome":("com.android.chrome","com.android.chrome:id/url_bar"),
}
def selector(name,n):
    p,_=SEARCH[name]
    if name=="google_files":return n.get("editable") and n.get("showing_hint") and n.get("view_id")==p+":id/search_bar"
    if name=="xiaomi_files":return n.get("clickable") and n.get("description")=="Tìm kiếm"
    if name=="filemanager_plus":return n.get("clickable") and n.get("view_id")==p+":id/menu_search"
    if name=="chrome":return n.get("editable") and n.get("showing_hint") and n.get("view_id")==p+":id/search_box_text"
    return False
def navigate_control(a,match,*,frame=None):
    """Use a unique semantic control first; vision only for non-clickable labels or rejected actions."""
    f=ad.stable(a) if frame is None else frame
    if f.get("sensitive_fields_omitted"):raise RuntimeError("Sensitive window")
    if not rt.geometry_valid(f):raise RuntimeError("Navigation window unverified")
    n=vf.unique(f,match)
    node=n.get("id") if n.get("clickable") else None
    if not node:
        import recipe_runner as rr
        if n.get("text"):
            try:node=rr.target_node(f,n["text"])
            except RuntimeError:pass
    if not node:return vf.guarded_tap(a,match)
    for attempt in range(2):
        try:
            a.act("click",node)
            return {"method":"accessibility"}
        except RuntimeError as err:
            if str(err)=="Action rejected; observe again":
                return vf.guarded_tap(a,match)
            if attempt or str(err) not in {"Node changed; observe again","Window geometry changed; observe again","Observation expired; observe again"}:raise
            new=ad.stable(a)
            if new["window"]!=f["window"]:raise RuntimeError("Navigation window changed")
            target=vf.unique(new,match)
            if target.get("view_id")!=n.get("view_id") or target.get("text")!=n.get("text") or target.get("description")!=n.get("description"):raise RuntimeError("Target identity changed")
            f=new;n=target
            if n.get("clickable"):node=n["id"]
            else:
                import recipe_runner as rr
                node=rr.target_node(f,n["text"])
    raise RuntimeError("Navigation not verified")
def xiaomi_ad_overlay(f):
    pkg=SEARCH["xiaomi_files"][0]
    if f.get("package")!=pkg or not rt.geometry_valid(f):return False
    nodes=f["nodes"]
    return (any(n.get("view_id")==pkg+":id/columbus_privacy_ad_os" and n.get("text")=="QC" for n in nodes)
        and any(n.get("view_id")=="__mimg" and n.get("class")=="android.widget.ImageButton" for n in nodes)
        and not any(n.get("editable") or selector("xiaomi_files",n) for n in nodes))
def dismiss_reviewed_overlay(a,f,overlay,destination,settle=rt.settled_window):
    # Generic bounded recovery for explicitly reviewed, non-editing overlays.
    # No click on advertisement, privacy control or guessed coordinates.
    if (BASE/"visual-focus-pending.json").exists():raise RuntimeError("Pending input recovery")
    def valid(z):
        return z.get("package")==a.pkg and rt.geometry_valid(z) and not any(n.get("editable") for n in z["nodes"]) and overlay(z)
    if not valid(f):raise RuntimeError("Overlay not verified; no action")
    old=(f["window"],f["geometry"])
    fresh=settle(a,True,lambda z:valid(z) and (z["window"],z["geometry"])==old)
    if not valid(fresh) or (fresh["window"],fresh["geometry"])!=old:raise RuntimeError("Overlay changed; no action")
    a.act("back")
    # No second Back or automatic relaunch if outcome is not verified.
    result=settle(a,True,lambda z:z.get("package")==a.pkg and rt.geometry_valid(z) and not overlay(z) and destination(z))
    if result.get("package")!=a.pkg or not rt.geometry_valid(result) or overlay(result) or not destination(result):raise RuntimeError("Overlay destination not verified")
    return result,1
def search_page_kind(f,name):
    pkg,resource=SEARCH[name]
    if f.get("package")!=pkg or not rt.geometry_valid(f):return None
    if name=="xiaomi_files" and xiaomi_ad_overlay(f):return "overlay"
    editors=[n for n in f["nodes"] if n.get("editable")]
    focused=[n for n in editors if n.get("focused")]
    if len(focused)==1 and focused[0].get("view_id")==resource:
        n=focused[0]
        if len(editors)!=1 or not n.get("enabled",True) or ir.value(n)!="":raise RuntimeError("Unexpected or nonempty editor")
        return "editor"
    if name=="xiaomi_files" and editors:
        # A previously focused search page may be restored without input focus.
        # Wait for it; never overwrite a draft or guess another control.
        if len(editors)!=1 or editors[0].get("view_id")!=resource or ir.value(editors[0])!="":raise RuntimeError("Unexpected or nonempty editor")
        return None
    if sum(bool(n.get("enabled",True) and selector(name,n)) for n in f["nodes"])==1:return "entry"
    return None
def settled_search_page(a,name):
    # A stable window is not necessarily a ready search page.
    # Require the same reviewed semantic state over successive observations.
    previous=None
    def ready(f):
        nonlocal previous
        kind=search_page_kind(f,name)
        if kind is None:
            previous=None
            return False
        key=(f["window"],kind,tuple((n.get("view_id"),n.get("class"),n.get("bounds")) for n in f["nodes"] if n.get("editable") or selector(name,n)))
        same=key==previous;previous=key
        return same
    return rt.settled_window(a,True,ready,timeout=8)
def await_search_page(a,f,name):
    if name!="xiaomi_files" or not xiaomi_ad_overlay(f):return f,0
    return dismiss_reviewed_overlay(a,f,xiaomi_ad_overlay,lambda z:search_page_kind(z,name) in {"editor","entry"})
def search_editor(c,name):
    pkg,resource=SEARCH[name]
    a=rt.open_app(pkg,c)
    f=settled_search_page(a,name) if name=="xiaomi_files" else ad.stable(a)
    f,overlay_actions=await_search_page(a,f,name)
    hits=[n for n in f["nodes"] if n.get("editable") and n.get("focused")]
    if hits:
        if len(hits)!=1 or ir.value(hits[0])!="":raise RuntimeError("Unexpected or nonempty editor")
        if hits[0].get("view_id")==resource:return vf.get_editor(a),overlay_actions
        # Google Files exposes the focused landing search bar before opening its actual search editor.
        if name!="google_files" or not selector(name,hits[0]):raise RuntimeError("Unexpected editor resource")

    if name=="filemanager_plus" and not vf.candidates(f,lambda n:selector(name,n)):
        navigate_control(a,lambda n:n.get("text")=="Downloads" and n.get("view_id","").endswith(":id/name"))
        f=ad.stable(a)
        if not any(n.get("view_id","").endswith(":id/title") and n.get("text")=="Downloads" for n in f["nodes"]):raise RuntimeError("Downloads not verified")
        actions=1
    else:actions=0
    # For Xiaomi use the already verified frame, not a second independent
    # stability probe that might observe a different overlay/transition.
    navigate_control(a,lambda n:selector(name,n),frame=f if name=="xiaomi_files" else None)
    e=vf.get_editor(a)
    if e.view_id!=resource:raise RuntimeError("Unexpected editor resource")
    return e,actions+1+overlay_actions
def reconcile_inventory(expected,actual):
    """Exact filename/byte-length multiset comparison; report missing and extra entries."""
    from collections import Counter
    def keys(rows):return Counter((x["name"],int(x["size"])) for x in rows)
    want,got=keys(expected),keys(actual)
    return {"match":want==got,"missing":list((want-got).elements()),"extra":list((got-want).elements())}

def stage_verified_files(source,destination,files):
    """Reuse identical files. A changed source or existing destination is never overwritten."""
    source,destination=Path(source),Path(destination)
    files=list(files)
    selected={}
    for row in files:
        name=row["name"]
        if name in selected:raise ValueError("Duplicate destination name")
        src=find_local_file(source,name)
        if src.stat().st_size!=row["size"] or hash_local_file(src)!=row["sha256"]:
            raise RuntimeError("Source inventory changed: "+name)
        selected[name]=src
    destination.mkdir(parents=True,exist_ok=True)
    if destination.is_symlink():raise RuntimeError("Unexpected staging link")
    existing={p.name:p for p in destination.iterdir()}
    if existing.keys()-selected.keys():raise RuntimeError("Extra staging entries")
    for f in files:
        path=existing.get(f["name"])
        if path is not None and (path.is_symlink() or not path.is_file() or hash_local_file(path)!=f["sha256"]):
            raise RuntimeError("Staging copy mismatch: "+f["name"])
    for f in files:
        name=f["name"]
        if name not in existing:
            publish_verified(selected[name],destination/name,f["sha256"],f["size"])
    actual=[{"name":p.name,"size":p.lstat().st_size} for p in destination.iterdir()]
    result=reconcile_inventory(files,actual)
    if not result["match"]:raise RuntimeError("Staging inventory mismatch")
    return result

def settings_goals():
    return {"settings."+state for state in gr.settings_graph()["states"]}
def invoke(c,goal):
    """Run one reviewed Settings route and record its receipt and observed edges."""
    if goal not in settings_goals():raise ValueError("Unknown or unsupported goal")
    if (BASE/"visual-focus-pending.json").exists():raise RuntimeError("Pending editor recovery; stopped")
    graph=gr.settings_graph()
    start=time.monotonic()
    try:
        d=gr.run(graph,rt.open_app(graph["package"],c),goal.split(".",1)[1])
        status=d.get("status")
        if status not in {"PASS","ALREADY_DONE"}:status="UNVERIFIED"
        row={"goal":goal,"status":status,"details":d}
    except Exception as e:row={"goal":goal,"status":"UNVERIFIED","reason":str(e)[:160]}
    row["ms"]=round((time.monotonic()-start)*1000)
    run=rt.receipt([row])
    if row["status"]=="PASS":
        from graph_learning import record_transitions
        record_transitions(BASE/"route-evidence.json",graph,run,row["details"])
    return row
