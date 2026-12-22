# union of min/max ranges: first (short prompts) calibration + long-prompt shards
import json,os,shutil,glob
S=['q/calib']+sorted(glob.glob('cal3/out*'));O='q3/calib';os.makedirs(O,exist_ok=True)
for f in sorted(os.listdir(S[0])):
    ds=[json.load(open(s+'/'+f)) for s in S]
    if 'model_qsvs' not in ds[0]:json.dump(ds[0],open(O+'/'+f,'w'));continue
    a=ds[0]['model_qsvs'];z0=sum(max(map(abs,v['min']+v['max']))==0 for v in a.values());w=0
    for d in ds[1:]:
        for k,v in d['model_qsvs'].items():
            if k not in a:a[k]=v;continue
            n={'min':[min(x,y) for x,y in zip(a[k]['min'],v['min'])],'max':[max(x,y) for x,y in zip(a[k]['max'],v['max'])]};w+=n!=a[k];a[k].update(n)
    json.dump(ds[0],open(O+'/'+f,'w'));print(f[:9],'tensors',len(a),'zero range before',z0,'after',sum(max(map(abs,v['min']+v['max']))==0 for v in a.values()),'widenings',w)
