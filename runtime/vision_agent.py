#!/usr/bin/env python3
"""Request-scoped capture and read-only wait. No autonomous ad engagement."""
import ui_agent as u, time, base64
RETRY_CAPTURE={"Screenshot timeout","Window screenshot unavailable (code 1)","Window screenshot unavailable (code 3)","Screen changed; observe again","Window geometry changed; observe again"}
def capture(pkg,call=u.invoke,sleep=time.sleep,*,display_id=None):
    # Read-only recovery, one retry, same verified window and geometry.
    # Never retry protected content, transport timeouts or uncertain actions.
    first=None
    agent=u.Agent(pkg,call,display_id=display_id)
    for attempt in range(2):
        f=agent.observe(False)
        if f.get("sensitive_fields_omitted") or f.get("truncated"):raise RuntimeError("Sensitive or incomplete window")
        g=f.get("geometry",{})
        if not u.window_geometry(g):raise RuntimeError("Capture geometry unverified")
        key=(f["window"],g)
        if first is not None and key!=first:raise RuntimeError("Capture window changed; stopped")
        first=key
        try:d=call("window-shot",{"package":pkg,"snapshot":f["snapshot"],"display_id":agent.display_id})
        except RuntimeError as err:
            if attempt or str(err) not in RETRY_CAPTURE:raise
            sleep(.35 if str(err)=="Window screenshot unavailable (code 3)" else .8);continue
        if d.get("display_id",agent.display_id)!=agent.display_id:raise RuntimeError("Capture display changed")
        image=base64.b64decode(d["image"],validate=True)
        if not image.startswith(b"\xff\xd8"):raise RuntimeError("Invalid JPEG")
        return f,d,image
    raise RuntimeError("Capture recovery exhausted")
