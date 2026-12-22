# skel17.py <in.tflite> <out prefix>: like skeleton_rows.py, for the two weight files of Qwen3-1.7B. Weights are zeroed in the skeleton; the map says how to rebuild them.
import json,struct,sys,hashlib,re,numpy as np,subprocess
from ai_edge_litert import schema_py_generated as s
f,out=sys.argv[1:3];b=bytearray(open(f,'rb').read());sha=hashlib.sha256(b).hexdigest();raw=np.frombuffer(bytes(b),np.uint8);m=s.Model.GetRootAsModel(raw,0);A=lambda x:x.__array_interface__['data'][0];H={};SF={}
for fn in json.load(open('hf17/model.safetensors.index.json'))['weight_map'].values():
    if fn in SF:continue
    x=np.memmap('hf17/'+fn,mode='r',dtype=np.uint8);n=struct.unpack('<Q',x[:8].tobytes())[0];SF[fn]=x
    for k,v in json.loads(x[8:8+n].tobytes()).items():
        if k!='__metadata__':H[k]=(fn,8+n+v['data_offsets'][0],v['shape'],v['dtype'])
def load(k,rows=None,r0=0):
    fn,a,sh,_=H[k];rows=rows or sh[0];return (np.frombuffer(SF[fn][a+r0*sh[1]*2:a+(r0+rows)*sh[1]*2].tobytes(),'<u2').astype(np.uint32)<<16).view(np.float32).reshape(-1,sh[1])
by={}
for k,v in H.items():
    if len(v[2])==2:by.setdefault(tuple(v[2]),[]).append(k)
rec=[];seen=set();miss=0
for g in range(m.SubgraphsLength()):
    G=m.Subgraphs(g)
    for i in range(G.TensorsLength()):
        T=G.Tensors(i);u=T.Buffer();B=m.Buffers(u);n=B.DataLength();size=n or (B.Size() if B.Offset()>1 else 0)
        if size<=4096 or u in seen or T.Type()!=s.TensorType.INT8 or T.ShapeLength()!=2:continue
        seen.add(u);sh=tuple(int(x) for x in T.ShapeAsNumpy());off=B.Offset() if not n else A(B.DataAsNumpy())-A(raw)
        x=raw[off:off+size].view(np.int8).reshape(sh);sc=T.Quantization().ScaleAsNumpy();so=A(sc)-A(raw);one=len(sc)==1;hit=None;row0=0
        q=lambda w,c:np.clip(np.rint(w/(c[0] if one else c[:,None])),-127,127).astype(np.int8)
        if sh not in by:
            r0=int(re.search(r'_part(\d+)$',T.Name().decode())[1])*sh[0]
            if (q(load('model.embed_tokens.weight',sh[0],r0),sc)==x).all():hit='model.embed_tokens.weight';row0=r0
        for k in by.get(sh,[]):
            if (np.abs(q(load(k,2),sc[:2]).astype(int)-x[:2])<=1).mean()>.999:
                if (q(load(k),sc)==x).all():hit=k
                break
        if not hit:miss+=1;print('MISS',T.Name(),sh);continue
        rec.append({'file':H[hit][0],'at':H[hit][1]+row0*sh[1]*2,'tensor':hit,'offset':int(off),'shape':sh,'scale_offset':int(so),'scales':len(sc)});b[off:off+size]=bytes(size)
json.dump({'sha256':sha,'bytes':len(raw),'source':'Qwen/Qwen3-1.7B','buffers':rec},open(out+'.map.json','w'))
r=subprocess.run(['node','-e',"const z=require('zlib'),fs=require('fs');fs.writeFileSync(process.argv[1],z.brotliCompressSync(fs.readFileSync(0),{params:{[z.constants.BROTLI_PARAM_QUALITY]:10,[z.constants.BROTLI_PARAM_LGWIN]:24}}))",out+'.skel.br'],input=bytes(b));import os;print(out,'rebuilt',len(rec),'missed',miss,'br',os.path.getsize(out+'.skel.br'),sha[:12],flush=True)
