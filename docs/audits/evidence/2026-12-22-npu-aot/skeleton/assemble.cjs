// node assemble.cjs <dir with bundle.json, rest.br> <dir with main.tflite, embed.tflite> <out.litertlm>
const fs=require('fs'),zlib=require('zlib'),crypto=require('crypto');const [d,t,out]=process.argv.slice(2);
const b=JSON.parse(fs.readFileSync(d+'/bundle.json')),rest=zlib.brotliDecompressSync(fs.readFileSync(d+'/rest.br'));const h=crypto.createHash('sha256'),o=fs.openSync(out,'w');
const put=x=>{h.update(x);for(let p=0;p<x.length;)p+=fs.writeSync(o,x,p,x.length-p)};let r=0;
b.gaps.forEach(([x,y],i)=>{put(rest.subarray(r,r+=y-x));if(b.parts[i]){const f=fs.openSync(t+'/'+b.parts[i].file,'r'),c=Buffer.alloc(1<<24);let n;while((n=fs.readSync(f,c,0,c.length,null))>0)put(c.subarray(0,n));fs.closeSync(f)}});
fs.closeSync(o);const s=h.digest('hex');if(s!==b.sha256){console.error('HASH MISMATCH '+s);fs.unlinkSync(out);process.exit(1)}console.log('OK',out,b.bytes,s.slice(0,12));
