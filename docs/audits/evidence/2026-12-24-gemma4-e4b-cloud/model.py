"""One model behind JSON lines on stdin/stdout. new: goal text, tools -> conversation. send: next message -> text and tool calls."""
import json,sys,time,os,resource
out=os.fdopen(os.dup(1),'w',buffering=1);os.dup2(2,1)
import litert_lm as L
from litert_lm import interfaces as I
path,threads,ctxlen=sys.argv[1],int(sys.argv[2]),int(sys.argv[3])
e=L.Engine(path,backend=I.CPU(thread_count=threads),max_num_tokens=ctxlen,cache_dir=sys.argv[4],enable_benchmark=True)
class T(I.Tool):
    def __init__(s,d):s.d=d
    def get_tool_description(s):return s.d
    def execute(s,p):return None
def decl(t):
    ps=t.get('params') or [];f={'name':t['name'],'description':t['description']}
    if ps:f['parameters']={'type':'object','properties':{p['name']:{'type':'string','description':p['description']} for p in ps},'required':[p['name'] for p in ps if p.get('required',True)]}
    return T({'type':'function','function':f})
convs={}
print(json.dumps({'ready':True}),file=out)
for line in sys.stdin:
    q=json.loads(line);r={'id':q['id']}
    try:
        if q['op']=='new':
            convs[q['conv']]=e.create_conversation(tools=[decl(t) for t in q['tools']],automatic_tool_calling=False,max_output_tokens=q.get('max_out',1024),
                sampler_config=I.SamplerConfig(top_k=1,top_p=1.0,temperature=0.0,seed=1),**({'thinking_config':I.ThinkingConfig(True,q['think'])} if q.get('think') else {}))
        elif q['op']=='send':
            c=convs[q['conv']];t=time.time();m=dict(c.send_message(q['message']));b=c.get_benchmark_info()
            txt=''.join(x.get('text','') for x in (m.get('content') or []) if isinstance(x,dict)) if not isinstance(m.get('content'),str) else m['content']
            r.update(text=txt,calls=[{'name':x['function']['name'],'args':x['function'].get('arguments') or {}} for x in m.get('tool_calls') or []],ms=round((time.time()-t)*1000),
                tokens=c.token_count,prefill=b.last_prefill_token_count,prefill_s=b.last_prefill_tokens_per_second,out=b.last_decode_token_count,out_s=b.last_decode_tokens_per_second,
                thought=json.dumps(m.get('channels'),ensure_ascii=False) if m.get('channels') else None,rss_mb=resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024)
        elif q['op']=='close':
            c=convs.pop(q['conv'],None)
            if c:c.close()
    except Exception as x:r['error']=repr(x)[:400]
    print(json.dumps(r,ensure_ascii=False),file=out)
