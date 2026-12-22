"""Bounded verified input operations, no automatic submission or uncertain retries."""
import json, time, os, math, hashlib
import ui_agent as u, universal_runtime as rt, autonomous_runtime as ar
FIXTURE="com.mobilemcp.pro"
HINT="POCO_TEST_INPUT"
def input_timeout(name,default,explicit=None):
    raw=os.environ.get("POCO_"+name,default) if explicit is None else explicit
    if isinstance(raw,bool):raise ValueError("Invalid input observation budget")
    value=float(raw)
    if not math.isfinite(value) or value<=0:raise ValueError("Invalid input observation budget")
    return value
def utf16_length(t):return len(t.encode("utf-16-le"))//2
def value(n):
    t=n.get("text","")
    return "" if n.get("showing_hint") or (not t or t==n.get("hint") and not n.get("focused")) else t
def geometry_ready(f,n):
    g=f.get("geometry",{});size=g.get("display_size",[]);b=g.get("window_bounds",[]);r=g.get("root_bounds",[]);q=n.get("bounds",[])
    if not u.valid_display(g) or len(size)!=2 or len(b)!=4 or len(r)!=4 or len(q)!=4:return False
    w,h=size
    if not (0<=b[0]<b[2]<=w and 0<=b[1]<b[3]<=h):return False
    if not (b[0]<=r[0]<r[2]<=b[2] and b[1]<=r[1]<r[3]<=b[3]):return False
    return b[0]<=q[0]<q[2]<=b[2] and b[1]<=q[1]<q[3]<=b[3]
# Old protocol 1 did not mark truncation at 600 UTF-16 units.
LEGACY_READBACK_LIMIT=599
def editor_budget(*texts):
    budget=u.observation_budget()
    size=max(utf16_length(text) for text in texts)
    if size>2000 and "editor_units" not in budget:budget["editor_units"]=size
    return budget

def complete_text(node):
    text=node.get("text","")
    if not isinstance(text,str):return False
    size=utf16_length(text)
    if "text_complete" not in node:return size<=LEGACY_READBACK_LIMIT
    return (node.get("text_complete") is True and node.get("text_length_utf16",size)==size
            and node.get("edit_readback_capacity",size)>=size)

def edit_payload(expected,text,span,*,limit=None):
    for s in (expected,text):
        if not isinstance(s,str) or (limit is not None and utf16_length(s)>limit) or any(ord(c)<32 and c not in "\n\t" for c in s):
            raise ValueError("Unsupported or oversized editor text")
    raw=expected.encode("utf-16-le")
    if span=="all":start,end=0,len(raw)//2
    else:
        import re
        if not isinstance(span,str) or not re.fullmatch(r"[0-9]+:[0-9]+",span):raise ValueError("Invalid UTF-16 range")
        start,end=map(int,span.split(":"))
    if not 0<=start<=end<=len(raw)//2:raise ValueError("Range outside text")
    try:target=(raw[:2*start]+text.encode("utf-16-le")+raw[2*end:]).decode("utf-16-le")
    except UnicodeError:raise ValueError("Range splits Unicode surrogate")
    if limit is not None and utf16_length(target)>limit:raise ValueError("Target exceeds verified readback limit")
    return target,start+utf16_length(text)
class ExactFocusedEditor:
    # No implicit opening, click, navigation, clipboard or keyboard changes.
    def __init__(self,a,view_id):
        self.a=a;self.view_id=view_id;self.window=None;self.binding=None
    def observe(self):
        f=self.a.observe(True)
        if f.get("truncated") or f.get("sensitive_fields_omitted"):raise RuntimeError("Incomplete or sensitive editor window")
        if self.window is not None and f["window"]!=self.window:raise RuntimeError("Editor window changed")
        self.window=f["window"]
        focused=[n for n in f["nodes"] if n.get("editable") and n.get("focused")]
        matches=[n for n in f["nodes"] if n.get("editable") and n.get("view_id")==self.view_id]
        if len(focused)!=1 or len(matches)!=1 or focused[0]!=matches[0]:raise RuntimeError("Focused editor identity not unique")
        n=matches[0]
        size=utf16_length(n.get("text",""))
        self.capacity=LEGACY_READBACK_LIMIT
        if "edit_readback_capacity" in n:
            cap=n.get("edit_readback_capacity")
            if type(cap) is not int or cap<1 or n.get("text_complete") is not True or type(n.get("text_length_utf16")) is not int or n["text_length_utf16"]!=size or size>cap:
                raise RuntimeError("Editor text may be truncated")
            self.capacity=cap
        elif size>LEGACY_READBACK_LIMIT:raise RuntimeError("Editor text may be truncated")
        key=(n.get("class"),n.get("view_id"))
        if self.binding is not None and key!=self.binding:raise RuntimeError("Editor identity changed")
        self.binding=key
        if not n.get("enabled") or not geometry_ready(f,n) or 2097152 not in n.get("input_actions",[]):raise RuntimeError("Editor capability unverified")
        self.layout=(json.dumps(f["geometry"],sort_keys=True),tuple(n["bounds"]))
        return n
    def await_ready(self,expected,timeout=None):
        # Only before dispatch. An identified editor may not advertise SET_TEXT
        # during IME/window transition. Never click, re-focus or retry an edit.
        deadline=time.monotonic()+input_timeout("EDITOR_READY_SECONDS",2.5,timeout);previous=None
        while time.monotonic()<deadline:
            try:n=self.observe()
            except RuntimeError as err:
                if str(err)!="Editor capability unverified":raise
                f=self.a.frame
                hits=[n for n in f["nodes"] if n.get("editable") and n.get("focused") and n.get("view_id")==self.view_id]
                if len(hits)!=1 or value(hits[0])!=expected or not hits[0].get("enabled"):raise RuntimeError("Editor changed or disabled before dispatch")
                previous=None;time.sleep(.12);continue
            if value(n)!=expected:raise RuntimeError("Unexpected existing text")
            key=(self.window,self.binding,self.layout,n.get("selection_start"),n.get("selection_end"),tuple(n.get("input_actions",[])))
            if key==previous:return n
            previous=key;time.sleep(.12)
        raise RuntimeError("Editor readiness timeout; no dispatch")
def focused_edit(c,package,view_id,expected,text,span,*,pending=None):
    # Selection offsets are explicit UTF-16 ranges in the verified original.
    target,cursor=edit_payload(expected,text,span,limit=None)
    if pending is None:pending=u.BASE/"visual-focus-pending.json"
    if pending.exists():raise RuntimeError("Pending input recovery")
    if c("ui-current").get("package")!=package:raise RuntimeError("Expected foreground app absent")
    e=ExactFocusedEditor(u.Agent(package,c,budget=editor_budget(target,expected,text)),view_id)
    n=e.await_ready(expected)
    if max(utf16_length(target),utf16_length(expected),utf16_length(text))>e.capacity:raise RuntimeError("Backend exact readback capacity insufficient; no dispatch")
    if target==expected:return {"status":"ALREADY_DONE","verified":True,"actions":0,"method":"accessibility_set_text","submitted":False}
    if span!="all" and 131072 not in n.get("input_actions",[]):raise RuntimeError("Cursor placement capability unavailable")
    digest=lambda s:hashlib.sha256(s.encode("utf-8")).hexdigest()
    # The intent never contains editor text. A confirmed rejection is safe to
    # release; a transport timeout or an uncertain edit stays pending.
    ar.atomic(pending,{"purpose":"focused_edit","package":package,"view_id":view_id,
        "window":e.window,"display_id":e.a.display_id,"before_sha256":digest(expected),
        "after_sha256":digest(target)},create=True)
    try:e.a.act("set_text",n["id"],effect="edit",text=target)
    except rt.CommandError as error:
        if isinstance(error.data,dict) and error.data.get("action_dispatched") is False:pending.unlink()
        raise
    def readback(predicate):
        deadline=time.monotonic()+input_timeout("EDITOR_READBACK_SECONDS",3);previous=None
        while time.monotonic()<deadline:
            current=e.observe()
            # Search controls can legitimately resize on entry/clear.
            # Require stable new geometry on the same unique focused editor.
            if predicate(current):
                key=(e.layout,value(current),current.get("selection_start"),current.get("selection_end"))
                if key==previous:return current
                previous=key
            else:previous=None
            time.sleep(.12)
        raise RuntimeError("Input outcome unverified; no retry")
    n=readback(lambda n:value(n)==target)
    actions=1
    if span!="all" and (n.get("selection_start"),n.get("selection_end"))!=(cursor,cursor):
        e.a.act("select_text",n["id"],effect="edit",start=cursor,end=cursor)
        actions+=1
        readback(lambda n:value(n)==target and (n.get("selection_start"),n.get("selection_end"))==(cursor,cursor))
    pending.unlink()
    return {"status":"PASS","verified":True,"actions":actions,"method":"accessibility_set_text","submitted":False}
class Editor:
    def __init__(self,a,hint,view_id=None,require_fixture=False):
        self.a=a;self.hint=hint;self.view_id=view_id;self.window=None;self.require_fixture=require_fixture
    def observe(self):
        f=self.a.observe(True)
        if f.get("truncated") or f.get("sensitive_fields_omitted"):raise RuntimeError("Incomplete or sensitive input window")
        if self.require_fixture and not any(n.get("text")=="POCO TEST LAB" for n in f["nodes"]):raise RuntimeError("Fixture not verified")
        if self.window is not None and f["window"]!=self.window:raise RuntimeError("Editor window changed")
        self.window=f["window"]
        hits=[n for n in f["nodes"] if n.get("editable") and n.get("enabled",True) and n.get("hint")==self.hint and (self.view_id is None or n.get("view_id")==self.view_id)]
        if len(hits)!=1 or not complete_text(hits[0]):raise RuntimeError("Editor absent, truncated or ambiguous")
        return hits[0]
    def await_state(self,predicate,timeout=2.5,diagnostic=False):
        deadline=time.monotonic()+timeout
        n=None
        while time.monotonic()<deadline:
            n=self.observe()
            if predicate(n):return n
            time.sleep(.12)
        detail=""
        if diagnostic and self.require_fixture and n is not None:
            detail="; fixture length="+str(utf16_length(value(n)))+" selection="+str((n.get("selection_start"),n.get("selection_end")))+" focused="+str(bool(n.get("focused")))
        raise RuntimeError("Input outcome unverified; no retry"+detail)
    def stable_editor(self):
        previous=None;count=0
        for _ in range(18):
            n=self.observe();f=self.a.frame
            key=(f["window"],f.get("geometry"),n.get("bounds"),n.get("focused"),n.get("view_id"))
            count=count+1 if geometry_ready(f,n) and key==previous else (1 if geometry_ready(f,n) else 0)
            if count>=3:return n
            previous=key;time.sleep(.16)
        raise RuntimeError("Editor geometry not stable")
    def focus(self):
        n=self.observe()
        if n.get("focused"):return n
        if self.require_fixture and self.a.pkg==FIXTURE:
            # Explicit semantic focus avoids a coordinate gesture on a changing screen.
            for attempt in range(2):
                n=self.stable_editor()
                if n.get("focused"):return n
                try:self.a.act("focus_input",n["id"],effect="edit");break
                except RuntimeError as err:
                    if attempt or str(err) not in {"Window geometry changed; observe again","Node changed; observe again","Observation expired; observe again"}:raise
            return self.await_state(lambda n:n.get("focused"))
        try:self.a.act("click",n["id"])
        except RuntimeError as e:
            # Only pre-action rejection or explicit action rejection; never retry a timeout.
            if str(e) not in {"Action rejected; observe again","Node changed; observe again","Window geometry changed; observe again"}:raise
            n=self.observe()
            if n.get("focused"):return n
            b=n["bounds"]
            self.a.act("tap_xy",x=(b[0]+b[2])/2,y=(b[1]+b[3])/2)
        return self.await_state(lambda n:n.get("focused"))
    def replace(self,t,expected=None):
        n=self.observe()
        if expected is not None and value(n)!=expected:raise RuntimeError("Unexpected existing text")
        if value(n)==t:return {"status":"ALREADY_DONE","actions":0}
        self.a.act("set_text",n["id"],effect="edit",text=t)
        self.await_state(lambda n:value(n)==t or not t and n.get("text") in ("",self.hint))
        return {"status":"PASS","actions":1,"method":"accessibility_set_text"}
    def select(self,start,end):
        self.focus();n=self.stable_editor() if self.require_fixture else self.observe()
        if not n.get("focused"):raise RuntimeError("Focus lost")
        if not 0<=start<=end<=utf16_length(value(n)):raise ValueError("Selection")
        if (n.get("selection_start"),n.get("selection_end"))==(start,end):return
        self.a.act("select_text",n["id"],effect="edit",start=start,end=end)
        self.await_state(lambda n:n.get("selection_start")==start and n.get("selection_end")==end)
    def commit(self,t,expected):
        self.focus();n=self.stable_editor() if self.require_fixture else self.observe()
        if not n.get("focused"):raise RuntimeError("Focus lost")
        # Verify the selected range against the expected edit before dispatch.
        start,end=n.get("selection_start"),n.get("selection_end")
        raw=value(n).encode("utf-16-le")
        if not isinstance(start,int) or not isinstance(end,int) or not 0<=start<=end<=len(raw)//2:
            raise RuntimeError("Selection unavailable before commit")
        try:calculated=(raw[:2*start]+t.encode("utf-16-le")+raw[2*end:]).decode("utf-16-le")
        except UnicodeError:raise RuntimeError("Selection splits Unicode surrogate")
        if calculated!=expected:raise RuntimeError("Selection or editor content changed before commit")
        ack=self.native_action("commit_input",n,text=t)
        native=ack.get("native_readback_verified") if isinstance(ack,dict) else None
        # Poll readback only; do not replay an asynchronous edit.
        try:self.await_state(lambda n:value(n)==expected,timeout=4.0,diagnostic=True)
        except RuntimeError as err:
            if self.require_fixture and native is not None:
                raise RuntimeError(str(err)+"; native_readback="+str(native)) from err
            raise
        if native is not None:return {"native_readback_verified":native,"accessibility_readback_verified":True}
    def commit_verified(self,t,original,selection):
        # Production editing uses the existing verified, non-submitting editor.
        # The native fixture keeps its explicit test contract.
        if not self.require_fixture:return self.replace_selected_accessibility(t,original,selection)
        if self.a.pkg!=FIXTURE:raise RuntimeError("Fixture identity mismatch")
        start,end=selection
        n=self.stable_editor()
        if not n.get("focused") or value(n)!=original or (n.get("selection_start"),n.get("selection_end"))!=(start,end):
            raise RuntimeError("Editor state changed before routing")
        raw=original.encode("utf-16-le")
        if not 0<=start<=end<=len(raw)//2:raise ValueError("Selection")
        try:target=(raw[:2*start]+t.encode("utf-16-le")+raw[2*end:]).decode("utf-16-le")
        except UnicodeError:raise RuntimeError("Selection splits Unicode surrogate")

        try:
            result=self.commit(t,target)
        except RuntimeError as err:
            if str(err)!="Native input readback unavailable; no dispatch":raise
            n=self.stable_editor()
            if not n.get("focused") or value(n)!=original or (n.get("selection_start"),n.get("selection_end"))!=(start,end):
                raise RuntimeError("Editor changed after native rejection; no fallback") from err
            result=self.replace_selected_accessibility(t,original,selection)
            return dict(result,native_preflight_rejected=True)
        cursor=start+utf16_length(t)
        self.await_state(lambda n:value(n)==target and n.get("selection_start")==cursor and n.get("selection_end")==cursor)
        return dict(result or {},method="native_commit",verified=True,native_preflight_rejected=False)
    def replace_selected_accessibility(self,t,expected,selection):
        fixture=self.require_fixture and self.a.pkg==FIXTURE
        if self.require_fixture and not fixture:raise RuntimeError("Fixture identity mismatch")
        if not fixture:
            n=self.observe()
            if not self.view_id or n.get("view_id")!=self.view_id or not n.get("focused") or value(n)!=expected:
                raise RuntimeError("External editor identity or content unverified")
            if (n.get("selection_start"),n.get("selection_end"))!=selection:
                raise RuntimeError("Selection changed")
            start,end=selection
            return focused_edit(self.a.call,self.a.pkg,self.view_id,expected,t,f"{start}:{end}")
        n=self.stable_editor()
        if not n.get("focused") or value(n)!=expected:raise RuntimeError("Editor content or focus changed")
        start,end=selection
        if (n.get("selection_start"),n.get("selection_end"))!=(start,end):raise RuntimeError("Selection changed")
        raw=expected.encode("utf-16-le")
        if not 0<=start<=end<=len(raw)//2:raise ValueError("Selection")
        try:target=(raw[:2*start]+t.encode("utf-16-le")+raw[2*end:]).decode("utf-16-le")
        except UnicodeError:raise RuntimeError("Selection splits Unicode surrogate")

        if target!=expected:
            self.a.act("set_text",n["id"],effect="edit",text=target)
            self.await_state(lambda n:value(n)==target)
        cursor=start+utf16_length(t)
        self.select(cursor,cursor)
        self.await_state(lambda n:value(n)==target and n.get("selection_start")==cursor and n.get("selection_end")==cursor)
        return {"method":"accessibility_selected_replace","native_input_connection":False,"verified":True,"fixture_only":fixture}
    def native_action(self,action,n,**args):
        # The IME owns preflight recovery. Never retry a commit from this client.
        return self.a.act(action,n["id"],effect="edit",**args)
    def key(self,key,predicate):
        self.focus();n=self.stable_editor() if self.require_fixture else self.observe()
        if not n.get("focused"):raise RuntimeError("Focus lost")
        self.native_action("input_key",n,key=key)
        self.await_state(predicate)
