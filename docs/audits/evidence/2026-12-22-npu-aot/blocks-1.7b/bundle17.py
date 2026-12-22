# bundle17.py <merged header> <out dir>: patched bundle header and the shell script that joins the compiled blocks, the embedder and the shared parts on the phone
import json,struct,sys,os
hf,out=sys.argv[1:3];L=json.load(open(hf+'.json'));b=json.load(open('sk17/bundle.json'));rest=open('sk17/rest.bin','rb').read();B=16384;n=L['bytes'];e=B+n;nx=(e+B-1)//B*B;d=nx-b['embed'][0];h=bytearray(rest[:B])
for i in (104,112,248,256,392,400,536,544,752,760):struct.pack_into('<Q',h,i,struct.unpack_from('<Q',h,i)[0]+d)
struct.pack_into('<Q',h,976,e);os.makedirs(out,exist_ok=True);open(out+'/h0.bin','wb').write(bytes(h)+open(hf,'rb').read());s=['# sh join17.sh: run in the phone tool folder as the shell user','set -e','o=qwen17_npu.litertlm','cp h0.bin $o'];p=B+L['header']
for x in L['layout']:
    a=B+x['at'];s+=[f'head -c {a-p} /dev/zero >> $o'] if a>p else [];s.append(f"tail -c +{x['skip']+1} p17/{x['piece']}.tflite | head -c {x['size']} >> $o");p=a+x['size']
s+=[f'head -c {nx-p} /dev/zero >> $o'] if nx>p else [];s+=['cat embed.tflite tail.bin >> $o',f"[ $(stat -c %s $o) = {b['bytes']+d} ] && echo JOINED {b['bytes']+d}"];open(out+'/join17.sh','w').write('\n'.join(s)+'\n');print('bundle bytes',b['bytes']+d,'shift',d)
