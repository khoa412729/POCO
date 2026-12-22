// Compact, reproducible evidence extract of v20 run directories (no screens, no secrets). Usage: node evidence_pack.cjs <dir>... > out.json
const fs=require('fs'),path=require('path'),crypto=require('crypto');
const clip=(s,n)=>{s=String(s??'');return s.length<=n?s:s.slice(0,n)+'…'};
const out=[];
for(const d of process.argv.slice(2)){
  const rd=f=>{try{return JSON.parse(fs.readFileSync(path.join(d,f),'utf8'))}catch{return null}};
  const rec=rd('receipts.json')||[],res=rd('resources.json')||[];let sum=rd('summary.json');
  if(!sum){const t=rd('task.json')||{};sum={spec:null,tag:path.basename(d),modelDone:false,failure:'runner stopped by the researcher before summary (no summary.json)',receipts:rec.length,errors:rec.filter(x=>x.result&&x.result.error).length,state:{},task_goal:t.goal}}
  const st=Object.assign({},sum.state||{});delete st.screen;delete st.truth;if(st.last_png){st.last_png_bytes=String(st.last_png).length;delete st.last_png}
  const calls=rec.map((x,i)=>({n:i+1,op:x.request.op,args:clip(JSON.stringify(x.request.args),160),result:clip(JSON.stringify(x.result),200),ms:x.ms}));
  const counts={};for(const x of rec){const k=x.request.op+' '+JSON.stringify(x.request.args);counts[k]=(counts[k]||0)+1}
  const maxRepeat=Math.max(0,...Object.values(counts));
  let raw;try{raw=fs.readFileSync(path.join(d,'summary.json'))}catch{raw=fs.readFileSync(path.join(d,'receipts.json'))}
  out.push({dir:path.basename(d),sha256_summary:crypto.createHash('sha256').update(raw).digest('hex'),spec:sum.spec,tag:sum.tag,modelDone:sum.modelDone,failure:sum.failure,
    receipts:sum.receipts,errors:sum.errors,model_turns:sum.model_turns,elapsed_s:sum.elapsed_s,inference_ms_sum:sum.inference_ms_sum,prompt_tokens_sum:sum.prompt_tokens_sum,output_tokens_sum:sum.output_tokens_sum,
    max_identical_call_repeats:maxRepeat,oracle:sum.oracle,state:st,
    ram_min_available_bytes:res.length?Math.min(...res.map(r=>r.available_ram_bytes||Infinity)):null,samples:res.length,calls});
}
console.log(JSON.stringify(out));
