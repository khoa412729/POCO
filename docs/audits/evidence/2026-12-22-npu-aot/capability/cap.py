# capability check before any NPU work: python cap.py <hf dir>. 10 short questions, 12 screen lookups, 8 agent steps (which line to tap). Greedy, thinking off.
import sys,time,re,random,torch
from transformers import AutoModelForCausalLM,AutoTokenizer
from prompts import Q,fmt
while int(re.search(r'MemAvailable:\s+(\d+)',open('/proc/meminfo').read())[1])<11e6:time.sleep(3)
D=sys.argv[1];torch.set_num_threads(4);k=AutoTokenizer.from_pretrained(D);m=AutoModelForCausalLM.from_pretrained(D,dtype=torch.float32)
def gen(q,n):
    i=k(fmt(q),return_tensors='pt',add_special_tokens=False);t=time.time()
    with torch.inference_mode():r=m.generate(**i,max_new_tokens=n,do_sample=False)
    return k.decode(r[0][i.input_ids.shape[1]:],skip_special_tokens=True).strip(),i.input_ids.shape[1],round(time.time()-t)
w=['Network','Bluetooth','Display','Sound','Storage','Privacy','Security','Accounts','Language','Keyboard','Backup','Updates','Printing','Location','Wallpaper','Fonts','Timers','Contacts','Calendar','Camera','Gallery','Music','Files','Notes','Clock','Weather','Maps','Recorder','Compass','Browser']
def look(n,p):return 'Screen list: '+' '.join('#%d %s [clickable]'%(i,'Battery saver' if i==p else w[(i*7)%30]+' '+w[(i*11+3)%30]) for i in range(n))+' Question: what is the line number of Battery saver? Reply with only the number.'
S=['Quay lại','Tìm kiếm','Wi-Fi','Bluetooth','Mạng di động','Màn hình','Âm thanh & rung','Thông báo','Màn hình chính','Hình nền','Pin','Ứng dụng','Mật khẩu & bảo mật','Vị trí','Cập nhật hệ thống','Giới thiệu điện thoại','Bộ nhớ','Ngôn ngữ & bàn phím']
A=[('tắt Bluetooth','Bluetooth'),('xem phiên bản Android','Giới thiệu điện thoại'),('đổi ảnh nền','Hình nền'),('xem dung lượng còn trống','Bộ nhớ'),('giảm âm lượng chuông','Âm thanh & rung'),('nối vào mạng Wi-Fi mới','Wi-Fi'),('gỡ một ứng dụng','Ứng dụng'),('đổi ngôn ngữ sang tiếng Anh','Ngôn ngữ & bàn phím')]
def step(g,seed):
    s=S[:];random.Random(seed).shuffle(s);return 'You control an Android phone. Screen:\n'+'\n'.join('#%d %s [clickable]'%(i,x) for i,x in enumerate(s))+'\nGoal: '+g+'.\nReply with only the number of the line to tap next.',s
c={'Q':[0,0],'LOOK':[0,0],'STEP':[0,0],'NAME':[0,0]};only=sys.argv[2:]
def rec(t,ok,x,want,n,s):c[t][0]+=ok;c[t][1]+=1;print(t,'ok ' if ok else 'BAD','want',want,'got',repr(x[:60]),'tokens',n,s,'s',flush=True)
num=lambda x:(re.findall(r'\d+',x) or [''])[0]
for q,a in (Q if not only else []):x,n,s=gen(q,24);rec('Q',a in x,x,a,n,s)
for j,(g,a) in enumerate(A if not only else []):q,s0=step(g,j);x,n,s=gen(q,8);rec('STEP',num(x)==str(s0.index(a)),x,s0.index(a),n,s)
for j,(g,a) in enumerate(A):q,s0=step(g,j);q=q.replace('Reply with only the number of the line to tap next.','Reply with only the text of the item to tap next.');x,n,s=gen(q,16);rec('NAME',a.lower() in x.lower(),x,a,n,s)
R=random.Random(7)
for n0 in ((20,45,72,150) if not only else ()):
    for _ in range(3):p=R.randrange(3,n0);x,n,s=gen(look(n0,p),8);rec('LOOK',num(x)==str(p),x,p,n,s)
print('SUM',D,c)
