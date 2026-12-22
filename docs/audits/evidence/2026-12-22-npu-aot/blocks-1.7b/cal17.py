# calibration shards for the 1.7B build. A: 6 stock prompts + 4 settings screens (goals of the FIRST step test, not the held-out ones); B, C: the prompts of 178-1,347 tokens used for the 0.6B build
import json,os,re,random
P='t/lib/python3.12/site-packages/litert_torch/generative/export_hf/experimental/npu_export/sample_calibration_prompts.json'
src=open('cap.py').read();S=eval(re.search(r"^S=(\[.*\])",src,re.M)[1]);A=eval(re.search(r"^A=(\[.*\])",src,re.M)[1])
def scr(j,g):s=S[:];random.Random(500+j).shuffle(s);L='\n'.join('#%d %s'%z for z in enumerate(s));return ('You control an Android phone. Screen:\n'+L+'\nGoal: '+g+'.\nWhich line should be tapped next? Reply with only the line number.') if j%2 else ('Màn hình điện thoại Android đang có các mục:\n'+L+'\nViệc cần làm: '+g+'.\nCần bấm vào mục nào? Chỉ trả lời số dòng.')
rd=lambda p:[json.loads(l)['prompt'] for l in open(p)]
sh={'A':json.load(open(P))[:6]+[scr(j,A[j][0]) for j in range(4)],'B':rd('cal3/0/mixed.jsonl')+rd('cal3/1/mixed.jsonl'),'C':rd('cal3/2/mixed.jsonl')+rd('cal4/2/mixed.jsonl')}
for k,v in sh.items():
    os.makedirs('cal17/'+k,exist_ok=True)
    with open(f'cal17/{k}/mixed.jsonl','w') as f:[f.write(json.dumps({'prompt':p},ensure_ascii=False)+'\n') for p in v]
    print(k,len(v),'prompts',sum(map(len,v)),'chars')
