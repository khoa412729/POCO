import sys,time
from litert_torch.generative.export_hf.experimental.calib import loader,sampling_executor as se
from prompts import Q,fmt
c=loader.load_models(model_path=None,embedder_model_path=None,spm_path=None,transformers_model_path=None,max_kv_cache_size=1024,input_litertlm=sys.argv[1])
e=se.Executor(c,stream_output=False);n=0
for q,a in Q:
    t=time.time();x=e.sample_text(fmt(q),max_sample_step=24)[0];n+=a in x;print('ANS',a in x,repr(x),round(time.time()-t),'s',flush=True)
print('QUANT',sys.argv[1],n,'/',len(Q))
