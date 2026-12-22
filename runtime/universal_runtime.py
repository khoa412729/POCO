#!/usr/bin/env python3
"""Finite request-scoped session, read-only navigation, verification and receipts."""
import ui_agent as u
import json,time,subprocess,select,uuid,os
BASE=u.BASE
class CommandError(RuntimeError):
    """Preserve native receipts, including partial and cancelled jobs."""
    def __init__(self, response):
        super().__init__(response.get("error", "Rejected"))
        self.status = response.get("status")
        self.data = response.get("data")

class Session:
    def _start(self):
        self._last_window_shot_started=None
        self.p=subprocess.Popen(["node",str(BASE/"ui_session.cjs")],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True,bufsize=1)
    def _close(self):
        p=self.p
        if p.stdin:
            try:p.stdin.close()
            except BrokenPipeError:pass
        try:p.wait(timeout=2)
        except subprocess.TimeoutExpired:
            p.terminate()
            try:p.wait(timeout=2)
            except subprocess.TimeoutExpired:p.kill();p.wait(timeout=2)
        if p.stdout:p.stdout.close()
    def __enter__(self):
        self._establish()
        return self
    def _establish(self):
        # Establish a read-only handshake before exposing any operation to callers.
        # Only a classified pre-dispatch network failure allows one fresh connection.
        for attempt in range(2):
            self._start()
            try:
                self.handshake=self._exchange("ping")["data"]
                if self.handshake.get("pong") is not True:raise RuntimeError("Session ping not verified")
                return
            except Exception as err:
                self._close()
                if attempt or str(err)!="Session handshake transient; no dispatch":raise
                time.sleep(.35)
        raise RuntimeError("Session unavailable")
    def __exit__(self,*args):
        self._close()
        self.p=None
    def call(self,action,params=None):
        return self.response(action,params)["data"]
    def response(self,action,params=None):
        if self.p is None:raise RuntimeError("Session ended")
        if self.p.poll() is not None:
            self._close()
            self._establish()
        return self._exchange(action,params)
    def _exchange(self,action,params=None):
        if action in {"window-shot","screenshot"}:
            # Android AccessibilityService requires >333 ms between requests
            # to the same window. Use a short transport margin, not a retry loop.
            last=self._last_window_shot_started
            if last is not None:
                delay=.40-(time.monotonic()-last)
                if delay>0:time.sleep(delay)
            self._last_window_shot_started=time.monotonic()
        timeout=u.request_timeout(action,params)+3
        try:
            self.p.stdin.write(json.dumps({"action":action,"params":params},ensure_ascii=False)+"\n")
            self.p.stdin.flush()
        except OSError as err:
            self._close()
            raise RuntimeError("Connection closed; outcome uncertain") from err
        if not select.select([self.p.stdout],[],[],timeout)[0]:
            self.p.terminate();self._close();raise RuntimeError("Transport timeout; outcome uncertain")
        raw=self.p.stdout.readline()
        if not raw:
            self._close();raise RuntimeError("Connection closed; outcome uncertain")
        d=json.loads(raw)
        if not d.get("ok"):raise CommandError(d)
        return d
def geometry_valid(f):
    return bool(u.window_geometry(f.get("geometry",{})) and f.get("nodes") and
                not f.get("truncated") and not f.get("sensitive_fields_omitted"))
def window_key(f):return f["window"],f["geometry"]
def content_key(f):
    """Also the controls: a page can still slide in after its window has settled."""
    return window_key(f),[(n.get("class"),n.get("bounds"),n.get("text"),n.get("description")) for n in f["nodes"] if n.get("clickable")]
def settled_window(a,include_text=False,predicate=lambda f:True,timeout=7,*,key=window_key,hold=.45,error="Stable app window not verified; no action"):
    """Observe until `predicate` accepts the frame and `key` stays the same for `hold` seconds.

    The one settle loop. With hold=0 two equal frames in a row are enough. Only a window in transition is
    observed again; `predicate` may raise to stop at once.
    """
    deadline=time.monotonic()+timeout;previous=None;since=None
    while time.monotonic()<deadline:
        try:f=a.observe(include_text)
        except RuntimeError as e:
            if str(e) not in {"Wrong window","Requested window unavailable","Window geometry unavailable"}:raise
            previous=None;time.sleep(.2);continue
        if f.get("sensitive_fields_omitted"):raise RuntimeError("Sensitive window")
        current=key(f) if geometry_valid(f) and predicate(f) else None
        if current is None or current!=previous:since=time.monotonic()
        elif time.monotonic()-since>=hold:return f
        previous=current;time.sleep(.18)
    raise RuntimeError(error)
def settled_content(a):return settled_window(a,True,key=content_key,hold=0)
# Only a previously verified read-only child activity may be unwound.
# Unknown packages, arbitrary pages, editors, and sensitive windows remain blocked.
RESTORED_CHILDREN={
    ("com.android.settings","com.miui.securitycenter"):(
        "com.miui.securitycenter:id/action_bar_title_expand","Dung lượng lưu trữ",
        "com.android.settings:id/title","Bộ nhớ"),
}
def reviewed_child(f,parent,child):
    rule=RESTORED_CHILDREN.get((parent,child))
    if not rule or f.get("package")!=child or not geometry_valid(f):return False
    vid,label,_,_=rule
    if any(n.get("editable") for n in f["nodes"]):return False
    return sum(n.get("view_id")==vid and n.get("text")==label for n in f["nodes"])==1
def restore_parent(pkg,c,child,key=window_key):
    if (pkg,child) not in RESTORED_CHILDREN:raise RuntimeError("Unreviewed restored activity; no action")
    if (BASE/"visual-focus-pending.json").exists():raise RuntimeError("Pending input recovery")
    a=u.Agent(child,c)
    f=settled_window(a,True,lambda f:reviewed_child(f,pkg,child),timeout=2)
    if c("ui-current").get("package")!=child:raise RuntimeError("Restored activity changed; no action")
    _,_,vid,label=RESTORED_CHILDREN[(pkg,child)]
    a.act("back")
    parent=u.Agent(pkg,c)
    settled_window(parent,True,lambda f:f.get("package")==pkg and sum(n.get("view_id")==vid and n.get("text")==label for n in f["nodes"])==1,key=key)
    return parent
def open_app(pkg,c,*,include_text=False,key=window_key):
    a=u.Agent(pkg,c)
    try:current=c("ui-current",{"package":pkg}).get("package")
    except RuntimeError as e:
        if str(e) not in ("No accessible app window","Requested window unavailable or device locked"):raise
        current=None
    if current!=pkg:
        c("ui-open",{"package":pkg})
        # Launch may restore a child activity in the same Android task.
        # Read-only detection first; at most one verified Back, never relaunch.
        if any(parent==pkg for parent,_ in RESTORED_CHILDREN):
            deadline=time.monotonic()+2.5
            while time.monotonic()<deadline:
                try:current=c("ui-current").get("package")
                except RuntimeError as e:
                    if str(e) not in ("No accessible app window","Requested window unavailable or device locked"):raise
                    current=None
                if current==pkg:break
                if (pkg,current) in RESTORED_CHILDREN:
                    return restore_parent(pkg,c,current,key)
                time.sleep(.18)
    settled_window(a,include_text,key=key)
    return a
def receipt(records):
    # No screen contents, file names, screenshots or message text in receipts.
    p=BASE/"universal-receipts.jsonl"
    run=uuid.uuid4().hex
    with p.open("a") as fp:
        fp.write(json.dumps({"run":run,"timestamp":int(time.time()),"results":records},ensure_ascii=False)+"\n")
        fp.flush();os.fsync(fp.fileno())
    return run
