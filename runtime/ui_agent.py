#!/usr/bin/env python3
"""Request-scoped UI driver; the caller decides actions using observed state."""
import sys,json,time,pathlib,subprocess,fcntl,base64,re,os,math
from poco_connect import node_environment
BASE=pathlib.Path(__file__).resolve().parent
# Codes the app gives a refused request. Its sentences are for people and may change.
WINDOW_UNAVAILABLE=frozenset({"WINDOW_UNAVAILABLE","ACCESSIBILITY_UNBOUND","ACCESSIBILITY_DISABLED","GEOMETRY_UNAVAILABLE"})
# The app sends these before it calls Android, so nothing was dispatched and one fresh attempt is safe.
STALE_TARGET=frozenset({"OBSERVATION_CHANGED","GEOMETRY_CHANGED","NODE_GONE","NODE_CHANGED"})
# An app from before the codes sends only these sentences.
OLD_SENTENCES={
    "No accessible app window":"WINDOW_UNAVAILABLE",
    "Requested window unavailable or device locked":"WINDOW_UNAVAILABLE",
    "Requested window unavailable":"WINDOW_UNAVAILABLE",
    "Accessibility temporarily unavailable":"ACCESSIBILITY_UNBOUND",
    "Accessibility is disabled. Enable AI Connector in Settings.":"ACCESSIBILITY_DISABLED",
    "Window geometry unavailable":"GEOMETRY_UNAVAILABLE",
    "Target observation changed":"OBSERVATION_CHANGED",
    "Window geometry changed":"GEOMETRY_CHANGED",
    "Window geometry changed; observe again":"GEOMETRY_CHANGED",
    "Node no longer exists":"NODE_GONE",
    "Node changed":"NODE_CHANGED",
    "Android rejected action":"ACTION_REJECTED",
    "Native input readback unavailable; no dispatch":"INPUT_READBACK_UNAVAILABLE",
    "Screenshot timeout":"SCREENSHOT_TIMEOUT",
    "Window screenshot unavailable (code 1)":"SCREENSHOT_INTERNAL",
    "Window screenshot unavailable (code 3)":"SCREENSHOT_INTERVAL",
}
class CommandError(RuntimeError):
    """A refused request with its code and any receipt, including partial and cancelled jobs."""
    def __init__(self, response):
        super().__init__(response.get("error") or "Rejected")
        self.status = response.get("status")
        self.code = response.get("code")
        self.data = response.get("data")
def failure_code(error):
    """The app's code for this error, or None when it came from somewhere else."""
    return getattr(error,"code",None) or OLD_SENTENCES.get(str(error))
COMMANDS=json.loads((BASE/"commands.json").read_text())
SUPPORTED_PROTOCOLS=(1,2)
def supported_protocol(core):
    return type(core.get("protocol")) is int and core["protocol"] in SUPPORTED_PROTOCOLS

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
    r=subprocess.run(args,capture_output=True,text=True,timeout=duration,env=node_environment())
    if r.returncode:
        try:reply=dict(json.loads(r.stderr))
        except (ValueError,TypeError):reply={"error":r.stderr.strip()}
        raise CommandError({**reply,"error":(reply.get("error") or "Command failed")[:500]})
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

# The app of this version still expects the effect that belongs to an action.
EFFECTS=dict.fromkeys(("focus_input","set_text","select_text","commit_input","input_key"),"edit")|{"copy_text":"copy"}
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
    def act(self,action,node=None,effect=None,confirmed=False,**params):
        if effect is None:effect=EFFECTS.get(action,"navigate")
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
            if failure_code(exc) not in STALE_TARGET or node is None:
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


def cli():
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
