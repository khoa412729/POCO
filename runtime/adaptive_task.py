"""Finite conditional composition of existing Unified Runtime plans.
No new device action primitives; no speculative dispatch or branch replay."""
import uuid,time,re
from pathlib import Path
import unified_runtime as ur,autonomous_runtime as ar
BASE=ur.BASE
REVISION=1
PREDICATES={"interaction_status":"available","discover_navigation":"supported","check_navigation_target":"matched","check_local_search":"matched"}
GOAL_CHECKS={"check_navigation_target","check_local_search"}
TERMINALS={"COMPLETED_PATH","OBSERVATION_ONLY","DEFERRED"}
def validate(graph):
    if not isinstance(graph,dict) or set(graph)!={"stages"}:raise ValueError("Invalid adaptive graph")
    stages=graph["stages"]
    if not isinstance(stages,list) or not ar.count_ok(len(stages),"MAX_STAGES"):raise ValueError("Stage budget")
    ids=[]
    for stage in stages:
        if not isinstance(stage,dict) or set(stage)!={"id","plan","then"}:raise ValueError("Invalid stage")
        sid=stage["id"]
        if not isinstance(sid,str) or not re.fullmatch(r"[a-z][a-z0-9_]{0,23}",sid) or sid in ids:raise ValueError("Invalid stage ID")
        ids.append(sid);ur.validate(stage["plan"])
    if not ar.count_ok(sum(len(s["plan"]) for s in stages),"MAX_ADAPTIVE_STEPS"):raise ValueError("Adaptive step budget")
    reachable={ids[0]}
    for i,stage in enumerate(stages):
        sid=stage["id"];edge=stage["then"]
        if sid not in reachable:raise ValueError("Unreachable stage")
        if not isinstance(edge,dict):raise ValueError("Invalid edge")
        if set(edge)=={"finish","require"}:
            if edge["finish"]!="COMPLETED_PATH":raise ValueError("Goal requirement only for completed path")
            checks=edge["require"]
            if not isinstance(checks,list) or not ar.count_ok(len(checks),"MAX_GOAL_CHECKS") or not all(isinstance(x,str) for x in checks) or len(set(checks))!=len(checks):raise ValueError("Invalid goal requirements")
            by_id={s["id"]:s["op"] for s in stage["plan"]}
            if any(by_id.get(x) not in GOAL_CHECKS for x in checks):raise ValueError("Goal must use independent readback")
            # Require final consecutive readbacks; even an observation that
            # opens another app can invalidate a foreground postcondition.
            tail=stage["plan"][-len(checks):]
            if {s["id"] for s in tail}!=set(checks):raise ValueError("Goal checks must be final steps")
            continue
        if set(edge)=={"finish"}:
            if not isinstance(edge["finish"],str) or edge["finish"] not in TERMINALS:raise ValueError("Invalid terminal")
            continue
        if set(edge)=={"goto"}:targets=[edge["goto"]]
        elif set(edge)=={"if","true","false"}:
            pred=edge["if"]
            if not isinstance(pred,dict) or set(pred)!={"step","field"} or not all(isinstance(v,str) for v in pred.values()):raise ValueError("Invalid predicate")
            op=next((s["op"] for s in stage["plan"] if s["id"]==pred["step"]),None)
            if op not in PREDICATES or pred["field"]!=PREDICATES[op]:raise ValueError("Unreviewed predicate")
            targets=[edge["true"],edge["false"]]
            if targets[0]==targets[1]:raise ValueError("Redundant branch")
        else:raise ValueError("Invalid edge fields")
        if any(not isinstance(t,str) or t not in ids[i+1:] for t in targets):raise ValueError("Forward edges only")
        reachable.update(targets)
    return graph
digest=ar.digest
def create(graph,folder=None,*,source="direct"):
    validate(graph)
    folder=BASE/"adaptive-runs" if folder is None else Path(folder)
    folder.mkdir(mode=0o700,exist_ok=True)
    d={"source":source,"id":uuid.uuid4().hex,"graph_digest":digest(graph),"revision":REVISION,"state":"READY","stages":[]}
    return ar.create_checkpoint(folder,d)
def choose(edge,out):
    if "finish" in edge:return "finish",edge["finish"]
    if "goto" in edge:return "goto",edge["goto"]
    pred=edge["if"];value=out[pred["step"]][pred["field"]]
    if type(value) is not bool:raise RuntimeError("Predicate evidence absent")
    return "true" if value else "false",edge["true" if value else "false"]
def load(identifier):return ar.load_checkpoint(BASE/"adaptive-runs",identifier)

def execute(c,graph,d,path,*,budget=None,dispatch=None,gate=None,child_factory=ur.create_checkpoint):
    validate(graph)
    if d.get("revision")!=REVISION or d.get("graph_digest")!=digest(graph) or d.get("state") not in {"READY","PAUSED","IN_FLIGHT","DONE"}:
        raise RuntimeError("Invalid or blocked adaptive checkpoint")
    if d["state"]=="DONE":return d
    import math
    if budget is None:budget=ar.owner_time()
    if isinstance(budget,bool) or not isinstance(budget,(int,float)) or not math.isfinite(budget) or budget<=0:raise ValueError("Adaptive time budget")
    start=time.monotonic();stages={s["id"]:s for s in graph["stages"]};sid=graph["stages"][0]["id"]
    # Validate the completed path before continuing the recorded child.
    for row in d["stages"]:
        edge=stages[sid]["then"]
        decision=row.get("decision")
        target=edge.get(decision) if decision in ("true","false","goto") else None
        if row["stage"]!=sid or row["state"]!="DONE" or not target or row.get("next_stage")!=target:
            raise RuntimeError("Adaptive path mismatch")
        sid=target
    if d["state"]=="IN_FLIGHT" and "active" not in d:raise RuntimeError("Missing active child")
    d.pop("reason",None)
    def stop(reason,state="BLOCKED"):
        d["state"]=state;d["reason"]=reason;ar.atomic(path,d);return d
    while True:
        remaining=budget-(time.monotonic()-start)
        if remaining<=0:return stop("ADAPTIVE_BUDGET","PAUSED")
        stage=stages[sid]
        if "active" in d:
            active=d["active"]
            if active["stage"]!=sid:raise RuntimeError("Active stage mismatch")
            child,cp=ur.load_checkpoint(active["checkpoint"])
            ur.check(child,stage["plan"])
            if child.get("parent")!=d["id"]:raise RuntimeError("Child identity mismatch")
            if child["state"] in {"IN_FLIGHT","BLOCKED"} and not ur.resumable_read(child,stage["plan"]):return stop("CHILD_OUTCOME_REVIEW_REQUIRED")
        else:
            child,cp=child_factory(stage["plan"])
            child.update(source="adaptive",parent=d["id"])
            ar.atomic(cp,child)
            d["active"]={"stage":sid,"checkpoint":child["id"]}
        d["state"]="IN_FLIGHT";ar.atomic(path,d)
        kw={"budget":remaining}
        if dispatch is not None:kw["dispatch"]=dispatch
        if gate is not None:kw["gate"]=gate
        try:child,out=ur.advance(c,stage["plan"],child,cp,**kw)
        except Exception:return stop("CHILD_OUTCOME_REVIEW_REQUIRED")
        row={"stage":sid,"checkpoint":child["id"],"state":child["state"],"passed":sum(r["status"]=="PASS" for r in child["results"]),"dispatched":sum(r["status"]=="DISPATCHED" for r in child["results"]),"total":child["total"]}
        if child["state"]!="DONE":return stop("CHILD_"+child["state"],"PAUSED" if child["state"]=="PAUSED" else "BLOCKED")
        d["stages"].append(row);d.pop("active",None)
        out={result["id"]:result for result in child["results"]}
        try:decision,target=choose(stage["then"],out)
        except Exception:return stop("PREDICATE_UNVERIFIED")
        row["decision"]=decision
        if decision=="finish":
            required=stage["then"].get("require")
            if required is not None:
                try:matched=all(out[x]["matched"] is True for x in required)
                except Exception:return stop("GOAL_EVIDENCE_ABSENT")
                d["goal_verified"]=matched
                if not matched:
                    d["outcome"]="GOAL_NOT_MET";return stop("GOAL_NOT_MET")
                row["goal_checks"]=len(required)
            else:d["goal_verified"]=False
            d["state"]="DONE";d["outcome"]=target;ar.atomic(path,d);return d
        row["next_stage"]=target;d["state"]="READY";ar.atomic(path,d);sid=target
