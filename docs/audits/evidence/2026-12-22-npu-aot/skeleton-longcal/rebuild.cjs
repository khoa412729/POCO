// Rebuild a quantized .tflite from a small skeleton and the public Qwen3-0.6B checkpoint.
// Usage: node rebuild.cjs <prefix (.map.json/.skel.br)> <model.safetensors> <out.tflite>
// Each INT8 weight = clamp(round-half-even(float32(w/scale)), -127, 127) with the scales stored in the skeleton. The result is kept only
// if its SHA-256 matches the file that was exported and compiled.
const fs=require('fs'),zlib=require('zlib'),crypto=require('crypto');
const [pre,st,out]=process.argv.slice(2);const map=JSON.parse(fs.readFileSync(pre+'.map.json'));
const buf=zlib.brotliDecompressSync(fs.readFileSync(pre+'.skel.br'),{maxOutputLength:2**31-1});if(buf.length!==map.bytes)throw new Error('skeleton size '+buf.length);
const fd=fs.openSync(st,'r'),h8=Buffer.alloc(8);fs.readSync(fd,h8,0,8,0);const n=Number(h8.readBigUInt64LE(0)),hb=Buffer.alloc(n);fs.readSync(fd,hb,0,n,8);const H=JSON.parse(hb),base=8+n;
const u=new Uint32Array(1),fl=new Float32Array(u.buffer);
for(const r of map.buffers){
  const t=H[r.tensor];if(t.dtype!=='BF16')throw new Error(t.dtype);const [rows,cols]=r.shape,a=t.data_offsets[0]+(r.row0||0)*cols*2,len=rows*cols*2,w=Buffer.alloc(len);
  for(let p=0;p<len;)p+=fs.readSync(fd,w,p,Math.min(len-p,1<<28),base+a+p);
  for(let i=0,o=r.offset,q=0;i<rows;i++){const s=buf.readFloatLE(r.scale_offset+(r.scales>1?i*4:0));
    for(let j=0;j<cols;j++,q+=2){u[0]=((w[q]|(w[q+1]<<8))<<16)>>>0;const v=Math.fround(fl[0]/s);let k=Math.floor(v);const d=v-k;if(d>0.5||(d===0.5&&(k&1)))k++;buf[o++]=(k>127?127:k<-127?-127:k)&255}}
}
const sha=crypto.createHash('sha256').update(buf).digest('hex');if(sha!==map.sha256){console.error('HASH MISMATCH '+sha);process.exit(1)}
const o=fs.openSync(out,'w');for(let p=0;p<buf.length;)p+=fs.writeSync(o,buf,p,Math.min(buf.length-p,1<<28));fs.closeSync(o);console.log('OK',out,buf.length,sha.slice(0,12));
