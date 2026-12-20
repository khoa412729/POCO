"""v7.0: one bounded entry point for the existing POCO capability stack.

The caller supplies a typed plan, not arbitrary executable code. A plan is
bound to its digest; only pending typed dependencies are sealed between verified steps.
There is no remote capture consent, unattended worker or action replay.
"""
import fcntl,hashlib,json,sys,time,uuid,os
from pathlib import Path
import ui_agent as u,universal_runtime as rt,realtime_runtime as rr
import agent_gateway as gw,autonomous_runtime as ar
BASE=u.BASE
VERSION="7.0.0"
ADOPTION_REVISION=7
def category(op):
    try:return gw.CAPABILITIES[op][0]
    except KeyError:raise ValueError("Unknown capability") from None

def members(kind):
    return {op for op,spec in gw.CAPABILITIES.items() if spec[0]==kind}

ALL=set(gw.CAPABILITIES)
META=members("telemetry")
LOCAL_READ=members("local_read")
OBSERVE=members("observe")
NAVIGATE=members("navigate")
EDIT=members("edit")
ACTION=members("dispatch")
# Inspection and discovery may open applications. Only probes that cannot
# change the foreground, editor or files can be re-observed after a lost reply.
READ_ONLY=META|LOCAL_READ|{"interaction_status","runtime_status","check_local_search",
    "check_navigation_target","read_foreground_text","wait_control","locate_label",
    "locate_label_in_control","locate_visual_template","locate_visual_variant"}

def resumable_read(d,plan):
    n=d["next"]
    return (d["state"]=="IN_FLIGHT" and n<len(plan) and
            d.get("active")==plan[n]["id"] and plan[n]["op"] in READ_ONLY)

def interrupted(d,path,reason,*,dispatched=None):
    retry=dispatched is False
    d.update(state="PAUSED" if retry else "BLOCKED",reason=reason,action_dispatched=dispatched,
             recovery="RESUME_FROM_CHECKPOINT" if retry else "RECONCILE_BEFORE_RESUME")
    if retry:d.pop("active",None)
    ar.atomic(path,d)


def catalog():
    return {
        'version': VERSION,
        'adoption_revision': ADOPTION_REVISION,
        'skill': uhci_context(),
        'capabilities': [{'op': op, 'category': category(op), 'read_only': op in READ_ONLY, 'args': gw.SCHEMA[op], 'outputs': gw.OUTPUTS[op]} for op in sorted(ALL)],
        'stream_role': 'advisory_only',
        'planner': 'ChatGPT typed plan',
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
            'auto_entrypoint': '--auto-session SERIAL PACKAGE',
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
            'operations': ['open', 'click', 'set_text', 'assert'],
            'list': {'op': 'job_list', 'offset': 0},
        },
        'arbitrary_action_api': False,
        'semantic_dispatch': 'explicit exact node, effect and authorization; dispatch acknowledgement is not task outcome',
        'adaptive_graph': {
            'max_stages': gw.owner_count('MAX_STAGES'),
            'max_steps': gw.owner_count('MAX_ADAPTIVE_STEPS'),
            'forward_only': True,
            'resume_supported': True,
            'resume': '--adaptive-resume ID GRAPH',
        },
        'goal_agent': {
            'version': '7.1-rc1',
            'max_goals': gw.owner_count('MAX_GOALS'),
            'resume': 'verified_milestone_boundary',
            'dynamic_strategy': True,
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
    import shutil,acc_mobile
    info=catalog()
    info["aliases"]=sorted(u.COMMANDS)
    info["messenger_self_configured"]=bool(os.getenv("POCO_SELF_NAME") or os.getenv("NOVA_SELF_NAME") or (BASE/"messenger.local.json").is_file())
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
    info["acc_mobile"]=acc_mobile.capabilities(native.get("core"))
    info["knowledge"]=knowledge_metadata(BASE, bool(info["skill"].get("available")))
    stream=bool(native.get("core",{}).get("production_projection_revision"))
    for entry in info["capabilities"]:
        if entry["op"]=="observe_active_stream":entry["supported_by_core"]=stream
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
def dependencies(plan,n):
    done={step["id"] for step in plan[:n]}
    return {(ref["from"],ref["field"]) for step in plan[n:] for ref in step["args"].values()
            if isinstance(ref,dict) and ref["from"] in done}

def crypt(operation,d,value):
    import subprocess
    context=json.dumps([d["id"],d["digest"],d["next"]])
    request=json.dumps(dict(operation=operation,context=context,value=value))
    proc=subprocess.run(["node",str(BASE/"checkpoint.cjs")],input=request,capture_output=True,text=True)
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
    if op=="explore_label":return out.get("verified") is True and type(out.get("matched")) is bool and type(out.get("actions")) is int and 0<=out["actions"] and (gw.owner_count("MAX_SCROLLS") is None or out["actions"]<=gw.owner_count("MAX_SCROLLS")) and out.get("read_only") is True and out.get("stored_frames")==0
    if op in {"check_navigation_target","check_local_search"}:return out.get("verified") is True and out.get("read_only") is True and type(out.get("matched")) is bool
    if op=="discover_navigation":return out.get("verified") is True and type(out.get("supported")) is bool and out.get("read_only") is True
    if op=="navigate_tab_auto":return out.get("verified") is True and out.get("status") in {"PASS","ALREADY_DONE"} and out.get("actions") in {0,1}
    if op=="interaction_status":return out.get("verified") is True and type(out.get("available")) is bool
    if op=="prepare_local_search":return out.get("verified") is True and out.get("empty") is True and out.get("submitted") is False and isinstance(out.get("package"),str) and isinstance(out.get("view_id"),str)
    if op=="open_text_file":return out.get("content_verified") is True
    if op=="verify_file":return out.get("matched") is True
    if op in {"inspect_app","discover_app"}:return out.get("geometry_verified") is True
    if op=="observe_active_stream":return out.get("live_progress_verified") is True and out.get("action_authorized") is False
    if op=="stream_status":return out.get("action_authorized") is False
    if op=="sample_ui":return out.get("frames",0)>=2 and out.get("stored_frames")==0
    if op in {"extract_visible_text","read_foreground_text","read_text_file"}:return isinstance(out.get("text"),str)
    if op=="find_file":return type(out.get("size")) is int and out["size"]>=0 and isinstance(out.get("name"),str)
    if op=="read_image_file":return out.get("backend")=="tesseract" and isinstance(out.get("name"),str)
    return False
class InteractionUnavailable(RuntimeError):pass
def guard(c,op):
    # Local file reads and stream telemetry do not touch the pending editor.
    if op in META|LOCAL_READ|{"runtime_status","interaction_status"}:return True
    if op not in READ_ONLY and (BASE/"visual-focus-pending.json").exists():raise InteractionUnavailable("PENDING_EDITOR_RECONCILIATION")
    # No input or app changes during the locally consented stream or Lab.
    status=rr.production_status(c)
    if status["live_projection"]:return False
    capability=("visual" if op in {"locate_visual_template","locate_visual_variant","visual_switch_tab","locate_label_in_control"}
                else "edit" if op in EDIT else "semantic")
    if not status.get("available",{}).get(capability,status["verified"]):
        for key,reason in (("accessibility_bound","ACCESSIBILITY_UNBOUND"),("unlocked","DEVICE_LOCKED"),
                           ("window_available","NO_ACCESSIBLE_WINDOW")):
            if status["checks"].get(key) is False:raise InteractionUnavailable(reason)
        raise RuntimeError("Runtime readiness not verified")
    try:pkg=c("ui-current").get("package")
    except RuntimeError as err:
        if str(err) in u.WINDOW_UNAVAILABLE:raise InteractionUnavailable("NO_ACCESSIBLE_WINDOW") from None
        raise
    if not isinstance(pkg,str) or not pkg:raise RuntimeError("Foreground identity unverified")
    return True
def advance(c,plan,d,path,*,limit=None,budget=None,dispatch=gw.dispatch,gate=guard):
    check(d,plan)
    if json.loads(Path(path).read_text())!=d:raise RuntimeError("Stale checkpoint; no replay")
    if d["state"]=="BLOCKED" or (d["state"]=="IN_FLIGHT" and not resumable_read(d,plan)):
        raise RuntimeError("Review required; no replay")
    if d["state"]=="DONE":return d,{}
    import math
    if limit is None:limit=gw.owner_count("MAX_PLAN_STEPS",len(plan))
    if budget is None:budget=gw.owner_time()
    if type(limit) is not int or limit<1 or isinstance(budget,bool) or not isinstance(budget,(int,float)) or not math.isfinite(budget) or budget<=0:raise ValueError("Plan budget")
    start=time.monotonic();outputs=restore(d,plan);count=0
    if resumable_read(d,plan):
        d.pop("active");d["state"]="READY"
    for key in ("reason","recovery","action_dispatched"):d.pop(key,None)
    while d["next"]<len(plan) and count<limit:
        i=d["next"];step=plan[i];op=step["op"]
        # Budget checked between steps; each underlying operation has its own bound.
        if time.monotonic()-start>=budget:
            d["state"]="PAUSED"
            d["reason"]="STEP_BOUNDARY_BUDGET"
            ar.atomic(path,d);return d,outputs
        try:
            ready=gate(c,op)
            # An active locally consented stream is temporary, not a reason
            # to abandon a plan. Wait only before dispatch, within the owner's
            # existing overall budget. Never stop/restart capture or replay an act.
            while not ready and gate is guard and time.monotonic()-start<budget:
                time.sleep(min(.25,max(0,budget-(time.monotonic()-start))))
                if time.monotonic()-start>=budget:break
                ready=gate(c,op)
            if not ready:
                d["state"]="PAUSED"
                d["reason"]="CONSENTED_CAPTURE_ACTIVE"
                ar.atomic(path,d);return d,outputs
            args=gw.resolve(step,outputs)
        except InteractionUnavailable as err:
            interrupted(d,path,str(err),dispatched=False)
            return d,outputs
        except Exception:
            interrupted(d,path,"PRE_DISPATCH_CHECK_FAILED",dispatched=False)
            return d,outputs
        d.pop("reason",None);d["state"]="IN_FLIGHT";d["active"]=step["id"];ar.atomic(path,d)
        t=time.monotonic()
        try:
            out=dispatch(c,op,args)
            if not result_verified(op,out):raise RuntimeError("Required result evidence absent")
        except Exception as error:
            # A rejection of a later command is not proof that an earlier
            # command in the same step had no effect. Only the single native
            # dispatch can use its own explicit no-dispatch receipt.
            data=error.data if isinstance(error,rt.CommandError) else None
            rejected=op=="dispatch_control" and isinstance(data,dict) and data.get("action_dispatched") is False
            if op in READ_ONLY or rejected:
                reason="DISPATCH_REJECTED" if rejected else "OBSERVATION_UNVERIFIED"
                interrupted(d,path,reason,dispatched=False)
            else:
                interrupted(d,path,"OUTCOME_REVIEW_REQUIRED")
            return d,outputs
        outputs[step["id"]]=out
        row={"id":step["id"],"op":op,"category":category(op),
             "status":"DISPATCHED" if op=="dispatch_control" else
                      "OBSERVED" if op=="runtime_status" and not out["verified"] else "PASS",
             "ms":round((time.monotonic()-t)*1000)}
        # Adaptive branches consume only these booleans, including after process loss.
        for key in ("verified","matched","supported","available","dispatch_verified","outcome_verified","geometry_verified","submitted"):
            if type(out.get(key)) is bool:row[key]=out[key]
        d["results"].append(row);d["next"]+=1;count+=1;d.pop("active",None)
        d["state"]="READY"
        retain(d,plan,outputs)
        ar.atomic(path,d)
        print(json.dumps(row),flush=True)
    d["state"]="DONE" if d["next"]==len(plan) else "PAUSED";ar.atomic(path,d)
    return d,outputs
def create_checkpoint(plan,source="direct"):
    return ar.create_checkpoint(BASE/"unified-runs",new(plan,source))

def load_checkpoint(id):
    return ar.load_checkpoint(BASE/"unified-runs",id)

def selftest():
    import tempfile
    def step(i,op,**args):return {"id":i,"op":op,"args":args}
    plan=[step("meta","stream_status"),step("ready","runtime_status"),step("inspect","inspect_app",package="test.app")]
    calls=[]
    def fake(c,op,args):
        calls.append(op)
        return {"action_authorized":False} if op=="stream_status" else {"verified":True,"checks":{}} if op=="runtime_status" else {"geometry_verified":True}
    def allow(c,op):return True
    with tempfile.TemporaryDirectory(dir=BASE) as td:
        p=Path(td)/"c.json";d=new(plan);ar.atomic(p,d)
        d,out=advance(None,plan,d,p,limit=1,dispatch=fake,gate=allow);assert d["state"]=="PAUSED" and calls==["stream_status"]
        d,out=advance(None,plan,json.loads(p.read_text()),p,dispatch=fake,gate=allow);assert d["state"]=="DONE" and len(calls)==3
        advance(None,plan,d,p,dispatch=fake,gate=allow);assert len(calls)==3
        assert "test.app" not in p.read_text()
        try:check(d,plan[:2]);assert False
        except RuntimeError:pass
        for state in ("BLOCKED","IN_FLIGHT"):
            bad=new(plan);bad["state"]=state;ar.atomic(p,bad)
            try:advance(None,plan,bad,p,dispatch=fake,gate=allow);assert False
            except RuntimeError:assert len(calls)==3
        d=new(plan);ar.atomic(p,d);d,out=advance(None,plan,d,p,dispatch=fake,gate=lambda c,op:False);assert d["state"]=="PAUSED" and d["next"]==0
        d=new(plan);ar.atomic(p,d);d,out=advance(None,plan,d,p,dispatch=lambda *a:{"action_authorized":True},gate=allow);assert d["state"]=="PAUSED" and d["next"]==0
        d=new(plan);ar.atomic(p,d);d,out=advance(None,plan,d,p,dispatch=lambda *a:(_ for _ in ()).throw(RuntimeError("private content")),gate=allow)
        assert d["state"]=="PAUSED" and "private content" not in p.read_text()
        refs=[step("find","find_file",name="a.txt"),step("read","read_text_file",name={"from":"find","field":"name"})]
        assert dependencies(refs,1)=={("find","name")}
        producer=lambda c,op,args:dict(name="a.txt",size=1)
        d=new(refs,"test");ar.atomic(p,d)
        pause,_=advance(None,refs,d,p,limit=1,dispatch=producer,gate=allow)
        assert pause["state"]=="PAUSED" and "a.txt" not in p.read_text()
        consumer=lambda c,op,args:dict(text=args["name"])
        done,out=advance(None,refs,json.loads(p.read_text()),p,dispatch=consumer,gate=allow)
        assert done["state"]=="DONE" and out["read"]["text"]=="a.txt" and "sealed" not in done
        assert not result_verified("visual_switch_tab",{"verified":False})
        assert not result_verified("open_text_file",{"content_verified":False})
        assert not result_verified("sample_ui",{"frames":1,"stored_frames":0})
        try:validate([step("bad","send")]);assert False
        except ValueError:pass
        assert len(catalog()["capabilities"])==len(gw.SCHEMA)
        # Active capture blocks navigation even if a historical receipt exists.
        from unittest.mock import patch
        with patch.object(rr,"production_status",return_value={"live_projection":True,"verified":False}):
            assert guard(None,"navigate")==False and guard(None,"stream_status")==True
    print(json.dumps({"status":"PASS","checks":18,"mock":True}),flush=True)

# UHCI_CONTEXT_ADVISORY_V1
def uhci_context(full=False):
    from pathlib import Path
    folder=Path.home()/"AI-Workspace"/"Knowledge"/"Skills"/"universal-hci"
    result={"name":"universal-hci","version":None,"role":"advisory","available":(folder/"SKILL.md").is_file(),"command":"--skill-context","path":str(folder/"SKILL.md")}
    if result["available"]:
        import re
        version=re.search(r'(?m)^\s*version:\s*["\']?([\w.\-]+)',(folder/"SKILL.md").read_text(encoding="utf8"))
        if version:result["version"]=version.group(1)
    if full and result["available"]:
        for key,rel in (("instructions","SKILL.md"),("interaction","references/interaction.md"),("app_cards","references/app-cards.md")):
            result[key]=(folder/rel).read_text(encoding="utf8")
    return result

DISPATCHING={"set_text","act","job-run","tap","key","swipe","pinch","text_ascii"}

def session_lost(sess):
    try:return sess.needs_recreation()
    except Exception:return True

def serve_virtual(serial,package,*,sdk_controls=False,auto=False,local=False,physical=False):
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
          vb.VirtualSession(serial,package,sdk_controls=sdk_controls,embedded=local,auto=auto))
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
                    out=invoke(op,params)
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
                response={"ok":False,"error":str(e)[:180]}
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

def run_plan(plan,identifier=None,source="direct"):
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        d,p=load_checkpoint(identifier) if identifier else create_checkpoint(plan,source)
        if all(step["op"] in LOCAL_READ for step in plan):
            d,out=advance(None,plan,d,p)
        else:
            with rt.Session() as s:d,out=advance(s.call,plan,d,p)
        return d,out

def main():
    if len(sys.argv)==3 and sys.argv[1]=="--bootstrap-virtual":
        import independent_bootstrap as bootstrap
        print(json.dumps(bootstrap.run(sys.argv[2], virtual=True),ensure_ascii=False));return
    if len(sys.argv)==3 and sys.argv[1]=="--bootstrap":
        import independent_bootstrap as bootstrap
        print(json.dumps(bootstrap.run(sys.argv[2]),ensure_ascii=False));return
    if len(sys.argv)==3 and sys.argv[1]=="--native-cap":
        p=json.loads(sys.argv[2])
        if not isinstance(p,dict) or not isinstance(p.get("op"),str):raise ValueError("Explicit native capability required")
        print(json.dumps(u.invoke("capability",p),ensure_ascii=False));return
    if len(sys.argv)==3 and sys.argv[1] in {"--native-run","--native-status","--native-cancel"}:
        mode=sys.argv[1]
        if mode=="--native-run":
            plan=json.loads(sys.argv[2])
            if not isinstance(plan,dict) or not isinstance(plan.get("job_id"),str):raise ValueError("Explicit job_id required")
            print(json.dumps(u.invoke("job-run",plan),ensure_ascii=False));return
        print(json.dumps(u.invoke("job-status" if mode=="--native-status" else "job-cancel",{"job_id":sys.argv[2]}),ensure_ascii=False));return
    if len(sys.argv)==4 and sys.argv[1] in ("--virtual-session","--virtual-sdk-session","--auto-session","--local-session","--physical-session"):
        serve_virtual(sys.argv[2],sys.argv[3],sdk_controls=sys.argv[1]!="--virtual-session",auto=sys.argv[1]=="--auto-session",local=sys.argv[1]=="--local-session",physical=sys.argv[1]=="--physical-session");return
    if sys.argv[1:]==['--skill-context']:print(json.dumps(uhci_context(True),ensure_ascii=True));return
    if len(sys.argv)>=3 and sys.argv[1] in {"--goal-validate","--goal-execute","--goal-resume"}:
        import goal_agent as ga
        mode=sys.argv[1]
        if len(sys.argv)!=(4 if mode=="--goal-resume" else 3):raise ValueError("Invalid goal command")
        task=ga.validate(json.loads(sys.argv[-1]))
        if mode=="--goal-validate":
            print(json.dumps({"valid":True,"goals":len(task["goals"])}));return
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            d,p=ga.load(sys.argv[2]) if mode=="--goal-resume" else ga.create(task)
            with rt.Session() as sess:d=ga.advance(sess.call,task,d,p)
            print(json.dumps(d,ensure_ascii=False));return
    if (len(sys.argv)==3 and sys.argv[1] in {"--adaptive-validate","--adaptive-execute"}) or (len(sys.argv)==4 and sys.argv[1]=="--adaptive-resume"):
        import adaptive_task as at
        graph=at.validate(json.loads(sys.argv[-1]))
        if sys.argv[1]=="--adaptive-validate":
            print(json.dumps({"valid":True,"stages":len(graph["stages"])}));return
        with open(BASE/"workflow.lock","a") as lock:
            fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
            d,p=at.load(sys.argv[2]) if sys.argv[1]=="--adaptive-resume" else at.create(graph)
            with rt.Session() as sess:d=at.execute(sess.call,graph,d,p)
            print(json.dumps(d,ensure_ascii=False));return
    if sys.argv[1:]==["--selftest"]:selftest();return
    if sys.argv[1:]==["--discover"]:print(json.dumps(discover()));return
    if sys.argv[1:]==["--capabilities"]:print(json.dumps(catalog()));return
    if len(sys.argv)==3 and sys.argv[1]=="--validate":
        print(json.dumps({"valid":True,"steps":len(validate(json.loads(sys.argv[2])))}));return
    if len(sys.argv)==3 and sys.argv[1]=="--execute":plan=validate(json.loads(sys.argv[2]));id=None
    elif len(sys.argv)==4 and sys.argv[1]=="--resume":id=sys.argv[2];plan=validate(json.loads(sys.argv[3]))
    else:raise ValueError("Use --capabilities, --validate PLAN, --execute PLAN, --resume ID PLAN")
    d,out=run_plan(plan,id)
    print(json.dumps({"id":d["id"],"state":d["state"],"passed":sum(row["status"]=="PASS" for row in d["results"]),"dispatched":sum(row["status"]=="DISPATCHED" for row in d["results"]),"total":d["total"],"outputs":out,"reason":d.get("reason"),"recovery":d.get("recovery"),"action_dispatched":d.get("action_dispatched")},ensure_ascii=False))
if __name__=="__main__":main()
