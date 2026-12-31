"""v7.0: one bounded entry point for the existing POCO capability stack.

The caller supplies a typed plan, not arbitrary executable code. A plan is
bound to its digest; only pending typed dependencies are sealed between verified steps.
There is no remote capture consent, unattended worker or action replay.
"""
import fcntl,hashlib,json,re,sys,time,uuid
from pathlib import Path
import ui_agent as u,universal_runtime as rt,realtime_runtime as rr
import agent_gateway as gw,autonomous_runtime as ar
BASE=u.BASE
VERSION="7.0.0"
ADOPTION_REVISION=9
def category(op):
    try:return gw.CAPABILITIES[op][0]
    except KeyError:raise ValueError("Unknown capability") from None

def members(kind):
    return {op for op,spec in gw.CAPABILITIES.items() if spec[0]==kind}

ALL=set(gw.CAPABILITIES)
LOCAL_READ=members("local_read")
OBSERVE=members("observe")
NAVIGATE=members("navigate")
EDIT=members("edit")
ACTION=members("dispatch")
PINNED_UI=frozenset({"interaction_status","runtime_status","dispatch_control","navigate_tab_auto","check_navigation_target"})
# Inspection and discovery may open applications. Only probes that cannot
# change the foreground, editor or files can be re-observed after a lost reply.
READ_ONLY=LOCAL_READ|{"interaction_status","runtime_status","check_local_search",
    "check_navigation_target","read_foreground_text","wait_control","locate_label",
    "locate_label_in_control","locate_visual_template","locate_visual_variant"}

# These open the app they name, so the page that is open now need not be readable.
OPENS_APP={"navigate","navigate_tab_auto","discover_navigation","open_text_file","prepare_local_search",
    "inspect_app","discover_app","extract_visible_text","explore_label","sample_ui","perceive"}

# Yes-or-no answers that a finished step keeps in its receipt. Branches read these.
ANSWERS=("verified","matched","supported","available","dispatch_verified","outcome_verified","geometry_verified","submitted")

def plan_status(d):
    """The shared result word for a plan record; `state` keeps the detail."""
    if d["state"]=="DONE":
        # A step can be accepted by Android without anyone having checked its effect.
        return "DISPATCHED" if any(row["status"]=="DISPATCHED" for row in d["results"]) else "COMPLETED"
    if d["state"]!="PAUSED":return "PENDING"
    if d["next"]:return "PARTIAL"
    return "FAILED" if d.get("action_dispatched") is False else "PENDING"

def interrupted(d,path,reason,*,dispatched=None,error=None):
    retry=dispatched is False
    code=error and u.failure_code(error)
    if code:d["code"]=code
    d.update(state="PAUSED" if retry else "BLOCKED",reason=reason,action_dispatched=dispatched,
             recovery="RESUME_FROM_CHECKPOINT" if retry else "RECONCILE_BEFORE_RESUME")
    if retry:
        d.pop("active",None)
        d.pop("attempt",None)
    ar.atomic(path,d)


def catalog():
    return {
        'version': VERSION,
        'adoption_revision': ADOPTION_REVISION,
        'skill': device_context(),
        'capabilities': [{'op': op, 'via': 'plan', 'category': category(op), 'read_only': op in READ_ONLY, 'args': gw.SCHEMA[op], 'outputs': gw.OUTPUTS[op]} for op in sorted(ALL)],
        'planner': 'ChatGPT typed plan',
        'pinned_ui': {'entrypoint':'--pinned SHA256','stdin':'reviewed task and literal plan','ops':sorted(PINNED_UI)},
        'virtual_backend': {
            'entrypoint': '--virtual-session SERIAL PACKAGE',
            'selection': 'explicit',
            'discovery': '--discover',
            'operations': ['status', 'frame', 'perceive', 'tap', 'key', 'swipe', 'set_text', 'observe', 'act', 'job-run', 'recover', 'close'],
            'sdk_entrypoint': '--virtual-sdk-session SERIAL PACKAGE',
            'sdk_operations': ['pinch', 'text_ascii'],
            'unicode': 'display_scoped_accessibility',
            'automatic_routing': 'Auto paired prefers Embedded Shell, then enrolled ADB. Explicit --physical-session for a foreground target.',
            'paired_target': 'Use paired for the enrolled phone or specify its ADB target',
            'auto_entrypoint': '--auto-session SERIAL PACKAGE [WIDTHxHEIGHT/DPI]',
            'steps': 'app_session.py: open, do and close with short text steps from separate calls',
            'local_entrypoint': '--local-session SERIAL PACKAGE',
            'local_transport': 'embedded_shell_binder via authenticated terminal',
            'automatic_recovery': 'auto switches between requests, reobserve before input, no replay',
        },
        'background_worker': False,
        'independent_bootstrap': {
            'entrypoint': '--bootstrap SERIAL',
            'transport': 'paired ADB',
            'scope': 'Open POCO with its existing enrollment and verify an authenticated ping',
            'isolated': '--bootstrap-virtual SERIAL',
            'status': 'requires_paired_adb',
        },
        'shared_runtime_primitives': {
            'isolated_surface': 'surface_display.ManagedSurfaceSession',
            'region_ocr': 'native_vision.region_ocr / region_labels / locate_cell_label',
            'ordered_navigation': 'adaptive_runtime.OrderedPageSearch',
            'transition_recovery': 'adaptive_runtime.wait_transition',
            'document_picker': 'workflows.document_picker.heading_matches / locate_entry',
            'artifact_integrity': 'execution_engine.stage_verified_files / reconcile_inventory',
            'parallel_pipeline': 'autonomous_runtime.run_independent_pipeline',
            'knowledge': str(BASE/'RUNTIME-LEARNED.md'),
        },
        'native_capability_bridge': {
            'revision': 1,
            'entrypoint': '--native-cap JSON',
            'file_transfer': 'native_bridge.py push/pull',
            'ocr': 'Debian Tesseract via native_bridge.py ocr',
            'requires_core_revision': 1,
        },
        'native_jobs': {
            'run': '--native-run PLAN_JSON',
            'status': '--native-status JOB_ID',
            'cancel': '--native-cancel JOB_ID',
            'requires_native_job_revision': 1,
            'scope': 'finite typed jobs; persisted receipts, no automatic replay after process restart',
            'operations': ['open', 'click', 'long_click', 'set_text', 'scroll_forward', 'scroll_backward', 'back', 'assert'],
            'list': {'op': 'job_list', 'offset': 0},
        },
        'arbitrary_action_api': False,
        'semantic_dispatch': 'explicit exact node, effect and authorization; dispatch acknowledgement is not task outcome',
        'uncertain_step': 'Inspect the actual effect. Only for a safe retry append --retry-checked ATTEMPT to the matching resume.',
        'adaptive_graph': {
            'max_stages': ar.owner_count('MAX_STAGES'),
            'max_steps': ar.owner_count('MAX_ADAPTIVE_STEPS'),
            'forward_only': True,
            'resume_supported': True,
            'resume': '--adaptive-resume ID GRAPH',
        },
    }

def knowledge_metadata(root, skill_available):
    from graph_runner import settings_graph
    graph=settings_graph()
    guide=root/"RUNTIME-LEARNED.md"
    result={"path":guide.name,"available":guide.is_file(),"skill_available":skill_available,
            "package":graph["package"],"states":sorted(graph["states"]),"edges":len(graph["edges"]),
            "graph_digest":ar.digest(graph),"observed_edges":0,"verified_runs":0}
    if result["available"]:result["sha256"]=hashlib.sha256(guide.read_bytes()).hexdigest()
    path=root/"route-evidence.json"
    if not path.exists():return result
    try:
        db=json.loads(path.read_text())
        if db.get("package")!=graph["package"] or db.get("graph_digest")!=result["graph_digest"]:
            result["evidence"]="unbound_or_prior_graph"
            return result
        known={edge["from"]+"->"+edge["to"] for edge in graph["edges"]}
        result.update(evidence="recorded_transitions",verified_runs=len(set(db["runs"])),
                      observed_edges=sum(db["edges"].get(edge,{}).get("verified_count",0)>0 for edge in known))
    except (OSError,ValueError,AttributeError,KeyError,TypeError):
        result["evidence"]="unreadable"
    return result

def discover():
    import shutil
    info=catalog()
    info["aliases"]=sorted(u.COMMANDS)
    import native_vision as nv, local_vision as lv, poco_connect
    packs,system=nv.language_sources()
    info["perception"]={"tesseract":bool(shutil.which("tesseract")),
                        "languages":sorted(packs|system),"guest_models":sorted(packs),
                        "native_pixel_matcher":lv._COARSE_NATIVE is not None}
    info["artifacts"]={"identity":["name","size","sha256"],"inventory":"exact_name_size_multiset",
                       "downloads_available":False,"transfer":"native_bridge.py"}
    try:info["artifacts"]["downloads_available"]=gw.ex.downloads_root().is_dir()
    except (OSError,RuntimeError):pass
    info["virtual_backend"].update(capture="android_surface", owner="installed_apk",
                                      external_adb=bool(shutil.which("adb")))
    native=info["native"]={"connected":False}
    try:
        with rt.Session() as s:
            native["connected"]=True
            native["core"]=s.call("core")
            native["catalog"]=s.call("capability",{"op":"catalog"})
            native["readiness"]=rr.production_status(s.call,core=native["core"],ping=s.handshake)
            advertised=native["catalog"]
            native["connectivity"]=poco_connect.snapshot(native["core"],advertised)
            info["virtual_backend"]["embedded_shell"]=native["connectivity"]["embedded_shell"]
            info["virtual_backend"]["adb_endpoint_synced"]=native["connectivity"]["adb_endpoint_synced"]
            if "job_list" not in advertised.get("operations",()):info["native_jobs"].pop("list",None)
            if advertised.get("jobs",{}).get("actions"):
                info["native_jobs"]["operations"]=advertised["jobs"]["actions"]
                info["native_jobs"]["contract"]=advertised["jobs"]
    except (OSError,RuntimeError,ValueError) as error:
        native["error"]=str(error)[:180]
    info["knowledge"]=knowledge_metadata(BASE, bool(info["skill"].get("available")))
    return info

def validate(plan):
    gw.validate(plan)
    return plan
digest=ar.digest
def new(plan,source="direct"):
    validate(plan)
    return {"source":source,"version":VERSION,"id":uuid.uuid4().hex,"digest":digest(plan),"total":len(plan),
            "next":0,"state":"READY","results":[]}
def check(d,plan):
    validate(plan)
    if d.get("version")!=VERSION or d.get("digest")!=digest(plan) or d.get("total")!=len(plan):
        raise RuntimeError("Plan/checkpoint mismatch")
    n=d.get("next");rows=d.get("results")
    if type(n) is not int or not 0<=n<=len(plan) or not isinstance(rows,list) or len(rows)!=n:
        raise RuntimeError("Invalid checkpoint progress")
    for step,row in zip(plan,rows):
        allowed={"PASS"} # Older completed receipts used PASS for all step kinds.
        if step["op"]=="dispatch_control":allowed.add("DISPATCHED")
        if step["op"]=="runtime_status":allowed.add("OBSERVED")
        if row.get("id")!=step["id"] or row.get("op")!=step["op"] or row.get("status") not in allowed:
            raise RuntimeError("Invalid checkpoint receipt")
    if d.get("state") not in {"READY","PAUSED","DONE","BLOCKED","IN_FLIGHT"}:
        raise RuntimeError("Invalid checkpoint state")
    if d["state"]=="DONE" and n!=len(plan):raise RuntimeError("Incomplete DONE")
    if d["state"] in {"READY","PAUSED","DONE"} and "active" in d:raise RuntimeError("Unexpected active step")
    if d["state"] in {"BLOCKED","IN_FLIGHT"} and (n==len(plan) or d.get("active")!=plan[n]["id"]):
        raise RuntimeError("Interrupted step mismatch")
    if "attempt" in d and ("active" not in d or not isinstance(d["attempt"],str)
                           or not re.fullmatch("[0-9a-f]{32}",d["attempt"])):
        raise RuntimeError("Invalid interrupted attempt")
def dependencies(plan,n):
    done={step["id"] for step in plan[:n]}
    return {(ref["from"],ref["field"]) for step in plan[n:] for ref in step["args"].values()
            if isinstance(ref,dict) and ref["from"] in done}

def crypt(operation,d,value):
    import subprocess
    context=json.dumps([d["id"],d["digest"],d["next"]])
    request=json.dumps(dict(operation=operation,context=context,value=value))
    proc=subprocess.run(["node",str(BASE/"checkpoint.cjs")],input=request,capture_output=True,text=True,
                        env=u.node_environment(bridge=False))
    if proc.returncode:raise RuntimeError("Checkpoint dependency unavailable or invalid") from None
    return json.loads(proc.stdout)

def restore(d,plan):
    needed=dependencies(plan,d["next"])
    if not needed:return {}
    if not d.get("sealed"):raise RuntimeError("Missing checkpoint dependency; no replay")
    data=crypt("open",d,d["sealed"])
    if {(key,field) for key,fields in data.items() for field in fields}!=needed:
        raise RuntimeError("Checkpoint dependency mismatch")
    return data

def retain(d,plan,outputs):
    needed={}
    for key,field in dependencies(plan,d["next"]):
        needed.setdefault(key,{})[field]=outputs[key][field]
    if needed:d["sealed"]=crypt("seal",d,needed)
    else:d.pop("sealed",None)

def result_verified(op,out):
    if not isinstance(out,dict):return False
    if op=="dispatch_control":return out.get("dispatch_verified") is True and out.get("outcome_verified") is False
    if op=="runtime_status":return type(out.get("verified")) is bool and isinstance(out.get("checks"),dict)
    if op in {"perceive","locate_label","locate_label_in_control","wait_control",
              "navigate","handoff","switch_tab","visual_switch_tab","edit_focused_text"}:
        return out.get("verified") is True
    if op in {"match_image_files","locate_visual_template","match_image_variant","locate_visual_variant"}:return out.get("verified") is True and out.get("read_only") is True and type(out.get("matched")) is bool
    if op=="explore_label":return out.get("verified") is True and type(out.get("matched")) is bool and type(out.get("actions")) is int and 0<=out["actions"] and (ar.owner_count("MAX_SCROLLS") is None or out["actions"]<=ar.owner_count("MAX_SCROLLS")) and out.get("read_only") is True and out.get("stored_frames")==0
    if op in {"check_navigation_target","check_local_search"}:return out.get("verified") is True and out.get("read_only") is True and type(out.get("matched")) is bool
    if op=="discover_navigation":return out.get("verified") is True and type(out.get("supported")) is bool and out.get("read_only") is True
    if op=="navigate_tab_auto":return out.get("verified") is True and out.get("status") in {"PASS","ALREADY_DONE"} and out.get("actions") in {0,1}
    if op=="interaction_status":return out.get("verified") is True and type(out.get("available")) is bool
    if op=="prepare_local_search":return out.get("verified") is True and out.get("empty") is True and out.get("submitted") is False and isinstance(out.get("package"),str) and isinstance(out.get("view_id"),str)
    if op=="open_text_file":return out.get("content_verified") is True
    if op=="verify_file":return out.get("matched") is True
    if op in {"inspect_app","discover_app"}:return out.get("geometry_verified") is True
    if op=="sample_ui":return out.get("frames",0)>=2 and out.get("stored_frames")==0
    if op in {"extract_visible_text","read_foreground_text","read_text_file"}:return isinstance(out.get("text"),str)
    if op=="find_file":return type(out.get("size")) is int and out["size"]>=0 and isinstance(out.get("name"),str)
    if op=="read_image_file":return out.get("backend")=="tesseract" and isinstance(out.get("name"),str)
    return False
class InteractionUnavailable(RuntimeError):pass
def guard(c,op):
    # Local file reads need no screen.
    if op in LOCAL_READ|{"runtime_status","interaction_status"}:return True
    status=rr.production_status(c)
    capability=("visual" if op in {"locate_visual_template","locate_visual_variant","visual_switch_tab","locate_label_in_control"}
                else "edit" if op in EDIT else "semantic")
    if not status.get("available",{}).get(capability,status["verified"]):
        reason=rr.screen_reason(status)
        if reason:raise InteractionUnavailable(reason)
        raise RuntimeError("Runtime readiness not verified")
    if op in OPENS_APP:return True
    try:pkg=c("ui-current").get("package")
    except RuntimeError as err:
        if u.failure_code(err) in u.WINDOW_UNAVAILABLE:raise InteractionUnavailable(rr.no_window(status)) from None
        raise
    if not isinstance(pkg,str) or not pkg:raise RuntimeError("Foreground identity unverified")
    return True
def checked_arguments(step,outputs,reviewed,index):
    args=gw.resolve(step,outputs)
    if reviewed is not None and digest(dict(id=step["id"],op=step["op"],args=args))!=reviewed[index]:
        raise ValueError("Resolved step differs from reviewed invocation")
    return args

def observed_outcome(c,step,outputs,reviewed,index):
    """Use only a read-only postcondition. A missing match cannot prove non-delivery."""
    if step["op"]!="navigate_tab_auto":return None
    args=checked_arguments(step,outputs,reviewed,index)
    observed=gw.check_navigation_target(c,args["package"],args["target"])
    if (result_verified("check_navigation_target",observed) and observed["matched"]
            and observed.get("package")==args["package"]):
        return dict(package=args["package"],target=args["target"],verified=True,actions=0,status="ALREADY_DONE")

def advance(c,plan,d,path,*,limit=None,budget=None,dispatch=gw.dispatch,gate=guard,retry_checked=None,reviewed=None):
    check(d,plan)
    if (d.get("source")=="pinned") != (reviewed is not None):
        raise RuntimeError("Checkpoint requires its original launcher")
    if json.loads(Path(path).read_text())!=d:raise RuntimeError("Stale checkpoint; no replay")
    pending=d["state"] in {"BLOCKED","IN_FLIGHT"} and plan[d["next"]]["op"] not in READ_ONLY
    if retry_checked is not None and (not pending or retry_checked!=d.get("attempt")):
        raise RuntimeError("Retry does not match interrupted attempt")
    if d["state"]=="DONE":return d,{}
    import math
    if limit is None:limit=ar.owner_count("MAX_PLAN_STEPS",len(plan))
    if budget is None:budget=ar.owner_time(None)
    if type(limit) is not int or limit<1 or budget is not None and (isinstance(budget,bool) or not isinstance(budget,(int,float)) or not math.isfinite(budget) or budget<=0):raise ValueError("Plan budget")
    start=time.monotonic();outputs=restore(d,plan);count=0
    recovered=None
    if pending and retry_checked is None:
        try:recovered=observed_outcome(c,plan[d["next"]],outputs,reviewed,d["next"])
        except Exception:pass  # No reliable observation, keep the uncertain receipt.
        if recovered is None:
            if d["state"]!="BLOCKED" or "attempt" not in d:
                d.setdefault("attempt",uuid.uuid4().hex)  # Pre-upgrade interrupted checkpoint.
                interrupted(d,path,"OUTCOME_REVIEW_REQUIRED")
            return d,{}
    d.pop("active",None);d.pop("attempt",None);d["state"]="READY"
    for key in ("reason","code","recovery","action_dispatched"):d.pop(key,None)
    while d["next"]<len(plan) and count<limit:
        i=d["next"];step=plan[i];op=step["op"]
        # Budget checked between steps; each underlying operation has its own bound.
        if recovered is None and budget is not None and time.monotonic()-start>=budget:
            d["state"]="PAUSED"
            d["reason"]="STEP_BOUNDARY_BUDGET"
            ar.atomic(path,d);return d,outputs
        try:
            if recovered is None and not gate(c,op):
                d["state"]="PAUSED"
                d["reason"]="NOT_READY"
                ar.atomic(path,d);return d,outputs
            args=checked_arguments(step,outputs,reviewed,i)
        except InteractionUnavailable as err:
            interrupted(d,path,str(err),dispatched=False)
            return d,outputs
        except Exception as error:
            interrupted(d,path,"PRE_DISPATCH_CHECK_FAILED",dispatched=False,error=error)
            return d,outputs
        if recovered is None:
            d.pop("reason",None);d["state"]="IN_FLIGHT";d["active"]=step["id"]
            if op not in READ_ONLY:d["attempt"]=uuid.uuid4().hex
            ar.atomic(path,d)
        t=time.monotonic()
        try:
            out=dispatch(c,op,args) if recovered is None else recovered
            if not result_verified(op,out):raise RuntimeError("Required result evidence absent")
        except Exception as error:
            # A rejection of a later command is not proof that an earlier
            # command in the same step had no effect. Only the single native
            # dispatch can use its own explicit no-dispatch receipt.
            data=error.data if isinstance(error,rt.CommandError) else None
            rejected=op=="dispatch_control" and isinstance(data,dict) and data.get("action_dispatched") is False
            if op in READ_ONLY or rejected:
                reason="DISPATCH_REJECTED" if rejected else "OBSERVATION_UNVERIFIED"
                interrupted(d,path,reason,dispatched=False,error=error)
            else:
                interrupted(d,path,"OUTCOME_REVIEW_REQUIRED",error=error)
            return d,outputs
        outputs[step["id"]]=out
        row={"id":step["id"],"op":op,"category":category(op),
             "status":"DISPATCHED" if op=="dispatch_control" else
                      "OBSERVED" if op=="runtime_status" and not out["verified"] else "PASS",
             "ms":round((time.monotonic()-t)*1000)}
        # Adaptive branches consume only these booleans, including after process loss.
        for key in ANSWERS:
            if type(out.get(key)) is bool:row[key]=out[key]
        if recovered is not None:
            row["reconciled"]=True
            recovered=None
        d.pop("attempt",None)
        d["results"].append(row);d["next"]+=1;count+=1;d.pop("active",None)
        d["state"]="READY"
        retain(d,plan,outputs)
        ar.atomic(path,d)
        if reviewed is None:print(json.dumps(row),flush=True)
    d["state"]="DONE" if d["next"]==len(plan) else "PAUSED";ar.atomic(path,d)
    return d,outputs
def create_checkpoint(plan,source="direct"):
    return ar.create_checkpoint(BASE/"unified-runs",new(plan,source))

def load_checkpoint(id):
    return ar.load_checkpoint(BASE/"unified-runs",id)


def device_context(full=False):
    """Expose the phone entry guide. Shared interaction details are read on demand."""
    from pathlib import Path
    import re
    home = Path.home() / "AI-Workspace"
    entry = home / "Knowledge/Skills/poco/SKILL.md"
    if not entry.is_file():
        entry = home / "Repositories/Fundamentals/ai-skills/local/poco/SKILL.md"
    result = {"name": "poco", "role": "advisory", "available": entry.is_file(),
              "command": "--skill-context", "path": str(entry), "version": None}
    if result["available"]:
        guide = entry.read_text(encoding="utf8")
        version = re.search(r'(?m)^\s*version:\s*["\x27]?([\w.\-]+)', guide)
        if version:
            result["version"] = version.group(1)
        if full:
            result["poco"] = guide
    return result

DISPATCHING={"set_text","act","job-run","tap","key","swipe","pinch","text_ascii"}

def session_lost(sess):
    try:return sess.needs_recreation()
    except Exception:return True

def serve_virtual(serial,package,*,sdk_controls=False,auto=False,local=False,physical=False,size=None):
    # Explicit backend selection; the physical gateway is unchanged.
    import virtual_backend as vb
    started=time.monotonic()
    route=vb.choose_backend(serial,package) if auto else {"backend":"physical" if physical else "virtual","package":package,"reason":"explicit"}
    physical=route["backend"]=="physical"
    local=local or route.get("transport")=="embedded_local"
    from contextlib import ExitStack
    pool=ExitStack()
    connection=None
    def invoke(action,params=None):
        nonlocal connection
        if connection is None:
            connection=pool.enter_context(rt.Session())
        return connection.call(action,params)
    if local:
        route["transport"]="embedded_local"
    sess=(vb.PhysicalSession(serial,package,call=invoke) if physical else
          vb.VirtualSession(serial,package,*(size or ()),sdk_controls=sdk_controls,embedded=local,auto=auto))
    try:
        sess.__enter__()
        commands=["status","set_text","observe","act","job-run","close"]
        if not physical:
            commands.extend(["frame","perceive","tap","key","swipe","recover"])
            if sess.sdk_controls:
                commands.append("text_ascii")
                if sess.owner.touch:commands.append("pinch")
            route["transport"]="embedded_local" if local else "paired_adb"
        print(json.dumps({"state":"READY","backend":route["backend"],"route":route,"display":sess.did,"package":package,"commands":commands,"sdk_controls":"pinch" in commands}),flush=True)
        pending=None
        observations=("observe","perceive","frame")
        for line in sys.stdin:
            op=None
            dispatching=False
            try:
                req=json.loads(line);op=req.get("op")
                if op=="close":break
                if op not in commands:raise ValueError("Operation unavailable on selected backend")
                recovery=None
                if not physical and op!="recover":
                    sess,recovery=vb.preflight_recovery(sess)
                    if recovery is not None:
                        pending=recovery
                    if pending is not None and op in DISPATCHING:
                        print(json.dumps({"ok":False,"op":op,"state":"REOBSERVE_REQUIRED","recovery":pending,"action_dispatched":False}),flush=True)
                        continue
                dispatching=op in DISPATCHING
                if op=="recover":
                    sess,out=sess.recover()
                    pending=out
                elif op=="status":
                    a=sess.check();out={"transport":"physical" if physical else sess.transport,"display":sess.did,"package":package,"host":a.get(0),"uptime_ms":round((time.monotonic()-started)*1000)}
                elif op=="frame":
                    seq,data=sess.capture();p=Path(sess.tmp.name)/"latest.png"
                    p.write_bytes(data);p.chmod(0o600)
                    out={"display":sess.did,"frame":seq,"path":str(p),"size":[sess.width,sess.height],"read_only":True,"capture_backend":sess.frame_backend}
                elif op=="perceive":
                    import multimodal_runtime as mm
                    out=mm.perceive(sess,invoke,language=req.get("language","eng+vie"),region=req.get("region",(0,0,1,1)))
                elif op=="tap":out=sess.tap(req["x"],req["y"],req.get("source","touchscreen"))
                elif op=="key":out=sess.key(req["key"])
                elif op=="swipe":out=sess.swipe(req["x1"],req["y1"],req["x2"],req["y2"],req.get("duration",300))
                elif op=="pinch":out=sess.pinch(req["x1"],req["y1"],req["x2"],req["y2"])
                elif op=="text_ascii":out=sess.sdk_text(req["text"])
                elif op=="set_text":out=sess.set_text(req["view_id"],req["expected"],req["text"],call=invoke)
                elif op in ("observe","act"):
                    sess.check()
                    params=dict(req.get("params",{}))
                    params.setdefault("package",package)
                    params["display_id"]=sess.did
                    if op=="observe" and req.get("settled"):
                        out=rt.settled_content(u.Agent(params["package"],invoke,display_id=sess.did))
                    else:out=invoke(op,params)
                    sess.check()
                elif op=="job-run":
                    import copy
                    sess.check()
                    plan=copy.deepcopy(req["plan"])
                    for step in plan["steps"]:
                        if step.get("action")=="open":
                            step.setdefault("package",package)
                            step["display_id"]=sess.did
                        for key in ("target","post"):
                            if key in step:
                                step[key].setdefault("package",package)
                                step[key]["display_id"]=sess.did
                    out=invoke("job-run",plan)
                    sess.check()
                else:raise ValueError("Unknown virtual operation")
                response={"ok":True,"op":op,"result":out}
                # Status, a failed read or another input cannot acknowledge a new display.
                if pending is not None:
                    response["recovery"]=pending
                    if op in observations:
                        if op=="observe" and (out.get("package")!=package or not out.get("snapshot")
                                or out.get("geometry",{}).get("display_id")!=sess.did):
                            raise RuntimeError("Recovery observation does not match target")
                        pending=None
                    else:
                        response["reobserve_required"]=True
                print(json.dumps(response),flush=True)
            except Exception as e:
                response={"ok":False,"error":str(e)[:500]}
                if u.failure_code(e):response["code"]=u.failure_code(e)
                # The phone's own receipt: which step stopped, and what it saw.
                for key in ("status","data"):
                    if isinstance(e,u.CommandError) and getattr(e,key) is not None:response[key]=getattr(e,key)
                # Input may have reached Android before the display owner died: never claim either way.
                if not physical and isinstance(op,str) and op in DISPATCHING:
                    if not dispatching:
                        response.update(op=op,action_dispatched=False)
                    elif not isinstance(e,ValueError) and session_lost(sess):
                        pending={"transport":sess.transport,"replayed_actions":0,"outcome_uncertain":True}
                        response.update(op=op,state="REOBSERVE_REQUIRED",action_dispatched=None,outcome_uncertain=True)
                print(json.dumps(response),flush=True)
    finally:
        pool.close()
        sess.close()
    close_result={"state":"CLOSED","display":sess.did,"remaining_displays":None}
    if not physical:
        try:close_result["remaining_displays"]=sorted(vb.surface.displays(sess.argv))
        except Exception as e:close_result["cleanup_verification_error"]=str(e)[:180]
    print(json.dumps(close_result),flush=True)

def run_plan(plan,identifier=None,source="direct",*,retry_checked=None):
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        d,p=load_checkpoint(identifier) if identifier else create_checkpoint(plan,source)
        if all(step["op"] in LOCAL_READ for step in plan):
            d,out=advance(None,plan,d,p,retry_checked=retry_checked)
        else:
            with rt.Session() as s:d,out=advance(s.call,plan,d,p,retry_checked=retry_checked)
        return d,out

def pinned_plan(raw,expected):
    """The trusted launcher supplies the expected hash independently of the input."""
    if hashlib.sha256(raw).hexdigest()!=expected:
        raise ValueError("Invocation changed")

    def distinct(pairs):
        result=dict(pairs)
        if len(result)!=len(pairs):raise ValueError("Duplicate field")
        return result

    request=json.loads(raw.decode("utf-8"),object_pairs_hook=distinct)
    if not isinstance(request,dict) or set(request) not in (
            {"task","plan"},{"task","plan","resume"},{"task","plan","resume","retry_checked"}):
        raise ValueError("Invalid invocation")
    for field in ("task","resume","retry_checked"):
        if field in request and (not isinstance(request[field],str) or not re.fullmatch("[a-f0-9]{32}",request[field])):
            raise ValueError("Invalid invocation identifier")
    task=request["task"]
    plan=validate(request["plan"])
    for step in plan:
        if step["op"] not in PINNED_UI or any(isinstance(v,dict) for v in step["args"].values()):
            raise ValueError("Expected literal UI steps")
    reviewed=tuple(digest(step) for step in plan)
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        if "resume" in request:
            d,path=load_checkpoint(task)
            check(d,plan)
            if d["source"]!="pinned" or d["state"]=="DONE" or request["resume"]!=d.get("resume"):
                raise RuntimeError("Stale resume")
            if "retry_checked" in request and request["retry_checked"]!=d.get("attempt"):
                raise RuntimeError("Stale retry")
        else:
            d=new(plan,"pinned")
            d["id"]=task
            path=BASE/"unified-runs"/(task+".json")
            if path.exists():raise RuntimeError("Duplicate invocation")
        with rt.Session() as session:
            d["resume"]=uuid.uuid4().hex
            if "resume" in request:ar.atomic(path,d)
            else:d,path=ar.create_checkpoint(path.parent,d)
            d,_=advance(session.call,plan,d,path,dispatch=gw.dispatch,gate=guard,
                        retry_checked=request.get("retry_checked"),reviewed=reviewed)
        receipt={"state":d["state"],"status":plan_status(d),"completed":d["next"]}
        if d["state"]!="DONE":receipt["resume"]=d["resume"]
        if "attempt" in d:receipt["attempt"]=d["attempt"]
        return receipt

def native(command,params):
    """Print the phone's answer. A refusal is an answer too, with its code and receipt, and exits with 1."""
    try:print(json.dumps(u.invoke(command,params),ensure_ascii=False))
    except u.CommandError as e:
        print(json.dumps({"ok":False,"status":e.status,"code":e.code,"error":str(e),"data":e.data},ensure_ascii=False))
        sys.exit(1)

def main():
    if sys.argv[1:2]==["--pinned"]:
        try:
            if len(sys.argv)!=3:raise ValueError("Invalid arguments")
            receipt=pinned_plan(sys.stdin.buffer.read(),sys.argv[2])
        except Exception:
            print(json.dumps({"status":"UNVERIFIED","recovery":"CHECK_LOCAL_CHECKPOINT"}))
            raise SystemExit(1) from None
        print(json.dumps(receipt))
        return
    if len(sys.argv)==3 and sys.argv[1]=="--bootstrap-virtual":
        import independent_bootstrap as bootstrap
        print(json.dumps(bootstrap.run(sys.argv[2], virtual=True),ensure_ascii=False));return
    if len(sys.argv)==3 and sys.argv[1]=="--bootstrap":
        import independent_bootstrap as bootstrap
        print(json.dumps(bootstrap.run(sys.argv[2]),ensure_ascii=False));return
    if len(sys.argv)==3 and sys.argv[1]=="--native-cap":
        p=json.loads(sys.argv[2])
        if not isinstance(p,dict) or not isinstance(p.get("op"),str):raise ValueError("Explicit native capability required")
        native("capability",p);return
    if len(sys.argv)==3 and sys.argv[1] in {"--native-run","--native-status","--native-cancel"}:
        mode=sys.argv[1]
        if mode=="--native-run":
            plan=json.loads(sys.argv[2])
            if not isinstance(plan,dict) or not isinstance(plan.get("job_id"),str):raise ValueError("Explicit job_id required")
            native("job-run",plan);return
        native("job-status" if mode=="--native-status" else "job-cancel",{"job_id":sys.argv[2]});return
    if len(sys.argv) in (4,5) and sys.argv[1] in ("--virtual-session","--virtual-sdk-session","--auto-session","--local-session","--physical-session"):
        # Some layouts need the phone's own size: WIDTHxHEIGHT/DPI, for example 1268x2756/520.
        size=re.fullmatch(r"(\d+)x(\d+)/(\d+)",sys.argv[4]) if len(sys.argv)==5 else None
        if len(sys.argv)==5 and (size is None or sys.argv[1]=="--physical-session"):raise ValueError("Display size: WIDTHxHEIGHT/DPI on a hidden display")
        serve_virtual(sys.argv[2],sys.argv[3],sdk_controls=sys.argv[1]!="--virtual-session",auto=sys.argv[1]=="--auto-session",local=sys.argv[1]=="--local-session",physical=sys.argv[1]=="--physical-session",size=size and tuple(map(int,size.groups())));return
    if sys.argv[1:]==['--skill-context']:print(json.dumps(device_context(True),ensure_ascii=True));return
    retry_checked=None
    if len(sys.argv)==6 and sys.argv[1] in {"--resume","--adaptive-resume"} and sys.argv[4]=="--retry-checked":
        retry_checked=sys.argv[5]
        if not re.fullmatch("[0-9a-f]{32}",retry_checked):raise ValueError("Invalid attempt ID")
    resuming=len(sys.argv)==4 or retry_checked is not None
    if (len(sys.argv)==3 and sys.argv[1] in {"--adaptive-validate","--adaptive-execute"}) or (resuming and sys.argv[1]=="--adaptive-resume"):
        import adaptive_task as at
        graph=at.validate(json.loads(sys.argv[3] if resuming else sys.argv[2]))
        if sys.argv[1]=="--adaptive-validate":
            print(json.dumps({"valid":True,"stages":len(graph["stages"])}));return
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            d,p=at.load(sys.argv[2]) if sys.argv[1]=="--adaptive-resume" else at.create(graph)
            with rt.Session() as sess:d=at.execute(sess.call,graph,d,p,retry_checked=retry_checked)
            print(json.dumps(d,ensure_ascii=False));return
    if sys.argv[1:]==["--discover"]:print(json.dumps(discover()));return
    if sys.argv[1:]==["--capabilities"]:print(json.dumps(catalog()));return
    if len(sys.argv)==3 and sys.argv[1]=="--validate":
        print(json.dumps({"valid":True,"steps":len(validate(json.loads(sys.argv[2])))}));return
    if len(sys.argv)==3 and sys.argv[1]=="--execute":plan=validate(json.loads(sys.argv[2]));id=None
    elif resuming and sys.argv[1]=="--resume":id=sys.argv[2];plan=validate(json.loads(sys.argv[3]))
    else:raise ValueError("Use --capabilities, --validate PLAN, --execute PLAN, --resume ID PLAN")
    d,out=run_plan(plan,id,retry_checked=retry_checked)
    print(json.dumps({"id":d["id"],"status":plan_status(d),"state":d["state"],"passed":sum(row["status"]=="PASS" for row in d["results"]),"dispatched":sum(row["status"]=="DISPATCHED" for row in d["results"]),"total":d["total"],"outputs":out,"reason":d.get("reason"),"code":d.get("code"),"recovery":d.get("recovery"),"action_dispatched":d.get("action_dispatched"),"attempt":d.get("attempt")},ensure_ascii=False))
if __name__=="__main__":main()
