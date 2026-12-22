// node steps/pack.cjs <prefix>...  (from claude-s2): compact copy of the step runs for the repository. No screen text: the plan, the calls, the values read and the oracle.
const fs=require('fs'),R='steps/runs/';const out=[];
for(const d of fs.readdirSync(R).sort()){if(!process.argv.slice(2).some(p=>d.startsWith(p+'-'))||!fs.existsSync(R+d+'/summary.json'))continue;
 const s=JSON.parse(fs.readFileSync(R+d+'/summary.json')),r=fs.existsSync(R+d+'/receipts.json')?JSON.parse(fs.readFileSync(R+d+'/receipts.json')):[];const o={...s.oracle};if(o.truth)o.truth={android:o.truth.android};
 const last=x=>{const l=String((x.result||{}).screen||'').split('\n').filter(l=>/editable|^#\d+ = /.test(l)).map(l=>l.replace(/^#\d+ | \[.*$/g,''));return l.length?l.join(' | '):undefined};
 out.push({run:d.slice(0,d.indexOf('-')+9),failure:s.failure,elapsed_s:s.elapsed_s,infer_ms:s.inference_ms_sum,model_runs:s.model_runs,turns:s.model_turns,plan:s.steps,ends:(s.done||[]).map(x=>x.end),values:s.values,oracle:o,
  calls:r.map(x=>[x.request.op,x.request.args,(x.result||{}).error?'error: '+String(x.result.error).slice(0,120):x.result.value||x.result.tapped||x.result.output||x.result.text||x.result.opened||(x.result.screen?'screen':'ok'),/tap|calc|launch|read/.test(x.request.op)?last(x):undefined].filter((v,i)=>i<3||v))})}
console.log(JSON.stringify(out).replace(/\},\{"run"/g,'},\n{"run"').replace(/\/data\/[^' "]*/g,'[path]'));
