# apm.py <tag> <model> [extra flags]: AOT compile, sample peak RSS split into anonymous and file-backed pages
import subprocess,sys,time,os,re
N=os.getcwd();S=N+'/v/lib/python3.12/site-packages/';L=S+'ai_edge_litert_sdk_mediatek/data/v9_0_3/host/lib';tag,mod=sys.argv[1:3];out=f'{N}/m/{tag}.tflite'
c=[S+'ai_edge_litert/tools/apply_plugin_main','--cmd=apply','--model='+mod,'--o='+out,'--soc_manufacturer=MediaTek','--soc_model=mt6899','--libs='+S+'ai_edge_litert_sdk_mediatek/vendors/mediatek/compiler','--mediatek_sdk_version_type=version9']+sys.argv[3:]
t=time.time();p=subprocess.Popen(c,cwd=N+'/run',env={**os.environ,'LD_LIBRARY_PATH':L+':/usr/lib/x86_64-linux-gnu'},stdout=open(f'{N}/m/{tag}.log','w'),stderr=subprocess.STDOUT);pk={'RssAnon':0,'RssFile':0,'VmRSS':0,'VmSwap':0}
while p.poll() is None:
    try:
        for k,v in re.findall(r'(RssAnon|RssFile|VmRSS|VmSwap):\s+(\d+)',open(f'/proc/{p.pid}/status').read()):pk[k]=max(pk[k],int(v)//1024)
    except OSError:pass
    time.sleep(.1)
l=open(f'{N}/m/{tag}.log').read();print(tag,'rc',p.returncode,round(time.time()-t),'s peak MB',pk,'out',os.path.getsize(out) if os.path.exists(out) else 0,re.findall(r'Partitioned subgraph<\d+>, selected \d+ ops, from a total of \d+ ops. resulted in \d+',l),flush=True)
if os.path.exists(out) and not os.environ.get('KEEP'):os.remove(out)
