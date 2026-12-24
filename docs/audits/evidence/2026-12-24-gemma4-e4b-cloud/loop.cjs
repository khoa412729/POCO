// The loop of AgentLoopProbe.java and the two runners (agent_run3.cjs, session.cjs) with the model behind model.py instead of the app.
const {spawn}=require('child_process'),path=require('path'),fs=require('fs'),crypto=require('crypto');const clip=(s,n)=>{s=String(s??'');return s.length<=n?s:s.slice(0,n)+'...'};
function openModel(py,file,threads,ctx,log){const p=spawn(py,[path.join(__dirname,'model.py'),file,String(threads),String(ctx),path.join(path.dirname(file),'../cache')],{stdio:['pipe','pipe',fs.openSync(log,'a')]});let buf='',n=0;const wait=new Map();let ready;const up=new Promise((r,j)=>{ready=r;p.on('exit',c=>{const e=Error('model process ended '+c);j(e);for(const w of wait.values())w({error:e.message});wait.clear()})});
  p.stdout.on('data',d=>{buf+=d;let i;while((i=buf.indexOf('\n'))>=0){const m=JSON.parse(buf.slice(0,i));buf=buf.slice(i+1);if(m.ready)ready();else{const w=wait.get(m.id);wait.delete(m.id);w&&w(m)}}});
  const call=q=>new Promise(r=>{const id=++n;wait.set(id,r);p.stdin.write(JSON.stringify({id,...q})+'\n')});
  return {up,async start(goal,tools,o={}){const conv=crypto.randomUUID();const r=await call({op:'new',conv,tools:tools.map(({name,description,params})=>({name,description,params:params||[]})),...o});if(r.error)throw Error(r.error);let next={role:'user',content:goal};
      return {send:async()=>{const r=await call({op:'send',conv,message:next});if(r.error)throw Error(r.error);return r},user(t){next={role:'user',content:t}},tool(rs){next={role:'tool',content:rs.map(([name,response])=>({type:'tool_response',name,response}))}},close:()=>call({op:'close',conv})}},stop(){p.stdin.end();setTimeout(()=>p.kill(),3000).unref()}}}
const str=a=>Object.fromEntries(Object.entries(a||{}).map(([k,v])=>[k,typeof v==='string'?v:typeof v==='object'?JSON.stringify(v):String(v)]));
const flat=o=>Object.fromEntries(Object.entries(o||{}).map(([k,v])=>[k,v&&typeof v==='object'?JSON.stringify(v):v]));
// same: end the run when one call gives one result so many times (6 for whole goals, 4 for short steps, as on the phone)
async function agent(model,{goal,tools,turns=40,same=6,verify=null,ctx,record=true,log=()=>{},opts={},stats}){
  const by=new Map(tools.map(t=>[t.name,t])),reps={},calls=[];const c=await model.start(goal,tools,opts);let end=null,text=null;stats.runs++;
  try{for(let turn=0;turn<turns&&!end;turn++){let r;try{r=await c.send()}catch(e){end='model error: '+clip(e.message,200);break}
      stats.turns++;stats.infer_ms+=r.ms;stats.prefill+=r.prefill;stats.out+=r.out;stats.max_tokens=Math.max(stats.max_tokens,r.tokens);stats.rss_mb=r.rss_mb;if(r.thought)stats.thought_chars=(stats.thought_chars||0)+r.thought.length;
      if(!r.calls.length){text=r.text;log('  (text) '+clip(r.text,300));const v=verify?await verify():{complete:true};if(record)ctx.receipts.push({request:{op:'verify_goal',args:{}},result:v});if(v.complete){end='model stopped';break}
        c.user((verify.prefix?'Original task: '+goal+'\n':'Original task: '+goal+'\n')+'Observed goal verification: '+JSON.stringify(v)+'\nContinue working on unmet requirements using tools.');continue}
      const rs=[];for(const k of r.calls){const args=str(k.args),tool=by.get(k.name);let x;try{x=tool?await tool.impl(args,ctx):{error:'Unknown tool '+k.name+'. Available: '+[...by.keys()].join(', ')}}catch(e){x={error:clip(e.message,300)}}
        const result=x&&x.result!==undefined?x.result:x;calls.push({op:k.name,args,result});if(record)ctx.receipts.push({request:{op:k.name,args},result});log((record?'  ':'   ? ')+k.name+' '+JSON.stringify(args)+' => '+clip(JSON.stringify(result),240));
        rs.push([k.name,flat(result)]);const key=k.name+JSON.stringify(args)+JSON.stringify(result);reps[key]=(reps[key]||0)+1;if(x&&x.stop){end='finished';break}if(reps[key]>=same){end='stopped: the same call returned the same result '+same+' times ('+k.name+' '+clip(JSON.stringify(args),80)+')';break}}
      c.tool(rs)}}finally{await c.close()}
  return {end:end||'turn limit',calls,text,ms:0}}
const newStats=()=>({runs:0,turns:0,infer_ms:0,prefill:0,out:0,max_tokens:0});
module.exports={openModel,agent,newStats,clip};
