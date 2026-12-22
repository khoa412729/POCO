# asm17.py <split4.tflite> <dir with <piece>.tflite.json> <dir with <piece>.hdr (first bytes) and <piece>.len> <out header>: one model whose layers blocks were compiled separately.
# Keeps the original signatures and interface tensors; each block becomes one DISPATCH_OP that points at its own compiled code, placed after the header.
import sys,os,json,copy,glob,numpy as np
from ai_edge_litert import schema_py_generated as s
from ai_edge_litert.tools import flatbuffer_utils as tu
from flatbuffers import flexbuffers as fx
src,pj,hd,out=sys.argv[1:5];HDR=65536;AL=4096;b=open(src,'rb').read(6000000) if 0 else np.memmap(src,mode='r',dtype=np.uint8);R=s.Model.GetRootAs(b);nm=lambda x:x.decode() if isinstance(x,bytes) else x
N=s.ModelT();N.version=3;oc=s.OperatorCodeT();oc.builtinCode=s.BuiltinOperator.CUSTOM;oc.deprecatedBuiltinCode=32;oc.customCode='DISPATCH_OP';oc.version=1;N.operatorCodes=[oc];N.buffers=[s.BufferT()];N.subgraphs=[];N.signatureDefs=[];N.metadata=[];pos=HDR;lay=[];stamp=None
for gi in range(R.SubgraphsLength()):
    sd=[R.SignatureDefs(i) for i in range(R.SignatureDefsLength()) if R.SignatureDefs(i).SubgraphIndex()==gi]
    if not sd:continue
    sd=s.SignatureDefT.InitFromObj(sd[0]);sn=nm(sd.signatureKey);G=R.Subgraphs(gi);gin=[int(x) for x in G.InputsAsNumpy()];gout=[int(x) for x in G.OutputsAsNumpy()];P=sorted((json.load(open(f)) for f in glob.glob(f'{pj}/p_{sn}_[0-9].tflite.json')),key=lambda x:x['i'])
    use=[];[use.append(t) for t in gin+gout+[t for p in P for t in p['in']+p['out']] if t not in use];tm={t:i for i,t in enumerate(use)};g=s.SubGraphT();g.name=nm(G.Name()) if G.Name() else sn;g.tensors=[]
    for t in use:
        x=s.TensorT.InitFromObj(G.Tensors(t));x.buffer=0;g.tensors.append(x)
    g.inputs=np.array([tm[t] for t in gin],np.int32);g.outputs=np.array([tm[t] for t in gout],np.int32);g.operators=[]
    for p in P:
        k=f'{sn}_{p["i"]}';raw=open(f'{hd}/{k}.hdr','rb').read();size=int(open(f'{hd}/{k}.len').read());c=s.Model.GetRootAs(raw);C=c.Subgraphs(0);assert C.OperatorsLength()==1,k;o=C.Operators(0);op=fx.Loads(o.CustomOptionsAsNumpy().tobytes());assert op['bytecode_offset']+op['bytecode_size']<=size
        im={int(x):p['in'][j] for j,x in enumerate(C.InputsAsNumpy())};om={int(x):p['out'][j] for j,x in enumerate(C.OutputsAsNumpy())}
        for q,z in list(im.items())+list(om.items()):
            a,d=C.Tensors(q),G.Tensors(z);assert a.Type()==d.Type() and list(a.ShapeAsNumpy())==list(d.ShapeAsNumpy()) and a.Name()==d.Name(),(k,q,z,a.Name(),d.Name())
        w=s.OperatorT();w.opcodeIndex=0;w.inputs=np.array([tm[im[int(x)]] for x in o.InputsAsNumpy()],np.int32);w.outputs=np.array([tm[om[int(x)]] for x in o.OutputsAsNumpy()],np.int32);B=fx.Builder()
        with B.Map():B.Key('bytecode_offset');B.UInt(pos,8);B.Key('bytecode_size');B.UInt(op['bytecode_size'],8);B.Key('name');B.String(op['name'])
        w.customOptions=np.frombuffer(bytes(B.Finish()),np.uint8);w.customOptionsFormat=0;g.operators.append(w);lay.append({'piece':k,'skip':op['bytecode_offset'],'size':op['bytecode_size'],'at':pos});pos=(pos+op['bytecode_size']+AL-1)//AL*AL
        for i in range(c.MetadataLength()):
            if c.Metadata(i).Name()==b'LiteRtStamp':stamp=c.Buffers(c.Metadata(i).Buffer()).DataAsNumpy().copy()
    sd.subgraphIndex=len(N.subgraphs)
    for L in (sd.inputs,sd.outputs):
        for x in L:x.tensorIndex=tm[int(x.tensorIndex)]
    N.subgraphs.append(g);N.signatureDefs.append(sd);made=set(gin)
    for p in P:assert set(p['in'])<=made,(sn,p['i'],[G.Tensors(t).Name() for t in set(p['in'])-made]);made|=set(p['out'])
    assert set(gout)<=made
bb=s.BufferT();bb.data=stamp;N.buffers.append(bb);md=s.MetadataT();md.name='LiteRtStamp';md.buffer=1;N.metadata=[md]
h=bytes(tu.convert_object_to_bytearray(N));assert len(h)<=HDR,len(h);open(out,'wb').write(h+bytes(HDR-len(h)));json.dump({'header':HDR,'layout':lay,'bytes':pos},open(out+'.json','w'));print('header',len(h),'total',pos,'blocks',len(lay))
