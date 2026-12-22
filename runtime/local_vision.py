#!/usr/bin/env python3
"""Local pixel comparison of explicitly requested frames. No OCR or automatic clicks."""
import ctypes as C, os, time, pathlib
import vision_agent as v
from functools import lru_cache
I=C.c_int; P=C.c_void_p; U=C.c_ulong

@lru_cache(maxsize=1)
def decoder():
    # Discovery, file transport and ACC do not require JPEG support.
    import ctypes.util
    try:
        prefix=os.getenv("PREFIX")
        path=str(pathlib.Path(prefix)/"lib/libturbojpeg.so") if prefix else ctypes.util.find_library("turbojpeg")
        lib=C.CDLL(path or "libturbojpeg.so")
    except OSError as error:
        raise RuntimeError("Install libjpeg-turbo for JPEG decoding") from error
    lib.tjInitDecompress.restype=P
    lib.tjDecompressHeader3.argtypes=[P,P,U]+[C.POINTER(I)]*4
    lib.tjDecompressHeader3.restype=I
    lib.tjDecompress2.argtypes=[P,P,U,P,I,I,I,I,I];lib.tjDecompress2.restype=I
    lib.tjDestroy.argtypes=[P];lib.tjDestroy.restype=I
    return lib

class PNG(C.Structure):
    _fields_=[("opaque",C.c_void_p)]+[(k,C.c_uint32) for k in ("version","width","height","format","flags","colormap_entries","warning_or_error")]+[("message",C.c_char*64)]

def png_pixels(data):
    lib=C.CDLL("libpng16.so.16")
    lib.png_image_begin_read_from_memory.argtypes=[C.POINTER(PNG),C.c_void_p,C.c_size_t]
    lib.png_image_finish_read.argtypes=[C.POINTER(PNG),C.c_void_p,C.c_void_p,C.c_int32,C.c_void_p]
    lib.png_image_free.argtypes=[C.POINTER(PNG)]
    p=PNG();p.version=1
    if not lib.png_image_begin_read_from_memory(C.byref(p),data,len(data)):raise ValueError("Invalid PNG")
    try:
        p.format=2;w,h=p.width,p.height;buf=C.create_string_buffer(w*h*3)
        if not lib.png_image_finish_read(C.byref(p),None,buf,0,None):raise ValueError("PNG decode failed")
    finally:lib.png_image_free(C.byref(p))
    return w,h,buf.raw

def png_to_jpeg(data,quality=95):
    w,h,buf=png_pixels(data)
    j=decoder()
    j.tjInitCompress.restype=C.c_void_p
    j.tjCompress2.argtypes=[C.c_void_p,C.c_void_p,C.c_int,C.c_int,C.c_int,C.c_int,C.POINTER(C.c_void_p),C.POINTER(C.c_ulong),C.c_int,C.c_int,C.c_int]
    j.tjFree.argtypes=[C.c_void_p];j.tjDestroy.argtypes=[C.c_void_p]
    c=j.tjInitCompress();o=C.c_void_p();n=C.c_ulong()
    if not c:raise RuntimeError("Encoder unavailable")
    try:
        if j.tjCompress2(c,buf,w,w*3,h,0,C.byref(o),C.byref(n),2,quality,0):raise RuntimeError("JPEG encode failed")
        return C.string_at(o,n.value)
    finally:
        if o:j.tjFree(o)
        j.tjDestroy(c)

def image_dimensions(data):
    """Header-only geometry for explicit local files, not UI coordinate mapping."""
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        import struct,zlib
        if len(data)<33 or data[8:16]!=b"\x00\x00\x00\x0dIHDR" or zlib.crc32(data[12:29])!=int.from_bytes(data[29:33],"big"):
            raise ValueError("Invalid PNG header")
        width,height=struct.unpack(">II",data[16:24])
    elif data.startswith(b"\xff\xd8"):
        lib=decoder();src=C.create_string_buffer(data);h=lib.tjInitDecompress()
        if not h:raise RuntimeError("Decoder unavailable")
        try:
            w,y,sub,col=I(),I(),I(),I()
            if lib.tjDecompressHeader3(h,src,len(data),C.byref(w),C.byref(y),C.byref(sub),C.byref(col)):raise ValueError("Invalid JPEG header")
            width,height=w.value,y.value
        finally:lib.tjDestroy(h)
    else:raise ValueError("Unsupported image format")
    if width<1 or height<1:raise ValueError("Image dimensions")
    return width,height

def decode(data,scale=4):
    if scale not in (1,2,4,8):raise ValueError("Scale")
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        w,h,raw=png_pixels(data)
        if scale==1:return w,h,raw
        width=(w+scale-1)//scale
        height=(h+scale-1)//scale
        pixels=bytearray(width*height*3)
        for out,y in enumerate(range(0,h,scale)):
            row=raw[y*w*3:(y+1)*w*3]
            for ch in range(3):
                pixels[out*width*3+ch:(out+1)*width*3:3]=row[ch::scale*3]
        return width,height,bytes(pixels)
    if not data.startswith(b"\xff\xd8"):raise ValueError("Invalid JPEG or PNG")
    lib=decoder();src=C.create_string_buffer(data);h=lib.tjInitDecompress()
    if not h:raise RuntimeError("Decoder unavailable")
    try:
        w,y,sub,col=I(),I(),I(),I()
        if lib.tjDecompressHeader3(h,src,len(data),C.byref(w),C.byref(y),C.byref(sub),C.byref(col)):raise ValueError("Invalid header")
        if min(w.value,y.value)<1:raise ValueError("Image dimensions")
        width=(w.value+scale-1)//scale;height=(y.value+scale-1)//scale
        dst=C.create_string_buffer(width*height*3)
        if lib.tjDecompress2(h,src,len(data),dst,width,width*3,height,0,2048):raise RuntimeError("Decode failed")
        return width,height,dst.raw
    finally:lib.tjDestroy(h)
def crop_rgb(image,roi):
    """Crop decoded RGB with normalized coordinates, preserving geometry."""
    w,h,raw=image;l,t,r,b=roi
    if not 0<=l<r<=1 or not 0<=t<b<=1:raise ValueError("Invalid normalized region")
    l,r,t,b=int(l*w),int(r*w),int(t*h),int(b*h)
    if r<=l or b<=t:raise ValueError("Empty region")
    return r-l,b-t,b"".join(raw[(y*w+l)*3:(y*w+r)*3] for y in range(t,b))

def compare(a,b,region=(0,0,1,1)):
    w,h,x=a;ww,hh,y=b
    if (w,h)!=(ww,hh):return {"same_geometry":False,"stable":False}
    l,t,r,d=region
    if not 0<=l<r<=1 or not 0<=t<d<=1:raise ValueError("Invalid normalized region")
    startx=int(l*w);endx=max(startx+1,int(r*w));starty=int(t*h);endy=max(starty+1,int(d*h))
    pixels=0;changed=0;total=0
    tiles={}
    for j in range(starty,endy):
        for i in range(startx,endx):
            k=(j*w+i)*3
            delta=sum(abs(x[k+c]-y[k+c]) for c in range(3))/3
            pixels+=1;total+=delta;changed+=delta>20
            key=((i-startx)*8//(endx-startx),(j-starty)*16//(endy-starty))
            tile=tiles.setdefault(key,[0,0]);tile[0]+=1;tile[1]+=delta>20
    peak=max(c/n for n,c in tiles.values())
    return {"same_geometry":True,"mean_rgb_delta":round(total/pixels,3),"changed_fraction":round(changed/pixels,5),"max_tile_changed_fraction":round(peak,5),"stable":changed/pixels<=.002 and total/pixels<=1.5 and peak<=.015,"pixels":pixels}

def _load_score_accelerator():
    try:
        dll=C.CDLL(str(pathlib.Path(__file__).resolve().with_name("libpoco_visual_match.so")))
        fn=dll.poco_coarse_scores
        fn.argtypes=[P,P,I,I,I,I,C.POINTER(I),I,C.POINTER(C.c_uint32)]
        fn.restype=I
        return fn
    except (OSError,AttributeError):
        return None

_COARSE_NATIVE=_load_score_accelerator()

def _coarse_candidates(frame,template,points,python_diff):
    w,h,src=frame;tw,th,t=template
    cols,rows=w-tw+1,h-th+1
    if _COARSE_NATIVE is None:
        return [(python_diff(x,y,points),x,y) for y in range(rows) for x in range(cols)]
    if len(src)!=w*h*3 or len(t)!=tw*th*3:raise ValueError("Invalid RGB geometry")
    sb=C.create_string_buffer(src);tb=C.create_string_buffer(t)
    offsets=(I*(len(points)*3))(*(i for pt in points for i in pt))
    scores=(C.c_uint32*(cols*rows))()
    rc=_COARSE_NATIVE(sb,tb,w,h,tw,th,offsets,len(points),scores)
    if rc:raise RuntimeError("Native pixel score rejected")
    denom=len(points)*765
    return [(value/denom,i%cols,i//cols) for i,value in enumerate(scores)]

def match_template(frame, template, min_score=.94):
    """Same-scale visual anchor search. Bounds use decoded-frame pixels."""
    import math, heapq
    w,h,src=frame; tw,th,t=template
    if not math.isfinite(min_score) or not 0<min_score<=1:raise ValueError("Invalid score")
    result={"matched":False,"bounds":None,"frame_size":[w,h],"scale":8}
    if tw<4 or th<4 or tw>w or th>h:return {**result,"status":"UNSUPPORTED_GEOMETRY"}
    def points(n):
        return [(x,y,(y*tw+x)*3) for y in sorted({round(i*(th-1)/(min(n,th)-1)) for i in range(min(n,th))}) for x in sorted({round(i*(tw-1)/(min(n,tw)-1)) for i in range(min(n,tw))})]
    dense=points(12); coarse=points(5)
    if max(max(t[k+c] for _,_,k in dense)-min(t[k+c] for _,_,k in dense) for c in range(3))<20:return {**result,"status":"LOW_DETAIL"}
    def diff(x,y,pts):
        a=(y*w+x)*3;total=0
        for dx,dy,k in pts:
            i=a+(dy*w+dx)*3
            total+=abs(src[i]-t[k])+abs(src[i+1]-t[k+1])+abs(src[i+2]-t[k+2])
        return total/(len(pts)*765)
    candidates=_coarse_candidates(frame,template,coarse,diff)
    ranked=sorted((diff(x,y,dense),x,y) for _,x,y in heapq.nsmallest(96,candidates))
    error,x,y=ranked[0];score=1-error
    # Also refine spatially separated candidates, even if the first 96 overlap.
    outside=heapq.nsmallest(48,(q for q in candidates if abs(q[1]-x)>=tw/2 or abs(q[2]-y)>=th/2))
    alt=min((diff(a,b,dense) for _,a,b in outside),default=None)
    alt=None if alt is None else 1-alt
    status="MATCH" if score>=min_score else "NOT_FOUND"
    if status=="MATCH" and alt is not None and score-alt<.02:status="AMBIGUOUS"
    return {**result,"status":status,"matched":status=="MATCH","score":round(score,5),"alternative_score":None if alt is None else round(alt,5),"bounds":[x,y,x+tw,y+th] if status=="MATCH" else None,"metric":"sampled RGB similarity; not probability"}

def template_transform(value):
    import math,re
    if value=="auto":return None
    if not isinstance(value,str) or not re.fullmatch(r"[0-9]+(?:\.[0-9]+)?@(?:0|90|180|270)",value):raise ValueError("Expected auto or scale@clockwise_quarter_turn")
    a,b=value.split("@");factor=float(a)
    if not math.isfinite(factor) or factor<=0:raise ValueError("Invalid transform scale")
    return factor,int(b)

def transform_template(template,factor=1.0,angle=0,frame_size=None):
    """Nearest-neighbor resize and exact clockwise quarter-turn of decoded RGB."""
    w,h,data=template
    if frame_size:
        maxw,maxh=frame_size if angle not in (90,270) else frame_size[::-1]
        if factor>(maxw+.5)/w or factor>(maxh+.5)/h:return None
    sw,sh=max(1,round(w*factor)),max(1,round(h*factor))
    fw,fh=(sh,sw) if angle in (90,270) else (sw,sh)
    if frame_size and (fw>frame_size[0] or fh>frame_size[1]):return None
    if (factor,angle)==(1.0,0):return template
    out=bytearray(fw*fh*3)
    for y in range(fh):
        for x in range(fw):
            if angle==90:rx,ry=y,sh-1-x
            elif angle==180:rx,ry=sw-1-x,sh-1-y
            elif angle==270:rx,ry=sw-1-y,x
            else:rx,ry=x,y
            sx=min(w-1,int((rx+.5)*w/sw));sy=min(h-1,int((ry+.5)*h/sh))
            i=(y*fw+x)*3;j=(sy*w+sx)*3;out[i:i+3]=data[j:j+3]
    return fw,fh,bytes(out)

def match_auto(frame,template,min_score=.94):
    """Finite scale/quarter-turn hypothesis search; no inference from score alone."""
    t0=time.monotonic()
    rows=[]
    # Discrete, declared sampling grid, not an arbitrary-angle matcher.
    for factor in (1.0,.75,1.25,1.5,.5,2.0):
        for angle in (0,90,180,270):
            t=transform_template(template,factor,angle,frame[:2])
            if t is None:continue
            o=match_template(frame,t,min_score)
            if "score" in o:rows.append({**o,"template_scale":factor,"template_rotation":angle})
    rows.sort(key=lambda x:x["score"],reverse=True)
    meta={"search_mode":"auto_discrete","hypotheses_scored":len(rows),"elapsed_ms":round((time.monotonic()-t0)*1000)}
    if not rows:return {"status":"UNSUPPORTED_GEOMETRY","matched":False,"bounds":None,"frame_size":list(frame[:2]),"scale":8,**meta}
    best=rows[0]
    def same_object(a,b):
        if not a or not b:return False
        ax,ay,ar,ab=a;bx,by,br,bb=b
        intersection=max(0,min(ar,br)-max(ax,bx))*max(0,min(ab,bb)-max(ay,by))
        union=(ar-ax)*(ab-ay)+(br-bx)*(bb-by)-intersection
        return union>0 and intersection/union>=.5
    # Similar hypotheses at the same object can be merged, but do not hide
    # a competing location or an ambiguous top-scoring variant.
    near=[r for r in rows[1:] if best["score"]-r["score"]<.02 and r["score"]>=min_score]
    ambiguous=best["status"]=="AMBIGUOUS" or any(r["status"]=="AMBIGUOUS" or not same_object(best["bounds"],r["bounds"]) for r in near)
    if best["score"]>=min_score and ambiguous:
        best={**best,"status":"AMBIGUOUS","matched":False,"bounds":None}
    return {**best,**meta,"near_hypotheses":len(near)}

def match_variant(frame,template,min_score=.94,transform="1@0"):
    if transform=="auto":return match_auto(frame,template,min_score)
    factor,angle=template_transform(transform)
    t=transform_template(template,factor,angle,frame[:2])
    result=match_template(frame,t,min_score) if t is not None else {"status":"UNSUPPORTED_GEOMETRY","matched":False,"bounds":None,"frame_size":list(frame[:2]),"scale":8}
    return {**result,"template_scale":factor,"template_rotation":angle}

def _read_image(path):
    from reliability_runtime import bounded_bytes
    from autonomous_runtime import owner_count
    return bounded_bytes(path,owner_count("MAX_LOCAL_IMAGE_BYTES"))

def match_jpeg_files(source,template,min_score=.94,transform="1@0"):
    return match_variant(decode(_read_image(source),8),decode(_read_image(template),8),min_score,transform)

def locate_visual_template(c,pkg,template,min_score=.94,transform="1@0"):
    f,d,raw=v.capture(pkg,call=c)
    result=match_variant(decode(raw,8),decode(_read_image(template),8),min_score,transform)
    return {"package":pkg,"snapshot":f["snapshot"],"capture_size":[d["width"],d["height"]],"read_only":True,"verified":True,**result}
