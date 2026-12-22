# <in.tflite> <out.tflite> <parts>: split the decode output layer (FULLY_CONNECTED, 151936 outputs) into <parts> equal layers plus one CONCATENATION
import sys,glob,copy,numpy as np
from ai_edge_litert import schema_py_generated as s
from litert_quantizer.utils import tfl_flatbuffer_utils as fu
src,out,N=sys.argv[1],sys.argv[2],int(sys.argv[3]);m=fu.read_model(src);g=m.subgraphs[next(x.subgraphIndex for x in m.signatureDefs if x.signatureKey in (b'decode','decode'))];V=151936;C=V//N;assert C*N==V
code=lambda i:max(m.operatorCodes[i].builtinCode,m.operatorCodes[i].deprecatedBuiltinCode)
hit=[k for k,o in enumerate(g.operators) if code(o.opcodeIndex)==s.BuiltinOperator.FULLY_CONNECTED and int(g.tensors[o.outputs[0]].shape[-1])==V];assert len(hit)==1
k=hit[0];o=g.operators[k];wt=g.tensors[o.inputs[1]];ot=g.tensors[o.outputs[0]];print('op',k,'of',len(g.operators),'inputs',list(o.inputs),'out',ot.name,ot.shape,ot.quantization.scale,ot.quantization.zeroPoint)
W=np.asarray(m.buffers[wt.buffer].data,dtype=np.uint8).view(np.int8).reshape(V,-1);sc=np.asarray(wt.quantization.scale);new=[];outs=[]
bias=g.tensors[o.inputs[2]] if len(o.inputs)>2 and o.inputs[2]>=0 else None;B=None
if bias is not None:
    d=m.buffers[bias.buffer].data;B=None if d is None else np.asarray(d,dtype=np.uint8).view(np.int64 if bias.type==s.TensorType.INT64 else np.int32);print('bias',bias.type,None if B is None else (len(B),int(np.abs(B).max())))
def nm(x):return x.decode() if isinstance(x,bytes) else x
def add_t(t):g.tensors.append(t);return len(g.tensors)-1
def add_b(a):b=s.BufferT();b.data=None if a is None else np.frombuffer(a.tobytes(),np.uint8);b.offset=0;b.size=0;m.buffers.append(b);return len(m.buffers)-1
for i in range(N):
    a,b=i*C,(i+1)*C;w=copy.copy(wt);w.quantization=copy.copy(wt.quantization);w.quantization.scale=sc[a:b].copy();w.quantization.zeroPoint=np.zeros(C,np.int64);w.shape=np.array([C,W.shape[1]],np.int32);w.shapeSignature=None;w.name=nm(wt.name)+f'_part{i}';w.buffer=add_b(W[a:b])
    t=copy.copy(ot);t.shape=np.array(list(ot.shape[:-1])+[C],np.int32);t.shapeSignature=None;t.name=nm(ot.name)+f'_part{i}';t.buffer=0
    p=copy.copy(o);ins=[o.inputs[0],add_t(w)]
    if bias is not None:
        bt=copy.copy(bias);bt.quantization=copy.copy(bias.quantization);bs=np.asarray(bias.quantization.scale)
        if len(bs)==V:bt.quantization.scale=bs[a:b].copy();bt.quantization.zeroPoint=np.zeros(C,np.int64)
        bt.shape=np.array([C],np.int32);bt.shapeSignature=None;bt.name=nm(bias.name)+f'_part{i}';bt.buffer=0 if B is None else add_b(B[a:b]);ins.append(add_t(bt))
    p.inputs=np.array(ins,np.int32);oi=add_t(t);p.outputs=np.array([oi],np.int32);outs.append(oi);new.append(p)
cc=[i for i,c in enumerate(m.operatorCodes) if code(i)==s.BuiltinOperator.CONCATENATION][0]
c=s.OperatorT();c.opcodeIndex=cc;c.inputs=np.array(outs,np.int32);c.outputs=o.outputs;c.builtinOptionsType=s.BuiltinOptions.ConcatenationOptions;c.builtinOptions=s.ConcatenationOptionsT();c.builtinOptions.axis=len(ot.shape)-1;c.builtinOptions.fusedActivationFunction=0
g.operators[k:k+1]=new+[c];m.buffers[wt.buffer].data=None
used=any(t.buffer==wt.buffer and t is not wt for sg in m.subgraphs for t in sg.tensors);print('old weight buffer shared elsewhere:',used);assert not used
wt.shape=np.array([1,1],np.int32);wt.buffer=0;wt.quantization=None
if bias is not None and B is not None:bias.buffer=0;bias.shape=np.array([1],np.int32);bias.quantization=None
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
