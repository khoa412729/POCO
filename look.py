import sys,time,subprocess
from pathlib import Path
sys.path.insert(0,str(Path.home()/"AI-Workspace/Runtime/POCO-Agent"))
import virtual_backend as vb, local_vision as lv
W=Path.home()/"AI-Workspace/Checkpoints/pearl-preview"; P="com.mobilemcp.pro.homepreview"
shots=[]
with vb.VirtualSession("paired",P,1268,2756,520,embedded=True) as z:
    A=P+"/com.mobilemcp.pro.MainActivity"
    def sh(c): return subprocess.run([*z.argv,c],stdin=subprocess.DEVNULL,capture_output=True,text=True,timeout=20).stdout
    def go(e): sh(f"am start --display {z.did} -n {A} {e} >/dev/null")
    def shot(n):
        d=z.capture()[1]; (W/(n+".img")).write_bytes(d); shots.append(lv.decode(d,scale=4)); print(n,len(d),shots[-1][:2],flush=True)
    sh("logcat -c -b crash; true"); time.sleep(3); shot("ready"); go("--es meter 1"); time.sleep(4); go("--es meter 1")
    go("--es mode job"); time.sleep(6.5); shot("job")
    go("--es mode need"); time.sleep(2.5); shot("need")
    go("--es mode ready --es touch ADB"); time.sleep(3); shot("adb")
    go("--es mode off --es touch ADB"); time.sleep(3); shot("off")
    print(sh("logcat -d -t 400 -s POCOHome AndroidRuntime:E | tail -25")); print(sh(f"dumpsys meminfo {P} | grep -E 'TOTAL PSS|Graphics:|Native Heap:' | head -4"))
w,h,_=shots[0]; rows=[]
for y in range(h): rows.append(b"".join(s[2][y*s[0]*3:(y+1)*s[0]*3] for s in shots))
(Path("/mnt/shared/pearl-preview")/"sheet.png").write_bytes(vb.png((sum(s[0] for s in shots),h,b"".join(rows))))
