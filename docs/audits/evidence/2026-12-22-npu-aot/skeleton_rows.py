# <in.tflite> <out prefix>: write <prefix>.skel.gz (weights zeroed) and <prefix>.map.json (how to rebuild each weight buffer)
import json,struct,sys,gzip,hashlib,re,numpy as np
from ai_edge_litert import schema_py_generated as s
f,out=sys.argv[1:3];b=bytearray(open(f,'rb').read());sha=hashlib.sha256(b).hexdigest();raw=bytes(b);m=s.Model.GetRootAsModel(raw,0)
sf=np.memmap('hf/model.safetensors',mode='r',dtype=np.uint8);n=struct.unpack('<Q',sf[:8].tobytes())[0];H=json.loads(sf[8:8+n].tobytes());base=8+n
def load(k,rows=None,r0=0):
    a,z=H[k]['data_offsets'];sh=H[k]['shape'];a+=r0*sh[1]*2
    if rows:z=a+rows*sh[1]*2
    return (np.frombuffer(sf[base+a:base+z].tobytes(),'<u2').astype(np.uint32)<<16).view(np.float32).reshape(-1,sh[1])
by={}
for k,v in H.items():
    if k!='__metadata__' and len(v['shape'])==2:by.setdefault(tuple(v['shape']),[]).append(k)
rec=[];seen=set();miss=0
for g in range(m.SubgraphsLength()):
    G=m.Subgraphs(g)
    for i in range(G.TensorsLength()):
        T=G.Tensors(i);u=T.Buffer();B=m.Buffers(u);n=B.DataLength();size=n or (B.Size() if B.Offset()>1 else 0)
        if size<=4096 or u in seen or T.Type()!=s.TensorType.INT8 or T.ShapeLength()!=2:continue
        seen.add(u);sh=tuple(int(x) for x in T.ShapeAsNumpy())
        off=B.Offset() if not n else B.DataAsNumpy().__array_interface__['data'][0]-np.frombuffer(raw,np.uint8).__array_interface__['data'][0]
        x=np.frombuffer(raw,np.int8,size,off).reshape(sh);sc=T.Quantization().ScaleAsNumpy();so=sc.__array_interface__['data'][0]-np.frombuffer(raw,np.uint8).__array_interface__['data'][0]
        hit=None;row0=0
        if sh not in by:
            r0=int(re.search(r'_part(\d+)$',T.Name().decode())[1])*sh[0];y=np.clip(np.rint(load('model.embed_tokens.weight',sh[0],r0)/sc[:,None]),-127,127).astype(np.int8)
            if (y==x).all():hit='model.embed_tokens.weight';row0=r0
        for k in by.get(sh,[]):
            y=np.rint(load(k,2)/(sc[:2,None] if len(sc)>1 else sc[0]))
            if (np.abs(y-x[:2])<=1).mean()>.999:
                y=np.clip(np.rint(load(k)/(sc[:,None] if len(sc)>1 else sc[0])),-127,127).astype(np.int8)
                if (y==x).all():hit=k
                break
        if not hit:miss+=1;continue
        rec.append({'offset':int(off),'shape':sh,'tensor':hit,'scale_offset':int(so),'scales':len(sc),**({'row0':row0} if row0 else {})});b[off:off+size]=bytes(size)
json.dump({'sha256':sha,'bytes':len(raw),'source':'Qwen/Qwen3-0.6B model.safetensors','buffers':rec},open(out+'.map.json','w'))
import lzma
open(out+'.skel.xz','wb').write(lzma.compress(bytes(b),preset=6));print(out,'rebuilt buffers',len(rec),'missed',miss,'xz',len(open(out+'.skel.xz','rb').read()),'sha',sha[:12])
