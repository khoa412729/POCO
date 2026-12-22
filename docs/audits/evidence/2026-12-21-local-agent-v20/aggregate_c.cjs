// Aggregate the C (memory) and v20b runs. Read-only. Usage: node aggregate_c.cjs [--json <file>] (run in the results directory).
// Rules fixed on 22 Dec 07:45 ICT, before the C batch finished:
//  - a run counts when it has summary.json, is not a -deferred marker and is not set aside as screenoff-*;
//    a run with a screen-off sample that is not yet set aside is listed but left out of the totals;
//  - primary: oracle pass. For c0 also "grounded" (the product was seen in an observation, not only computed by the model);
//    for c1 the two fields are also counted separately, because "OS version" can be read as HyperOS or Android;
//    for c2 file placement and the count file are counted separately;
//  - stops: "stuck" (same call and result 6 times), app ERROR= lines from model.log, and runner failures are reported, not excluded.
const fs=require('fs');
const J=(f,d)=>{try{return JSON.parse(fs.readFileSync(f,'utf8'))}catch{return d}};
const med=a=>{a=[...a].sort((x,y)=>x-y);const n=a.length;return n?(n%2?a[(n-1)/2]:(a[n/2-1]+a[n/2])/2):null};
const rows=[];
for(const d of fs.readdirSync('.').sort()){
  const m=d.match(/^(?:(c\d_\w+?)__(none|generic|textual|structured)-(r\d+)|(t0_calc)-(b\d+))-[0-9a-f]{32}$/);if(!m)continue;
  const s=J(d+'/summary.json',null);if(!s)continue;
  const o=s.oracle||{},rec=J(d+'/receipts.json',[]);let res=J(d+'/resources.json',[]);res=Array.isArray(res)?res:(res.samples||[]);
  let log='';try{log=fs.readFileSync(d+'/model.log','utf8')}catch{}
  const errs=[...new Set((log.match(/[ :]ERROR=[^\n]*/g)||[]).map(x=>x.trim().slice(0,160)))];
  rows.push({task:m[1]||'t0_calc_v20b',condition:m[2]||'v20b',rep:m[3]||m[5],run:s.run.slice(0,8),pass:o.pass===true,
    grounded:o.answer_seen_in_observation===undefined?null:(o.pass===true&&o.answer_seen_in_observation===true),
    parts:{patch_ok:o.patch_ok,os_ok:o.os_ok,files_ok:o.files_ok,count_ok:o.count_ok},
    calls:rec.length,distinct_calls:new Set(rec.map(r=>r.request.op+JSON.stringify(r.request.args||{}))).size,turns:s.model_turns,elapsed_s:Math.round(s.elapsed_s),inference_s:Math.round(s.inference_ms_sum/1000),prompt_tokens:s.prompt_tokens_sum,output_tokens:s.output_tokens_sum,
    model_done:s.modelDone,stuck:/^stopped: the same call/.test(s.failure||''),failure:s.failure||null,app_errors:errs,
    screen_off:res.filter(x=>x.interactive===false).length,file:o.file===undefined?(o.got===undefined?null:o.got):o.file,expected:o.expected||null});
}
const used=rows.filter(r=>r.screen_off===0),group=(key)=>{const g={};for(const r of used)(g[key(r)]=g[key(r)]||[]).push(r);
  return Object.fromEntries(Object.entries(g).map(([k,a])=>{const c=f=>a.filter(f).length;return [k,{n:a.length,pass:c(r=>r.pass),grounded:a.some(r=>r.grounded!==null)?c(r=>r.grounded)+'/'+c(r=>r.grounded!==null):null,
    patch_ok:c(r=>r.parts.patch_ok===true),os_ok:c(r=>r.parts.os_ok===true),files_ok:c(r=>r.parts.files_ok===true),count_ok:c(r=>r.parts.count_ok===true),
    stuck:c(r=>r.stuck),app_error:c(r=>r.app_errors.length>0),calls_median:med(a.map(r=>r.calls)),elapsed_median_s:med(a.map(r=>r.elapsed_s)),prompt_tokens_median:med(a.map(r=>r.prompt_tokens))}]}))};
const out={generated_from:rows.length,left_out_screen_off:rows.filter(r=>r.screen_off>0).map(r=>[r.task,r.condition,r.rep].join(' ')),by_condition:group(r=>r.condition),by_task_condition:group(r=>r.task+' '+r.condition),runs:rows};
const i=process.argv.indexOf('--json');if(i>0)fs.writeFileSync(process.argv[i+1],JSON.stringify(out,null,1)+'\n');
for(const r of rows)console.log([r.task,r.condition,r.rep].join(' ').padEnd(36),(r.pass?'PASS':'fail'),r.grounded===null?'':'grounded='+r.grounded,Object.entries(r.parts).filter(([,v])=>v!==undefined).map(([k,v])=>k+'='+v).join(' '),'calls='+r.calls+'/'+r.distinct_calls,r.elapsed_s+'s',r.stuck?'STUCK':'',r.app_errors.length?'APPERR':'',r.screen_off?'SCREENOFF='+r.screen_off:'');
console.log('\nby condition');for(const [k,v] of Object.entries(out.by_condition))console.log(k.padEnd(12),JSON.stringify(v));
