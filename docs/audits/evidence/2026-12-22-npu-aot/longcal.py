# long calibration prompts (150-900 tokens): prompts over 128 tokens are needed so that the prefill graph sees a filled KV cache. No prompt repeats the test prompts.
import json,re,os
R='/home/user/poco/';rd=lambda p,a,n:re.sub(r'\s+',' ',open(p).read())[a:a+n]
SP='t/lib/python3.12/site-packages/'
vi=("Sáng nay tôi dậy sớm, pha một ấm trà rồi mở cửa sổ nhìn ra con ngõ nhỏ. Người bán xôi đã dọn hàng, mấy đứa trẻ đeo cặp chạy qua, tiếng xe máy bắt đầu đông dần. "
"Buổi trưa trời nắng gắt, tôi ngồi đọc một cuốn sách về lịch sử hàng hải và ghi lại vài ý chính vào sổ tay. Chiều đến, mây kéo về, mưa rào trút xuống khoảng nửa giờ rồi tạnh hẳn. "
"Tôi ra chợ mua cá, rau muống, vài quả cà chua và một ít hành lá, hết tám mươi lăm nghìn đồng. Về nhà, tôi nấu canh chua, kho cá với tiêu, rồi gọi điện cho mẹ hỏi thăm sức khỏe. ")
ev=[{'step':i,'tool':t,'args':a,'result':r} for i,(t,a,r) in enumerate([('launch_app',{'package':'org.example.clock'},'đã mở: Đồng hồ, Báo thức, Hẹn giờ, Bấm giờ'),('tap',{'text':'Báo thức'},'06:30 Đi làm (bật); 07:45 Cuối tuần (tắt); Thêm báo thức'),('tap',{'text':'Thêm báo thức'},'Giờ 08, Phút 00, Lặp lại: Không, Nhãn: trống, Lưu, Hủy'),
 ('type_text',{'field':'Nhãn','text':'uống thuốc'},'Nhãn: uống thuốc'),('tap',{'text':'Lưu'},'08:00 uống thuốc (bật); 06:30 Đi làm (bật); 07:45 Cuối tuần (tắt)'),('read_screen',{},'3 báo thức, báo thức gần nhất sau 5 giờ 12 phút'),('write_file',{'name':'bao_thuc.txt','content':'08:00 uống thuốc'},'đã ghi 19 byte')])]
code=open(SP+'flatbuffers/table.py').read()
P=[rd(R+'README.md',0,2600)+'\n\nList the three most important parts of this project in one short sentence each.',
 vi*2+'\n\nTóm tắt đoạn văn trên bằng hai câu ngắn.',
 'Agent log:\n'+json.dumps(ev,ensure_ascii=False)+'\n\nIs the task finished? Reply with the next tool call as JSON, or DONE.',
 code[code.index('def '):][:2400]+'\n\nExplain in two sentences what this Python code does.',
 rd(SP+'absl_py-2.3.1.dist-info/licenses/LICENSE' if os.path.exists(SP+'absl_py-2.3.1.dist-info/licenses/LICENSE') else next(os.path.join(d,f) for d,_,fs in os.walk(SP) for f in fs if f=='LICENSE' and 'Apache License' in open(os.path.join(d,f),errors='ignore').read(400)),200,4300)+'\n\nMay I sell a product that contains this software? Answer yes or no and give one reason.',
 vi+'Người viết đã mua những gì và hết bao nhiêu tiền?']
from transformers import AutoTokenizer
tk=AutoTokenizer.from_pretrained('hf');print([len(tk.encode(p)) for p in P])
for s in range(3):
    os.makedirs(f'cal3/{s}',exist_ok=True);open(f'cal3/{s}/mixed.jsonl','w').write('\n'.join(json.dumps({'prompt':p},ensure_ascii=False) for p in P[s::3])+'\n')
