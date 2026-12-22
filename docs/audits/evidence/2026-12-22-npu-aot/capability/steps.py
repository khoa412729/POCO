# 24 screens (8 goals x 3 shuffles): NUM answers with a number at once, SHORT writes one sentence first, VI asks fully in Vietnamese
import sys;D=sys.argv[1];sys.argv=['cap.py',D,'none'];src=open('cap.py').read().split("for q,a in (Q")[0];exec(src)
end='Reply with only the number of the line to tap next.';c={t:[0,0] for t in ('NUM','SHORT','VI')}
def ok(x,s,a):
    y=x.split('ANSWER:')[-1];n=num(y);return a.lower() in y.lower() or n==str(s.index(a))
for sd in (0,100,200):
    for j,(g,a) in enumerate(A):
        q,s=step(g,j+sd);L='\n'.join('#%d %s'%(i,x) for i,x in enumerate(s))
        for t,p,n in (('NUM',q,8),('SHORT',q.replace(end,'First write one short sentence: which item on the screen leads to this goal and why. Then write ANSWER: and the number of that line.'),90),('VI','Màn hình điện thoại Android đang có các mục:\n'+L+'\nViệc cần làm: '+g+'.\nCần bấm vào mục nào? Chỉ trả lời số dòng.',8)):
            x,l,sec=gen(p,n);r=ok(x,s,a);c[t][0]+=r;c[t][1]+=1;print(t,'ok ' if r else 'BAD','want',s.index(a),a,'got',repr(x[-70:]),sec,'s',flush=True)
print('SUM',D,c)
