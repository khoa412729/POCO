# Embedder skeleton input, and everything of quant.litertlm except the two big sections, for the phone.
import mmap,json,hashlib,sys,os,struct
f=open('k17/quant.litertlm','rb');M=mmap.mmap(f.fileno(),0,access=mmap.ACCESS_READ);g=lambda i:struct.unpack_from('<Q',M,i)[0];p0=(g(984),g(976));e=(g(760),g(752));print('main',p0,'embed',e,M[e[0]+4:e[0]+8],M[p0[0]+4:p0[0]+8])
open('pc/embed.tflite','wb').write(M[e[0]:e[1]]);rest=M[0:16384]+M[e[1]:];open('sk17/rest.bin','wb').write(rest);json.dump({'embed':e,'main':p0,'bytes':len(M),'rest':len(rest)},open('sk17/bundle.json','w'));print(len(rest))
