# the same 8 screens, two ways to let the model reason first: SHORT (one sentence, then the item) and THINK (its own thinking mode, at most 400 tokens)
import sys;D=sys.argv[1];sys.argv=['cap.py',D,'none'];src=open('cap.py').read().split("for q,a in (Q")[0];exec(src)
T=lambda q:"<|im_start|>user\n"+q+"<|im_end|>\n<|im_start|>assistant\n<think>\n";N=0
def gen2(p,n):
    i=k(p,return_tensors='pt',add_special_tokens=False);t=time.time()
    with torch.inference_mode():r=m.generate(**i,max_new_tokens=n,do_sample=False)
    r=r[0][i.input_ids.shape[1]:];return k.decode(r,skip_special_tokens=True).strip(),len(r),round(time.time()-t)
c={'SHORT':[0,0],'THINK':[0,0]};end='Reply with only the number of the line to tap next.'
for j,(g,a) in enumerate(A):
    q,s=step(g,j);w=str(s.index(a))
    for t,p,n in (('SHORT',fmt(q.replace(end,'First write one short sentence: which item on the screen leads to this goal and why. Then write ANSWER: and the item text exactly as shown.')),90),('THINK',T(q.replace(end,'Reply with only the text of the item to tap next.')),400)):
        x,l,sec=gen2(p,n);y=x.split('ANSWER:')[-1] if t=='SHORT' else (x.split('</think>')[-1] if '</think>' in x else '');ok=a.lower() in y.lower();c[t][0]+=ok;c[t][1]+=1;print(t,'ok ' if ok else 'BAD','want',a,'got',repr(y.strip()[:60]),'new tokens',l,sec,'s',flush=True)
print('SUM',D,c)
