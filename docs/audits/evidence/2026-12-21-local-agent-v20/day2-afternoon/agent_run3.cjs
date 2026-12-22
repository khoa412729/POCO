// POCO research runner for the data-driven AgentLoopProbe (v20). Android-native Node.js; no Debian/ADB in the loop.
// agent_run2 (21 Dec, 23:25 ICT): same loop as agent_run.cjs with two speed changes. (1) One shell call per poll instead of three, and
// logcat read only from this run's start (-T), which also stops earlier runs' TURN lines leaking into model.log. (2) A run whose
// same call returns the same result --stuck N times (default 6, 0 = off) is ended as a failure; this is an experiment budget like
// max_turns, not a runtime guard.
// Usage: node agent_run.cjs <spec.cjs> [--seed N] [--tag label] [--respawn N]
// A spec exports a factory (run,opts)=>({name, goal, system?, options?, tools:[{name,description,params,impl}], setup?, verify?, oracle?})
const fs=require('fs'),path=require('path'),crypto=require('crypto'),{spawn,execFile}=require('child_process'),{promisify}=require('util');
const ex=promisify(execFile);
const terminal=path.join(path.dirname(process.env.POCO),'poco-terminal.cjs'), PKG='local.poco.research', ACT='.AgentLoopProbe';
const sleep=ms=>new Promise(r=>setTimeout(r,ms)), quote=s=>"'"+String(s).replace(/'/g,"'\\''")+"'", sha=b=>crypto.createHash('sha256').update(b).digest('hex');
const clip=(s,n)=>{s=String(s??'');return s.length<=n?s:s.slice(0,n)+'...'};

function makeCtx(run,dir){
  const ctx={run,dir,receipts:[],samples:[],workers:[],state:{},displays:{},t0:Date.now(),
    save(n,o){fs.writeFileSync(path.join(dir,n),typeof o==='string'?o:JSON.stringify(o,null,2))},
    async sh(cmd,to=25000){try{return (await ex('node',[terminal,'-T','-c',cmd],{timeout:to,maxBuffer:16*1024*1024})).stdout.trim()}catch(e){return 'ERR '+String(e.stderr||e.message).slice(0,500)}},
    async android(op,a){const r=await ex('node',[process.env.POCO,'android',op,JSON.stringify(a)],{timeout:30000,maxBuffer:16*1024*1024});return JSON.parse(r.stdout)},
    cap(op,a={}){return ctx.android('capability',{op,...a})},
    async display(geom){const apk=(await ctx.sh('pm path com.mobilemcp.pro')).split('\n')[0].replace(/^package:/,'');const cmd='CLASSPATH='+quote(apk)+' app_process /system/bin com.mobilemcp.pro.shell.SecondaryDisplayMain '+quote(apk)+' '+geom;
      const w=spawn('node',[terminal,'-T','-c',cmd],{stdio:['pipe','pipe','pipe']});ctx.workers.push(w);
      return await new Promise((resolve,reject)=>{let buf='',err='';const t=setTimeout(()=>reject(Error('display timeout '+buf+' '+err)),25000);w.stderr.on('data',d=>err+=d);w.stdout.on('data',d=>{buf+=d;const m=buf.match(/DISPLAY_ID=(\d+)/);if(m){clearTimeout(t);resolve(Number(m[1]))}});w.on('exit',c=>{clearTimeout(t);reject(Error('display exited '+c+' '+buf+' '+err))});w.on('error',reject)})},
    async physical(){const s=await ctx.sh("dumpsys activity activities | grep -E '^Display #|topResumedActivity='");return s.split('\n').filter(Boolean).slice(0,3).join('\n')},
  };
  return ctx;
}
async function pushTask(ctx,task){
  const data=Buffer.from(JSON.stringify(task)).toString('base64'),dest='files/task_'+ctx.run+'.json';
  await ctx.sh('run-as '+PKG+' sh -c '+quote(': > '+dest+'.b64'));
  for(let i=0;i<data.length;i+=24000){await ctx.sh('run-as '+PKG+' sh -c '+quote('printf %s '+quote(data.slice(i,i+24000))+' >> '+dest+'.b64'))}
  const out=await ctx.sh('run-as '+PKG+' sh -c '+quote('base64 -d '+dest+'.b64 > '+dest+' && rm '+dest+'.b64 && wc -c '+dest));
  if(!/\d+ /.test(out))throw Error('push task failed: '+out);return out}

async function runTask(specOrFactory,opts={}){
  const run=opts.run||crypto.randomUUID().replace(/-/g,'');const spec=typeof specOrFactory==='function'?specOrFactory(run,opts):specOrFactory;const dir=path.join(opts.outRoot||__dirname,(opts.tag?opts.tag+'-':'')+run);fs.mkdirSync(dir,{recursive:true});
  const ctx=makeCtx(run,dir);ctx.spec=spec;ctx.opts=opts;
  const tools=new Map(spec.tools.map(t=>[t.name,t]));let failure=null,modelDone=false,logs='',researchDisplay=null,initial=null,final=null,seen=new Set(),next=0,resumeCount=0;
  const decl=spec.tools.map(t=>({name:t.name,description:t.description,params:t.params||[]}));
  const task={run,goal:'',system:spec.system||'',tools:decl,max_turns:spec.max_turns||40,verify_on_stop:spec.verify_on_stop!==false,...(spec.options||{}),...(opts.options||{})};
  try{
    const logT=(await ctx.sh('date +%m-%d\\ %H:%M:%S.000')).trim();
    initial={physical:await ctx.physical(),displays:await ctx.sh('cmd display get-displays -i'),connectivity:await ctx.cap('connectivity'),device:await ctx.cap('device')};ctx.save('initial.json',initial);
    console.log('run='+run+' dir='+dir);
    if(spec.setup)await spec.setup(ctx);
    task.goal=typeof spec.goal==='function'?spec.goal(ctx):spec.goal;ctx.save('task.json',task);
    console.log('task pushed: '+await pushTask(ctx,task));
    researchDisplay=await ctx.display('1080x1920/320');console.log('research display='+researchDisplay);
    const startActivity=()=>ctx.sh('am start -W --display '+researchDisplay+' -n '+PKG+'/'+ACT+' --es run '+run);
    await startActivity();
    const pidOf=async()=>(await ctx.sh('pidof '+PKG)).split(/\s+/)[0];
    const list0=(await ctx.sh('run-as '+PKG+' ls files')).split(/\s+/);for(const f of list0)if(/^req20_/.test(f))seen.add(f);
    const deadline=Date.now()+(spec.timeout_ms||900000);let lastLog='';const stuckN=opts.stuck===undefined?6:opts.stuck,reps={};let stuck=null;
    while(Date.now()<deadline){
      const raw=await ctx.sh('run-as '+PKG+' ls files; echo @@@; pidof '+PKG+'; echo @@@; logcat -d -T '+quote(logT)+' -s POCO_AGENT20:I');const parts=raw.split('@@@');
      const poll={pid:(parts[1]||'').trim().split(/\s+/)[0]||'',logs:(parts[2]||'').trim()};const list=(parts[0]||'').split(/\s+/);
      for(const f of list){if(!/^req20_[a-f0-9-]{36}\.json$/.test(f)||seen.has(f))continue;seen.add(f);let req;try{req=JSON.parse(await ctx.sh('run-as '+PKG+' cat files/'+f))}catch{continue}if(req.run!==run)continue;
        const t=Date.now();let result,detail={};
        try{if(req.op==='verify_goal'){result=spec.verify?await spec.verify(ctx):{complete:true,note:'no verifier'}}
            else{const tool=tools.get(req.op);if(!tool){result={error:'Unknown tool '+req.op+'. Available: '+[...tools.keys()].join(', ')}}else{const r=await tool.impl(req.args||{},ctx);result=r&&r.result!==undefined?r.result:r;detail=r&&r.detail||{}}}}
        catch(e){result={error:clip(e.stderr||e.message,400)}}
        ctx.receipts.push({request:req,result,detail,ms:Date.now()-t});const rk=req.op+' '+JSON.stringify(req.args||{})+' => '+JSON.stringify(result);reps[rk]=(reps[rk]||0)+1;if(stuckN>0&&reps[rk]>=stuckN&&!stuck)stuck=req.op+' '+clip(JSON.stringify(req.args||{}),80);if(process.env.REPEAT_NOTE==='1'&&reps[rk]>1&&result&&typeof result==='object'&&req.op!=='verify_goal'){result={note:'This is call number '+reps[rk]+' with exactly the same arguments and the same result. Repeating it changes nothing. Do something different.',...result};ctx.receipts[ctx.receipts.length-1].result=result}ctx.save('receipts.json',ctx.receipts);console.log(ctx.receipts.length+' '+req.op+' '+clip(JSON.stringify(req.args),100)+' => '+clip(JSON.stringify(result),240));
        const dest='files/'+f.replace(/^req/,'res'),tmp=dest+'.tmp',data=Buffer.from(JSON.stringify(result)).toString('base64');
        await ctx.sh('run-as '+PKG+' sh -c '+quote('echo '+quote(data)+' | base64 -d > '+tmp+' && mv '+tmp+' '+dest));
      }
      const pid=poll.pid;logs=poll.logs;if(logs!==lastLog){fs.writeFileSync(path.join(dir,'model.log'),logs);lastLog=logs}
      if(Date.now()>=next){const dv=await ctx.cap('device');ctx.samples.push({elapsed_s:(Date.now()-ctx.t0)/1000,available_ram_bytes:dv.available_ram_bytes,interactive:dv.interactive,locked:dv.locked,battery:dv.battery_level,network:dv.network&&dv.network.transports,pid:pid||null});ctx.save('resources.json',ctx.samples);next=Date.now()+(spec.sample_ms||15000)}
      if(logs.includes('ALL_DONE '+run)){modelDone=true;break}
      if(stuck){failure='stopped: the same call returned the same result '+stuckN+' times ('+stuck+')';console.log(failure);await ctx.sh('am force-stop '+PKG);break}
      if(!pid&&Date.now()-ctx.t0>20000&&opts.respawn&&resumeCount<opts.respawn){
        resumeCount++;console.log('process gone; resuming from checkpoint #'+resumeCount);
        task.resume=true;delete task.kill_after_turn;await pushTask(ctx,task);await startActivity();await sleep(1500);continue}
      await sleep(350);
    }
  }catch(e){failure=String(e.stack||e);console.log('ERROR '+failure)}
  finally{
    try{final=await ctx.physical()}catch{}
    let oracle=null;try{if(spec.oracle)oracle=await spec.oracle(ctx)}catch(e){oracle={error:String(e.message||e)}}
    const turns=(logs.match(/TURN \{.*\}/g)||[]).map(l=>{try{return JSON.parse(l.slice(5))}catch{return null}}).filter(Boolean);
    const summary={run,spec:spec.name,tag:opts.tag||null,backend:'Android native Node.js + Embedded Shell Binder + Android Runtime; research APK AgentLoopProbe v20; runner agent_run3 repeat_note='+(process.env.REPEAT_NOTE||0)+'; no Debian or ADB',initial_physical:initial&&initial.physical,final_physical:final,modelDone,failure,receipts:ctx.receipts.length,sequence:ctx.receipts.map(x=>x.request.op),errors:ctx.receipts.filter(x=>x.result&&x.result.error).length,elapsed_s:(Date.now()-ctx.t0)/1000,model_turns:turns.length,inference_ms_sum:turns.reduce((a,t)=>a+(t.inference_ms||0),0),prompt_tokens_sum:turns.reduce((a,t)=>a+(t.prompt_tokens||0),0),output_tokens_sum:turns.reduce((a,t)=>a+(t.output_tokens||0),0),resumed:resumeCount,oracle,final_text:(logs.match(/FINAL=([^\n]*)/)||[])[1]||null,state:ctx.state};
    ctx.save('summary.json',summary);ctx.save('model.log',logs);console.log('SUMMARY '+JSON.stringify(summary).slice(0,1500));
    for(const w of ctx.workers.reverse()){try{w.stdin.end()}catch{}await sleep(600);if(w.exitCode===null)w.kill()}
    try{const d=await ctx.sh('cmd display get-displays -i');ctx.save('cleanup.json',{displays:d});console.log('cleanup '+d.replace(/\s+/g,' '))}catch(e){console.log('cleanup '+e.message)}
    return {summary,ctx}
  }
}
module.exports={runTask,makeCtx,clip,sleep,quote,sha};
if(require.main===module){
  const specPath=path.resolve(process.argv[2]);const spec=require(specPath);const arg=n=>{const i=process.argv.indexOf('--'+n);return i>0?process.argv[i+1]:undefined};
  const options={};if(arg('seed')!==undefined)options.seed=Number(arg('seed'));if(arg('temperature')!==undefined)options.temperature=Number(arg('temperature'));if(arg('model-pref'))options.model_pref=arg('model-pref');
  const pick=arg('task');const factory=pick?spec[pick]:spec;
  runTask(factory,{tag:arg('tag'),options,respawn:Number(arg('respawn')||0),stuck:arg('stuck')!==undefined?Number(arg('stuck')):undefined,outRoot:arg('out')?path.resolve(arg('out')):undefined}).then(()=>process.exit(0)).catch(e=>{console.error(e);process.exit(1)});
}
