#!/usr/bin/env python3
"""Finite observed-state navigation recipes. No destructive or external actions."""
import ui_agent as u, json, time, sys, fcntl
from pathlib import Path
BASE=u.BASE
def has(f,labels):
    visible={n.get("text","") for n in f.get("nodes",[])}
    return all(x in visible for x in labels)
def target_node(f,label):
    nodes=f.get("nodes",[])
    hits=[n for n in nodes if n.get("text")==label and n.get("enabled",True)]
    if len(hits)!=1:raise RuntimeError("Target absent or ambiguous")
    n=hits[0]
    if n.get("clickable"):return n["id"]
    b=n["bounds"]
    candidates=[q for q in nodes if q.get("clickable") and q.get("enabled",True) and q["bounds"][0]<=b[0] and q["bounds"][1]<=b[1] and q["bounds"][2]>=b[2] and q["bounds"][3]>=b[3]]
    if len(candidates)!=1:raise RuntimeError("Container absent or ambiguous")
    return candidates[0]["id"]
def run(r,a,sleep=time.sleep):
    if r["package"]!=a.pkg or r["effect"]!="navigate" or r.get("max_actions",1)<1:raise ValueError("Unsupported recipe")
    a.open()
    f=a.observe(True)
    if has(f,r["goal_markers"]):return {"status":"ALREADY_DONE","actions":0}
    if not has(f,r["start_markers"]):return {"status":"UNKNOWN_STATE","actions":0}
    node=target_node(f,r["target"])
    a.act("click",node)
    for _ in range(6):
        f=a.observe(True)
        if has(f,r["goal_markers"]):return {"status":"PASS","actions":1}
        sleep(.25)
    return {"status":"UNVERIFIED","actions":1,"retry":False}
if __name__=="__main__":
    if sys.argv[1:]!=["settings-about"]:sys.exit("Use settings-about")
    import graph_runner as gr
    g=gr.settings_graph()
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        a=u.Agent(g["package"]);t=time.monotonic();out=gr.run(g,a,"about")
        out["ms"]=round((time.monotonic()-t)*1000);print(json.dumps(out))
