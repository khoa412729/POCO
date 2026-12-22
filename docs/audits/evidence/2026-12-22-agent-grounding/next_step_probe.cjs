// Which single step does Gemini Nano choose on a RECORDED screen? No app is opened or touched: every tool answers from recorded data.
// Run on the phone from the claude-s2 folder: node next_step_probe.cjs <out dir> <n> <variant>...   variants: A B C choose
//  A  t4 goal, tap by line number (as in the failed runs)      B  same goal, tap takes the visible text only
//  C  as A, but the goal holds only step (1)                  choose  one short question per target: which line is it?
const fs=require('fs'),path=require('path');const here=process.env.S2||process.cwd();
const {runTask}=require(path.join(here,'agent_run2.cjs')),lib=require(path.join(here,'tools_lib.cjs')),L=require('./grounding_lib.cjs');
const find=p=>{const d=fs.readdirSync(here).find(x=>x.startsWith(p)&&fs.existsSync(path.join(here,x,'receipts.json')));if(!d)throw Error('no recorded run '+p);return path.join(here,d)};
const rd=(d,f)=>JSON.parse(fs.readFileSync(path.join(d,f),'utf8'));
const t4=find('t4_multiapp-r1-'),launch=rd(t4,'receipts.json')[0].result,goal=rd(t4,'task.json').goal;
const calc=rd(find('t0_calc-n1-'),'receipts.json').find(x=>x.request.op==='tap').result.screen;
const goal1=goal.replace(/\(1\) (Read .*?)\. \(2\).*$/s,'$1.');if(goal1===goal)throw Error('step 1 not found in the goal');
const stubs=byText=>[...lib.screenTools,...lib.fileTools('/data/local/tmp/none'),...lib.registryTools].map(t=>({name:t.name,params:byText&&t.name==='tap'?[{name:'text',description:'Visible text of the element exactly as listed',required:true}]:t.params,
  description:byText&&t.name==='tap'?'Tap an element of the latest screen listing, chosen by its visible text. Returns the updated screen text.':t.description,
  impl:async()=>t.name==='shell'||/file|capab/.test(t.name)?{result:{note:'recorded screen only'}}:{result:launch}}));
const spec=(name,g,tools,turns)=>()=>({name,goal:g,tools,max_turns:turns,verify_on_stop:false,timeout_ms:120000,options:{verify_on_stop:false}});
const chooseTool=[{name:'choose',description:'Give the number of the line that matches.',params:[{name:'line',description:'Line number from the listing',required:true}],impl:async()=>({result:{ok:true}})}];
const jobs={A:n=>Array.from({length:n},()=>({goal,tools:stubs(false),turns:3})),B:n=>Array.from({length:n},()=>({goal,tools:stubs(true),turns:3})),C:n=>Array.from({length:n},()=>({goal:goal1,tools:stubs(false),turns:3})),
 choose:n=>[['settings',launch.screen],['calc',calc]].flatMap(([k,s])=>L.usable(k,s).flatMap(([want,label])=>Array.from({length:Math.max(1,Math.round(n/4))},()=>({want,label,screen:s,turns:1,tools:chooseTool,goal:'These are the elements on a phone screen. The phone UI language is Vietnamese.\n'+s+'\nWhich line is: '+want+' ? Call choose with its line number.'}))))};
module.exports={jobs,stubs,goal1};
if(require.main===module)(async()=>{const [out,n,...vs]=process.argv.slice(2);fs.mkdirSync(out,{recursive:true});const file=path.join(out,'steps.json');const rows=fs.existsSync(file)?JSON.parse(fs.readFileSync(file)):[];
 for(let i=0;i<Number(n);i++)for(const v of vs.filter(v=>v!=='choose'))await one(v,jobs[v](1)[0],i);
 if(vs.includes('choose'))for(const j of jobs.choose(Number(n)))await one('choose',j,0);
 async function one(v,j,i){const {summary,ctx}=await runTask(spec('step_'+v,j.goal,j.tools,j.turns),{tag:'step-'+v,outRoot:out,stuck:0});let hit,want=j.label||'Giới thiệu điện thoại',raw;
  if(v==='choose'){raw=(ctx.receipts.find(x=>x.request.op==='choose')||{request:{args:null}}).request.args;hit=raw?L.tapped({index:raw.line},j.screen):null}else{raw=L.firstTap(ctx.receipts);hit=raw?L.tapped(raw,launch.screen):null}
  rows.push({variant:v,round:i,target:j.want||'About phone',args:raw,hit,ok:hit===want,calls:summary.sequence,infer_ms:summary.inference_ms_sum,failure:summary.failure,s:summary.elapsed_s});fs.writeFileSync(file,JSON.stringify(rows,null,1));console.log('STEP',v,i,j.want||'','ok='+(hit===want),JSON.stringify(raw),hit)}
 const by={};for(const r of rows){const b=by[r.variant]=by[r.variant]||{ok:0,n:0};b.n++;b.ok+=r.ok}console.log('RESULT',JSON.stringify(by));process.exit(0)})().catch(e=>{console.error(e);process.exit(1)});
