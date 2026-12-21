"""Typed plan gateway. ChatGPT plans; POCO executes bounded, verified capabilities."""
import json,sys,time,uuid,fcntl,re,hashlib,os
from pathlib import Path
import ui_agent as u,universal_runtime as rt,execution_engine as ex,autonomous_runtime as ar,goal_runtime as gr,exploration_runtime as er,adaptive_runtime as ad
BASE=u.BASE
from autonomous_runtime import owner_count,owner_duration,count_ok
# op -> category, typed arguments, referenceable output fields
CAPABILITIES={
    'dispatch_control': ('dispatch', {'package': 'package', 'view_id': 'view_id', 'label': 'ui_label', 'effect': 'ui_effect', 'confirmed': 'authorization'}, {'package': 'package', 'dispatch_verified': 'boolean', 'outcome_verified': 'boolean'}),
    'edit_focused_text': ('edit', {'package': 'package', 'view_id': 'view_id', 'expected': 'editor_text', 'text': 'editor_text', 'span': 'editor_span'}, {'package': 'package', 'verified': 'boolean'}),
    'find_file': ('local_read', {'name': 'filename'}, {'name': 'filename', 'size': 'integer'}),
    'match_image_files': ('local_read', {'name': 'filename', 'template': 'filename', 'min_score': 'match_score'}, {'matched': 'boolean'}),
    'match_image_variant': ('local_read', {'name': 'filename', 'template': 'filename', 'min_score': 'match_score', 'transform': 'template_transform'}, {'matched': 'boolean'}),
    'read_image_file': ('local_read', {'name': 'filename', 'language': 'language'}, {'name': 'filename'}),
    'read_text_file': ('local_read', {'name': 'filename'}, {'name': 'filename', 'text': 'text'}),
    'verify_file': ('local_read', {'name': 'filename', 'sha256': 'sha256'}, {'name': 'filename', 'matched': 'boolean'}),
    'explore_label': ('navigate', {'package': 'package', 'label': 'ui_label', 'direction': 'scroll_direction'}, {'package': 'package', 'matched': 'boolean'}),
    'handoff': ('navigate', {'package': 'package', 'view_id': 'view_id', 'label': 'ui_label', 'destination': 'package', 'marker_id': 'view_id', 'marker': 'ui_label'}, {'package': 'package'}),
    'navigate': ('navigate', {'goal': 'goal'}, {'goal': 'goal'}),
    'navigate_tab_auto': ('navigate', {'package': 'package', 'target': 'ui_label'}, {'package': 'package'}),
    'open_text_file': ('navigate', {'name': 'filename'}, {'name': 'filename'}),
    'prepare_local_search': ('navigate', {'app': 'local_search_app'}, {'package': 'package', 'view_id': 'view_id'}),
    'switch_tab': ('navigate', {'package': 'package', 'source': 'ui_label', 'target': 'ui_label'}, {'package': 'package'}),
    'visual_switch_tab': ('navigate', {'package': 'package', 'source': 'ui_label', 'target': 'ui_label'}, {'package': 'package', 'verified': 'boolean'}),
    'check_local_search': ('observe', {'app': 'local_search_app', 'expected': 'editor_text'}, {'package': 'package', 'matched': 'boolean'}),
    'check_navigation_target': ('observe', {'package': 'package', 'target': 'ui_label'}, {'package': 'package', 'matched': 'boolean'}),
    'discover_app': ('observe', {'package': 'package'}, {'package': 'package'}),
    'discover_navigation': ('observe', {'package': 'package'}, {'package': 'package'}),
    'extract_visible_text': ('observe', {'package': 'package', 'view_id': 'view_id'}, {'package': 'package', 'text': 'text'}),
    'inspect_app': ('observe', {'package': 'package'}, {'package': 'package', 'node_count': 'integer'}),
    'interaction_status': ('observe', {}, {}),
    'locate_label': ('observe', {'package': 'package', 'label': 'ui_label', 'mode': 'label_mode', 'language': 'language'}, {'package': 'package'}),
    'locate_label_in_control': ('observe', {'package': 'package', 'label': 'ui_label', 'view_id': 'view_id', 'language': 'language'}, {'package': 'package'}),
    'locate_visual_template': ('observe', {'package': 'package', 'template': 'filename', 'min_score': 'match_score'}, {'matched': 'boolean'}),
    'locate_visual_variant': ('observe', {'package': 'package', 'template': 'filename', 'min_score': 'match_score', 'transform': 'template_transform'}, {'matched': 'boolean'}),
    'perceive': ('observe', {'package': 'package', 'mode': 'sample_mode'}, {'package': 'package'}),
    'read_foreground_text': ('observe', {'package': 'package', 'view_id': 'view_id'}, {'package': 'package', 'text': 'text'}),
    'runtime_status': ('observe', {}, {}),
    'sample_ui': ('observe', {'package': 'package', 'mode': 'sample_mode'}, {'package': 'package'}),
    'wait_control': ('observe', {'package': 'package', 'view_id': 'view_id', 'state': 'control_state'}, {'package': 'package', 'view_id': 'view_id'}),
    'observe_active_stream': ('telemetry', {}, {}),
    'stream_status': ('telemetry', {}, {}),
}
SCHEMA={name:spec[1] for name,spec in CAPABILITIES.items()}
OUTPUTS={name:spec[2] for name,spec in CAPABILITIES.items()}

NAV=set(gr.GOALS)|{k for k in ex.GOALS if k.startswith("settings.")}
NAV |= {"gallery.photos","gallery.collections","calculator.standard","calculator.conversion","files.downloads"} | {"converter."+x for x in (*er.SAFE,"menu")}
# Named app routes can prepare a search. Explicit package|view_id uses an already focused editor.
LOCAL_SEARCH_APPS={name:ex.SEARCH[name] for name in ("filemanager_plus","google_files")}
def local_search_identity(app):
    if app in LOCAL_SEARCH_APPS:return LOCAL_SEARCH_APPS[app]
    package,sep,view_id=app.partition("|")
    if not sep or not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+",package) or not re.fullmatch(r"(?:"+re.escape(package)+r"|android):id/[A-Za-z0-9_]+",view_id):
        raise ValueError("Expected named route or package|view_id")
    return package,view_id
def check_navigation_target(c,pkg,target):
    import adaptive_navigation as nav
    if not nav.target_admitted(pkg,target):raise ValueError("Unreviewed target")
    nav.ready(c)
    if c("ui-current").get("package")!=pkg:
        return {"package":pkg,"verified":True,"matched":False,"read_only":True}
    _,state=nav.observe(c,pkg,open_app=False)
    return {"package":pkg,"verified":True,"matched":state is not None and state["selected"]==target,"read_only":True}
def check_local_search(c,app,expected):
    from input_runtime import ExactFocusedEditor,value
    import adaptive_navigation as nav
    pkg,vid=local_search_identity(app);nav.ready(c)
    if c("ui-current").get("package")!=pkg:
        return {"package":pkg,"verified":True,"matched":False,"read_only":True}
    e=ExactFocusedEditor(u.Agent(pkg,c),vid)
    first=e.observe();v=value(first);layout=e.layout
    time.sleep(.12)
    second=e.observe()
    if value(second)!=v or e.layout!=layout:raise RuntimeError("Search readback changed")
    return {"package":pkg,"verified":True,"matched":v==expected,"read_only":True}
# Adopt the existing authenticated semantic node API; no unbound coordinates.
def dispatch_control(c,package,view_id,label,effect,confirmed):
    a=u.Agent(package,c)
    if c("ui-current").get("package")!=package:raise RuntimeError("Expected foreground app absent")
    f=a.observe(True)
    if f.get("truncated") or f.get("sensitive_fields_omitted"):raise RuntimeError("Incomplete or sensitive window")
    hits=[n for n in f["nodes"] if n.get("view_id")==view_id and n.get("clickable") and n.get("enabled") and label in (n.get("text"),n.get("description"))]
    if len(hits)!=1:raise RuntimeError("Target control absent or ambiguous")
    result=a.act("click",hits[0]["id"],effect=effect,confirmed=confirmed)
    if result.get("performed")!="click":raise RuntimeError("Dispatch outcome uncertain; no replay")
    return {"package":package,"dispatch_verified":True,"outcome_verified":False}
def file_editor_reference(step,key,source_op,source_field):
    if (source_op,source_field)!=("read_text_file","text"):return False
    args=step["args"]
    if step["op"]=="check_local_search" and key=="expected":
        return isinstance(args.get("app"),str) and bool(local_search_identity(args["app"]))
    if step["op"]=="edit_focused_text" and key in {"text","expected"}:
        # Require an explicit editor instead of letting file contents select a destination.
        return all(isinstance(args.get(field),str) for field in ("package","view_id"))
    return False

def interaction_status(c):
    import realtime_runtime as real
    ready=real.production_status(c)
    if not ready["available"]["semantic"]:
        checks=ready["checks"]
        reason=("CAPTURE_ACTIVE" if ready["live_projection"] else
                "ACCESSIBILITY_UNBOUND" if checks.get("accessibility_bound") is False else
                "DEVICE_LOCKED" if checks.get("unlocked") is False else
                "NO_ACCESSIBLE_WINDOW" if checks.get("window_available") is False else "RUNTIME_NOT_READY")
        return {"verified":True,"available":False,"reason":reason}
    try:pkg=c("ui-current").get("package")
    except RuntimeError as err:
        if str(err) not in u.WINDOW_UNAVAILABLE:raise
        return {"verified":True,"available":False,"reason":"NO_ACCESSIBLE_WINDOW"}
    if not isinstance(pkg,str) or not pkg:
        raise RuntimeError("Foreground identity unverified")
    literal(pkg,"package")
    return {"verified":True,"available":True,"reason":"ACCESSIBLE_WINDOW_PRESENT"}
def prepare_local_search(c,app):
    from input_runtime import ExactFocusedEditor
    if not interaction_status(c)["available"]:raise RuntimeError("Interaction unavailable; no dispatch")
    pkg,vid=local_search_identity(app)
    if app in LOCAL_SEARCH_APPS:
        editor,actions=ex.search_editor(c,app)
        if editor.a.pkg!=pkg or editor.view_id!=vid:raise RuntimeError("Search editor identity changed")
        a=editor.a
    else:
        if c("ui-current").get("package")!=pkg:raise RuntimeError("Expected foreground app absent")
        a=u.Agent(pkg,c);actions=0
    ExactFocusedEditor(a,vid).await_ready("")
    return {"package":pkg,"view_id":vid,"verified":True,"empty":True,"actions":actions,"submitted":False}
def literal(v,t):
    if t=="authorization":
        if type(v) is not bool:raise ValueError("Explicit boolean authorization required")
        return v
    if t=="ui_effect" and v not in ("navigate","edit","copy","send","delete","purchase"):raise ValueError("Unknown effect")
    if not isinstance(v,str):raise ValueError("Expected string")
    if t=="template_transform":
        from local_vision import template_transform
        template_transform(v)
    if t=="match_score":
        import math
        try:score=float(v)
        except ValueError:raise ValueError("Invalid match score") from None
        if not math.isfinite(score) or not 0<score<=1:raise ValueError("Invalid match score")
    if t=="scroll_direction" and v not in {"forward","backward"}:raise ValueError("Invalid scroll direction")
    if t=="local_search_app":local_search_identity(v)
    if t=="editor_text":
        from input_runtime import edit_payload
        edit_payload("",v,"all",limit=None)
    if t=="editor_span" and v!="all" and not re.fullmatch(r"[0-9]+:[0-9]+",v):raise ValueError("Invalid editor span")
    if t=="package" and not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+",v):raise ValueError("Invalid package")
    if t=="sample_mode" and v not in {"semantic","visual","auto"}:raise ValueError("Sample mode")
    if t=="label_mode" and v not in {"semantic","visual","auto"}:raise ValueError("Label mode")
    if t=="ui_label" and (not v.strip() or not count_ok(len(v),"MAX_LABEL_CHARS") or any(ord(x)<32 for x in v)):raise ValueError("Invalid UI label")
    if t=="control_state" and v not in {"present","enabled","checked","unchecked"}:raise ValueError("Control state")
    if t=="goal" and v not in NAV:raise ValueError("Unsupported navigation goal")
    if t=="filename" and (not v or not count_ok(len(v),"MAX_FILENAME_CHARS") or v in {".",".."} or "/" in v or "\\" in v or any(ord(x)<32 for x in v)):raise ValueError("Invalid exact filename")
    if t=="sha256" and not re.fullmatch(r"[a-f0-9]{64}",v):raise ValueError("Invalid hash")
    if t=="language" and not re.fullmatch(r"[\w-]+(?:\+[\w-]+)*",v):raise ValueError("Invalid OCR language")
    if t=="view_id" and not re.fullmatch(r"[A-Za-z0-9_.]+:id/[A-Za-z0-9_]+",v):raise ValueError("Invalid exact view ID")
    return v
def owner_time(default=90):
    return owner_duration("BUDGET_SECONDS",default)
def validate(plan):
    if not isinstance(plan,list) or not count_ok(len(plan),"MAX_PLAN_STEPS"):raise ValueError("Invalid plan size or owner limit")
    seen={}
    for step in plan:
        if not isinstance(step,dict) or set(step)!={"id","op","args"}:raise ValueError("Invalid step fields")
        sid,op,args=step["id"],step["op"],step["args"]
        if not isinstance(sid,str) or not re.fullmatch(r"[a-z][a-z0-9_]*",sid) or sid in seen:raise ValueError("Invalid or duplicate step ID")
        if not isinstance(op,str) or op not in SCHEMA or not isinstance(args,dict) or set(args)!=set(SCHEMA[op]):raise ValueError("Unsupported operation or arguments")
        for k,t in SCHEMA[op].items():
            v=args[k]
            if t=="authorization" and type(v) is not bool:raise ValueError("Authorization must be explicit")
            if isinstance(v,dict):
                if set(v)!={"from","field"} or not isinstance(v["from"],str) or not isinstance(v["field"],str):raise ValueError("Invalid typed reference")
                producer=seen.get(v["from"])
                if OUTPUTS.get(producer,{}).get(v["field"])!=t and not file_editor_reference(step,k,producer,v["field"]):raise ValueError("Invalid typed reference")
            else:literal(v,t)
        seen[sid]=op
    return plan
def resolve(step,results):
    return {k:literal(results[v["from"]][v["field"]] if isinstance(v,dict) else v,SCHEMA[step["op"]][k]) for k,v in step["args"].items()}
def stable_screen(c,pkg,include_text=False):
    # Foreground identity already proves this package is installed.
    # Keep installation discovery for an actual app transition only.
    current=c("ui-current").get("package")
    if current!=pkg:
        apps=c("apps")["apps"]
        if sum(a.get("package")==pkg for a in apps)!=1:raise RuntimeError("App not installed or ambiguous")
    a=rt.open_app(pkg,c,include_text=include_text)
    first=a.frame
    prev=(first["window"],first["geometry"],len(first["nodes"])) if rt.geometry_valid(first) else None
    for _ in range(12):
        f=a.observe(include_text);g=f.get("geometry",{})
        key=(f["window"],g,len(f["nodes"]))
        valid=rt.geometry_valid(f)
        if valid and key==prev:
            return f
        prev=key if valid else None;time.sleep(.2)
    raise RuntimeError("Accessible stable screen not verified")
def inspect(c,pkg):
    f=stable_screen(c,pkg)
    return {"package":pkg,"node_count":len(f["nodes"]),"editable_count":sum(bool(n.get("editable")) for n in f["nodes"]),"clickable_count":sum(bool(n.get("clickable")) for n in f["nodes"]),"geometry_verified":True}
def discover_controls(f):
    if f.get("truncated") or f.get("sensitive_fields_omitted"):raise RuntimeError("Incomplete or sensitive window")
    controls=[]
    for n in f["nodes"]:
        if n.get("enabled",True) and any(n.get(k) for k in ("clickable","editable","scrollable")):
            controls.append({k:n[k] for k in ("view_id","class","bounds","clickable","editable","scrollable") if k in n})
    return controls
def empty_search_exit(f,pkg):
    if f.get("package")!=pkg or f.get("truncated") or f.get("sensitive_fields_omitted"):return None
    editors=[n for n in f["nodes"] if n.get("editable")]
    if len(editors)!=1:return None
    n=editors[0]
    if n.get("view_id")!=pkg+":id/edit" or n.get("hint")!="Search" or n.get("text") and not n.get("showing_hint"):return None
    exits=[n for n in f["nodes"] if n.get("class")=="android.widget.ImageButton" and n.get("description") in {"Thu gọn","Collapse"} and n.get("clickable") and n.get("enabled",True)]
    return exits[0]["id"] if len(exits)==1 else None
def downloads(c):
    pkg="com.alphainventor.filemanager"
    a=rt.open_app(pkg,c)
    def titled(f,title):
        return not f.get("truncated") and not f.get("sensitive_fields_omitted") and sum(n.get("view_id")==pkg+":id/title" and n.get("text")==title for n in f["nodes"])==1
    f=ad.stable(a);actions=0
    if titled(f,"Search: Downloads") and not any(n.get("editable") for n in f["nodes"]):
        a.act("back");actions+=1
        f=rt.settled_window(a,True,lambda z:titled(z,"Downloads"))
    if not any(titled(f,title) for title in ("Downloads","File Manager +")):
        node=empty_search_exit(f,pkg)
        if node is None:raise RuntimeError("Unknown File Manager page or nonempty search; stopped")
        a.act("click",node);actions+=1
        f=rt.settled_window(a,True,lambda f:any(titled(f,t) for t in ("Downloads","File Manager +")))
    if titled(f,"Downloads"):return {"status":"PASS" if actions else "ALREADY_DONE","actions":actions}
    if not titled(f,"File Manager +"):raise RuntimeError("Unknown File Manager page; stopped")
    ex.navigate_control(a,lambda n:n.get("text")=="Downloads" and n.get("view_id")==pkg+":id/name" and not n.get("editable"))
    f=rt.settled_window(a,True,lambda f:titled(f,"Downloads"))
    return {"status":"PASS","actions":actions+1}
def text_file_row(f,name,*,search=False):
    pkg="com.alphainventor.filemanager"
    if f.get("package")!=pkg or f.get("truncated") or f.get("sensitive_fields_omitted"):raise RuntimeError("Incomplete File Manager window")
    title="Search: Downloads" if search else "Downloads"
    if sum(n.get("view_id")==pkg+":id/title" and n.get("text")==title for n in f["nodes"])!=1:raise RuntimeError("Downloads not verified")
    hits=[n for n in f["nodes"] if n.get("text")==name and n.get("view_id")==pkg+":id/filename" and not n.get("editable")]
    if len(hits)!=1:raise RuntimeError("Exact filename not visible or ambiguous")
    b=hits[0]["bounds"]
    if len(b)!=4 or not (b[0]<b[2] and b[1]<b[3]):raise RuntimeError("Invalid filename bounds")
    rows=[q for q in f["nodes"] if q.get("view_id")==pkg+":id/item_container" and q.get("clickable") and q.get("enabled",True) and not q.get("editable") and len(q.get("bounds",[]))==4 and q["bounds"][0]<=b[0] and q["bounds"][1]<=b[1] and q["bounds"][2]>=b[2] and q["bounds"][3]>=b[3]]
    if len(rows)!=1:raise RuntimeError("File row absent or ambiguous")
    return rows[0]["id"]
def text_view_verified(f,expected,name):
    """Verify exact named text viewer and ordered, complete visible blocks.
    File Manager + exposes a trailing LF as an empty EditText block.
    Do not strip text, accept substrings, or infer content from a toolbar.
    """
    pkg="com.alphainventor.filemanager";prefix=pkg+":id/"
    import input_runtime as ir
    if f.get("package")!=pkg or not rt.geometry_valid(f) or not isinstance(expected,str) or not expected:
        return False
    if not isinstance(name,str) or not name.endswith(".txt") or not name:return False
    nodes=f["nodes"];wb=f["geometry"]["window_bounds"]
    def inside(b):
        return len(b)==4 and wb[0]<=b[0]<b[2]<=wb[2] and wb[1]<=b[1]<b[3]<=wb[3]
    titles=[n for n in nodes if n.get("class")=="android.widget.TextView" and not n.get("editable") and n.get("text")==name and inside(n.get("bounds",[]))]
    saves=[n for n in nodes if n.get("view_id")==prefix+"menu_save" and n.get("clickable") and not n.get("editable") and inside(n.get("bounds",[]))]
    if len(titles)!=1 or len(saves)!=1 or any(n.get("view_id")==prefix+"filename" for n in nodes):return False
    editors=[n for n in nodes if n.get("editable")]
    if not editors:return False
    if any(n.get("view_id")!=prefix+"edit_line" or n.get("class")!="android.widget.EditText" or not n.get("enabled") or n.get("focused") or n.get("showing_hint") or not inside(n.get("bounds",[])) or not isinstance(n.get("text"),str) or not ir.complete_text(n) for n in editors):return False
    # The viewer renders a vertical stack; adjacent blocks represent LF
    # boundaries. Reject gaps, overlaps, unknown widgets and hidden content.
    editors.sort(key=lambda n:n["bounds"][1])
    if editors[0]["bounds"][1]<max(titles[0]["bounds"][3],saves[0]["bounds"][3]):return False
    for a,b in zip(editors,editors[1:]):
        q,r=a["bounds"],b["bounds"]
        if q[0]!=r[0] or q[2]!=r[2] or q[3]!=r[1]:return False
    return "\n".join(n["text"] for n in editors)==expected
def search_download_row(c,name):
    """Use the existing local search editor plus Android's authorized Enter key."""
    import subprocess,input_runtime as ir
    pkg="com.alphainventor.filemanager"
    e,_=ex.search_editor(c,"filemanager_plus")
    ir.focused_edit(c,pkg,pkg+":id/edit","",name,"all")
    n=e.observe()
    if c("ui-current").get("package")!=pkg or n.get("view_id")!=pkg+":id/edit" or not n.get("focused") or ir.value(n)!=name:
        raise RuntimeError("Search editor changed")
    # This is a local file search only; the command is fixed and no data is interpolated.
    rish=Path.home()/".local/bin/rish"
    if rish.is_file() and os.access(rish,os.X_OK):
        subprocess.run([str(rish),"-c","input keyevent 66"],capture_output=True,text=True,timeout=9,check=True)
    else:
        from surface_display import shell
        shell("input keyevent 66",timeout=9)
    a=e.a
    deadline=time.monotonic()+7
    while time.monotonic()<deadline:
        f=a.observe(True)
        if rt.geometry_valid(f) and any(n.get("view_id")==pkg+":id/title" and n.get("text")=="Search: Downloads" for n in f["nodes"]):
            exact=[n for n in f["nodes"] if n.get("view_id")==pkg+":id/filename" and n.get("text")==name]
            if len(exact)>1:raise RuntimeError("Ambiguous search result")
            if len(exact)==1:return a,text_file_row(f,name,search=True)
        time.sleep(.18)
    raise RuntimeError("Exact local search result not verified")

def open_text_file(c,p):
    import reliability_runtime as rel
    if p.suffix.lower()!=".txt":raise RuntimeError("Only plain text files supported")
    content=rel.text_read(p)
    if not content.strip():raise RuntimeError("Empty text viewer content")
    pkg="com.alphainventor.filemanager"
    downloads(c);a=u.Agent(pkg,c);f=ad.stable(a)
    method="accessibility_exact_file_row"
    try:node=text_file_row(f,p.name)
    except RuntimeError as err:
        if str(err)!="Exact filename not visible or ambiguous":raise
        if any(n.get("text")==p.name and n.get("view_id")==pkg+":id/filename" for n in f["nodes"]):raise
        a,node=search_download_row(c,p.name)
        method="shizuku_exact_local_search"
    if rel.text_read(p)!=content:raise RuntimeError("File content changed before open")
    a.act("click",node)
    for _ in range(15):
        time.sleep(.3)
        try:
            if c("ui-current").get("package")!=pkg:raise RuntimeError("Unexpected viewer; stopped")
            fresh=a.observe(True)
        except RuntimeError as err:
            if str(err)=="Unexpected viewer; stopped":raise
            continue
        if text_view_verified(fresh,content,p.name):
            if rel.text_read(p)!=content:raise RuntimeError("File changed during viewer verification")
            return {"name":p.name,"viewer":pkg,"content_verified":True,"method":method,"clipboard_changed":False}
    raise RuntimeError("Viewer content not verified; no replay")
def navigate(c,goal):
    if goal=="files.downloads":
        d=downloads(c)
    elif goal.startswith("converter."):
        target=goal.split(".",1)[1];a=rt.open_app(er.PKG,c);source=er.state(ad.stable(a))
        if source not in set(er.SAFE)|{"menu"}:a=er.open_menu(c);source="menu"
        d=er.transition(a,target)
    elif goal.startswith(("calculator.","gallery.")):
        if goal.startswith("calculator."):
            a=rt.open_app(er.PKG,c)
            if er.state(ad.stable(a)) in er.SAFE:er.transition(a,"menu")
        d=gr.tab_goal(c,goal)
    else:d=ex.invoke(c,goal)
    if d.get("status") not in {"PASS","ALREADY_DONE"}:raise RuntimeError("Navigation unverified")
    return {"goal":goal,"verified":True}
def matching_marker(f,pkg,view_id,label):
    if f.get("package")!=pkg or not rt.geometry_valid(f):return False
    return sum(n.get("view_id")==view_id and not n.get("editable") and (n.get("text")==label or n.get("description")==label) for n in f["nodes"])==1
def handoff_target(f,pkg,view_id,label):
    if f.get("package")!=pkg or not rt.geometry_valid(f):raise RuntimeError("Incomplete source window")
    hits=[n for n in f["nodes"] if n.get("view_id")==view_id and n.get("text")==label and n.get("enabled",True) and not n.get("editable") and not n.get("checkable")]
    if len(hits)!=1:raise RuntimeError("Source link absent or ambiguous")
    import recipe_runner as recipe
    ident=recipe.target_node(f,label)
    target=next(n for n in f["nodes"] if n.get("id")==ident)
    if target.get("editable") or target.get("checkable") or not target.get("enabled",True):raise RuntimeError("Source is not a navigation control")
    return ident
def handoff(c,package,view_id,label,destination,marker_id,marker):
    # ChatGPT names both endpoints and exact visible controls. No open-app fallback,
    # implicit destination authorization, arbitrary visual clicks, or replay.
    if package==destination:raise ValueError("Cross-app destination required")
    if not(view_id.startswith(package+":id/") or view_id.startswith("android:id/")) or not(marker_id.startswith(destination+":id/") or marker_id.startswith("android:id/")):raise ValueError("Resource package mismatch")
    # Explicit source and destination are verified at execution time.
    current=c("ui-current").get("package")
    if current==destination:
        f=rt.settled_window(u.Agent(destination,c),True,lambda z:matching_marker(z,destination,marker_id,marker))
        return {"package":destination,"status":"ALREADY_DONE","verified":True,"actions":0}
    if current!=package:raise RuntimeError("Unexpected source; no action")
    a=u.Agent(package,c);f=rt.settled_window(a,True);node=handoff_target(f,package,view_id,label)
    started=time.monotonic();a.act("click",node)
    deadline=time.monotonic()+7
    while time.monotonic()<deadline:
        try:current=c("ui-current").get("package")
        except RuntimeError as e:
            if str(e)!="No accessible app window":raise
            time.sleep(.18);continue
        if current==destination:
            f=rt.settled_window(u.Agent(destination,c),True,lambda z:matching_marker(z,destination,marker_id,marker),timeout=max(.1,deadline-time.monotonic()))
            return {"package":destination,"status":"PASS","verified":True,"actions":1,"elapsed_ms":round((time.monotonic()-started)*1000),"backend":"accessibility"}
        if current!=package:raise RuntimeError("Unexpected destination; no replay")
        time.sleep(.18)
    raise RuntimeError("Destination not verified; no replay")
def read_foreground_text(c,pkg,view_id):
    import reliability_runtime as rel
    if c("ui-current").get("package")!=pkg:raise RuntimeError("Expected foreground app absent")
    f=rt.settled_window(u.Agent(pkg,c),True)
    return {"package":pkg,"text":rel.visible_text(f,lambda n:n.get("view_id")==view_id and not n.get("editable")),"clipboard_changed":False,"read_only":True}
def dispatch(c,op,args):
    if op=="dispatch_control":return dispatch_control(c,**args)
    if op in {"match_image_files","locate_visual_template","match_image_variant","locate_visual_variant"}:
        import local_vision as vision
        template=ex.find_local_file(ex.downloads_root(),args["template"])
        transform=args.get("transform","1@0")
        if op in {"locate_visual_template","locate_visual_variant"}:
            return vision.locate_visual_template(c,args["package"],template,float(args["min_score"]),transform)
        source=ex.find_local_file(ex.downloads_root(),args["name"])
        return {"verified":True,"read_only":True,**vision.match_jpeg_files(source,template,float(args["min_score"]),transform)}
    if op=="explore_label":
        import semantic_explore
        return semantic_explore.explore(c,args["package"],args["label"],args["direction"])
    if op=="check_navigation_target":return check_navigation_target(c,args["package"],args["target"])
    if op=="check_local_search":return check_local_search(c,args["app"],args["expected"])
    if op in {"discover_navigation","navigate_tab_auto"}:
        import adaptive_navigation as nav
        return nav.discover(c,args["package"]) if op=="discover_navigation" else nav.navigate(c,args["package"],args["target"])
    if op=="interaction_status":return interaction_status(c)
    if op=="prepare_local_search":return prepare_local_search(c,args["app"])
    if op=="perceive":
        import realtime_runtime as real
        return real.hybrid_perceive(c,args["package"],args["mode"])
    if op in {"stream_status","observe_active_stream","visual_switch_tab"}:
        import realtime_runtime as real
        if op=="stream_status":return real.stream_signal(c("core"))
        if op=="observe_active_stream":return real.observe_active_stream(c)
        return real.visual_switch_tab(c,args["package"],args["source"],args["target"])
    if op=="edit_focused_text":
        from input_runtime import focused_edit
        return {"package":args["package"],**focused_edit(c,**args)}
    if op=="handoff":return handoff(c,**args)
    if op=="read_foreground_text":return read_foreground_text(c,args["package"],args["view_id"])
    if op=="locate_label_in_control":
        import realtime_runtime as real
        return real.locate_label(c,args["package"],args["label"],"visual",args["language"],anchor_view_id=args["view_id"])
    if op in {"sample_ui","wait_control","locate_label","switch_tab","runtime_status"}:
        import realtime_runtime as real
        if op=="runtime_status":
            result=real.production_status(c)
            return result
        pkg=args["package"]
        if op=="sample_ui":
            f=stable_screen(c,pkg)
            mode=real.select_observation(f) if args["mode"]=="auto" else args["mode"]
            return {"package":pkg,"backend":"accessibility" if mode=="semantic" else "window_screenshot",**real.observe_rate(c,pkg,owner_duration("SAMPLE_SECONDS",3),mode=="visual")}
        if op=="locate_label":return real.locate_label(c,pkg,args["label"],args["mode"],args["language"])
        if op=="switch_tab":return real.switch_tab(c,pkg,args["source"],args["target"])
        return {"backend":"accessibility",**real.wait_control(c,pkg,args["view_id"],args["state"])}
    if op=="inspect_app":return inspect(c,args["package"])
    if op=="navigate":return navigate(c,args["goal"])
    if op=="discover_app":
        f=stable_screen(c,args["package"])
        return {"package":args["package"],"controls":discover_controls(f),"geometry_verified":True,"read_only":True}
    if op=="extract_visible_text":
        import reliability_runtime as rel
        f=stable_screen(c,args["package"],True)
        return {"package":args["package"],"text":rel.visible_text(f,lambda n:n.get("view_id")==args["view_id"]),"clipboard_changed":False}
    p=ex.find_local_file(ex.downloads_root(),args["name"])
    if op=="find_file":return {"name":p.name,"size":p.stat().st_size}
    if op=="open_text_file":return open_text_file(c,p)
    if op in {"read_text_file","read_image_file"}:
        import reliability_runtime as rel
        if op=="read_text_file":return {"name":p.name,"text":rel.text_read(p),"clipboard_changed":False}
        return {"name":p.name,**rel.image_read(p,args["language"])}
    # Explicit content verification; bounded to one named file in Downloads.
    actual=ex.hash_local_file(p,owner_count("MAX_VERIFY_BYTES"))
    if actual!=args["sha256"]:raise RuntimeError("Content hash mismatch")
    return {"name":p.name,"matched":True}
def run(c,plan,path,source="gateway"):
    """Preserve the gateway suite API while sharing execution and receipts."""
    import unified_runtime as ur
    d=ur.new(plan,source)
    ar.atomic(path,d,create=True)
    return ur.advance(c,plan,d,path,dispatch=dispatch)

def selftest():
    a={"id":"find","op":"find_file","args":{"name":"a.txt"}}
    b={"id":"hash","op":"verify_file","args":{"name":{"from":"find","field":"name"},"sha256":"a"*64}}
    assert validate([a,b])==[a,b]
    assert resolve(b,{"find":{"name":"a.txt"}})["name"]=="a.txt"
    invalid=[
      [],[b,a],[a,a],[{**a,"op":"send"}],[{**a,"args":{"name":"../secret"}}],
      [{**a,"args":{"name":"a.txt","confirmed":True}}],
      [{**b,"args":{**b["args"],"name":{"from":"find","field":"size"}}}],
      [{"id":"go","op":"navigate","args":{"goal":"messenger.send"}}],
      [{**a,"args":{"name":"/sdcard/Download/a.txt"}}],
      [a]*13,
    ]
    for p in invalid:
        if p==[{**b,"args":{**b["args"],"name":{"from":"find","field":"size"}}}]:pass
        try:validate(p);assert False
        except ValueError:pass
    assert discover_controls({"nodes":[{"clickable":True,"view_id":"test.app:id/a","text":"private","enabled":True}]})==[{"view_id":"test.app:id/a","clickable":True}]
    try:discover_controls({"nodes":[],"sensitive_fields_omitted":True});assert False
    except RuntimeError:pass
    for op,args in (
        ("read_image_file",{"name":"a.jpg","language":"../bad"}),
        ("read_text_file",{"name":"../a.txt"}),
        ("extract_visible_text",{"package":"test.app","view_id":"*"}),
    ):
        try:validate([{"id":"a","op":op,"args":args}]);assert False
        except ValueError:pass
    assert validate([{"id":"go","op":"navigate","args":{"goal":"files.downloads"}}])
    pkg="com.alphainventor.filemanager"
    f={"package":pkg,"nodes":[{"view_id":pkg+":id/title","text":"Downloads"},{"view_id":pkg+":id/filename","text":"a.txt","bounds":[1,2,9,10]},{"view_id":pkg+":id/item_container","id":"row","clickable":True,"bounds":[0,0,10,12]}]}
    assert text_file_row(f,"a.txt")=="row"
    for bad in ({**f,"truncated":True},{**f,"nodes":f["nodes"]+[f["nodes"][-1]]}):
        try:text_file_row(bad,"a.txt");assert False
        except RuntimeError:pass
    geo={"window_bounds_verified":True,"display_id":0,"display_size":[100,100],"window_bounds":[0,0,100,100],"root_bounds":[0,0,100,100]}
    title={"class":"android.widget.TextView","text":"a.txt","bounds":[10,1,70,10]}
    save={"view_id":pkg+":id/menu_save","clickable":True,"bounds":[80,0,100,12]}
    body={"view_id":pkg+":id/edit_line","class":"android.widget.EditText","editable":True,"enabled":True,"text":"marker","bounds":[0,15,100,50]}
    empty=dict(body,text="",bounds=[0,50,100,60])
    viewer={"package":pkg,"geometry":geo,"nodes":[title,save,body]}
    assert text_view_verified(viewer,"marker","a.txt")
    assert not text_view_verified(viewer,"marker plus","a.txt")
    assert text_view_verified(dict(viewer,nodes=[title,save,empty,body]),"marker\n","a.txt")
    assert not text_view_verified(dict(viewer,nodes=[title,save,body,empty]),"marker","a.txt")
    assert not text_view_verified(viewer,"marker","b.txt")
    assert not text_view_verified(dict(viewer,nodes=[title,save,dict(body,focused=True)]),"marker","a.txt")
    assert not text_view_verified(dict(viewer,nodes=[title,save,body,dict(empty,bounds=[0,51,100,61])]),"marker\n","a.txt")
    assert not text_view_verified(dict(viewer,nodes=[title,save,body,dict(empty,text="extra")]),"marker\n","a.txt")
    assert not text_view_verified(dict(viewer,truncated=True),"marker","a.txt")
    assert not text_view_verified(dict(viewer,sensitive_fields_omitted=True),"marker","a.txt")
    assert not text_view_verified(dict(viewer,nodes=[title,save,body,dict(body)]),"marker","a.txt")
    assert validate([{"id":"open","op":"open_text_file","args":{"name":"a.txt"}}])
    assert validate([{"id":"sample","op":"sample_ui","args":{"package":"test.app","mode":"semantic"}}])
    assert validate([{"id":"wait","op":"wait_control","args":{"package":"test.app","view_id":"test.app:id/target","state":"enabled"}}])
    for op,args in (("sample_ui",{"package":"test.app","mode":"continuous"}),("wait_control",{"package":"test.app","view_id":"test.app:id/target","state":"anything"})):
        try:validate([{"id":"bad","op":op,"args":args}]);assert False
        except ValueError:pass
    assert validate([{"id":"status","op":"runtime_status","args":{}}])
    assert validate([{"id":"auto","op":"sample_ui","args":{"package":"test.app","mode":"auto"}}])
    assert validate([{"id":"label","op":"locate_label","args":{"package":"test.app","label":"Bluetooth","mode":"auto","language":"eng"}}])
    assert validate([{"id":"tab","op":"switch_tab","args":{"package":"test.app","source":"Photos","target":"Albums"}}])
    import realtime_runtime as real
    assert real.select_observation({"nodes":[{"class":"android.view.SurfaceView","view_id":"x"}]})=="visual"
    assert real.select_observation({"nodes":[{"clickable":True}]})=="semantic"
    assert real.normalize_label("  MÁY   TÍNH ")=="máy tính"
    fake={"nodes":[{"id":"s","text":"A","class":"android.widget.TextView","view_id":"tab","selected":True,"bounds":[0,0,10,10]},{"id":"t","text":"B","class":"android.widget.TextView","view_id":"tab","bounds":[10,0,20,10]},{"id":"p","clickable":True,"enabled":True,"bounds":[10,0,20,12]}]}
    assert real.tab_target(fake,"A","B")=="p"
    try:real.tab_target({"nodes":fake["nodes"]+[dict(fake["nodes"][2],id="duplicate")]},"A","B");assert False
    except RuntimeError:pass
    editor={"editable":True,"view_id":pkg+":id/edit","hint":"Search","text":"","id":"e"}
    exit_node={"class":"android.widget.ImageButton","description":"Thu gọn","clickable":True,"id":"exit"}
    sf={"package":pkg,"nodes":[editor,exit_node]}
    assert empty_search_exit(sf,pkg)=="exit"
    assert empty_search_exit({**sf,"nodes":[{**editor,"text":"private draft"},exit_node]},pkg) is None
    assert empty_search_exit({**sf,"nodes":[editor,exit_node,dict(exit_node,id="other")]},pkg) is None
    assert empty_search_exit({**sf,"sensitive_fields_omitted":True},pkg) is None
    assert empty_search_exit({**sf,"package":"other.app"},pkg) is None
    source,vid,label,dst,mid,marker=("com.android.settings","com.android.settings:id/title","Bộ nhớ","com.miui.securitycenter","com.miui.securitycenter:id/action_bar_title_expand","Dung lượng lưu trữ")
    hf={"package":source,"geometry":{"window_bounds_verified":True,"display_id":0,"window_bounds":[0,0,100,200],"display_size":[100,200]},"nodes":[{"id":"label","view_id":vid,"text":label,"bounds":[10,10,40,20]},{"id":"row","clickable":True,"bounds":[0,0,80,50]}]}
    assert handoff_target(hf,source,vid,label)=="row"
    assert matching_marker({**hf,"package":dst,"nodes":[{"view_id":mid,"text":marker}]},dst,mid,marker)
    for bad in ({**hf,"truncated":True},{**hf,"sensitive_fields_omitted":True},{**hf,"nodes":hf["nodes"]+[dict(hf["nodes"][0],id="duplicate")]},{**hf,"nodes":[hf["nodes"][0],dict(hf["nodes"][1],checkable=True)]}):
        try:handoff_target(bad,source,vid,label);assert False
        except RuntimeError:pass
    assert handoff_target({**hf,"nodes":hf["nodes"]+[{"editable":True,"focused":True,"text":"draft"}]},source,vid,label)=="row"
    try:handoff(lambda *a:{"package":"other.app"},source,vid,label,dst,mid,"Unknown marker");assert False
    except RuntimeError:pass
    assert validate([{"id":"hop","op":"handoff","args":{"package":source,"view_id":vid,"label":label,"destination":dst,"marker_id":mid,"marker":marker}},{"id":"read","op":"read_foreground_text","args":{"package":{"from":"hop","field":"package"},"view_id":dst+":id/storage_size"}}])
    step={"id":"edit","op":"edit_focused_text","args":{"package":"test.app","view_id":"test.app:id/editor","expected":"abc","text":"Việt","span":"1:2"}}
    assert validate([step])
    assert validate([{**step,"args":{**step["args"],"text":"x"*2001}}])
    for key,val in (("text","\x00"),("span","bad"),("view_id","*")):
        try:validate([{**step,"args":{**step["args"],key:val}}]);assert False
        except ValueError:pass
    assert validate([{"id":"scoped","op":"locate_label_in_control","args":{"package":"test.app","label":"brand name","view_id":"test.app:id/word","language":"eng"}}])
    assert validate([{"id":"stream","op":"stream_status","args":{}},{"id":"watch","op":"observe_active_stream","args":{}}])
    assert validate([{"id":"tab","op":"visual_switch_tab","args":{"package":"com.miui.calculator","source":"Máy tính","target":"Chuyển đổi"}}])
    assert validate([{"id":"perceive","op":"perceive","args":{"package":"test.app","mode":"auto"}}])
    print(json.dumps({"status":"PASS","checks":68,"mock":True}))
def suite():
    marker="POCO-QA-"+uuid.uuid4().hex+".txt";p=ex.downloads_root()/marker
    content=("gateway acceptance "+uuid.uuid4().hex).encode()
    with p.open("xb") as f:f.write(content)
    folder=BASE/"gateway-runs";folder.mkdir(exist_ok=True,mode=0o700)
    path=folder/(uuid.uuid4().hex+".json")
    def step(sid,op,**args):return {"id":sid,"op":op,"args":args}
    plan=[
      step("inspect","inspect_app",package="com.miui.calculator"),
      step("converter","navigate",goal="converter.length"),
      step("area","navigate",goal="converter.area"),
      step("return","navigate",goal="calculator.standard"),
      step("gallery","navigate",goal="gallery.photos"),
      step("albums","navigate",goal="gallery.collections"),
      step("find","find_file",name=marker),
      step("hash","verify_file",name={"from":"find","field":"name"},sha256=hashlib.sha256(content).hexdigest()),
      step("settings","navigate",goal="settings.about"),
      step("inspect_settings","inspect_app",package="com.android.settings")
    ]
    try:
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            with rt.Session() as s:
                if not __import__("realtime_runtime").production_status(s.call)["verified"]:raise RuntimeError("Required runtime capabilities unavailable")
                d,out=run(s.call,plan,path,source='acceptance')
    finally:p.unlink(missing_ok=True)
    print(json.dumps({"passed":len(d["results"]),"expected":len(plan),"state":d["state"],"fixture_cleanup":not p.exists(),"bound_file_verified":out.get("hash",{}).get("matched",False)}),flush=True)
def practical_suite():
    marker="POCO-QA-"+uuid.uuid4().hex+".txt"
    p=ex.downloads_root()/marker
    content="POCO VIEW "+uuid.uuid4().hex
    folder=BASE/"gateway-runs";folder.mkdir(exist_ok=True,mode=0o700)
    path=folder/(uuid.uuid4().hex+".json")
    def step(sid,op,**args):return {"id":sid,"op":op,"args":args}
    plan=[step("clock","discover_app",package="com.android.deskclock"),
          step("downloads","navigate",goal="files.downloads"),
          step("find","find_file",name=marker),
          step("read","read_text_file",name={"from":"find","field":"name"}),
          step("open","open_text_file",name={"from":"find","field":"name"})]
    d={"state":"BLOCKED","results":[]};out={}
    with p.open("x") as fp:fp.write(content)
    try:
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            with rt.Session() as s:
                if not s.call("ping").get("pong"):raise RuntimeError("Core unavailable")
                d,out=run(s.call,plan,path,source='acceptance')
                if out.get("open",{}).get("content_verified"):
                    a=u.Agent("com.alphainventor.filemanager",s.call);f=a.observe(True)
                    if not text_view_verified(f,content,p.name):raise RuntimeError("Viewer changed before return")
                    a.act("back")
    finally:p.unlink(missing_ok=True)
    print(json.dumps({"passed":len(d["results"]),"expected":len(plan),"state":d["state"],"fixture_cleanup":not p.exists(),"bound_text_verified":out.get("read",{}).get("text")==content,"viewer_verified":out.get("open",{}).get("content_verified",False),"clipboard_changed":False}),flush=True)
def input_suite():
    # Exercise the same typed gateway used by real requests, not direct shell input.
    import input_runtime as ir
    rows=[];folder=BASE/"gateway-runs";folder.mkdir(exist_ok=True,mode=0o700)
    pending=BASE/"visual-focus-pending.json"
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        if pending.exists():raise RuntimeError("Pending input recovery")
        for name in ("google_files","xiaomi_files","filemanager_plus"):
            start=time.monotonic()
            row={"app":name,"status":"FAIL","passed":0}
            try:
                with rt.Session() as sess:
                    e,_=ex.search_editor(sess.call,name)
                    if ir.value(e.observe())!="":raise RuntimeError("Editor not empty")
                    pkg,vid=e.a.pkg,e.view_id
                    marker="POCO-QA-"+uuid.uuid4().hex[:8]+" tiếng Việt 😀"
                    target="Việt"+marker[4:]
                    def step(sid,expected,text,span="all"):
                        return {"id":sid,"op":"edit_focused_text","args":{"package":pkg,"view_id":vid,"expected":expected,"text":text,"span":span}}
                    plan=[step("fill","",marker),step("splice",marker,"Việt","0:4"),step("noop",target,target),step("clear",target,"")]
                    path=folder/("focused-edit-"+uuid.uuid4().hex+".json")
                    d,out=run(sess.call,plan,path,source='acceptance')
                    row["passed"]=len(d["results"])
                    if d["state"]!="DONE":raise RuntimeError(d.get("failure",{}).get("reason","Gateway not complete"))
                    if ir.value(e.observe())!="" or pending.exists():raise RuntimeError("Cleanup not verified")
                    if out["noop"]["actions"]!=0 or not all(o["verified"] and not o["submitted"] for o in out.values()):raise RuntimeError("Gateway evidence mismatch")
                    row.update(status="PASS",cleanup_verified=True,no_redundant_action=True,submitted=False)
            except Exception as err:
                row["reason"]=str(err)[:140]
            row["ms"]=round((time.monotonic()-start)*1000);rows.append(row)
            print(json.dumps(row,ensure_ascii=False),flush=True)
            if row["status"]!="PASS" or pending.exists():break
    rt.receipt(rows)
    print(json.dumps({"status":"PASS" if len(rows)==3 and all(r["status"]=="PASS" for r in rows) else "REVIEW_REQUIRED","passed":sum(r["passed"] for r in rows),"expected":12,"apps":sum(r["status"]=="PASS" for r in rows),"pending":pending.exists(),"submitted":False}),flush=True)
def integration_suite():
    marker="POCO-QA-"+uuid.uuid4().hex+".txt"
    p=ex.downloads_root()/marker
    content="POCO-V61 "+uuid.uuid4().hex
    folder=BASE/"gateway-runs";folder.mkdir(exist_ok=True,mode=0o700)
    path=folder/("v61-"+uuid.uuid4().hex+".json")
    def st(i,op,**args):return {"id":i,"op":op,"args":args}
    plan=[st("status","runtime_status"),
          st("clock","switch_tab",package="com.android.deskclock",source="Báo thức",target="Đồng hồ thế giới"),
          st("idempotent","switch_tab",package="com.android.deskclock",source="Báo thức",target="Đồng hồ thế giới"),
          st("clock_back","switch_tab",package="com.android.deskclock",source="Đồng hồ thế giới",target="Báo thức"),
          st("calc","sample_ui",package="com.miui.calculator",mode="auto"),
          st("settings_home","navigate",goal="settings.home"),
          st("semantic","locate_label",package="com.android.settings",label="Bluetooth",mode="auto",language="eng"),
          st("visual","locate_label",package="com.android.settings",label="Bluetooth",mode="visual",language="eng"),
          st("find","find_file",name=marker),
          st("read","read_text_file",name={"from":"find","field":"name"}),
          st("hash","verify_file",name={"from":"find","field":"name"},sha256=hashlib.sha256(content.encode()).hexdigest())]
    d={"state":"BLOCKED","results":[]};out={};setup={}
    with p.open("x") as f:f.write(content)
    try:
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            with rt.Session() as sess:
                # Explicit, separately recorded fixture precondition. Do not
                # weaken switch_tab's required source-state contract.
                import adaptive_navigation as nav
                setup=nav.navigate(sess.call,"com.android.deskclock","Báo thức")
                if setup.get("verified") is not True:raise RuntimeError("Clock setup unverified")
                print(json.dumps({"setup":"clock_source","verified":True,"actions":setup["actions"]}),flush=True)
                d,out=run(sess.call,plan,path,source='acceptance')
    finally:
        # Delete only the exact fixture created by this run.
        if p.exists() and p.read_text()==content:p.unlink()
    checks={"clock_setup":setup.get("verified") is True,"production_readiness":out.get("status",{}).get("verified")==True and out.get("status",{}).get("backend")=="production_runtime",
        "lab_not_active":out.get("status",{}).get("live_projection")==False,
        "tabs_verified":all(out.get(k,{}).get("verified")==True for k in ("clock","idempotent","clock_back")),
        "no_redundant_action":out.get("idempotent",{}).get("actions")==0,
        "semantic_auto":out.get("calc",{}).get("backend")=="accessibility" and out.get("calc",{}).get("fps",0)>=12,
        "label_semantic":out.get("semantic",{}).get("backend")=="accessibility",
        "label_visual":out.get("visual",{}).get("backend")=="tesseract" and out.get("visual",{}).get("verified")==True,
        "file_verified":out.get("read",{}).get("text")==content and out.get("hash",{}).get("matched")==True,
        "fixture_cleanup":not p.exists(),"pending_input":not (BASE/"visual-focus-pending.json").exists()}
    result={"state":"DONE" if d["state"]=="DONE" and all(checks.values()) else "REVIEW_REQUIRED",
       "passed":len(d["results"]),"expected":len(plan),"checks":checks,"checkpoint":str(path),
       "metrics":{"clock_ms":out.get("clock",{}).get("elapsed_ms"),"return_ms":out.get("clock_back",{}).get("elapsed_ms"),
       "semantic_ms":out.get("semantic",{}).get("elapsed_ms"),"ocr_ms":out.get("visual",{}).get("elapsed_ms"),
       "semantic_hz":out.get("calc",{}).get("fps")}}
    report=BASE/"acceptance-runs"/("v61-integration-"+uuid.uuid4().hex+".json");ar.atomic(report,result);result["report"]=str(report)
    print(json.dumps(result),flush=True)
if __name__=="__main__":
    if sys.argv[1:]==["--selftest"]:selftest()
    elif sys.argv[1:]==["--input-suite"]:input_suite()
    elif sys.argv[1:]==["--integration-suite"]:integration_suite()
    elif sys.argv[1:]==["--practical-suite"]:practical_suite()
    elif sys.argv[1:]==["--suite"]:suite()
    elif len(sys.argv)==3 and sys.argv[1] in {"--validate","--execute"}:
        plan=validate(json.loads(sys.argv[2]))
        if sys.argv[1]=="--validate":print(json.dumps({"valid":True,"steps":len(plan)}))
        else:
            import unified_runtime as ur
            d,out=ur.run_plan(plan,source="gateway")
            print(json.dumps({"id":d["id"],"state":d["state"],"outputs":out,"reason":d.get("reason")},ensure_ascii=False))
    else:sys.exit("Use --selftest, --suite, --validate JSON, --execute JSON")
