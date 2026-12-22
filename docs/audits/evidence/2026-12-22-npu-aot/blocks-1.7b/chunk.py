# chunk.py <in.tflite> <out.tflite> <chunks>: put a BITCAST (same type, a plain copy that the NPU plugin does not take) on the residual stream
# between blocks of layers, in prefill and decode, so that the plugin compiles each block as its own partition
import sys,numpy as np,copy
from ai_edge_litert import schema_py_generated as s
from litert_quantizer.utils import tfl_flatbuffer_utils as fu
src,out,N=sys.argv[1],sys.argv[2],int(sys.argv[3]);m=fu.read_model(src);oc=s.OperatorCodeT();oc.builtinCode=s.BuiltinOperator.BITCAST;oc.deprecatedBuiltinCode=127;oc.version=1;m.operatorCodes.append(oc);ci=len(m.operatorCodes)-1
for sig in m.signatureDefs:
    g=m.subgraphs[sig.subgraphIndex];O=g.operators;gi=set(int(x) for x in g.inputs);prod={int(t):k for k,o in enumerate(O) for t in o.outputs};last={}
    for k,o in enumerate(O):
        for t in o.inputs:
            if int(t) in prod:last[int(t)]=k
    H,T=int(sys.argv[4]),(128 if b'prefill' in sig.signatureKey else 1);cuts=[]
    for k in range(1,len(O)):
        cr=[t for t,p in prod.items() if p<k and last.get(t,-1)>=k]
        r=[t for t in cr if g.tensors[t].shape is not None and list(g.tensors[t].shape)[-1]==H and int(np.prod(g.tensors[t].shape))==H*T];oth=len(cr)-len(r)
        if len(r)==1:cuts.append((k,r[0],oth))
    uniq=cuts
    print(sig.signatureKey,'ops',len(O),'single-tensor cut points',len(uniq),'crossing at middle',len([t for t,p in prod.items() if p<len(O)//2 and last.get(t,-1)>=len(O)//2]),flush=True)
    if not uniq:continue
    pick=[min((c for c in uniq if abs(c[0]-len(O)*i/N)<=30),key=lambda c:(c[2],abs(c[0]-len(O)*i/N))) for i in range(1,N)];print('  cuts',[(k,o_,list(g.tensors[t].shape)) for k,t,o_ in pick])
    for k,t,_ in sorted(pick,reverse=True):
        nt=copy.copy(g.tensors[t]);nt.name=(nt.name.decode() if isinstance(nt.name,bytes) else nt.name)+'_cut';nt.buffer=0;g.tensors.append(nt);n=len(g.tensors)-1
        for o in O[k:]:o.inputs=np.array([n if int(x)==t else int(x) for x in o.inputs],np.int32)
        b=s.OperatorT();b.opcodeIndex=ci;b.inputs=np.array([t],np.int32);b.outputs=np.array([n],np.int32);O.insert(k,b)
if out=='-':sys.exit()
from ai_edge_litert.tools import flatbuffer_utils as tu
big={i:bytes(memoryview(np.ascontiguousarray(np.asarray(b.data,dtype=np.uint8)))) for i,b in enumerate(m.buffers) if b.data is not None and len(b.data)>4096}
for i in big:m.buffers[i].data=None;m.buffers[i].offset=1;m.buffers[i].size=1
h=tu.convert_object_to_bytearray(m);r16=lambda x:(x+15)//16*16;pos=r16(len(h));pk=s.Model.GetRootAs(h);lay=[]
for i,d in big.items():tu.update_packed_buffer(pk.Buffers(i),offset=pos,size=len(d));lay.append((pos,d));pos=r16(pos+len(d))
with open(out,'wb') as f:
    f.write(h)
    for q,d in lay:f.write(bytes(q-f.tell()));f.write(d)
    f.write(bytes(pos-f.tell()))
import os;print('wrote',os.path.getsize(out),'big buffers',len(big))
