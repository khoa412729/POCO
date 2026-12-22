# ten questions, or the held-out steps, on a .litertlm: ev_q17.py <model> q | s <first> <count>
import sys,time,json,random,re
from litert_torch.generative.export_hf.experimental.calib import loader,sampling_executor as se
from prompts import fmt,Q
M,mode=sys.argv[1:3];c=loader.load_models(model_path=None,embedder_model_path=None,spm_path=None,transformers_model_path=None,max_kv_cache_size=4096,input_litertlm=M);e=se.Executor(c,stream_output=False)
def ask(q,n):t=time.time();x=e.sample_text(fmt(q),max_sample_step=n)[0].split('<|im_end|>')[0].strip();return x,round(time.time()-t)
if mode=='q':
    n=0
    for q,a in Q:x,s=ask(q,24);n+=a in x;print('Q',a in x,a,repr(x[:70]),s,'s',flush=True)
    print('SUMQ',n,'/',len(Q),flush=True)
else:
    src=open('steps2.py').read();S=eval(re.search(r"^S=(\[.*\])",open('cap.py').read(),re.M)[1]);G=eval(re.search(r"^G=(\[.*\])",src,re.M)[1]);a,b=map(int,sys.argv[3:5]);n=0
    for j,(g,it) in list(enumerate(G))[a:a+b]:
        s=S[:];random.Random(1100+j).shuffle(s);L='\n'.join('#%d %s'%z for z in enumerate(s));x,t=ask('You control an Android phone. Screen:\n'+L+'\nGoal: '+g+'.\nWhich line should be tapped next? Reply with only the line number.',8);r=(re.findall(r'\d+',x) or [''])[0]==str(s.index(it));n+=r;print('S',r,'want',s.index(it),it,'got',repr(x),t,'s',flush=True)
    print('SUMS',n,'/',b,flush=True)
