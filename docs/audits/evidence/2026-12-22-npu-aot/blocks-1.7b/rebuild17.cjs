// node rebuild17.cjs <prefix (.map.json/.skel.br)> <dir with the public Qwen3-1.7B .safetensors files> <out.tflite>: like rebuild.cjs, for weights kept in several files
const fs=require('fs'),zlib=require('zlib'),crypto=require('crypto');const [pre,dir,out]=process.argv.slice(2),map=JSON.parse(fs.readFileSync(pre+'.map.json'));
const buf=zlib.brotliDecompressSync(fs.readFileSync(pre+'.skel.br'),{maxOutputLength:2**31-1});if(buf.length!==map.bytes)throw Error('skeleton size '+buf.length);
const fds={},u=new Uint32Array(1),fl=new Float32Array(u.buffer);
for(const r of map.buffers){const fd=fds[r.file]??=fs.openSync(dir+'/'+r.file,'r'),[rows,cols]=r.shape,len=rows*cols*2,w=Buffer.alloc(len);for(let p=0;p<len;)p+=fs.readSync(fd,w,p,Math.min(len-p,1<<28),r.at+p);
  for(let i=0,o=r.offset,q=0;i<rows;i++){const s=buf.readFloatLE(r.scale_offset+(r.scales>1?i*4:0));
    for(let j=0;j<cols;j++,q+=2){u[0]=((w[q]|(w[q+1]<<8))<<16)>>>0;const v=Math.fround(fl[0]/s);let k=Math.floor(v);const d=v-k;if(d>0.5||(d===0.5&&(k&1)))k++;buf[o++]=(k>127?127:k<-127?-127:k)&255}}}
const sha=crypto.createHash('sha256').update(buf).digest('hex');if(sha!==map.sha256){console.error('HASH MISMATCH '+sha);process.exit(1)}
const o=fs.openSync(out,'w');for(let p=0;p<buf.length;)p+=fs.writeSync(o,buf,p,Math.min(buf.length-p,1<<28));fs.closeSync(o);console.log('OK',out,buf.length,sha.slice(0,12));
