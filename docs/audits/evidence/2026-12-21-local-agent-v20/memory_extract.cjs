// C (memory study): build one memory from the receipts of earlier source runs, rendered two ways with the same content.
// Only what the model itself saw goes in: screens, tool outputs and verify_goal feedback. Hidden oracle results are never used.
// Usage: node memory_extract.cjs <run dir>... > memory.json   (prints {facts, textual, structured, generic, sources})
const fs=require('fs'),path=require('path');
const rd=(d,f)=>{try{return JSON.parse(fs.readFileSync(path.join(d,f),'utf8'))}catch{return null}};
const clip=(s,n)=>{s=String(s??'');return s.length<=n?s:s.slice(0,n)+'…'};
const apps={},errors={},repeats={},verify=new Set(),sources=[];
for(const d of process.argv.slice(2)){
  const rec=rd(d,'receipts.json')||[],sum=rd(d,'summary.json');sources.push({dir:path.basename(d),spec:sum?sum.spec:null,calls:rec.length});
  let pkg=null,complete=false;const taps=[],counts={};
  for(const x of rec){const op=x.request.op,a=x.request.args||{},r=x.result||{};
    if(op==='launch_app'&&a.package){pkg=a.package;const A=apps[pkg]=apps[pkg]||{labels:[],paths:[]};
      for(const l of String(r.screen||'').split('\n')){const m=l.match(/^#\d+ (.*?)(?: \[([^\]]*)\])?$/);if(m&&m[2]&&/clickable/.test(m[2])&&!A.labels.includes(m[1])&&A.labels.length<30)A.labels.push(clip(m[1],40))}}
    if(op==='tap'&&r.tapped)taps.push(clip(r.tapped,40));
    if(op==='shell'){const o=String(r.output||''),m=o.match(/\[exit=(\d+)\]$/);if(m&&m[1]!=='0'){const k=clip(a.command,70);errors[k]=errors[k]||{tool:'shell',command:k,output:clip(o.replace(/\n?\[exit=\d+\]$/,'').trim(),110),exit:+m[1],count:0};errors[k].count++}}
    else if(r.error&&op!=='verify_goal'){const k=op+':'+clip(r.error,60);errors[k]=errors[k]||{tool:op,args:clip(JSON.stringify(a),60),output:clip(r.error,110),count:0};errors[k].count++}
    if(op==='verify_goal'){if(r.complete)complete=true;else if(r.unmet)verify.add(clip(r.unmet,140))}
    const call=op+' '+JSON.stringify(a),key=call+' => '+JSON.stringify(r).slice(0,400);counts[key]=(counts[key]||0)+1;
    if(counts[key]>=3)repeats[call]=Math.max(repeats[call]||0,counts[key]);
  }
  if(pkg&&complete&&taps.length&&apps[pkg].paths.length<3)apps[pkg].paths.push(taps.slice(0,12));
}
const facts={apps:Object.fromEntries(Object.entries(apps).map(([p,A])=>[p,{clickable_labels_on_launch:A.labels,tap_sequences_in_runs_that_verify_accepted:A.paths}])),
  failed_tool_calls:Object.values(errors).sort((a,b)=>b.count-a.count).slice(0,6),
  calls_repeated_with_identical_result:Object.entries(repeats).sort((a,b)=>b[1]-a[1]).slice(0,5).map(([call,count])=>({call:clip(call,80),times:count})),
  verify_goal_feedback:[...verify].slice(0,4)};
const lines=['Notes from your earlier runs on this phone:'];
for(const [p,A] of Object.entries(facts.apps)){lines.push('- After launch_app '+p+' the clickable elements included: '+A.clickable_labels_on_launch.join(', ')+'.');
  for(const s of A.tap_sequences_in_runs_that_verify_accepted)lines.push('- In a run of '+p+' that verify_goal accepted, the taps were: '+s.join(' > ')+'.')}
for(const e of facts.failed_tool_calls)lines.push('- '+e.tool+(e.command?' `'+e.command+'`':' '+(e.args||''))+' failed '+e.count+'x'+(e.exit!=null?' (exit '+e.exit+')':'')+': '+e.output);
for(const r of facts.calls_repeated_with_identical_result)lines.push('- '+r.call+' was called '+r.times+' times in one run and returned the same result each time.');
for(const v of facts.verify_goal_feedback)lines.push('- verify_goal once reported: '+v);
const textual=lines.join('\n'),structured='Notes from your earlier runs on this phone (JSON): '+JSON.stringify(facts);
// Control: generic advice of similar length (about 1.2-1.3k characters) that carries no experience from this phone.
const generic=['General notes for phone tasks:','- Read each tool result before choosing the next step, and keep track of what is already done.','- When a step does not change anything, try a different step instead of the same one.','- Prefer short, single commands; check their exit status.','- Write results only after you have seen the value in a tool result.','- Use verify_goal when you think the task is complete, and fix what it reports.','- Before acting, restate to yourself what the task asks for and which outputs it names.','- Check names, paths and formats in the task text exactly, including letter case and file extensions.','- After launching an app, observe the screen before tapping, and choose elements by what they show.','- If an element you need is not visible, scroll or go back instead of guessing.','- After each change, observe once to confirm that it took effect before moving on.','- When writing a file, use exactly the format the task asks for, then read it back.','- Do not repeat a call that already returned the same result; use what it showed.','- Finish as soon as the task is complete.'].join('\n');
console.log(JSON.stringify({sources,facts,textual,structured,generic,chars:{textual:textual.length,structured:structured.length,generic:generic.length}},null,1));
