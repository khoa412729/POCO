import json,subprocess,hashlib,struct
E='/home/user/poco/docs/audits/evidence/2026-12-22-npu-aot/skeleton/'
a=subprocess.run(['node','-e',"process.stdout.write(require('zlib').brotliDecompressSync(require('fs').readFileSync(process.argv[1])))",E+'rest.br'],capture_output=True,stdin=subprocess.DEVNULL).stdout;b=open('sk17/rest.bin','rb').read();print(len(a),len(b))
e1=json.load(open('sk17/bundle.json'))['embed'][1];g=lambda i:struct.unpack_from('<Q',b,i)[0]
S=[(g(s),g(e)) for s,e in ((760,752),(544,536),(400,392),(256,248),(112,104))];print([(s,e-s) for s,e in S]);s0,e0=S[2];p=16384+s0-e1;t=b[p:p+e0-s0];i=a.find(t);print('tokenizer bytes',len(t),'found in the 0.6B rest at',i)
if i>=0:open('sk17/small.bin','wb').write(b[:p]+b[p+len(t):]);json.dump({'insert_at':p,'from':i,'len':len(t),'sha256':hashlib.sha256(b).hexdigest()},open('sk17/rest.json','w'))
