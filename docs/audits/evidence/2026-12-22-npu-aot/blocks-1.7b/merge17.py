import json,os,glob
O='k17/calib';os.makedirs(O,exist_ok=True);L=sorted(glob.glob('cal17/out*'))
for f in sorted(os.listdir(L[0])):
    ds=[json.load(open(s+'/'+f)) for s in L]
    if 'model_qsvs' not in ds[0]:json.dump(ds[0],open(O+'/'+f,'w'));continue
    a=ds[0]['model_qsvs'];z0=sum(max(map(abs,v['min']+v['max']))==0 for v in a.values());w=0
    for d in [x['model_qsvs'] for x in ds[1:]]:
        for k,v in d.items():
            if k not in a:a[k]=v;continue
            n={'min':[min(x,y) for x,y in zip(a[k]['min'],v['min'])],'max':[max(x,y) for x,y in zip(a[k]['max'],v['max'])]};w+=any(n[q]!=a[k][q] for q in n);a[k].update(n)
    json.dump(ds[0],open(O+'/'+f,'w'));print(f[:9],'tensors',len(a),'zero range in A',z0,'after merge',sum(max(map(abs,v['min']+v['max']))==0 for v in a.values()),'widenings',w)
