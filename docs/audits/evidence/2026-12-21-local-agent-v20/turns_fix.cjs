// Recompute per-run model metrics. model.log is a logcat -d dump and also holds TURN lines of earlier runs,
// so keep only TURN lines whose logcat time lies between initial.json and the run's last file write. Usage: node turns_fix.cjs <dir>...
const fs=require('fs'),path=require('path');
const out={};
for(const d of process.argv.slice(2)){
  const mt=f=>{try{return fs.statSync(path.join(d,f)).mtimeMs}catch{return null}};
  const start=mt('initial.json'),end=Math.max(...['summary.json','receipts.json','model.log','resources.json'].map(mt).filter(Boolean))+2000;
  const year=new Date(start).getFullYear();
  const turns=[];
  for(const l of fs.readFileSync(path.join(d,'model.log'),'utf8').split('\n')){
    const m=l.match(/^(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) .*TURN (\{.*\})$/);if(!m)continue;
    const t=new Date(year,+m[1]-1,+m[2],+m[3],+m[4],+m[5],+m[6]).getTime();if(t<start||t>end)continue;
    try{turns.push(JSON.parse(m[7]))}catch{}
  }
  const inf=turns.map(t=>t.inference_ms||0).sort((a,b)=>a-b),sum=k=>turns.reduce((a,t)=>a+(t[k]||0),0);
  out[path.basename(d)]={window_s:Math.round((end-start)/1000),model_turns:turns.length,inference_ms_sum:sum('inference_ms'),inference_ms_median:inf.length?inf[Math.floor(inf.length/2)]:null,
    inference_ms_max:inf.length?inf[inf.length-1]:null,prompt_tokens_sum:sum('prompt_tokens'),prompt_tokens_max:Math.max(0,...turns.map(t=>t.prompt_tokens||0)),output_tokens_sum:sum('output_tokens'),
    folded_turns_max:Math.max(0,...turns.map(t=>t.ctx&&t.ctx.folded_turns||0)),text_turns:turns.filter(t=>t.text).length,no_call_turns:turns.filter(t=>!t.ncalls).length};
}
console.log(JSON.stringify(out,null,1));
