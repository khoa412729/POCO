# Makes one small file of all runs: python3 pack.py <out> <runs.json>
import json,glob,os,re,sys
out,dst=sys.argv[1:];runs=[]
for f in sorted(glob.glob(out+'/*/*/summary.json')):
    d=json.load(open(f));m=f.split('/')[-3];log=open(os.path.dirname(f)+'/run.log').read()
    o=[l for l in log.split('\n') if l.startswith('ORACLE ')];o=json.loads(o[-1][7:]) if o else {}
    r={'model':m,**{k:d[k] for k in('kind','task','i','pass','end','calls','errors','s','turns','prefill','out','max_tokens','rss_mb','file','expected') if k in d}}
    for k in('files_ok','index_ok','heading_ok','sentence_ok','version_seen_in_observation','result_seen_in_observation','shown'):
        if k in o:r[k]=o[k]
        elif k in d:r[k]=d[k]
    p=[l for l in log.split('\n') if l.startswith('PLAN ')]
    if p:r['plan']=json.loads(p[0][5:])
    r['sequence']=d.get('sequence');runs.append(r)
probes={f.split('/')[-2]:json.load(open(f)) for f in glob.glob(out+'/*/probe.json')}
with open(dst,'w') as f:f.write('{"runs":[\n'+',\n'.join(json.dumps(r,ensure_ascii=False) for r in runs)+'\n],\n"probe":'+json.dumps(probes,ensure_ascii=False)+'}\n')
t={}
for r in runs:t.setdefault((r['model'],r['kind'],r['task']),[]).append(r)
for k,v in sorted(t.items()):print(*k,f"{sum(x['pass'] for x in v)}/{len(v)}",'calls',[x['calls'] for x in v],'s',[x['s'] for x in v],[x['end'] for x in v],{q:[x.get(q) for x in v] for q in('files_ok','index_ok','heading_ok','sentence_ok','shown','result_seen_in_observation') if any(q in x for x in v)})
