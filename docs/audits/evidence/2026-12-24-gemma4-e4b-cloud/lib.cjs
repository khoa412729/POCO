// Loads the tasks and tools of 22 December unchanged; only the waiting times and the page fetch are replaced.
const path=require('path'),fs=require('fs');process.env.POCO=process.env.POCO||'/nonexistent/poco.cjs';
const EV=process.env.EV||path.join(__dirname,'..');const v20=EV+'/2026-12-21-local-agent-v20/',gr=EV+'/2026-12-22-agent-grounding/',st=EV+'/2026-12-22-agent-steps/';
const A=require(v20+'agent_run.cjs');A.sleep=()=>Promise.resolve();
const E={...require(gr+'tools_lib_e.cjs'),base:require(gr+'tools_base_e.cjs')},specs={...require(gr+'specs_e.cjs')},B=require(v20+'specs_b.cjs');
// The tap of v20e takes the first element with the wanted text. When the calculator shows 7, "7" is then the display and not the key, so 77
// cannot be entered. The short-step runner already prefers the key (step_tools.cjs); the same rule is used here for whole goals.
const T=require(st+'step_tools.cjs'),flag=(x,f)=>(x.flags||[]).includes(f),old=E.screenTools.find(t=>t.name==='tap'),byLine=E.base.screenTools.find(t=>t.name==='tap');
// A text copied together with its line number ("#2 Cài đặt") is accepted too.
const tap={...old,async impl(a,ctx){a={...a,text:String(a.text??'').replace(/^#\d+ (?=\S)/,'').replace(/ \[[a-z,]+\]$/,'')};const s=ctx.state.screen,k=s&&T.exact(a.text,s.items);return k&&flag(k.it,'clickable')&&!flag(k.it,'editable')?byLine.impl({index:k.i},ctx):old.impl(a,ctx)}};
E.screenTools=E.screenTools.map(t=>t===old?tap:t);
for(const n of Object.keys(specs)){const f=specs[n];specs[n]=(run,o)=>{const x=f(run,o);return {...x,tools:x.tools.map(t=>t.name==='tap'?tap:t)}}}
specs.t2_files=(run,o)=>({...B.t2_files(run,o),tools:[...E.screenTools,...E.fileTools('/data/local/tmp/poco-research-'+run.slice(0,8)),...E.registryTools]});
global.fetch=async u=>{if(!/iana\.org\/help\/example-domains/.test(u))throw Error('no fetch: '+u);return {text:async()=>fs.readFileSync(path.join(__dirname,'iana.html'),'utf8')}};
module.exports={E,specs,T,runSteps:require(st+'run_steps.cjs').runSteps,probe:require(st+'part_probe.cjs').probe};
