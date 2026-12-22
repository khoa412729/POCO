# calibration prompts for the 4,096-token build: 1,000-3,600 tokens, so that later cache positions are filled. No prompt repeats a test prompt.
import json,re,os,glob
R='/home/user/poco/';SP='t/lib/python3.12/site-packages/';rd=lambda p:re.sub(r'[ \t]+',' ',open(p,errors='ignore').read())
from transformers import AutoTokenizer
tk=AutoTokenizer.from_pretrained('hf');cut=lambda s,n:tk.decode(tk.encode(s)[:n])
rows=[f'#{i} {a} {b}' for i,(a,b) in enumerate([(x,y) for x in ['Tin nhắn từ','Cuộc gọi nhỡ','Lịch hẹn với','Ghi chú về','Tệp đính kèm của','Ảnh chụp cùng'] for y in ['chị Hạnh','anh Tùng','cô Mai','bác Lâm','em Vy','nhóm chạy bộ','lớp nấu ăn','phòng khám','thợ sửa ống nước','thư viện quận']])]
P=[cut(rd(R+'embedded/README.md'),2000)+'\n\nWhat does this document describe? Answer in two sentences.',
 cut(rd(SP+'flatbuffers/builder.py'),3500)+'\n\nName two methods of this class and say what each one does.',
 'Danh sách trên màn hình (có thể bấm):\n'+'\n'.join(rows*2)+'\n\nMục nào nói về phòng khám? Trả lời bằng một câu.']
print([len(tk.encode(p)) for p in P])
for s,p in enumerate(P):
    os.makedirs(f'cal4/{s}',exist_ok=True);open(f'cal4/{s}/mixed.jsonl','w').write(json.dumps({'prompt':p},ensure_ascii=False)+'\n')
