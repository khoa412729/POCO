# union of min/max ranges for the 4,096-token build. The tensor names must match the 1,024-token calibration before its ranges are reused.
import json,os,glob
O='k4/calib';os.makedirs(O,exist_ok=True);L=sorted(glob.glob('cal4/out*'))
for f in sorted(os.listdir(L[0])):
    ds=[json.load(open(s+'/'+f)) for s in L]
    if 'model_qsvs' not in ds[0]:json.dump(ds[0],open(O+'/'+f,'w'));continue
    old=json.load(open('q3/calib/'+f))['model_qsvs'];a=ds[0]['model_qsvs'];same=set(old)==set(a);w=0
    for d in [x['model_qsvs'] for x in ds[1:]]+([old] if same else []):
        for k,v in d.items():
            if k not in a:a[k]=v;continue
            n={'min':[min(x,y) for x,y in zip(a[k]['min'],v['min'])],'max':[max(x,y) for x,y in zip(a[k]['max'],v['max'])]};w+=any(n[q]!=a[k][q] for q in n);a[k].update(n)
    json.dump(ds[0],open(O+'/'+f,'w'));print(f[:9],'tensors',len(a),'same names as 1024 build',same,'zero range',sum(max(map(abs,v['min']+v['max']))==0 for v in a.values()),'widenings',w)
