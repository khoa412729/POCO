"""Verified visual focus recovery. Only known navigation controls; no arbitrary visual taps."""
import time
import ui_agent as u,universal_runtime as rt,input_runtime as ir
import vision_agent as v,local_vision as lv
def mapping(f,d):
    b=d.get("image_bounds_screen")
    g=f.get("geometry",{})
    if not d.get("coordinate_mapping_verified") or not u.valid_display(g) or b!=g.get("window_bounds"):
        raise RuntimeError("Coordinate mapping unverified")
    if not isinstance(b,list) or len(b)!=4 or b[2]-b[0]!=d.get("width") or b[3]-b[1]!=d.get("height"):
        raise RuntimeError("Image geometry mismatch")
    return b
def roi_for(box,screen):
    x,y,r,b=box;l,t,rr,bb=screen
    if not l<=x<r<=rr or not t<=y<b<=bb:raise RuntimeError("Target outside window")
    return ((x-l)/(rr-l),(y-t)/(bb-t),(r-l)/(rr-l),(b-t)/(bb-t))
def candidates(f,selector):
    return [n for n in f["nodes"] if n.get("enabled",True) and selector(n)]
def unique(f,selector):
    m=candidates(f,selector)
    if len(m)!=1:raise RuntimeError("Target absent or ambiguous")
    return m[0]
def capture(a):
    f,d,raw=v.capture(a.pkg,a.call)
    return f,d,lv.decode(raw)
def guarded_tap(a,selector):
    f=rt.settled_content(a);n=unique(f,selector)
    if f.get("sensitive_fields_omitted"):raise RuntimeError("Sensitive window")
    first,d,img=capture(a);screen=mapping(first,d)
    if first["window"]!=f["window"] or first["geometry"]!=f["geometry"]:raise RuntimeError("Window changed")
    roi=roi_for(n["bounds"],screen)
    time.sleep(.65)
    second,d2,img2=capture(a)
    if second["window"]!=first["window"] or mapping(second,d2)!=screen or second["geometry"]!=first["geometry"]:raise RuntimeError("Window changed")
    stable=lv.compare(img,img2,roi)
    if not stable["stable"]:raise RuntimeError("Target region changed")
    fresh=a.observe(True);target=unique(fresh,selector)
    if fresh["window"]!=first["window"] or fresh["geometry"]!=first["geometry"] or target["bounds"]!=n["bounds"] or fresh.get("sensitive_fields_omitted"):raise RuntimeError("Target changed")
    l,t,r,b=target["bounds"]
    a.act("tap_xy",effect="navigate",x=(l+r)/2,y=(t+b)/2)
    return {"visual_stability":True,"coordinate_mapping":True}
class FocusedEditor(ir.Editor):
    """Match a known focused editor by resource identity; hints may change after typing."""
    def observe(self):
        f=self.a.observe(True)
        if f.get("sensitive_fields_omitted"):raise RuntimeError("Sensitive input window")
        if self.window is not None and f["window"]!=self.window:raise RuntimeError("Editor window changed")
        self.window=f["window"]
        if not self.view_id:raise RuntimeError("Editor resource identity missing")
        hits=[n for n in f["nodes"] if n.get("editable") and n.get("focused") and n.get("enabled",True) and n.get("view_id")==self.view_id]
        if len(hits)!=1:raise RuntimeError("Editor absent or ambiguous")
        return hits[0]
def get_editor(a):
    for _ in range(8):
        time.sleep(.2);f=a.observe(True)
        if f.get("sensitive_fields_omitted"):raise RuntimeError("Sensitive editor")
        hits=[n for n in f["nodes"] if n.get("editable") and n.get("focused") and n.get("enabled",True)]
        if len(hits)==1:
            n=hits[0]
            if n.get("showing_hint") or ir.value(n)=="":
                return FocusedEditor(a,n.get("hint",""),n.get("view_id"))
            raise RuntimeError("Existing text; no overwrite")
        if len(hits)>1:raise RuntimeError("Ambiguous editor")
    raise RuntimeError("Focus not verified")
