import subprocess,resource,time,os
N=os.getcwd();t=time.time();r=subprocess.run(['./ap.sh',N+'/k4/split4.tflite','mt6899',N+'/m/k4_v9.tflite','v9'],env={**os.environ,'T':'1500'},capture_output=True,text=True)
print(r.stdout[-900:]);print('ELAPSED',round(time.time()-t),'PEAK_GB',round(resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss/1e6,2),flush=True)
