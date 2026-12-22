# operator histogram per subgraph of a .tflite
import sys,collections
from ai_edge_litert import schema_py_generated as s
b=open(sys.argv[1],'rb').read();m=s.Model.GetRootAsModel(b,0)
names={v:k for k,v in vars(s.BuiltinOperator).items() if isinstance(v,int)};tt={v:k for k,v in vars(s.TensorType).items() if isinstance(v,int)}
sig={m.SignatureDefs(i).SubgraphIndex():m.SignatureDefs(i).SignatureKey().decode() for i in range(m.SignatureDefsLength())}
for g in range(m.SubgraphsLength()):
    G=m.Subgraphs(g);c=collections.Counter()
    for i in range(G.OperatorsLength()):
        o=G.Operators(i);oc=m.OperatorCodes(o.OpcodeIndex());n=names.get(max(oc.BuiltinCode(),oc.DeprecatedBuiltinCode()),'?')
        if n=='CUSTOM' and oc.CustomCode():n='CUSTOM:'+oc.CustomCode().decode()
        ty='/'.join(tt[G.Tensors(o.Inputs(k)).Type()] for k in range(min(o.InputsLength(),2)) if o.Inputs(k)>=0)
        c[n+' '+ty]+=1
    print('subgraph',g,sig.get(g,'-'),'ops',G.OperatorsLength())
    if g<int(sys.argv[2]) if len(sys.argv)>2 else True:
        print('   ',', '.join(f'{k}={v}' for k,v in c.most_common(40)))
