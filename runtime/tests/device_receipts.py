"""Real authenticated probes and temporary, uniquely named file round trips."""
import base64,json,os,subprocess,sys,tempfile,time,uuid
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import native_bridge as bridge, unified_runtime as ur, ui_agent
from universal_runtime import Session
import adaptive_task as at

def interrupt_worker(identifier,plan):
    """Crash only this test child after the first real durable write."""
    document,path=ur.load_checkpoint(identifier)
    atomic=ur.ar.atomic
    def save(target,record):
        atomic(target,record)
        if target==path and record["state"]=="READY" and record["next"]==1:
            os._exit(47)
    ur.ar.atomic=save
    ur.advance(None,plan,document,path)
    raise AssertionError("Interruption point was missed")

def check_interruption(plan,text):
    doc,path=ur.create_checkpoint(plan,"acceptance")
    child=subprocess.run([sys.executable,__file__,"--interrupt",doc["id"],json.dumps(plan)],capture_output=True)
    assert child.returncode==47
    committed=json.loads(path.read_text())
    assert committed["state"]=="READY" and committed["next"]==1 and "sealed" in committed
    lines=subprocess.check_output([sys.executable,str(ur.BASE/"unified_runtime.py"),"--resume",doc["id"],json.dumps(plan)],text=True)
    rows=[json.loads(line) for line in lines.splitlines()]
    assert [r["id"] for r in rows[:-1]]==["read","hash"]
    assert rows[-1]["state"]=="DONE" and rows[-1]["outputs"]["read"]["text"]==text
    assert rows[-1]["outputs"]["hash"]["matched"] and "sealed" not in json.loads(path.read_text())
    print("process exit at committed boundary, only remaining steps executed")

def run():
    info=ur.discover()
    live=info["native"]
    assert live["connected"] and live["core"]["version"]==live["catalog"]["version"]
    assert "job_list" in live["catalog"]["operations"] and "list" in info["native_jobs"]
    print("discovery",len(info["capabilities"]),"typed ops,",len(info["aliases"]),"aliases, ready",live["readiness"]["verified"])
    with Session() as s:
        host=s.call("ui-current")["package"]
        ops=["device","network","jobs","apk_sessions","apk_tracked","file_list","catalog","apk_fixture_inspect"]
        t=time.monotonic()
        data=[s.call("capability",{"op":op}) for op in ops]
        print("persistent ms",round((time.monotonic()-t)*1000),"ops",len(ops))
        print("sessions",len(data[3]["sessions"]),"sources",len(data[4]["sources"]),"files",len(data[5]["files"]),"catalog",len(data[6]["operations"]))
        print("fixture",list(data[-1]))
    t=time.monotonic()
    for op in ops:assert ui_agent.invoke("capability",{"op":op})
    print("per-process ms",round((time.monotonic()-t)*1000))
    name="poco-"+uuid.uuid4().hex+".txt"
    text="Kiểm thử POCO\n"
    path=ur.gw.ex.downloads_root()/name
    with path.open("x") as file:file.write(text)
    try:
        plan=[{"id":"locate","op":"find_file","args":{"name":name}},
              {"id":"read","op":"read_text_file","args":{"name":{"from":"locate","field":"name"}}},
              {"id":"hash","op":"verify_file","args":{"name":{"from":"read","field":"name"},"sha256":bridge.sha256(path)}}]
        d,p=ur.create_checkpoint(plan,"acceptance")
        d,out=ur.advance(None,plan,d,p,limit=1)
        assert d["state"]=="PAUSED" and name not in p.read_text()
        raw=subprocess.check_output([sys.executable,str(ur.BASE/"unified_runtime.py"),"--resume",d["id"],json.dumps(plan)],text=True)
        final=json.loads(raw.splitlines()[-1])
        assert final["state"]=="DONE" and final["outputs"]["read"]["text"]==text and final["outputs"]["hash"]["matched"]
        assert "sealed" not in json.loads(p.read_text()) and text.strip() not in p.read_text()
        print("typed resume across process",d["id"],"verified")
        check_interruption(plan,text)
        graph={"stages":[{"id":"probe","plan":[{"id":"ready","op":"interaction_status","args":{}}],
                          "then":{"if":{"step":"ready","field":"available"},"true":"available","false":"unavailable"}},
                         {"id":"available","plan":plan,"then":{"finish":"OBSERVATION_ONLY"}},
                         {"id":"unavailable","plan":[plan[0]],"then":{"finish":"DEFERRED"}}]}
        d,p=at.create(graph,source="acceptance")
        with Session() as s:
            d=at.execute(s.call,graph,d,p,gate=lambda *_:False)
        assert d["state"]=="PAUSED" and d["active"]["stage"]=="probe"
        cid=d["active"]["checkpoint"]
        lines=subprocess.check_output([sys.executable,str(ur.BASE/"unified_runtime.py"),"--adaptive-resume",d["id"],json.dumps(graph)],text=True)
        done=json.loads(lines.splitlines()[-1])
        assert done["state"]=="DONE" and done["stages"][0]["checkpoint"]==cid
        print("adaptive forced pause, live resume",done["outcome"],"goal_verified",done["goal_verified"])
    finally:
        path.unlink()
    with tempfile.TemporaryDirectory() as folder:
        src=Path(folder)/name
        src.write_bytes(os.urandom(128*1024+11))
        for transport,fn in [("process",ui_agent.invoke),("persistent",None)]:
            item=uuid.uuid4().hex+".bin"
            dst=src.with_name(item)
            t=time.monotonic()
            try:
                if fn:
                    receipt=bridge._push(fn,src,item)
                    bridge._pull(fn,item,dst)
                else:
                    # Disconnect at an acknowledged chunk and resume with a new session.
                    rid=uuid.uuid4().hex
                    prefix=src.read_bytes()[:bridge.CHUNK]
                    with Session() as opened:
                        begin=opened.call("capability",dict(op="file_begin",transfer_id=rid,name=item,
                                          size=src.stat().st_size,sha256=bridge.sha256(src)))
                        assert begin=={"state":"READY","offset":0}
                        ack=opened.call("capability",dict(op="file_chunk",transfer_id=rid,offset=0,
                                        data_b64=base64.b64encode(prefix).decode()))
                        assert ack["accepted"] and ack["offset"]==len(prefix)
                    receipt=bridge.push(src,item,rid)
                    assert receipt["resumed_from"]==len(prefix)
                    bridge.pull(item,dst)
                    print("resumed from",receipt["resumed_from"],"verified bytes")
                assert dst.read_bytes()==src.read_bytes()
                print("file roundtrip",transport,src.stat().st_size,round((time.monotonic()-t)*1000),"ms")
            finally:
                if bridge.cap("file_info",name=item)["sha256"]==bridge.sha256(src):
                    removed=bridge.cap("file_remove",name=item,sha256=bridge.sha256(src),confirmed=True)
                    assert removed["verified"]
    assert ui_agent.invoke("ui-current")["package"]==host
    print("device receipts passed")
if __name__=="__main__":
    if len(sys.argv)==4 and sys.argv[1]=="--interrupt":
        interrupt_worker(sys.argv[2],json.loads(sys.argv[3]))
    else:
        run()
