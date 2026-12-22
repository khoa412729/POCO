import sys,time
from litert_torch.generative.export_hf.experimental.calib import loader,sampling_executor as se
from prompts import fmt
w=['Network','Bluetooth','Display','Sound','Storage','Privacy','Security','Accounts','Language','Keyboard','Backup','Updates','Printing','Location','Wallpaper','Fonts','Timers','Contacts','Calendar','Camera','Gallery','Music','Files','Notes','Clock','Weather','Maps','Recorder','Compass','Browser']
def mk(n,k):return 'Screen list: '+' '.join('#%d %s [clickable]'%(i,'Battery saver' if i==k else w[(i*7)%30]+' '+w[(i*11+3)%30]) for i in range(n))+' Question: what is the line number of Battery saver? Reply with only the number.'
c=loader.load_models(model_path=None,embedder_model_path=None,spm_path=None,transformers_model_path=None,max_kv_cache_size=4096,input_litertlm=sys.argv[1])
e=se.Executor(c,stream_output=False)
P={20:13,45:31,72:57,150:111,300:217}
for n,k in [(int(a),P[int(a)]) for a in sys.argv[2:]]:
    t=time.time();x=e.sample_text(fmt(mk(n,k)),max_sample_step=8)[0];print('LONG',n,'want',k,'got',repr(x),round(time.time()-t),'s',flush=True)
