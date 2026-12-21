"""Request-scoped Messenger self-chat task. No background worker or implicit send."""
import fcntl,hashlib,json,os,re,sys,time,uuid
from pathlib import Path
import ui_agent as u,universal_runtime as rt,workflow as w,execution_engine as ex,input_runtime as ir,autonomous_runtime as ar
PKG="com.facebook.orca"
BASE=u.BASE
SUFFIX=", nhấn đúp để xem ngày giờ gửi/nhận"
PENDING=BASE/"visual-focus-pending.json"

def request(obj,mode):
    if not isinstance(obj,dict) or set(obj)!={"request_id","recipient","text","confirmed"}:raise ValueError("Invalid task fields")
    if not isinstance(obj["request_id"],str) or not re.fullmatch(r"[a-zA-Z0-9_-]{12,80}",obj["request_id"]):raise ValueError("Invalid request ID")
    if obj["recipient"]!="self":raise ValueError("Only verified self chat supported")
    t=obj["text"]
    if not isinstance(t,str) or not t.strip() or any(ord(x)<32 for x in t):raise ValueError("Invalid single-line message")
    if not isinstance(obj["confirmed"],bool):raise ValueError("Invalid confirmed flag")
    return obj

def button(f):
    hits=[n for n in f["nodes"] if n.get("enabled") and n.get("clickable") and n.get("class")=="android.widget.Button" and n.get("description")=="Gửi"]
    if f.get("truncated") or f.get("sensitive_fields_omitted") or len(hits)!=1:raise RuntimeError("Send control not unique")
    return hits[0]["id"]

def wait_send_control(e,t,timeout=3.0):
    deadline=time.monotonic()+timeout
    while time.monotonic()<deadline:
        n=e.observe()
        if ir.value(n)!=t:raise RuntimeError("Draft changed while waiting")
        try:return button(e.a.frame)
        except RuntimeError:time.sleep(.15)
    raise RuntimeError("Send control not verified; no send")

def message_count(f,t):
    prefix=w.self_name()+", "+t+SUFFIX
    return sum(not n.get("editable") and n.get("class")=="android.view.ViewGroup" and (n.get("text") or "").startswith(prefix) and (n.get("description") or "").startswith(prefix) for n in f["nodes"])

def prepare(c,text):
    budget=ir.editor_budget(text,w.self_name()+", "+text+SUFFIX)
    if "editor_units" in budget and budget["editor_units"]<ir.utf16_length(w.self_name()+", "+text+SUFFIX):
        raise ValueError("Configured readback capacity does not cover the message")
    w.messenger_ready()
    d=w.call("prepare-self")
    if not d.get("row_clicked"):raise RuntimeError("Self row not verified")
    # Read-only polling: never re-click or edit an unverified conversation.
    for _ in range(10):
        probe=w.call("probe-self")
        if probe.get("candidate_header") and not probe.get("unique_self_row") and probe.get("composer_candidates")==1:
            if probe.get("empty_composer"):return ex.SelfEditor(u.Agent(PKG,c,budget=budget),"Nhắn tin")
        time.sleep(.2)
    raise RuntimeError("Empty self chat not verified")

def run(c,obj,mode):
    obj=request(obj,mode); t=obj["text"];rid=obj["request_id"]
    folder=BASE/"task-runs";folder.mkdir(exist_ok=True,mode=0o700)
    path=folder/(rid+".json")
    if path.exists() or PENDING.exists():raise RuntimeError("Existing request or pending input; no replay")
    started=time.monotonic()
    record={"task":"messenger.self","request_id":rid,"mode":mode,"content_sha256":hashlib.sha256(t.encode()).hexdigest(),"state":"RUNNING","steps":[],"send_attempts":0,"manual_interventions":0}
    def save():ar.atomic(path,record)
    def step(name):
        record["steps"].append({"step":name,"status":"PASS","elapsed_ms":round((time.monotonic()-started)*1000)});save()
    save()
    try:
        e=prepare(c,t);n=e.observe();a=e.a
        if ir.value(n)!="":raise RuntimeError("Existing draft; no overwrite")
        if message_count(a.frame,t):raise RuntimeError("Identical message already visible")
        step("verify_self_and_empty_composer")
        ar.atomic(PENDING,{"package":PKG,"view_id":n.get("view_id"),"window":e.window,
                           "content_sha256":record["content_sha256"],"self_chat":True,
                           "purpose":"messenger_task","request_id":rid},create=True)
        ex.verified_replace(e,t,"");n=e.observe()
        if ir.value(n)!=t:raise RuntimeError("Draft not verified")
        step("draft_readback")
        target=wait_send_control(e,t);step("unique_send_control")
        # step() does not touch UI; refresh and revalidate before any send.
        if mode=="draft-test":
            ex.verified_replace(e,"",t)
            if ir.value(e.observe())!="":raise RuntimeError("Cleanup not verified")
            PENDING.unlink();step("cleanup_verified")
            record["state"]="PASS_DRAFT"
        else:
            n=e.observe()
            if ir.value(n)!=t or message_count(a.frame,t):raise RuntimeError("Draft or conversation changed")
            target=wait_send_control(e,t)
            if message_count(a.frame,t):raise RuntimeError("Identical message already visible")
            record["send_attempts"]=1;record["state"]="SEND_IN_FLIGHT";save()
            pending=json.loads(PENDING.read_text());pending["send_attempted"]=True;ar.atomic(PENDING,pending)
            a.act("click",target,effect="send",confirmed=True)
            for _ in range(20):
                time.sleep(.3)
                try:
                    n=e.observe()
                    if ir.value(n)=="" and message_count(a.frame,t)==1:
                        step("message_visible_composer_empty");PENDING.unlink();record["state"]="PASS_UI";break
                except RuntimeError:pass
            else:raise RuntimeError("Send outcome unverified; no retry")
            record["delivery_receipt_verified"]=False
    except Exception as err:
        record["state"]="REVIEW_REQUIRED";record["reason"]=str(err)[:180]
    finally:
        record["pending_input"]=PENDING.exists();record["elapsed_ms"]=round((time.monotonic()-started)*1000);save()
    return record

def selftest():
    os.environ["POCO_SELF_NAME"]="Test"
    obj={"request_id":"fixture-123456","recipient":"self","text":"Kiểm thử","confirmed":False}
    assert request(obj,"draft-test")==obj
    assert request(dict(obj,text="😀"*1001),"draft-test")["text"]=="😀"*1001
    for bad in (dict(obj,recipient="other"),dict(obj,confirmed="yes"),dict(obj,text=""),dict(obj,request_id="../bad")):
        try:request(bad,"draft-test");assert False
        except ValueError:pass
    assert request(obj,"send")==obj and request(dict(obj,confirmed=True),"draft-test")["confirmed"] is True
    f={"nodes":[{"id":"a","enabled":True,"clickable":True,"class":"android.widget.Button","description":"Gửi"}]}
    assert button(f)=="a"
    try:button({"nodes":f["nodes"]*2});assert False
    except RuntimeError:pass
    t="Kiểm thử"; label=w.self_name()+", "+t+SUFFIX
    assert message_count({"nodes":[{"class":"android.view.ViewGroup","text":label,"description":label}]},t)==1
    assert message_count({"nodes":[{"class":"android.view.ViewGroup","text":label,"description":label,"editable":True}]},t)==0
    print(json.dumps({"status":"PASS","checks":11,"mock":True}))

if __name__=="__main__":
    if sys.argv[1:]==["--selftest"]:selftest();sys.exit(0)
    if len(sys.argv)!=3 or sys.argv[1] not in {"--draft-test","--send-self"}:sys.exit("Use --selftest, --draft-test JSON, or --send-self JSON (explicit user authorization only)")
    mode="send" if sys.argv[1]=="--send-self" else "draft-test"
    obj=request(json.loads(sys.argv[2]),mode)
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        with rt.Session() as s:
            if not s.call("ping").get("pong"):raise RuntimeError("Core unavailable")
            print(json.dumps(run(s.call,obj,mode),ensure_ascii=False),flush=True)
