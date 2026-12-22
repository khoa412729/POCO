"""Typed plan gateway. ChatGPT plans; POCO executes bounded, verified capabilities."""
import time,re,os
from pathlib import Path
import ui_agent as u,universal_runtime as rt,execution_engine as ex,goal_runtime as gr,exploration_runtime as er,adaptive_runtime as ad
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

NAV=set(gr.GOALS)|ex.settings_goals()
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
