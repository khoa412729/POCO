// Per-task aggregate of repeated v20 runs (n>=3). Model metrics use the same logcat time window as turns_fix.cjs,
// because model.log is a logcat -d dump that also holds TURN lines of earlier runs. Usage: node nrep_agg.cjs <dir>... > out.json
const fs=require('fs'),path=require('path');
const rd=(d,f)=>{try{return JSON.parse(fs.readFileSync(path.join(d,f),'utf8'))}catch{return null}};
const med=a=>{const s=a.filter(x=>x!=null).sort((x,y)=>x-y);return s.length?s[Math.floor(s.length/2)]:null};
const wilson=(k,n)=>{if(!n)return null;const z=1.96,p=k/n,den=1+z*z/n,c=p+z*z/(2*n),r=z*Math.sqrt(p*(1-p)/n+z*z/(4*n*n));return [+((c-r)/den).toFixed(3),+((c+r)/den).toFixed(3)]};
function turnsOf(d){
  const mt=f=>{try{return fs.statSync(path.join(d,f)).mtimeMs}catch{return null}};
  const start=mt('initial.json'),end=Math.max(...['summary.json','receipts.json','model.log','resources.json'].map(mt).filter(Boolean))+2000;
  const year=new Date(start).getFullYear(),turns=[];let log='';try{log=fs.readFileSync(path.join(d,'model.log'),'utf8')}catch{}
  for(const l of log.split('\n')){const m=l.match(/^(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) .*TURN (\{.*\})$/);if(!m)continue;
    const t=new Date(year,+m[1]-1,+m[2],+m[3],+m[4],+m[5],+m[6]).getTime();if(t<start||t>end)continue;try{turns.push(JSON.parse(m[7]))}catch{}}
  return turns;
}
const runs=[];
for(const d of process.argv.slice(2)){
  const s=rd(d,'summary.json'),rec=rd(d,'receipts.json')||[],res=rd(d,'resources.json')||[];
  const counts={};for(const x of rec){const k=x.request.op+' '+JSON.stringify(x.request.args);counts[k]=(counts[k]||0)+1}
  const turns=turnsOf(d),inf=turns.map(t=>t.inference_ms||0);
  const o=(s&&s.oracle)||{};const grounded=['answer_seen_in_observation','version_seen_in_observation','result_seen_in_observation'].filter(k=>k in o);
  runs.push({dir:path.basename(d),spec:s?s.spec:null,tag:s?s.tag:path.basename(d),complete:!!s,modelDone:s?s.modelDone:false,failure:s?s.failure:'no summary.json',
    pass:!!o.pass,grounded:grounded.length?grounded.every(k=>o[k]):null,oracle_expected:o.expected||null,oracle_file:o.file!=null?String(o.file).slice(0,120):null,
    calls:rec.length,errors:rec.filter(x=>x.result&&x.result.error).length,max_identical_call_repeats:Math.max(0,...Object.values(counts)),
    ops:Object.entries(rec.reduce((a,x)=>(a[x.request.op]=(a[x.request.op]||0)+1,a),{})).map(([k,v])=>k+':'+v).join(' '),
    elapsed_s:s?s.elapsed_s:null,model_turns:turns.length,inference_ms_sum:inf.reduce((a,b)=>a+b,0),inference_ms_median:med(inf),
    prompt_tokens_max:Math.max(0,...turns.map(t=>t.prompt_tokens||0)),ram_min_available_bytes:res.length?Math.min(...res.map(x=>x.available_ram_bytes||Infinity)):null,
    perception:s&&s.state&&s.state.perf?s.state.perf.perception:null});
}
const by={};for(const r of runs)(by[r.spec||'unknown']=by[r.spec||'unknown']||[]).push(r);
const tasks={};for(const [k,rs] of Object.entries(by)){const n=rs.length,p=rs.filter(r=>r.pass).length,g=rs.filter(r=>r.grounded===true).length;
  tasks[k]={n,pass:p,pass_wilson95:wilson(p,n),grounded_pass:rs.some(r=>r.grounded!==null)?rs.filter(r=>r.pass&&r.grounded===true).length:null,
    median_calls:med(rs.map(r=>r.calls)),median_elapsed_s:med(rs.map(r=>r.elapsed_s)),median_turn_inference_ms:med(rs.map(r=>r.inference_ms_median)),
    max_prompt_tokens:Math.max(...rs.map(r=>r.prompt_tokens_max)),max_identical_call_repeats:rs.map(r=>r.max_identical_call_repeats),
    ram_min_available_gb:+(Math.min(...rs.map(r=>r.ram_min_available_bytes||Infinity))/1e9).toFixed(2)}}
console.log(JSON.stringify({generated:new Date().toISOString(),tasks,runs},null,1));
