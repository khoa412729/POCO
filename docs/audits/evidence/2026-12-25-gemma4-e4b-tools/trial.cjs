// The tasks of 24 December with the exact parts done by the program (exact_tools.cjs), and two new tasks that were not looked at while the tools were made.
// node trial.cjs <model file> <label> <threads> <out> <list: kind:task:i,...>
const fs=require('fs'),path=require('path'),crypto=require('crypto');const SIM='../2026-12-24-gemma4-e4b-cloud/';
const lib=require(SIM+'lib.cjs'),{E,specs,T}=lib,{openModel,agent,newStats}=require(SIM+'loop.cjs'),{exact}=require('./exact_tools.cjs');
const now={model:null,asks:0};
const ask=async(goal,params)=>{now.asks++;let got=null;await agent(now.model,{goal,turns:1,record:false,ctx:{},stats:newStats(),tools:[{name:'choose',description:'Give the number of the line that matches.',params,impl:async a=>{got=a;return {result:{ok:true}}}}]});return got};
const make=T.make;
// Short steps: the runner of 22 December calls T.make itself. Its file tools come from the task, so they are wrapped there.
T.make=(E_,ask_)=>{const k=make(E_,ask_);return {...k,screen:exact([...k.screen,now.write],ask).filter(t=>t.name!=='write_file')}};
const isScreen=t=>E.screenTools.some(x=>x.name===t.name);
const wrap=f=>(run,o)=>{const s=f(run,o),kit=make(E,ask),write=s.tools.find(t=>t.name==='write_file');now.write=write;
  return {...s,tools:exact([...kit.screen,...s.tools.filter(t=>!isScreen(t))],ask).filter(t=>now.kind!=='steps'||!['read_value','tap_keys'].includes(t.name))}};
// ---- new tasks
const sum=(run,k)=>{const h=crypto.createHash('sha256').update(k+run).digest();return [2+h[0]%8,3+h[1]%90]};
const read=async(ctx,n)=>{const o=await ctx.sh('cat '+ctx.state.sandbox+'/'+n+' 2>/dev/null');return /^ERR/.test(o)?'':o};
const t4=specs.t4_multiapp,t3=specs.t3b_browser,pre=g=>g.slice(0,g.indexOf('Task: ')+6);
specs.t5_capacity=(run,o)=>{const s=t4(run,o),[mul,add]=sum(run,'t5'),re=/^capacity=(\d+); result=(-?\d+)\s*$/;return {...s,name:'t5_capacity',
  goal:ctx=>pre(s.goal(ctx))+'(1) Read the battery capacity in mAh from the page with detailed specifications, which opens from the About phone page of the Settings app. (2) Use the Calculator app to compute (capacity*'+mul+'+'+add+'), entering digits and operators one tap at a time; clear the calculator first if it shows an earlier expression. (3) Write battery.txt in the task folder as exactly: capacity=<number>; result=<calculator result> . Read battery.txt back to verify and then finish.',
  verify:async ctx=>{const f=await read(ctx,'battery.txt');return re.test(f)?{complete:true,unmet:''}:{complete:false,unmet:f?'format must be capacity=<number>; result=<number>; got '+JSON.stringify(f):'battery.txt not found'}},
  oracle:async ctx=>{const f=await read(ctx,'battery.txt'),m=f.trim().match(re),want=6500*mul+add;return {pass:!!m&&m[1]==='6500'&&Number(m[2])===want,expected:'capacity=6500; result='+want,file:f,result_seen_in_observation:ctx.receipts.some(r=>!/file/.test(r.request.op)&&JSON.stringify(r.result||{}).includes(String(want)))}}}};
// written after t5 had shown a weakness of the tools and was used to repair them
specs.t7_storage=(run,o)=>{const s=t4(run,o),[mul,add]=sum(run,'t7'),re=/^total=(\d+); result=(-?\d+)\s*$/;return {...s,name:'t7_storage',
  goal:ctx=>pre(s.goal(ctx))+'(1) Read the total storage size in GB, without the extension, from the About phone page of the Settings app. (2) Use the Calculator app to compute (total*'+mul+'+'+add+'), entering digits and operators one tap at a time; clear the calculator first if it shows an earlier expression. (3) Write storage.txt in the task folder as exactly: total=<number>; result=<calculator result> . Read storage.txt back to verify and then finish.',
  verify:async ctx=>{const f=await read(ctx,'storage.txt');return re.test(f)?{complete:true,unmet:''}:{complete:false,unmet:f?'format must be total=<number>; result=<number>; got '+JSON.stringify(f):'storage.txt not found'}},
  oracle:async ctx=>{const f=await read(ctx,'storage.txt'),m=f.trim().match(re),want=528*mul+add;return {pass:!!m&&m[1]==='528'&&Number(m[2])===want,expected:'total=528; result='+want,file:f,result_seen_in_observation:ctx.receipts.some(r=>!/file/.test(r.request.op)&&JSON.stringify(r.result||{}).includes(String(want)))}}}};
specs.t6_second=(run,o)=>{const s=t3(run,o);return {...s,name:'t6_second',
  goal:ctx=>pre(s.goal(ctx))+'open the web page https://www.iana.org/help/example-domains in the phone browser, read the first sentence of its second paragraph from the screen, and write it to page.txt in the task folder as one line: second=<first sentence of the second paragraph>. Read page.txt back to verify and then finish.',
  verify:async ctx=>{const f=await read(ctx,'page.txt');return /^second=.+/m.test(f)?{complete:true,unmet:''}:{complete:false,unmet:f?'missing second= line':'page.txt not found'}},
  oracle:async ctx=>{const f=await read(ctx,'page.txt'),want='second=We provide a web service on the example domain hosts to provide basic information on the purpose of the domain.';return {pass:f.trim()===want,expected:want,file:f}}}};
for(const n of Object.keys(specs))specs[n]=wrap(specs[n]);
const {one:run}=require(SIM+'tasks.cjs');
const one=async(kind,model,task,i,out)=>{now.model=model;now.kind=kind;now.asks=0;const s=await run(kind,model,task,i,out,{max_out:600});s.asks=now.asks;fs.writeFileSync(path.join(out,kind+'-'+task+'-'+i,'summary.json'),JSON.stringify(s,null,1));return s};
module.exports={one,specs};
if(require.main===module)(async()=>{const [file,label,threads,out,list]=process.argv.slice(2);const dir=path.join(out,label);fs.mkdirSync(dir,{recursive:true});const m=openModel(process.env.PY||'python3',file,threads,process.env.CTX||12288,path.join(dir,'model.log'));await m.up;
  for(const x of list.split(',')){const [kind,task,i]=x.split(':');if(fs.existsSync(path.join(dir,kind+'-'+task+'-'+i,'summary.json')))continue;const s=await one(kind,m,task,Number(i),dir);console.log(label,kind,task,i,s.pass?'PASS':'fail',s.end,'calls',s.calls,'s',s.s,JSON.stringify(s.file).slice(0,200))}m.stop();process.exit(0)})();
