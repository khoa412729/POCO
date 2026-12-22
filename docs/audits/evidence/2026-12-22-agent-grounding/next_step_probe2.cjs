// Second round of next_step_probe.cjs: the same decision (first tap in t4) on 8 DIFFERENT prompts instead of one prompt 8 times.
// Case i: another formula in the goal; even cases use the screen recorded in t4-r1, odd cases the one of 18:34 (Wi-Fi off).
// Recorded screens only: no app is opened or touched. FROM=<first case> continues a stopped run in another folder. Run from claude-s2: node grd/next_step_probe2.cjs <out dir> <cases> <variant>...
//  G as B, but with the tool texts of the failed run t4-d1, word for word (case 0 of "exact" = its whole prompt)   H as G with looking_for
//  G and H use another task folder name in every case   K "exact" with the folder called none   O "exact" with the older observe text   GO, HO as G, H with the older observe text
//  A line number   B visible text   C line number, goal holds only step 1   F says what it looks for, then the text   T as B with Nano's thinking mode
const fs=require('fs'),path=require('path');const here=process.env.S2||process.cwd();
const {runTask}=require(path.join(here,'agent_run2.cjs')),L=require('./grounding_lib.cjs'),P=require('./next_step_probe.cjs');
const rd=(root,p,f)=>{const d=fs.readdirSync(path.join(here,root)).find(x=>x.startsWith(p)&&fs.existsSync(path.join(here,root,x,f)));if(!d)throw Error('no recorded run '+p);return JSON.parse(fs.readFileSync(path.join(here,root,d,f),'utf8'))};
const goal=rd('.','t4_multiapp-r1-','task.json').goal;const screens=[rd('.','t4_multiapp-r1-','receipts.json')[0].result,rd('grd/runs','t4_multiapp-d1-','receipts.json')[0].result];
const F=[{name:'looking_for',description:'What you need to find on this screen for the current step, in your own words',required:true},{name:'text',description:'Visible text of the element that matches it, exactly as listed',required:true}];
const tools=(v,screen)=>P.stubs(v!=='A'&&v!=='C').map(t=>({...t,params:v==='F'&&t.name==='tap'?F:t.params,impl:/file|shell|capab/.test(t.name)?t.impl:async()=>({result:screen})}));
const d1=rd('grd/runs','t4_multiapp-d1-','task.json');
const B=P.stubs(true),hex=i=>require('crypto').createHash('sha1').update('case '+i).digest('hex').slice(0,8);
// folder: name of the task folder inside three tool texts; the runner makes a new random one for every run
const declared=(v,screen,folder)=>d1.tools.map(t=>({name:t.name,params:(v==='H'||v==='HO')&&t.name==='tap'?F:t.params,
  description:(v==='O'||v==='HO'||v==='GO')&&t.name==='observe'?B.find(x=>x.name==='observe').description:folder?t.description.replace(/poco-research-[0-9a-f]+/,folder):t.description,
  impl:/file|shell|capab/.test(t.name)?async()=>({result:{note:'recorded screen only'}}):async()=>({result:screen})}));
// E: tool texts of tools_lib_e as a real run gets them (no folder name, looking_for)   Ex: the same with the goal of t4-d1
const ofE=screen=>{const E=require('./tools_lib_e.cjs');return [...E.screenTools,...E.fileTools('/data/local/tmp/none'),...E.registryTools].map(t=>({name:t.name,description:t.description,params:t.params,impl:/file|shell|capab/.test(t.name)?async()=>({result:{note:'recorded screen only'}}):async()=>({result:screen})}))};
const make=(v,i)=>{if(v==='E'||v==='Ex'){const screen=v==='Ex'?screens[1]:screens[i%2];return {screen,goal:v==='Ex'?d1.goal:L.vary(goal,i),tools:ofE(screen),options:{verify_on_stop:false}}}
  if(v==='exact')return {screen:screens[1],goal:d1.goal,tools:declared('G',screens[1]),options:{verify_on_stop:false}};
  if(/^(G|H|GO|HO|K|O)$/.test(v)){const one=v==='K'||v==='O',screen=one?screens[1]:screens[i%2]; // K and O: the failed prompt with one difference taken away
    return {screen,goal:one?d1.goal:L.vary(goal,i),tools:declared(v,screen,v==='K'?'none':one||i===0?null:'poco-research-'+hex(i)),options:{verify_on_stop:false}}}
  const screen=screens[i%2];return {screen,goal:v==='C'?P.goal1:L.vary(goal,i),tools:tools(v,screen),options:{verify_on_stop:false,...(v==='T'?{thinking:true}:{})}}};
const tokens=(out,run)=>{try{const d=fs.readdirSync(out).find(x=>x.endsWith(run));return [...fs.readFileSync(path.join(out,d,'model.log'),'utf8').matchAll(/"prompt_tokens":(\d+)/g)].map(m=>+m[1])}catch{return null}};
module.exports={make};
if(require.main===module)(async()=>{const [out,n,...vs]=process.argv.slice(2);fs.mkdirSync(out,{recursive:true});const file=path.join(out,'steps2.json'),rows=[];
 for(let i=Number(process.env.FROM||0);i<Number(n);i++)for(const v of vs){if(v==='C'&&i>1||/^(exact|K|O|Ex)$/.test(v)&&i>0)continue; // C has no formula, so it has only two different prompts
  const j=make(v,i);const {summary,ctx}=await runTask(()=>({name:'step2_'+v,goal:j.goal,tools:j.tools,max_turns:2,verify_on_stop:false,timeout_ms:120000,options:j.options}),{tag:'step2-'+v,outRoot:out,stuck:0});
  const raw=L.firstTap(ctx.receipts),hit=raw?L.tapped(raw,j.screen.screen):null;rows.push({variant:v,round:i,target:'About phone',args:raw,hit,ok:hit==='Giới thiệu điện thoại',calls:summary.sequence,infer_ms:summary.inference_ms_sum,prompt_tokens:tokens(out,summary.run),failure:summary.failure,s:summary.elapsed_s});
  fs.writeFileSync(file,JSON.stringify(rows,null,1));console.log('STEP',v,i,'ok='+(hit==='Giới thiệu điện thoại'),JSON.stringify(raw),hit,summary.inference_ms_sum+'ms')}
 const by={};for(const r of rows){const b=by[r.variant]=by[r.variant]||{ok:0,n:0};b.n++;b.ok+=r.ok}console.log('RESULT',JSON.stringify(by));process.exit(0)})().catch(e=>{console.error(e);process.exit(1)});
