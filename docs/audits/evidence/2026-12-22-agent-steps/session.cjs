// One phone session for many short model runs: the same research app and the same hidden displays, a new prompt for every run.
// model() runs a goal with tools until the model stops, a tool says stop, or a limit is reached. ask() puts one short question while a
// model() run is waiting for its tool; it uses a second run of the same app, so no new APK is needed. Same req20_/res20_ files as agent_run2.
const crypto=require('crypto');const PKG='local.poco.research',ACT='.AgentLoopProbe';const quote=s=>"'"+String(s).replace(/'/g,"'\\''")+"'";const nap=ms=>new Promise(r=>setTimeout(r,ms));
const FLAGS='0x18800000'; // new task, always a new one, not in Recents: a plain start reopens an old task of the app with its old run
module.exports=function session(ctx,{research,log=()=>{}}){
  const seen=new Set();let first=null;const stats={runs:0,turns:0,infer_ms:0};
  const as=c=>ctx.sh('run-as '+PKG+' '+c);
  async function push(id,task){const data=Buffer.from(JSON.stringify(task)).toString('base64'),dest='files/task_'+id+'.json';let cmd='run-as '+PKG+' sh -c '+quote(': > '+dest+'.b64');
    for(let i=0;i<data.length;i+=24000)cmd+=' && run-as '+PKG+' sh -c '+quote('printf %s '+data.slice(i,i+24000)+' >> '+dest+'.b64');
    const o=await ctx.sh(cmd+' && run-as '+PKG+' sh -c '+quote('base64 -d '+dest+'.b64 > '+dest+' && rm '+dest+'.b64 && wc -c '+dest));if(!/\d+ /.test(o))throw Error('push task failed: '+o)}
  const reply=(f,o)=>{const d='files/'+f.replace(/^req/,'res');return as('sh -c '+quote('echo '+Buffer.from(JSON.stringify(o)).toString('base64')+' | base64 -d > '+d+'.tmp && mv '+d+'.tmp '+d))};
  async function stop(){await ctx.sh('am force-stop '+PKG+"; for i in $(dumpsys activity recents | grep -oE 'Task\\{[0-9a-f]+ #[0-9]+ type=standard A=[0-9]+:"+PKG+"' | grep -oE '#[0-9]+' | tr -d '#' | sort -u); do am stack remove $i; done")}
  async function model({goal,tools,turns=25,same=4,timeout=300000,nested=false,onStop=null,options={}}){
    const id=crypto.randomUUID().replace(/-/g,''),byName=new Map(tools.map(t=>[t.name,t])),calls=[],reps={};const t0=Date.now();stats.runs++;
    const since=(await ctx.sh('date +%m-%d\\ %H:%M:%S.000')).trim();if(!first){first=since;for(const f of (await as('ls files')).split(/\s+/))seen.add(f)} // thousands of files of earlier runs lie there
    
    await push(id,{run:id,goal,system:'',tools:tools.map(({name,description,params})=>({name,description,params:params||[]})),max_turns:turns,turn_timeout_s:nested?20:30,verify_on_stop:!!onStop,...options});
    await ctx.sh('am start -W -f '+FLAGS+' --display '+research+' -n '+PKG+'/'+ACT+' --es run '+id);
    let end=null,logs='';
    while(!end){if(Date.now()-t0>timeout){end='timeout';break}
      const [ls,pid,lg]=(await ctx.sh('run-as '+PKG+' ls files; echo @@@; pidof '+PKG+'; echo @@@; logcat -d -T '+quote(since)+' -s POCO_AGENT20:I')).split('@@@');logs=lg||'';
      for(const f of String(ls).split(/\s+/)){if(!/^req20_[a-f0-9-]{36}\.json$/.test(f)||seen.has(f))continue;seen.add(f);let q;try{q=JSON.parse(await as('cat files/'+f))}catch{continue}if(q.run!==id)continue;
        if(q.op==='verify_goal'){const v=onStop?onStop():{complete:true};log('  (model stopped) '+JSON.stringify(v).slice(0,60));await reply(f,v);continue}
        const t=Date.now(),tool=byName.get(q.op);let r;try{r=tool?await tool.impl(q.args||{},ctx):{error:'Unknown tool '+q.op+'. Available: '+[...byName.keys()].join(', ')}}catch(e){r={error:String(e.message||e).slice(0,300)}}
        const result=r&&r.result!==undefined?r.result:r;calls.push({op:q.op,args:q.args||{},result});if(!nested){ctx.receipts.push({request:q,result,detail:r&&r.detail||{},ms:Date.now()-t});ctx.save('receipts.json',ctx.receipts)}
        log((nested?'   ? ':'  ')+q.op+' '+JSON.stringify(q.args||{})+' => '+JSON.stringify(result).slice(0,260));
        const k=q.op+JSON.stringify(q.args)+JSON.stringify(result);reps[k]=(reps[k]||0)+1;
        if(r&&r.stop){end='finished';break}if(reps[k]>=same){end='the same call returned the same result '+same+' times: '+q.op+' '+JSON.stringify(q.args).slice(0,80);break}
        await reply(f,result)}
      if(end)break;if(logs.includes('ALL_DONE '+id))end='model stopped';else if(!String(pid).trim()&&Date.now()-t0>15000)end='the app is gone';else await nap(250)}
    const own=[];let on=false;for(const l of logs.split('\n')){if(l.includes('INIT {'))on=l.includes(id);if(on||l.includes(id))own.push(l)}
    if(end==='model stopped'){const e=own.join('\n').match(/ ERROR=(.*)/);if(e)end=/TimeoutException/.test(e[1])?'stalled':'model error: '+e[1].slice(0,160)}
    const text=(own.join('\n').match(/ FINAL=(.*?) total_ms=/)||[])[1]||null;
    if(!nested)await stop();return {id,end,calls,text,ms:Date.now()-t0}}
  // One short question. Returns the arguments of the answer, or {text} when the model answered in prose.
  async function ask(goal,params,{name='choose',description='Give the number of the line that matches.'}={}){let got=null;const r=await model({goal,turns:1,nested:true,timeout:45000,tools:[{name,description,params,impl:async a=>{got=a;return {result:{ok:true}}}}]});return got||(r.text?{text:r.text}:null)}
  async function finish(){const logs=first?await ctx.sh('logcat -d -T '+quote(first)+' -s POCO_AGENT20:I'):'';ctx.save('model.log',logs);for(const m of String(logs).matchAll(/TURN (\{.*\})/g)){try{const t=JSON.parse(m[1]);stats.turns++;stats.infer_ms+=t.inference_ms||0}catch{}}return stats}
  return {model,ask,stop,finish}};
