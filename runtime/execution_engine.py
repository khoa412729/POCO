"""Verified file staging, local search editors and reviewed Settings routes."""
import time
from pathlib import Path
from reliability_runtime import downloads_root,find_local_file,hash_local_file,publish_verified
import universal_runtime as rt,ui_agent as u,visual_focus as vf
import input_runtime as ir,graph_runner as gr
BASE=u.BASE
SEARCH={
 "google_files":("com.google.android.apps.nbu.files","com.google.android.apps.nbu.files:id/search_box"),
 "filemanager_plus":("com.alphainventor.filemanager","com.alphainventor.filemanager:id/edit"),
}
def selector(name,n):
    p,_=SEARCH[name]
    if name=="google_files":return n.get("editable") and n.get("showing_hint") and n.get("view_id")==p+":id/search_bar"
    if name=="filemanager_plus":return n.get("clickable") and n.get("view_id")==p+":id/menu_search"
    return False
def navigate_control(a,match):
    """Use a unique semantic control first; vision only for non-clickable labels or rejected actions."""
    f=rt.settled_content(a)
    if f.get("sensitive_fields_omitted"):raise RuntimeError("Sensitive window")
    if not rt.geometry_valid(f):raise RuntimeError("Navigation window unverified")
    n=vf.unique(f,match)
    node=n.get("id") if n.get("clickable") else None
    if not node:
        if n.get("text"):
            try:node=gr.target_node(f,n["text"])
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
            new=rt.settled_content(a)
            if new["window"]!=f["window"]:raise RuntimeError("Navigation window changed")
            target=vf.unique(new,match)
            if target.get("view_id")!=n.get("view_id") or target.get("text")!=n.get("text") or target.get("description")!=n.get("description"):raise RuntimeError("Target identity changed")
            f=new;n=target
            if n.get("clickable"):node=n["id"]
            else:node=gr.target_node(f,n["text"])
    raise RuntimeError("Navigation not verified")
def search_editor(c,name):
    pkg,resource=SEARCH[name]
    a=rt.open_app(pkg,c)
    f=rt.settled_content(a)
    hits=[n for n in f["nodes"] if n.get("editable") and n.get("focused")]
    if hits:
        if len(hits)!=1 or ir.value(hits[0])!="":raise RuntimeError("Unexpected or nonempty editor")
        if hits[0].get("view_id")==resource:return vf.get_editor(a),0
        # Google Files exposes the focused landing search bar before opening its actual search editor.
        if name!="google_files" or not selector(name,hits[0]):raise RuntimeError("Unexpected editor resource")

    if name=="filemanager_plus" and not vf.candidates(f,lambda n:selector(name,n)):
        navigate_control(a,lambda n:n.get("text")=="Downloads" and n.get("view_id","").endswith(":id/name"))
        f=rt.settled_content(a)
        if not any(n.get("view_id","").endswith(":id/title") and n.get("text")=="Downloads" for n in f["nodes"]):raise RuntimeError("Downloads not verified")
        actions=1
    else:actions=0
    navigate_control(a,lambda n:selector(name,n))
    e=vf.get_editor(a)
    if e.view_id!=resource:raise RuntimeError("Unexpected editor resource")
    return e,actions+1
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
