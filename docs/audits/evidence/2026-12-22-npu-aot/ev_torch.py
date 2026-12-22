import torch,time,json
from transformers import AutoModelForCausalLM,AutoTokenizer
from prompts import Q,fmt
torch.set_num_threads(2);k=AutoTokenizer.from_pretrained('hf');m=AutoModelForCausalLM.from_pretrained('hf',dtype=torch.float32);o=[]
for q,a in Q:
    i=k(fmt(q),return_tensors='pt',add_special_tokens=False);r=m.generate(**i,max_new_tokens=24,do_sample=False);x=k.decode(r[0][i.input_ids.shape[1]:],skip_special_tokens=True);o.append((a in x,x));print(a in x,repr(x),flush=True)
print('TORCH',sum(p for p,_ in o),'/',len(o))
