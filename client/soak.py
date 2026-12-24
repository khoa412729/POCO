import subprocess,time,pathlib,json,sys
root=pathlib.Path.home()/'AI-Workspace/Runtime/POCO-Agent'
start=time.monotonic()
def run(op):
 p=subprocess.run(['node','poco-android.cjs','capability',json.dumps({'op':op})],cwd=root,capture_output=True,timeout=22)
 if p.returncode:raise RuntimeError((op,p.returncode,p.stderr[:160]))
 data=json.loads(p.stdout)['data']
 if op=='adb_probe':assert data.get('outcome_verified'),data.get('probe_error')
 return data
errors=0
for i in range(int(sys.argv[1])):
 try:
  data=run('adb_probe')
  test=subprocess.run(['node','client/regression.cjs'],capture_output=True,timeout=22)
  assert test.returncode==0 and b'PASS' in test.stdout,(test.returncode,test.stdout[-110:],test.stderr[-180:])
  print(i,round(time.monotonic()-start,2),'PASS',data.get('recovery_count'),data.get('truncated_responses',0),flush=True)
 except Exception as e:
  print(i,'FAIL',str(e)[:240],flush=True);errors+=1
 if i+1<int(sys.argv[1]):time.sleep(3)
sys.exit(bool(errors))
