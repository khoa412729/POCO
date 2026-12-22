# Describe quant.litertlm as: rebuilt sections (main, embed) plus the remaining bytes, so the phone can assemble it.
import glob,hashlib,json,mmap
f=open('q/quant.litertlm','rb');M=mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ);cur=0;parts=[];rest=bytearray(M[:])
for name,g in (('main','ex/quant/Section0*.tflite'),('embed','ex/quant/Section1*.tflite')):
    d=open(glob.glob(g)[0],'rb').read();o=M.find(d[:65536]);assert o>=0 and M[o:o+len(d)]==d,name
    parts.append({'file':name+'.tflite','offset':o,'bytes':len(d)});print(name,o,len(d))
parts.sort(key=lambda p:p['offset']);gaps=[];p=0
for x in parts:gaps.append((p,x['offset']));p=x['offset']+x['bytes']
gaps.append((p,len(M)));blob=b''.join(M[a:b] for a,b in gaps);open('skel/rest.bin','wb').write(blob)
json.dump({'sha256':hashlib.sha256(M[:]).hexdigest(),'bytes':len(M),'parts':parts,'gaps':gaps},open('skel/bundle.json','w'));print(gaps,len(blob))
