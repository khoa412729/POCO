#!/usr/bin/env python3
"""Learn explicitly reviewed navigation edges, not arbitrary actions."""
import ui_agent as u,graph_runner as gr
import json,time,sys,fcntl,copy
from autonomous_runtime import atomic,digest
BASE=u.BASE
GRAPH=gr.GRAPH
def extend(g,name,markers,source,target):
    if (not isinstance(markers,list) or not markers or
            not all(isinstance(x,str) and x.strip() for x in (name,source,target,*markers))
            or "->" in name or name in g["states"] or source not in g["states"]
            or len(set(markers))!=len(markers) or any(set(markers)==set(v) for v in g["states"].values())):
        raise ValueError("Invalid state proposal")
    q=copy.deepcopy(g)
    q["states"][name]=markers
    q["edges"] += [{"from":source,"to":name,"action":"click","target":target},{"from":name,"to":source,"action":"back"}]
    return q
def verify(q,a,name,source):
    # The regular graph executor owns observation, dispatch and readback.
    # Only accept the two proposed edges, starting at an observed source.
    f=a.observe(True)
    if gr.state_of(q,f)!=source:raise RuntimeError("Expected source state")
    verified=[]
    for start,goal in ((source,name),(name,source)):
        receipt=gr.run(q,a,goal,source=start)
        if receipt["status"]!="PASS" or receipt["transitions"]!=[start+"->"+goal]:
            raise RuntimeError("Transition not verified")
        verified.extend(receipt["transitions"])
    return {"verified_edges":verified,"status":"PASS"}
def commit(path,g,q,receipt):
    added=q["edges"][len(g["edges"]):]
    evidence=[edge["from"]+"->"+edge["to"] for edge in added]
    if (receipt.get("status")!="PASS" or len(added)!=2 or receipt.get("verified_edges")!=evidence or
        q["edges"][:len(g["edges"])]!=g["edges"] or q.get("package")!=g.get("package")):
        raise ValueError("Unverified candidate")
    if json.loads(path.read_text())!=g:raise RuntimeError("Graph changed")
    atomic(path,q)

def record_transitions(path,graph,run,result):
    """Merge only observed graph edges, retaining the previous route evidence format."""
    if result.get("status")!="PASS" or not result.get("transitions"):return
    known={e["from"]+"->"+e["to"] for e in graph["edges"]}
    if not set(result["transitions"])<=known:raise RuntimeError("Unknown transition")
    db=json.loads(path.read_text()) if path.exists() else {"version":1,"runs":[],"edges":{}}
    current=digest(graph)
    if run in db["runs"]:return
    if db.get("graph_digest")!=current and (db["runs"] or db["edges"]):
        # Keep older observations without attributing them to this graph.
        previous=db.pop("previous",[])
        db={"version":1,"runs":[],"edges":{},"previous":[*previous,db]}
    now=int(time.time())
    for edge in result["transitions"]:
        row=db["edges"].setdefault(edge,{"verified_count":0})
        row.update(verified_count=row["verified_count"]+1,last_verified=now)
    db["runs"].append(run)
    db["package"]=graph["package"]
    db["graph_digest"]=current
    atomic(path,db)

if __name__=="__main__":
    if len(sys.argv)!=3 or sys.argv[1]!="--learn":
        sys.exit("Use --learn JSON with name, markers, source, target and optional display_id")
    args=json.loads(sys.argv[2])
    did=args.pop("display_id",None)
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        g=gr.settings_graph()
        q=extend(g,**args)
        from universal_runtime import Session
        with Session() as session:
            a=u.Agent(g["package"],session.call,display_id=did)
            receipt=verify(q,a,args["name"],args["source"])
        commit(GRAPH,g,q,receipt)
        print(json.dumps({"learned":receipt,"states":len(q["states"]),"edges":len(q["edges"])},ensure_ascii=False))
