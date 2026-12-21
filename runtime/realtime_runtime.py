"""Bounded local observation and reaction, using the existing POCO session.
Read-only observation on one explicitly named package. Reactive actions on the
private test lab only. No daemon, cloud API, screen recording or game control.
"""
import fcntl,json,math,statistics,sys,time,uuid
import ui_agent as u,universal_runtime as rt,workflow as w,input_runtime as ir
import vision_agent as v,local_vision as lv,visual_focus as vf,autonomous_runtime as ar
BASE=u.BASE
FIXTURE=ir.FIXTURE
PERIOD=1/15
VISUAL_PERIOD=.65
FAST_VISUAL_PERIOD=.35 # opt-in; short static test verified, dynamic not reliable
PREACTION={"Screen changed; observe again","Node changed; observe again","Window geometry changed; observe again","Observation expired; observe again"}
def now():return time.monotonic()
def ms(t):return round(t*1000,2)
def stats(values):
    if not values:return {"samples":0}
    x=sorted(values)
    return {"samples":len(x),"median_ms":ms(statistics.median(x)),"p95_ms":ms(x[math.ceil(len(x)*.95)-1]),"max_ms":ms(x[-1])}
def valid(f,pkg,window=None):
    if f.get("package")!=pkg or f.get("truncated") or f.get("sensitive_fields_omitted"):raise RuntimeError("Incomplete, sensitive or wrong window")
    if window is not None and f.get("window")!=window:raise RuntimeError("Window changed; stop")
    g=f.get("geometry",{})
    if not u.valid_display(g):raise RuntimeError("Geometry unverified")
    return f
def label(f,t):
    return sum(n.get("text")==t for n in f["nodes"])==1
def unique_button(f,t):
    hits=[n for n in f["nodes"] if n.get("text")==t and n.get("enabled") and n.get("clickable") and n.get("class")=="android.widget.Button"]
    if len(hits)!=1:raise RuntimeError("Button not unique")
    return hits[0]["id"]
def bounded_wait(a,predicate,deadline,window=None):
    samples=0
    while now()<deadline:
        t=now();f=valid(a.observe(True),a.pkg,window);samples+=1
        if predicate(f):return f,samples
        time.sleep(min(max(0,PERIOD-(now()-t)),max(0,deadline-now())))
    raise RuntimeError("Expected state not verified before deadline")
def ready_fixture(c):
    w.call("open-fixture")
    a=u.Agent(FIXTURE,c)
    f=rt.settled_window(a,True,lambda f:label(f,"POCO TEST LAB"))
    return a,valid(f,FIXTURE)
def observe_rate(c,pkg,seconds=3,visual=False,*,fast=False):
    if not isinstance(seconds,(int,float)) or isinstance(seconds,bool) or not math.isfinite(seconds) or not 0<seconds<=ar.owner_duration("MAX_OBSERVE_SECONDS",seconds):raise ValueError("Observation budget")
    a=u.Agent(pkg,c);f=valid(a.observe(False),pkg);window=f["window"];g=f["geometry"]
    if not rt.geometry_valid(f):raise RuntimeError("Observation geometry unverified")
    if type(fast) is not bool or (fast and not visual):raise ValueError("Fast mode requires visual sampling")
    period=(FAST_VISUAL_PERIOD if fast else VISUAL_PERIOD) if visual else PERIOD
    transitions=0;stable_pairs=0;semantic_changes=0;semantic_stable=0;previous_tree=None;content_changes=0;content_stable=0;previous_content=None
    start=now();deadline=start+seconds;durations=[];intervals=[];previous=None;last=None
    while now()<deadline:
        t=now()
        if visual:
            f,d,raw=v.capture(pkg,c);valid(f,pkg,window);vf.mapping(f,d)
            if f["geometry"]!=g or not rt.geometry_valid(f):raise RuntimeError("Capture geometry changed; stopped")
            fresh=valid(a.observe(False),pkg,window)
            if fresh["geometry"]!=g or not rt.geometry_valid(fresh):raise RuntimeError("Capture context changed; stopped")
            img=lv.decode(raw,8)
            if max(img[2])-min(img[2])<12:raise RuntimeError("Blank visual frame; stopped")
            if last is not None:
                delta=lv.compare(last,img)
                if delta["stable"]:stable_pairs+=1
                else:transitions+=1
            last=img # only latest frame in memory, not persisted
        else:f=valid(a.observe(True),pkg,window)
        if f["geometry"]!=g:raise RuntimeError("Geometry changed; stopped")
        if not visual:
            # Compare structure and control state, not private text. Never persist snapshots.
            tree=tuple((n.get("class"),n.get("view_id"),tuple(n.get("bounds",[])),n.get("enabled"),n.get("checked"),n.get("selected"),n.get("focused"),n.get("clickable")) for n in f["nodes"])
            if previous_tree is not None:
                if tree==previous_tree:semantic_stable+=1
                else:semantic_changes+=1
            previous_tree=tree
            # Compare non-editor content only in memory; report counters,
            # never include labels or text in observation metrics.
            import hashlib
            content=hashlib.sha256(repr(tuple((n.get("view_id"),n.get("text"),n.get("description")) for n in f["nodes"] if not n.get("editable"))).encode()).digest()
            if previous_content is not None:
                if content==previous_content:content_stable+=1
                else:content_changes+=1
            previous_content=content
        durations.append(now()-t)
        if previous is not None:intervals.append(t-previous)
        previous=t
        time.sleep(min(max(0,period-(now()-t)),max(0,deadline-now())))
    elapsed=now()-start
    return {"mode":"visual" if visual else "semantic","frames":len(durations),"elapsed_ms":ms(elapsed),"fps":round(len(durations)/elapsed,2),"sample_latency":stats(durations),"frame_interval":stats(intervals),"stored_frames":0,**({"semantic_changed_pairs":semantic_changes,"semantic_stable_pairs":semantic_stable,"content_changed_pairs":content_changes,"content_stable_pairs":content_stable} if not visual else {}),**({"changed_pairs":transitions,"stable_pairs":stable_pairs,"scope":"bounded_window_sampling_not_streaming","requested_interval_ms":int(period*1000),"fast":fast,"read_only":True} if visual else {})}
def wait_control(c,pkg,view_id,state,seconds=None):
    if seconds is None:seconds=ar.owner_duration("CONTROL_WAIT_SECONDS",3)
    if not isinstance(seconds,(int,float)) or isinstance(seconds,bool) or not math.isfinite(seconds) or seconds<=0 or state not in {"present","enabled","checked","unchecked"}:raise ValueError("Control wait budget or state")
    a=u.Agent(pkg,c);f=valid(a.observe(False),pkg);window=f["window"];g=f["geometry"]
    started=now()
    def predicate(frame):
        if frame["geometry"]!=g:raise RuntimeError("Geometry changed; stopped")
        hits=[n for n in frame["nodes"] if n.get("view_id")==view_id]
        if len(hits)>1:raise RuntimeError("Control ambiguous")
        if not hits:return False
        n=hits[0]
        return state=="present" or state=="enabled" and n.get("enabled") is True or state in {"checked","unchecked"} and n.get("checkable") is True and n.get("checked") is (state=="checked")
    f,samples=bounded_wait(a,predicate,started+seconds,window)
    return {"package":pkg,"view_id":view_id,"state":state,"verified":True,"elapsed_ms":ms(now()-started),"samples":samples}
def normalize_label(value):
    import unicodedata
    return " ".join(unicodedata.normalize("NFC",str(value or "")).casefold().split())
def semantic_matches(f,label_text):
    key=normalize_label(label_text)
    return [n for n in f["nodes"] if not n.get("editable") and any(normalize_label(n.get(k))==key for k in ("text","description"))]
def select_observation(f):
    # A graphics-only SurfaceView is not a meaningful semantic UI.
    return "semantic" if any(n.get("editable") or n.get("clickable") or n.get("scrollable") or (n.get("class") not in {"android.view.SurfaceView","android.view.TextureView"} and n.get("view_id")) for n in f["nodes"]) else "visual"
def phrase_matches(words,label_text,width,height):
    """Exact contiguous same-line OCR words; no fuzzy or cross-row matches."""
    tokens=normalize_label(label_text).split()
    from agent_gateway import count_ok
    if not count_ok(len(tokens),"MAX_OCR_PHRASE_WORDS"):raise ValueError("OCR phrase budget")
    lines={}
    for w in words:
        b=w.get("bounds",[])
        if len(b)!=4 or not (0<=b[0]<b[2]<=width and 0<=b[1]<b[3]<=height):continue
        if len(w.get("line",[]))!=4 or not isinstance(w.get("position"),int):continue
        lines.setdefault(tuple(w["line"]),[]).append(w)
    hits=[]
    for line in lines.values():
        line.sort(key=lambda w:w["position"])
        for i in range(len(line)-len(tokens)+1):
            part=line[i:i+len(tokens)]
            if [normalize_label(w["text"]) for w in part]!=tokens:continue
            if any(w["confidence"]<70 for w in part):continue
            if any(b["position"]!=a["position"]+1 or b["bounds"][0]<a["bounds"][0] for a,b in zip(part,part[1:])):continue
            # Reject tokens separated by a large blank or unrelated column.
            if any(b["bounds"][0]-a["bounds"][2]>2*max(a["bounds"][3]-a["bounds"][1],b["bounds"][3]-b["bounds"][1]) for a,b in zip(part,part[1:])):continue
            hits.append({"bounds":[min(w["bounds"][0] for w in part),min(w["bounds"][1] for w in part),max(w["bounds"][2] for w in part),max(w["bounds"][3] for w in part)],"confidence":min(w["confidence"] for w in part)})
    return hits
def scoped_label_anchor(f,view_id,label_text):
    # Repeated resource IDs are common in list rows. Require an exact unique
    # non-editable text/description match inside the verified window.
    hits=[n for n in semantic_matches(f,label_text) if n.get("view_id")==view_id]
    if len(hits)!=1:raise RuntimeError("Visual anchor absent or ambiguous")
    n=hits[0];b=n.get("bounds",[])
    if not rt.geometry_valid(f) or not contains(f["geometry"]["window_bounds"],b):
        raise RuntimeError("Visual anchor geometry unverified")
    return (n.get("class"),view_id,tuple(b))
def locate_label(c,pkg,label_text,mode="auto",language="eng+vie",*,anchor_view_id=None):
    import native_vision as nv
    if mode not in {"auto","semantic","visual"}:raise ValueError("Label observation mode")
    a=u.Agent(pkg,c);start=now();f=valid(a.observe(True),pkg);window=f["window"];g=f["geometry"]
    if not rt.geometry_valid(f):raise RuntimeError("Geometry unverified")
    if anchor_view_id is not None and mode!="visual":raise ValueError("Anchor requires visual mode")
    anchor=scoped_label_anchor(f,anchor_view_id,label_text) if anchor_view_id is not None else None
    hits=semantic_matches(f,label_text) if mode!="visual" else []
    if len(hits)>1:raise RuntimeError("Semantic label ambiguous; no fallback")
    if len(hits)==1:
        n=hits[0]
        if not contains(g["window_bounds"],n.get("bounds",[])):raise RuntimeError("Semantic label outside window")
        return {"package":pkg,"backend":"accessibility","verified":True,"matches":1,"bounds":n.get("bounds"),"elapsed_ms":ms(now()-start),"read_only":True}
    if mode=="semantic":raise RuntimeError("Semantic label absent")
    from agent_gateway import count_ok
    if not count_ok(len(normalize_label(label_text).split()),"MAX_OCR_PHRASE_WORDS"):raise RuntimeError("Visual phrase budget")
    def capture_checked():
        f,d,raw=v.capture(pkg,c);valid(f,pkg,window);screen=vf.mapping(f,d)
        if f["geometry"]!=g:raise RuntimeError("Geometry changed")
        image=lv.decode(raw,4)
        if max(image[2])-min(image[2])<12:raise RuntimeError("Blank frame")
        return d,raw,image,screen
    d,raw,image,screen=capture_checked()
    words=nv.ocr(raw,language,include_line=True)["words"]
    hits=phrase_matches(words,label_text,d["width"],d["height"])
    total_visual_matches=len(hits)
    if anchor is not None:
        def inside(hit):
            x,y,r,b=hit["bounds"]
            return contains(anchor[2],[screen[0]+x,screen[1]+y,screen[0]+r,screen[1]+b])
        hits=[hit for hit in hits if inside(hit)]
    if len(hits)!=1:raise RuntimeError("Visual label absent or ambiguous")
    hit=hits[0];x,y,r,b=hit["bounds"]
    roi=(x/d["width"],y/d["height"],r/d["width"],b/d["height"])
    # Read-only second capture; verify that the recognized pixels stayed stable.
    d2,raw2,image2,screen2=capture_checked()
    if screen2!=screen or not lv.compare(image,image2,roi)["stable"]:raise RuntimeError("Visual target changed during recognition")
    after=valid(a.observe(anchor is not None),pkg,window)
    if after["geometry"]!=g:raise RuntimeError("Geometry changed")
    if anchor is not None and scoped_label_anchor(after,anchor_view_id,label_text)!=anchor:raise RuntimeError("Visual anchor changed")
    return {"package":pkg,"backend":"tesseract","verified":True,"matches":1,"confidence":hit["confidence"],"image_bounds":hit["bounds"],"screen_bounds":[screen[0]+x,screen[1]+y,screen[0]+r,screen[1]+b],"elapsed_ms":ms(now()-start),"read_only":True,"stored_frames":0,"visual_stability_verified":True,"frames_checked":2,"total_visual_matches":total_visual_matches,"scope":"verified_control" if anchor is not None else "whole_window"}
def selected_label(f,text):
    key=normalize_label(text)
    return [n for n in f["nodes"] if n.get("selected") and not n.get("editable") and normalize_label(n.get("text"))==key]
def contains(outer,inner):
    return len(outer)==len(inner)==4 and outer[0]<=inner[0]<inner[2]<=outer[2] and outer[1]<=inner[1]<inner[3]<=outer[3]
def tab_target(f,source,target):
    src=selected_label(f,source)
    if len(src)!=1:raise RuntimeError("Source tab not selected or ambiguous")
    s=src[0];key=normalize_label(target)
    hits=[n for n in f["nodes"] if n.get("class")==s.get("class") and n.get("view_id")==s.get("view_id") and not n.get("editable") and not n.get("selected") and normalize_label(n.get("text"))==key]
    if len(hits)!=1:raise RuntimeError("Peer tab absent or ambiguous")
    n=hits[0];b=n.get("bounds",[])
    containers=[q for q in f["nodes"] if q.get("clickable") and q.get("enabled") and not q.get("checkable") and not q.get("editable") and contains(q.get("bounds",[]),b) and not contains(q.get("bounds",[]),s.get("bounds",[]))]
    if not containers:raise RuntimeError("Tab click target missing")
    def area(q):l,t,r,d=q["bounds"];return (r-l)*(d-t)
    containers.sort(key=area)
    if len(containers)>1 and area(containers[0])==area(containers[1]):raise RuntimeError("Tab click target ambiguous")
    return containers[0]["id"]
def switch_tab(c,pkg,source,target):
    # Only peer tabs in an existing selected navigation group; no arbitrary taps.
    if normalize_label(source)==normalize_label(target):raise ValueError("Distinct source and target required")
    a=u.Agent(pkg,c);f=valid(a.observe(True),pkg);g=f["geometry"];window=f["window"];start=now()
    if len(selected_label(f,target))==1:
        return {"package":pkg,"backend":"accessibility","verified":True,"actions":0,"status":"ALREADY_DONE","elapsed_ms":ms(now()-start)}
    node=tab_target(f,source,target)
    a.act("click",node)
    def done(z):
        if z["geometry"]!=g:raise RuntimeError("Geometry changed after dispatch")
        return len(selected_label(z,target))==1 and not selected_label(z,source)
    result,samples=bounded_wait(a,done,now()+3,window)
    return {"package":pkg,"backend":"accessibility","verified":True,"actions":1,"status":"PASS","readback_samples":samples,"elapsed_ms":ms(now()-start)}
def react_fixture(a,source,target,action):
    if a.pkg!=FIXTURE or action not in {"click","long_click"}:raise ValueError("Fixture action only")
    f=valid(a.observe(True),FIXTURE);window=f["window"]
    if not label(f,"POCO TEST LAB") or not label(f,source) or label(f,target):raise RuntimeError("Source state not verified")
    t=now();dispatch_start=None
    # Only explicit pre-dispatch rejections can refresh. Never replay uncertain actions.
    for attempt in range(2):
        node=unique_button(f,"POCO_TEST_BUTTON");dispatch_start=now()
        try:a.act(action,node);break
        except RuntimeError as e:
            if attempt or str(e) not in PREACTION:raise
            f=valid(a.observe(True),FIXTURE,window)
            if not label(f,source) or label(f,target):raise RuntimeError("State changed; no replay")
    dispatch_end=now()
    f,samples=bounded_wait(a,lambda z:label(z,target),now()+2,window)
    return {"action":action,"status":"PASS","decision_to_dispatch_ms":ms(dispatch_start-t),"dispatch_ms":ms(dispatch_end-dispatch_start),"readback_ms":ms(now()-dispatch_end),"reaction_ms":ms(now()-t),"readback_samples":samples,"verified":True}
def suite(c,rows):
    a,f=ready_fixture(c)
    def add(name,fn):
        result=fn();row={"test":name,"status":"PASS","details":result};rows.append(row);print(json.dumps(row),flush=True)
    add("semantic_rate",lambda:observe_rate(c,FIXTURE,3))
    add("visual_rate",lambda:observe_rate(c,FIXTURE,4,True))
    source="POCO_READY" if label(f,"POCO_READY") else "POCO_LONG_OK" if label(f,"POCO_LONG_OK") else "POCO_CLICK_OK"
    for i in range(6):
        action="long_click" if source=="POCO_CLICK_OK" else "click"
        target="POCO_LONG_OK" if action=="long_click" else "POCO_CLICK_OK"
        add("react_"+str(i+1),lambda:react_fixture(a,source,target,action))
        source=target
    return rows
def selftest():
    g={"window_bounds_verified":True,"display_id":0}
    f={"package":FIXTURE,"window":1,"geometry":g,"nodes":[{"text":"POCO_READY"},{"text":"POCO_TEST_BUTTON","id":"1","enabled":True,"clickable":True,"class":"android.widget.Button"}]}
    assert valid(f,FIXTURE,1)==f
    assert label(f,"POCO_READY")
    assert unique_button(f,"POCO_TEST_BUTTON")=="1"
    for bad in (dict(f,truncated=True),dict(f,sensitive_fields_omitted=True),dict(f,package="other.app"),dict(f,window=2),dict(f,geometry={})):
        try:valid(bad,FIXTURE,1);assert False
        except RuntimeError:pass
    try:unique_button(dict(f,nodes=f["nodes"]*2),"POCO_TEST_BUTTON");assert False
    except RuntimeError:pass
    try:react_fixture(u.Agent("other.app",None),"a","b","click");assert False
    except ValueError:pass
    assert stats([.01,.02,.03])["median_ms"]==20
    core={"protocol":1,"general_ui":True,"window_screenshot":True,
          "window_geometry":True,"verified_edit":True,"projection_benchmark":{"state":"IDLE"}}
    def status_for(override=None,pong=True):
        return production_status(lambda op:dict(core,**(override or {})) if op=="core" else {"pong":pong})
    assert status_for()["verified"] and not status_for()["production_streaming_verified"]
    assert not status_for({"projection_benchmark":{"state":"RUNNING"}})["verified"]
    assert not status_for({"projection_benchmark":{}})["verified"]
    assert not status_for(pong=False)["verified"]
    assert not status_for({"window_geometry":False})["verified"]
    w1={"text":"Mạng","confidence":95,"bounds":[10,10,50,30],"line":[1,1,1,1],"position":1}
    w2={"text":"di","confidence":90,"bounds":[55,10,72,30],"line":[1,1,1,1],"position":2}
    w3={"text":"động","confidence":88,"bounds":[77,10,120,30],"line":[1,1,1,1],"position":3}
    ws=[w1,w2,w3]
    assert phrase_matches(ws,"Mạng di động",200,100)==[{"bounds":[10,10,120,30],"confidence":88}]
    assert not phrase_matches([w1,w3],"Mạng động",200,100)
    assert not phrase_matches([w1,dict(w2,line=[1,1,1,2]),w3],"Mạng di động",200,100)
    assert not phrase_matches([w1,dict(w2,confidence=69),w3],"Mạng di động",200,100)
    assert len(phrase_matches(ws+[dict(w,line=[1,1,1,2]) for w in ws],"Mạng di động",200,100))==2
    assert not phrase_matches([w1,dict(w2,bounds=[150,10,166,30])],"Mạng di",200,100)
    for seconds in (0,-1,float("inf"),float("nan"),True):
        try:observe_rate(None,FIXTURE,seconds,True);assert False
        except ValueError:pass
    geo={"window_bounds_verified":True,"display_id":0,"display_size":[100,100],"window_bounds":[0,0,100,100],"root_bounds":[0,0,100,100]}
    f={"geometry":geo,"nodes":[{"view_id":"test.app:id/word","class":"TextView","text":"brand name","bounds":[10,10,80,30]},{"view_id":"test.app:id/word","class":"TextView","text":"another","bounds":[10,40,80,60]}]}
    assert scoped_label_anchor(f,"test.app:id/word","brand name")==("TextView","test.app:id/word",(10,10,80,30))
    for bad in (dict(f,nodes=f["nodes"]+[f["nodes"][0]]),dict(f,nodes=[dict(f["nodes"][0],editable=True)]),dict(f,nodes=[dict(f["nodes"][0],bounds=[10,10,120,30])])):
        try:scoped_label_anchor(bad,"test.app:id/word","brand name");assert False
        except RuntimeError:pass
    m={"state":"RUNNING","frames":10,"changedPairs":8,"stablePairs":1,"scopeChecks":40,"elapsedMs":900,"actions":0,"savedFrames":0,"transmittedFrames":0}
    pc={"production_projection_revision":2,"production_projection":m}
    assert stream_signal(pc)["decision"]=="WAIT_FOR_SESSION_END" and not stream_signal(pc)["action_authorized"]
    assert stream_signal(dict(pc,production_projection=dict(m,state="DONE")))["historical"]
    assert not status_for(pc)["verified"] and status_for(pc)["live_projection"]
    assert status_for(dict(pc,production_projection=dict(m,state="DONE")))["verified"]
    assert not status_for(dict(pc,production_projection={"state":"UNKNOWN"}))["verified"]
    for bad in (dict(m,actions=1),dict(m,transmittedFrames=1),dict(m,frames=99),dict(m,state="UNKNOWN"),dict(m,frames=True)):
        try:stream_signal(dict(pc,production_projection=bad));assert False
        except RuntimeError:pass
    try:observe_active_stream(lambda op:dict(pc,production_projection=dict(m,state="DONE")));assert False
    except RuntimeError:pass
    import unittest.mock as um
    ticks=[0]
    def tick():return ticks[0]
    def pause(s):ticks[0]+=s
    def advance(op):
        count=int(ticks[0]*10)
        return dict(pc,production_projection=dict(m,frames=10+count,changedPairs=8+count,elapsedMs=900+int(ticks[0]*1000)))
    with um.patch(__name__+".now",tick),um.patch("time.sleep",pause):
        result=observe_active_stream(advance,1);assert result["new_frames"]>=9 and not result["action_authorized"]
    try:visual_switch_tab(None,"other.app","A","A");assert False
    except ValueError:pass
    pf={"geometry":geo,"nodes":[{"class":"android.view.SurfaceView"}]}
    assert perception_route(pf,"auto")=="visual"
    assert perception_route(dict(pf,nodes=[{"clickable":True}]),"auto")=="semantic"
    assert perception_route(pf,"semantic")=="semantic"
    try:perception_route(dict(pf,truncated=True),"auto");assert False
    except RuntimeError:pass
    print(json.dumps({"status":"PASS","checks":47,"mock":True}))
STREAM_ACTIVE={"WAITING_SCOPE","RUNNING"}
STREAM_TERMINAL={"IDLE","DONE","BLOCKED","STOPPED","ERROR"}
def stream_signal(core):
    # Only scalar, locally consented telemetry. Never authorize an action
    # with this data: revision 2 does not identify the OS capture source.
    if core.get("projection_pilots_retired") is True:
        return {"state":"RETIRED","active":False,"decision":"USE_VERIFIED_WINDOW","action_authorized":False,"source_identity_verified":False}
    if core.get("production_projection_revision")!=2:
        return {"state":"UNAVAILABLE","active":False,"decision":"USE_VERIFIED_WINDOW","action_authorized":False,"source_identity_verified":False}
    m=core.get("production_projection")
    if not isinstance(m,dict) or m.get("state") not in STREAM_ACTIVE|STREAM_TERMINAL:
        raise RuntimeError("Unknown production projection state")
    state=m["state"]
    counts={}
    for k in ("frames","changedPairs","stablePairs","scopeChecks","elapsedMs","actions","savedFrames","transmittedFrames"):
        v=m.get(k)
        if type(v) is not int or v<0:raise RuntimeError("Malformed stream counters")
        counts[k]=v
    if counts["actions"] or counts["savedFrames"] or counts["transmittedFrames"] or counts["changedPairs"]+counts["stablePairs"]!=max(0,counts["frames"]-1):
        raise RuntimeError("Unexpected production projection evidence")
    return {"state":state,"active":state in STREAM_ACTIVE,
        "decision":"WAIT_FOR_SESSION_END" if state in STREAM_ACTIVE else "REOBSERVE_VERIFIED_WINDOW",
        "action_authorized":False,"source_identity_verified":False,"scope":"clock_stopwatch",
        "historical":state in STREAM_TERMINAL,"metrics":counts,"frame_export":False}
def observe_active_stream(c,seconds=3):
    # Request-scoped only; does not start, renew or stop sharing.
    # Require live counter progression; never replay historical metrics.
    if isinstance(seconds,bool) or not isinstance(seconds,(int,float)) or not math.isfinite(seconds) or not 0<seconds<=ar.owner_duration("MAX_STREAM_OBSERVE_SECONDS",seconds):raise ValueError("Stream observation budget")
    first=stream_signal(c("core"))
    if not first["active"]:raise RuntimeError("No active locally consented stream")
    last=first;deadline=now()+seconds;samples=1
    while now()<deadline:
        time.sleep(min(.2,max(0,deadline-now())))
        fresh=stream_signal(c("core"));samples+=1
        if "metrics" not in fresh:raise RuntimeError("Projection capability changed")
        if any(fresh["metrics"][k]<last["metrics"][k] for k in ("frames","changedPairs","stablePairs","elapsedMs")):
            raise RuntimeError("Stream counters reset; no action")
        last=fresh
        if not fresh["active"]:break
    delta=last["metrics"]["frames"]-first["metrics"]["frames"]
    if delta<=0:raise RuntimeError("Live frame progression not verified")
    return {"backend":"local_stream_telemetry","samples":samples,"new_frames":delta,
        "changed_pairs":last["metrics"]["changedPairs"]-first["metrics"]["changedPairs"],
        "state":last["state"],"decision":last["decision"],"action_authorized":False,"live_progress_verified":True}
def visual_switch_tab(c,pkg,source,target):
    # Peer identity is grounded in the current selection and layout.
    if not all(isinstance(x,str) and normalize_label(x) for x in (source,target)) or normalize_label(source)==normalize_label(target):
        raise ValueError("Distinct source and target required")
    ready=production_status(c)
    if not ready["verified"]:raise RuntimeError("Runtime not ready; no action")
    a=u.Agent(pkg,c);f=valid(a.observe(True),pkg)
    if not rt.geometry_valid(f):raise RuntimeError("Geometry unverified")
    if len(selected_label(f,target))==1:
        return {"package":pkg,"status":"ALREADY_DONE","verified":True,"actions":0,"backend":"verified_window","stored_frames":0}
    window=f["window"];g=f["geometry"];start=now()
    def target_identity(z):
        valid(z,pkg,window)
        if z["geometry"]!=g or not rt.geometry_valid(z):raise RuntimeError("Navigation context changed")
        nid=tab_target(z,source,target);n=next(n for n in z["nodes"] if n["id"]==nid)
        if not contains(g["window_bounds"],n["bounds"]):raise RuntimeError("Target outside window")
        return n,(n.get("class"),n.get("view_id"),tuple(n["bounds"]))
    n,key=target_identity(f)
    def capture_checked():
        z,d,raw=v.capture(pkg,c);valid(z,pkg,window)
        if z["geometry"]!=g or not rt.geometry_valid(z):raise RuntimeError("Capture context changed")
        screen=vf.mapping(z,d);image=lv.decode(raw,4)
        if max(image[2])-min(image[2])<12:raise RuntimeError("Blank capture")
        return screen,image
    screen,before=capture_checked()
    time.sleep(.65)
    screen2,second=capture_checked()
    if screen2!=screen or not lv.compare(before,second,vf.roi_for(n["bounds"],screen))["stable"]:
        raise RuntimeError("Navigation target visually unstable")
    # Re-ground target after capture; fresh snapshot is consumed once.
    n2,key2=target_identity(a.observe(True))
    if key2!=key:raise RuntimeError("Target identity changed; no action")
    a.act("click",n2["id"])
    try:
        def destination(z):
            valid(z,pkg,window)
            if z["geometry"]!=g:raise RuntimeError("Destination geometry changed")
            return len(selected_label(z,target))==1 and not selected_label(z,source)
        final=rt.settled_window(a,True,destination,timeout=5)
        screen3,after=capture_checked()
        delta=lv.compare(second,after)
        if screen3!=screen or not delta["same_geometry"] or delta["stable"]:raise RuntimeError("Visual change not verified")
        if not destination(a.observe(True)):raise RuntimeError("Destination changed")
    except RuntimeError as err:raise RuntimeError("Action dispatched; visual/semantic destination unverified; no replay") from err
    return {"package":pkg,"status":"PASS","backend":"verified_window","verified":True,"actions":1,
        "observe":"two stable target frames","reason":"unique peer tab in verified window","act":"one semantic click",
        "verify":"selected destination and changed visual frame","visual_delta":delta,"stored_frames":0,
        "stream_action_authorized":False,"elapsed_ms":ms(now()-start)}
def perception_route(frame,mode):
    if mode not in {"auto","semantic","visual"}:raise ValueError("Perception mode")
    if not rt.geometry_valid(frame):raise RuntimeError("Perception scope not verified")
    return select_observation(frame) if mode=="auto" else mode
def hybrid_perceive(c,pkg,mode):
    # Streaming is advisory and user-consented. It must finish before a
    # new app window is opened. No stale metrics may authorize an action.
    ready=production_status(c)
    if not ready["available"]["visual" if mode=="visual" else "semantic"]:raise RuntimeError("Perception runtime not ready")
    a=rt.open_app(pkg,c);f=a.frame
    route=perception_route(f,mode);window=f["window"];geo=f["geometry"]
    if route=="visual" and not ready["available"]["visual"]:
        if mode=="auto":route="semantic"
        else:raise RuntimeError("Window screenshot unavailable")
    metrics=observe_rate(c,pkg,2.0,route=="visual")
    after=valid(a.observe(False),pkg,window)
    if after["geometry"]!=geo or not rt.geometry_valid(after) or metrics["frames"]<2:
        raise RuntimeError("Perception changed or insufficient samples")
    return {"package":pkg,"verified":True,"backend":"accessibility" if route=="semantic" else "window_screenshot",
        "routing":route,"requested_mode":mode,"semantic_nodes":len(f["nodes"]),
        "controls":sum(bool(n.get("enabled") and (n.get("clickable") or n.get("editable") or n.get("scrollable"))) for n in f["nodes"]),
        "stream_role":"advisory_only","stream_action_authorized":False,"metrics":metrics,"stored_frames":0}
def production_status(c, *, core=None, ping=None):
    """Current transport/capability readiness, not historical lab performance.
    """
    if core is None:core=c("core")
    if ping is None:ping=c("ping")
    metrics=core.get("projection_benchmark",{})
    state=metrics.get("state","UNKNOWN") if isinstance(metrics,dict) else "UNKNOWN"
    if (core.get("projection_pilots_retired") is True or core.get("protocol")==2) and not core.get("projection_benchmark_available") and "production_projection_revision" not in core and "projection_benchmark" not in core:state="RETIRED"
    active=state in {"STARTING","RUNNING"}
    projection=core.get("production_projection")
    projection_state=projection.get("state","UNKNOWN") if isinstance(projection,dict) else "UNAVAILABLE"
    projection_inactive=projection_state in STREAM_TERMINAL or (projection_state=="UNAVAILABLE" and "production_projection_revision" not in core)
    active=active or projection_state in STREAM_ACTIVE
    checks={"production_projection_inactive":projection_inactive,"protocol":u.supported_protocol(core),
        "ping":ping.get("pong") is True,
        "general_ui":core.get("general_ui") is True,
        "window_screenshot":core.get("window_screenshot") is True,
        "window_geometry":core.get("window_geometry") is True,
        "verified_edit":core.get("verified_edit") is True,
        "lab_inactive":state in {"IDLE","DONE","FAILED","ERROR","CANCELLED","STOPPED","RETIRED"}}
    access=core.get("accessibility",{})
    for key,name in (("bound","accessibility_bound"),("window_available","window_available")):
        if key in access:checks[name]=access[key] is True
    if "locked" in access:checks["unlocked"]=access["locked"] is False
    # "unlocked" is reported only. A locked screen no longer withholds capabilities; Android decides.
    semantic=all(value for key,value in checks.items() if key not in {"window_screenshot","verified_edit","unlocked"})
    available={"transport":checks["protocol"] and checks["ping"],"semantic":semantic,
               "visual":semantic and checks["window_screenshot"],"edit":semantic and checks["verified_edit"]}
    return {"backend":"production_runtime","scope":"current_capability_readiness",
        "verified":all(v for k,v in checks.items() if k!="unlocked"),"available":available,"checks":checks,"live_projection":active,
        "lab_state":state,"production_projection_state":projection_state,"production_streaming_verified":False,
        "vision_backend":"request_scoped_window_screenshot"}
def main():
    if sys.argv[1:]==["--selftest"]:selftest();return
    if sys.argv[1:]!=["--suite"]:sys.exit("Use --suite or --selftest")
    with open(BASE/"workflow.lock","a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        if (BASE/"visual-focus-pending.json").exists():raise RuntimeError("Pending input; stopped")
        with rt.Session() as s:
            if not s.call("ping").get("pong"):raise RuntimeError("Core unavailable")
            t=now();rows=[];reason=None
            try:suite(s.call,rows)
            except Exception as e:reason=str(e)[:160]
            out={"state":"PASS" if len(rows)==8 and not reason else "REVIEW_REQUIRED","groups":rows,"reason":reason,"elapsed_ms":ms(now()-t),"scope":"private_fixture","no_background_worker":True}
            p=BASE/"acceptance-runs"/("v6-realtime-"+uuid.uuid4().hex+".json");ar.atomic(p,out)
            print(json.dumps({"state":out["state"],"passed":len(rows),"expected":8,"reason":reason,"report":str(p),"elapsed_ms":out["elapsed_ms"]}),flush=True)
if __name__=="__main__":main()
