#!/usr/bin/env python3
"""Request-scoped UI driver; the caller decides actions using observed state."""
import sys,json,time,pathlib,subprocess,fcntl,base64,re,os,math
BASE=pathlib.Path(__file__).resolve().parent
WINDOW_UNAVAILABLE={"No accessible app window","Requested window unavailable or device locked","Requested window unavailable",
                    "Accessibility temporarily unavailable","Accessibility service is not running. Enable it in Settings.",
                    "Window geometry unavailable"}
COMMANDS=json.loads((BASE/"commands.json").read_text())
ACC_CONTRACT=json.loads((BASE/"ACC-mobile-contract.json").read_text())
def supported_protocol(core):
    return type(core.get("protocol")) is int and core["protocol"] in ACC_CONTRACT["supported_protocols"]

def compatible(core):
    version=core.get("version")
    return supported_protocol(core) and isinstance(version,str) and bool(version.strip())

def request_timeout(action,params=None):
    params=params or {}
    if action=="job-run":
        budget=params.get("budget_ms",60000)
        if type(budget) is not int or not 1<=budget<=2147470000:raise ValueError("Invalid job duration")
        return budget/1000+8
    if action=="capability" and "POCO_TRANSPORT_TIMEOUT_SECONDS" not in os.environ and re.match(
            r"apk_(install|update|reconcile|download|prepare|check|release|source_search|community_config)",params.get("op","")):
        return max(600,transport_timeout())
    return transport_timeout()

def transport_timeout():
    t=float(os.environ.get("POCO_TRANSPORT_TIMEOUT_SECONDS",18))
    if not math.isfinite(t) or not 0<t<=2147483.647:raise ValueError("Invalid transport timeout")
    return t
def invoke(action,params=None):
    if action not in COMMANDS: raise ValueError("Unsupported command")
    args=["node",str(BASE/"poco-android.cjs"),action]
    if params is not None:args.append(json.dumps(params,ensure_ascii=False))
    duration=request_timeout(action,params)+4
    r=subprocess.run(args,capture_output=True,text=True,timeout=duration)
    if r.returncode:
        try:message=json.loads(r.stderr).get("error")
        except (ValueError,AttributeError):message=r.stderr.strip()
        raise RuntimeError((message or "Command failed")[:200])
    d=json.loads(r.stdout)
    if d.get("ok") is not True:raise RuntimeError("Unverified response")
    return d["data"]

def observation_budget(explicit=None):
    keys=("max_depth","max_visited","max_targets","max_millis","editor_units")
    if explicit is None:
        explicit={}
        for k in keys:
            v=os.environ.get("POCO_OBSERVATION_"+k.upper())
            if v is not None:
                if not re.fullmatch(r"[1-9][0-9]*",v):raise ValueError("Invalid observation budget")
                explicit[k]=int(v)
    if type(explicit) is not dict or set(explicit)-set(keys):raise ValueError("Unknown observation budget")
    for k,v in explicit.items():
        if type(v) is not int or not 1<=v<=(9223372036854775807 if k=="max_millis" else 2147483647):raise ValueError("Invalid observation budget")
    return dict(explicit)

def valid_display(geometry, expected=None):
    display=geometry.get("display_id")
    return (geometry.get("window_bounds_verified") is True and type(display) is int and display>=0
            and (expected is None or type(expected) is int and display==expected))

def window_geometry(geometry):
    bounds=geometry.get("window_bounds",[])
    size=geometry.get("display_size",[])
    return (valid_display(geometry) and len(bounds)==4 and len(size)==2 and
            0<=bounds[0]<bounds[2]<=size[0] and 0<=bounds[1]<bounds[3]<=size[1])

class Agent:
    def __init__(self,pkg,call=invoke,sleep=time.sleep,*,budget=None,display_id=None):
        if not isinstance(pkg,str) or not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)*",pkg):raise ValueError("Invalid package")
        if display_id is not None and (type(display_id) is not int or display_id<0):raise ValueError("Invalid display")
        self.display_id=display_id;self.pkg=pkg;self.call=call;self.sleep=sleep;self.frame=None;self.observation_budget=observation_budget(budget)
    def observe(self,include_text=False):
        self.frame=None
        params={"package":self.pkg,"include_text":include_text}
        if self.display_id is not None:params["display_id"]=self.display_id
        if self.observation_budget:params["observation_budget"]=self.observation_budget
        d=self.call("observe",params)
        if d.get("package")!=self.pkg or not d.get("snapshot"):raise RuntimeError("Wrong window")
        observed=d.get("geometry",{}).get("display_id")
        if observed is not None or self.display_id is not None:
            if type(observed) is not int or observed<0 or self.display_id not in (None,observed):raise RuntimeError("Display changed")
            # Keep the first window's display even if the managed default moves.
            self.display_id=observed
        if self.observation_budget:
            stats=d.get("observation_stats",{})
            actual=stats.get("budget",{})
            if stats.get("revision",0)<3 or any(actual.get(k)!=v for k,v in self.observation_budget.items()):
                raise RuntimeError("Backend observation budget unsupported or unverified")
        self.frame=d;self.include_text=include_text;return d
    def open(self):
        try: current=self.call("ui-current",{"package":self.pkg,**({"display_id":self.display_id} if self.display_id is not None else {})}).get("package")
        except RuntimeError:current=None
        if current!=self.pkg:self.call("ui-open",{"package":self.pkg,**({"display_id":self.display_id} if self.display_id is not None else {})})
        # Read-only polling; no repeated launch.
        for _ in range(5):
            try:return self.observe()
            except RuntimeError:self.sleep(.25)
        raise RuntimeError("App did not become accessible")
    def act(self,action,node=None,effect="navigate",confirmed=False,**params):
        if not self.frame:raise RuntimeError("Observe first")
        if action in {"click","long_click","set_text","copy_text","scroll_forward","scroll_backward"}:
            if not any(n.get("id")==node for n in self.frame.get("nodes",[])):raise ValueError("Unknown node")
        if set(params)&{"package","snapshot","action","effect","node","confirmed","display_id"}:raise ValueError("Reserved parameter")
        p={"package":self.pkg,"snapshot":self.frame["snapshot"],"action":action,"effect":effect,"confirmed":confirmed}
        if node is not None:p["node"]=node
        if self.display_id is not None:p["display_id"]=self.display_id
        p.update(params)
        original=self.frame
        self.frame=None # consume observation even if execution is uncertain
        try:
            return self.call("act",p)
        except RuntimeError as exc:
            # These responses originate before dispatch in UniversalExecutionCore.
            # Reacquire a semantic target, not coordinates or a previous input.
            if str(exc) not in ("Target observation changed","Window geometry changed","Node no longer exists","Node changed") or node is None:
                raise
            prior=next((n for n in original.get("nodes",[]) if n.get("id")==node),None)
            if prior is None:raise
            fields=("view_id","class","text","description","hint","editable","clickable","focused","selection_start","selection_end","text_complete")
            identity=tuple(prior.get(k) for k in fields)
            def matches(frame):
                return [n for n in frame.get("nodes",[]) if tuple(n.get(k) for k in fields)==identity]
            if len(matches(original))!=1:raise
            fresh=self.observe(self.include_text)
            candidates=matches(fresh)
            if len(candidates)!=1 or fresh.get("window")!=original.get("window"):
                self.frame=None
                raise exc
            p["snapshot"]=fresh["snapshot"];p["node"]=candidates[0]["id"]
            self.frame=None
            return self.call("act",p)
    def select(self,label,field="text"):
        if not self.frame:raise RuntimeError("Observe first")
        if field not in {"text","description","hint"}:raise ValueError("Unsupported field")
        matches=[n for n in self.frame.get("nodes",[]) if str(n.get(field,"")).strip().casefold()==label.strip().casefold()]
        if len(matches)!=1:raise RuntimeError("Target absent or ambiguous")
        return matches[0]["id"]

def selftest():
    calls=[]
    def fake(a,p=None):
        calls.append(a)
        if a=="ui-current":return {"package":"test.app"}
        if a=="observe":return {"package":"test.app","snapshot":"abc","nodes":[{"id":"n1","text":"Open"}]}
        return {"performed":True}
    a=Agent("test.app",fake,lambda _:None)
    a.open();assert "ui-open" not in calls
    a.act("click",a.select("Open"));assert calls[-1]=="act"
    try:a.act("click","n1");assert False
    except RuntimeError:pass
    a.observe(True)
    a.act("click","n1",effect="delete");assert calls[-1]=="act"
    a.observe(True)
    a.act("tap_xy",effect="send",x=1,y=2);assert calls[-1]=="act"
    try:a.select("Missing");assert False
    except RuntimeError:pass
    print(json.dumps({"status":"PASS","checks":6,"scope":"mock driver logic only"}))

def cli():
    if sys.argv[1:]==["--selftest"]:selftest();return
    if len(sys.argv)<2:raise ValueError("Missing command")
    action=sys.argv[1]
    p=json.loads(sys.argv[2]) if len(sys.argv)>2 else None
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        if action=="open-observe":
            d=Agent(p["package"]).open()
        elif action=="window-shot":
            if not p or not p.get("package") or not p.get("snapshot"):raise ValueError("Observe first")
            d=invoke(action,p)
            data=base64.b64decode(d.pop("image"),validate=True)
            # Keep one user-requested capture in private storage, not shared Downloads.
            out=BASE/"last-ui-window.jpg"
            out.write_bytes(data);out.chmod(0o600);d["local_path"]=str(out)
        else:
            if action=="act":
                if not p or not p.get("package") or not p.get("snapshot"):raise ValueError("Observe first")
            d=invoke(action,p)
        print(json.dumps(d,ensure_ascii=False))
if __name__=="__main__":
    try:cli()
    except Exception as e:print(json.dumps({"status":"ERROR","reason":str(e)[:200]}));sys.exit(1)
