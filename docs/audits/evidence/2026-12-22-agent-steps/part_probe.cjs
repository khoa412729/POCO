// node steps/part_probe.cjs <out.json> [rounds]   (from claude-s2 on the phone). Which part of a screen line is the value? Short questions to Nano only:
// no app is opened, no screen is read; the lines and steps are written here. Case "version" is the recorded failure of run s3; the others
// have another right answer (a later part, the whole line), so a method that always takes the first number does not pass.
//  now    the question of run s3: the line, the step being done, the parts
//  later  the same question with the later steps of the plan, so the model sees what the value is for
//  fill   the whole line is kept; the step that uses it is rewritten with it (the FILL question of the runner)
//  use    the whole line is kept; the step that uses it asks which part belongs in it
const fs=require('fs'),path=require('path');const T=require('./step_tools.cjs');
const about='from the About phone page of the Settings app.',file=(f,t)=>'Write '+f+' in the task folder as exactly: '+t+' .';
const cases=i=>[
  {id:'version',line:'16 BP2A.250605.031.A3',what:'Phiên bản Android',read:'Read the Android version number '+about,uses:['Use the Calculator app to compute (version*'+(21-3*i)+'+'+(11-i)+'), entering digits and operators one tap at a time; clear the calculator first if it shows an earlier expression.',file('result.txt','version=<version>; result=<calculator result>')],want:'16'},
  {id:'build',line:'16 BP2A.250605.031.A3',what:'Số hiệu bản dựng',read:'Read the Android build number '+about,uses:[file('build.txt','build=<build number>')],want:'BP2A.250605.031.A3'},
  {id:'battery',line:(85-i)+' % đang sạc',what:'mức pin',read:'Read the battery level from the Battery page of the Settings app.',uses:['Use the Calculator app to compute (100-level).',file('level.txt','level=<level>')],want:String(85-i)},
  {id:'device',line:'X8 Pro',what:'Tên thiết bị',read:'Read the device name '+about,uses:[file('device.txt','device=<device name>')],want:'X8 Pro'},
  {id:'date',line:(22+i)+' tháng 12 2026',what:'Ngày',read:'Read the full date from the Clock app.',uses:[file('date.txt','date=<date as shown>')],want:(22+i)+' tháng 12 2026'},
  {id:'chip',line:'Dimensity 8500 Ultra',what:'Bộ xử lý',read:'Read the processor name '+about,uses:[file('chip.txt','chip=<processor name>')],want:'Dimensity 8500 Ultra'}];
const parts=l=>l.split(' '),list=l=>parts(l).map((x,i)=>'#'+i+' '+x).join('\n')+'\n#'+parts(l).length+' (the whole line)\n';const LINE=[{name:'line',description:'Line number of the part',required:true}];
const pick=(a,l)=>{const n=a?T.lineNo(a.line):null;return n===null?null:parts(l)[n]||(n===parts(l).length?l:null)};
const METHODS={
  now:c=>[{goal:'A phone screen shows this line: '+c.line+'\nThe step being done: '+c.read+'\nThe value needed is: '+c.what+'\nThe line has these parts:\n'+list(c.line)+'Which one is the value needed, without anything else? Call choose with its line number.'}],
  later:c=>[{goal:'A phone screen shows this line: '+c.line+'\nThe step being done: '+c.read+'\nThe value needed is: '+c.what+'\nIt will be used in these later steps:\n'+c.uses.map(u=>'- '+u).join('\n')+'\nThe line has these parts:\n'+list(c.line)+'Which one is the value that fits the later steps, without anything else? Call choose with its line number.'}],
  fill:c=>c.uses.map(u=>({goal:T.fillGoal(u,{[c.what]:c.line}),params:T.FILL,tool:T.fillTool,score:a=>{const s=T.filled(a,u,{[c.what]:c.want});return s!==u&&s.includes(c.want)&&(c.want===c.line||!parts(c.line).some(p=>p!==c.want&&p.length>1&&s.includes(p)))},show:a=>(a||{}).step})),
  use:c=>c.uses.map(u=>({goal:'A step of a phone task: '+u+'\nIt needs this value: '+c.what+'. It was read from a phone screen, which showed this line: '+c.line+'\nThe line has these parts:\n'+list(c.line)+'Which one belongs in the step, without anything else? Call choose with its line number.'}))};
async function probe({ask,rounds,log,methods=Object.keys(METHODS)}){const rows=[];
  for(let i=0;i<rounds;i++)for(const c of cases(i))for(const m of methods)for(const [k,q] of METHODS[m](c).entries()){if(c.id!=='version'&&i>1)continue;
    const t=Date.now(),a=await ask(q.goal,q.params||LINE,q.tool);const got=q.show?q.show(a):pick(a,c.line),ok=q.score?!!q.score(a):got===c.want;rows.push({method:m,case:c.id,round:i,use:k,ok,got:got??null,ms:Date.now()-t});log(m+' '+c.id+' '+i+'.'+k+' '+(ok?'ok':'WRONG')+' '+JSON.stringify(got??a))}
  const by={};for(const r of rows){const b=by[r.method]=by[r.method]||{};for(const k of [r.case,'all']){const x=b[k]=b[k]||[0,0];x[1]++;x[0]+=r.ok}}return {rows,by}}
module.exports={probe,cases,METHODS,pick};
if(require.main===module)(async()=>{const [out,rounds]=process.argv.slice(2);const here=process.env.S2||process.cwd();const {makeCtx}=require(path.join(here,'agent_run2.cjs')),session=require('./session.cjs');
  const dir=out.replace(/\.json$/,'');fs.mkdirSync(dir,{recursive:true});const ctx=makeCtx('partprobe',dir);ctx.opts={};const log=s=>console.log(new Date(Date.now()+7*3600e3).toISOString().slice(11,19)+' '+s);let S;
  try{S=session(ctx,{research:await ctx.display('1080x1920/320'),log:()=>{}});await S.stop();const r=await probe({ask:S.ask,rounds:Number(rounds||4),log});const st=await S.finish();fs.writeFileSync(out,JSON.stringify({...r,stats:st}));log('RESULT '+JSON.stringify(r.by)+' '+JSON.stringify(st))}
  catch(e){log('ERROR '+String(e.stack||e).slice(0,500))}
  finally{if(S)await S.stop();for(const w of ctx.workers.reverse()){try{w.stdin.end()}catch{}await new Promise(r=>setTimeout(r,600));if(w.exitCode===null)w.kill()}process.exit(0)}})();
