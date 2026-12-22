# piece.py <in.tflite> <out prefix> <chunks> <hidden> <sig:index> ...: write each block of layers of one signature as its own model, to compile it alone
import sys,copy,os,json,numpy as np
from ai_edge_litert import schema_py_generated as s
from ai_edge_litert.tools import flatbuffer_utils as tu
from litert_quantizer.utils import tfl_flatbuffer_utils as fu
src,pre,N,H=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4]);m=fu.read_model(src);nm=lambda x:x.decode() if isinstance(x,bytes) else x
def cuts(g,T):
    O=g.operators;prod={int(t):k for k,o in enumerate(O) for t in o.outputs};last={}
    for k,o in enumerate(O):
        for t in o.inputs:
            if int(t) in prod:last[int(t)]=k
    c=[]
    for k in range(1,len(O)):
        cr=[t for t,p in prod.items() if p<k and last.get(t,-1)>=k];r=[t for t in cr if g.tensors[t].shape is not None and list(g.tensors[t].shape)[-1]==H and int(np.prod(g.tensors[t].shape))==H*T]
        if len(r)==1:c.append((k,len(cr)-1))
    return [0]+[min((x for x in c if abs(x[0]-len(O)*i/N)<=30),key=lambda x:(x[1],abs(x[0]-len(O)*i/N)))[0] for i in range(1,N)]+[len(O)]
def write(m,out):
    big={i:bytes(memoryview(np.ascontiguousarray(np.asarray(b.data,dtype=np.uint8)))) for i,b in enumerate(m.buffers) if b.data is not None and len(b.data)>4096}
    for i in big:m.buffers[i].data=None;m.buffers[i].offset=1;m.buffers[i].size=1
    h=tu.convert_object_to_bytearray(m);r16=lambda x:(x+15)//16*16;pos=r16(len(h));pk=s.Model.GetRootAs(h);lay=[]
    for i,d in big.items():tu.update_packed_buffer(pk.Buffers(i),offset=pos,size=len(d));lay.append((pos,d));pos=r16(pos+len(d))
    with open(out,'wb') as f:
        f.write(h)
        for q,d in lay:f.write(bytes(q-f.tell()));f.write(d)
        f.write(bytes(pos-f.tell()))
for a in sys.argv[5:]:
    sn,i=a.split(':');i=int(i);sd=next(x for x in m.signatureDefs if nm(x.signatureKey)==sn);g=m.subgraphs[sd.subgraphIndex];K=cuts(g,128 if 'prefill' in sn else 1);hd=[k for k,o in enumerate(g.operators) if g.tensors[o.outputs[0]].shape is not None and len(g.tensors[o.outputs[0]].shape) and int(g.tensors[o.outputs[0]].shape[-1])==37984];K=K[:-1]+[hd[0],K[-1]] if hd else K;lo,hi=K[i],K[i+1];O=g.operators
    made={int(t) for o in O[lo:hi] for t in o.outputs};need=[];later={int(t) for o in O[hi:] for t in o.inputs}|{int(t) for t in g.outputs}
    const=lambda t:g.tensors[t].buffer and m.buffers[g.tensors[t].buffer].data is not None and len(m.buffers[g.tensors[t].buffer].data)>0
    for o in O[lo:hi]:
        for t in o.inputs:
            t=int(t)
            if t>=0 and t not in made and not const(t) and t not in need:need.append(t)
    outs=[int(t) for o in O[lo:hi] for t in o.outputs if int(t) in later];used=sorted({int(t) for o in O[lo:hi] for t in list(o.inputs)+list(o.outputs) if t>=0});tm={t:j for j,t in enumerate(used)}
    n=s.ModelT();n.version=3;n.description='piece';n.operatorCodes=m.operatorCodes;n.metadata=[];ng=s.SubGraphT();ng.name=nm(g.name) if g.name else sn;bufs=[s.BufferT()];bm={0:0};ng.tensors=[]
    for t in used:
        x=copy.copy(g.tensors[t])
        if x.buffer not in bm:
            if const(t):bm[x.buffer]=len(bufs);b=s.BufferT();b.data=m.buffers[x.buffer].data;b.offset=0;b.size=0;bufs.append(b)
            else:bm[x.buffer]=0
        x.buffer=bm[x.buffer];ng.tensors.append(x)
    ng.operators=[];subs=[ng];sm={}
    def sub(i):
        if i in sm:return sm[i]
        sm[i]=len(subs);z=copy.copy(m.subgraphs[i]);subs.append(z);z.tensors=[copy.copy(x) for x in z.tensors]
        for x in z.tensors:
            if x.buffer not in bm:
                d=m.buffers[x.buffer].data
                if d is not None and len(d)>0:bm[x.buffer]=len(bufs);b=s.BufferT();b.data=d;b.offset=0;b.size=0;bufs.append(b)
                else:bm[x.buffer]=0
            x.buffer=bm[x.buffer]
        z.operators=[comp(copy.copy(o)) for o in z.operators];return sm[i]
    def comp(p):
        c=p.builtinOptions2
        if p.builtinOptions2Type==s.BuiltinOptions2.StableHLOCompositeOptions:p.builtinOptions2=copy.copy(c);p.builtinOptions2.decompositionSubgraphIndex=sub(c.decompositionSubgraphIndex)
        return p
    for o in O[lo:hi]:
        p=copy.copy(o);p.inputs=np.array([tm[int(t)] if t>=0 else -1 for t in o.inputs],np.int32);p.outputs=np.array([tm[int(t)] for t in o.outputs],np.int32);ng.operators.append(comp(p))
    ng.inputs=np.array([tm[t] for t in need],np.int32);ng.outputs=np.array([tm[t] for t in outs],np.int32);n.buffers=bufs;n.subgraphs=subs
    q=s.SignatureDefT();q.signatureKey=sn;q.subgraphIndex=0;mk=lambda L,p:[(lambda z:(setattr(z,'name',f'{p}{j}'),setattr(z,'tensorIndex',tm[t]),z)[2])(s.TensorMapT()) for j,t in enumerate(L)];q.inputs=mk(need,'i');q.outputs=mk(outs,'o');n.signatureDefs=[q]
    out=f'{pre}_{sn}_{i}.tflite';write(n,out);print(sn,i,'ops',lo,hi,'in',len(need),'out',len(outs),'bytes',os.path.getsize(out),flush=True);json.dump({'sig':sn,'i':i,'lo':lo,'hi':hi,'in':need,'out':outs},open(out+'.json','w'))
