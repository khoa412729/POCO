# held-out next-step test: 16 goals that no earlier prompt used, 2 shuffles each. Full answers are logged. Strict score: the number after the last ANSWER / TRẢ LỜI mark, or the only number in a one-number answer.
import sys,json,re;D=sys.argv[1];TH=int(sys.argv[2]);sys.argv=['cap.py',D,'none'];exec(open('cap.py').read().split("for q,a in (Q")[0]);torch.set_num_threads(TH)
G=[('kết nối tai nghe không dây','Bluetooth'),('xem tên kiểu máy','Giới thiệu điện thoại'),('thay ảnh nền điện thoại','Hình nền'),('xem còn bao nhiêu GB trống','Bộ nhớ'),('chuyển máy sang chế độ im lặng','Âm thanh & rung'),('xem các mạng không dây ở gần','Wi-Fi'),('xóa một trò chơi đã cài','Ứng dụng'),('thêm bàn phím tiếng Nhật','Ngôn ngữ & bàn phím'),('bật dữ liệu 5G','Mạng di động'),('giảm độ sáng','Màn hình'),('chặn thông báo làm phiền','Thông báo'),('xem phần trăm pin còn lại','Pin'),('thêm dấu vân tay để mở khóa','Mật khẩu & bảo mật'),('tắt định vị GPS','Vị trí'),('cài bản HyperOS mới','Cập nhật hệ thống'),('đổi cách sắp xếp biểu tượng trên màn hình chính','Màn hình chính')]
def final(x):
    p=re.split(r'(?i)answer\W*:|trả lời\W*:|đáp án\W*:',x);n=re.findall(r'\d+',p[-1])
    if len(p)>1:return n[0] if n else ''
    return n[0] if len(set(n))==1 else ''
V={'EN':(8,lambda L,g:'You control an Android phone. Screen:\n'+L+'\nGoal: '+g+'.\nWhich line should be tapped next? Reply with only the line number.'),
 'VI':(8,lambda L,g:'Màn hình điện thoại Android đang có các mục:\n'+L+'\nViệc cần làm: '+g+'.\nCần bấm vào mục nào? Chỉ trả lời số dòng.'),
 'VIS':(80,lambda L,g:'Màn hình điện thoại Android đang có các mục:\n'+L+'\nViệc cần làm: '+g+'.\nViết một câu ngắn: mục nào dẫn tới việc này. Sau đó viết "TRẢ LỜI: " và số dòng của mục đó.')}
c={v:[0,0] for v in V}
for sd in (11,12):
    for j,(g,a) in enumerate(G):
        s=S[:];random.Random(sd*100+j).shuffle(s);L='\n'.join('#%d %s'%z for z in enumerate(s))
        for v,(n,f) in V.items():
            x,l,sec=gen(f(L,g),n);r=final(x)==str(s.index(a));c[v][0]+=r;c[v][1]+=1;print(json.dumps({'v':v,'ok':r,'want':s.index(a),'item':a,'goal':g,'out':x,'s':sec},ensure_ascii=False),flush=True)
print('SUM',D,c,flush=True)
