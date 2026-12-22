const fs=require("node:fs"),path=require("node:path"),crypto=require("node:crypto");
const WS=require("ws");
const requestTimeoutMs=Number(process.env.POCO_TRANSPORT_TIMEOUT_SECONDS??18)*1000;
if(!Number.isFinite(requestTimeoutMs)||requestTimeoutMs<=0||requestTimeoutMs>2147483647)throw Error("Invalid transport timeout");

function capabilityTimeout(action,params) {
 if(action==="job-run")return Number(params?.budget_ms??60000)+8000;
 if(process.env.POCO_TRANSPORT_TIMEOUT_SECONDS!==undefined)return requestTimeoutMs;
 if(action==="capability" && /^apk_(install|update|reconcile|download|prepare|check|release|source_search|community_config)/.test(params?.op??""))
   return Math.max(requestTimeoutMs,600000);
 return requestTimeoutMs;
}
const commands=require("./commands.json");
const {legacy}=require("./legacy.cjs");
// Replay only a matching, explicit pre-admission rejection. Never extend the deadline.
function delivery(ws,request,active,localDeadline) {
 const payload=JSON.stringify(request);
 let delay=8, scheduled;
 function send(){
  scheduled=undefined;
  if(active() && ws.readyState===WS.OPEN && performance.now()<localDeadline) ws.send(payload);
 }
 function retry(response){
  if(response.id!==request.id || response.success!==false ||
     (response.code ? response.code!=="BUSY" : response.error!=="Busy: request not queued"))return false;
  if(scheduled)return true;
  const wait=Math.ceil(delay*(0.5+Math.random()));
  if(performance.now()+wait>=localDeadline)return false;
  scheduled=setTimeout(send,wait);
  delay=Math.min(delay*2,500);
  return true;
 }
 return {send,retry,cancel:()=>clearTimeout(scheduled)};
}
function failure(r) {
 return Object.assign(Error(r.error||"Command failed"),{status:r.status,code:r.code,data:r.data,id:r.id});
}
// One socket per session. The CLI and sequence APIs share the same framing,
// deadline, request correlation and explicit pre-admission retry semantics.
async function connect(token,port=8765) {
 if(!/^[0-9a-f]{64}$/.test(token))throw Error("Invalid token");
 const androidSocket=process.env.POCO_ANDROID_SOCKET || process.env.NOVA_ANDROID_SOCKET;
 const url=androidSocket ? "ws+unix://"+androidSocket+":/" : "ws://127.0.0.1:"+port;
 const ws=new WS(url,{headers:{Authorization:"Bearer "+token},handshakeTimeout:5000,maxPayload:2097152});
 let pending=null;
 function settle(error,value) {
  const p=pending;
  if(!p)return;
  pending=null;
  p.delivery.cancel();
  clearTimeout(p.timer);
  if(error)p.reject(error);else p.resolve(value);
 }
 const lost=()=>settle(Error("Connection lost; outcome uncertain"));
 ws.on("error",lost);ws.on("close",lost);
 await new Promise((resolve,reject)=>{
  ws.once("open",resolve);
  ws.once("error",reject);
  ws.once("close",()=>reject(Error("Closed")));
 });
 // Read-only authenticated clock sample is independent of the guest wall
 // clock. The existing wire deadline stays absolute in Android's clock.
 let serverClock=null, initialPing=null;
 if(androidSocket){
  try {
   const id=crypto.randomUUID(),start=performance.now();
   const sample=await new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>{ws.off("message",onSample);reject(Error("Clock handshake timeout"));},5000);
    function onSample(raw){
     try{const r=JSON.parse(raw);if(r.id!==id)return;
      clearTimeout(timer);ws.off("message",onSample);
      if(!r.success||!r.data?.pong)reject(Error("Clock handshake rejected"));
      else resolve(r);
     }catch(e){clearTimeout(timer);ws.off("message",onSample);reject(e)}
    }
    ws.on("message",onSample);
    ws.send(JSON.stringify({id,command:"ping",params:{}}));
   });
   initialPing={ok:true,action:"ping",status:sample.status,data:sample.data};
   if(Number.isSafeInteger(sample.data.server_time_ms))
    serverClock={time:sample.data.server_time_ms,mono:(start+performance.now())/2};
  }catch(e){ws.terminate();throw e}
 }
 ws.on("message",raw=>{
  if(!pending)return;
  try{
   const r=JSON.parse(raw);
   if(pending.delivery.retry(r))return;
   if(r.id!==pending.id)throw Error("Response ID mismatch");
   if(r.success!==true)settle(failure(r));else settle(null,r);
  }catch(e){settle(e);ws.terminate()}
 });
 async function execute(action,params) {
  if(!Object.hasOwn(commands,action))throw Error("Unsupported command");
  const [command,defaults,mode]=commands[action];
  const timeout=capabilityTimeout(action,params);
  if(action==="job-run" && (!Number.isSafeInteger(params?.budget_ms??60000)||timeout<8001||timeout>2147478000))
    throw Error("Invalid request duration");
  const end=Date.now()+timeout,localEnd=performance.now()+timeout;
  function send(command,args){
   if(ws.readyState!==WS.OPEN)throw Error("Session closed");
   if(pending)throw Error("Session request already in progress");
   const remaining=localEnd-performance.now();
   if(remaining<=0)throw Error("Request deadline elapsed before dispatch");
   const id=crypto.randomUUID();
   return new Promise((resolve,reject)=>{
    const wireEnd=serverClock?Math.ceil(serverClock.time+localEnd-serverClock.mono):end;
    const state=delivery(ws,{id,command,params:args??{},expiresAtMs:wireEnd},()=>pending?.id===id,localEnd);
    const timer=setTimeout(()=>{settle(Error("Timeout "+id+"; outcome uncertain"));ws.terminate()},remaining);
    pending={id,resolve,reject,timer,delivery:state};
    try{state.send()}catch(e){settle(e)}
   });
  }
  const r=mode==="legacy"?await legacy(action,params??{},send,end):await send(command,defaults?{...params,...defaults}:params);
  return {ok:true,action,status:r.status,data:r.data};
 }
 return {execute,initialPing,isOpen:()=>ws.readyState===WS.OPEN,close:()=>ws.terminate()};
}
async function call(action,token,port=8765,params) {
 const connection=await connect(token,port);
 try{return await connection.execute(action,params)}finally{connection.close()}
}
async function sequence(steps,token,port=8765) {
 if(!Array.isArray(steps)||!steps.length||!steps.every(s=>Object.hasOwn(commands,s.action)))throw Error("Invalid sequence");
 const connection=await connect(token,port);
 try{
  const out=[];
  for(const step of steps) {
   const t=performance.now();
   try{
    const result=await connection.execute(step.action,step.params);
    out.push({...result,ms:Math.round(performance.now()-t)});
   }catch(e){out.push({action:step.action,ok:false,reason:e.message,status:e.status,code:e.code,data:e.data});break}
  }
  return out;
 }finally{connection.close()}
}
function identity(){return fs.readFileSync(path.join(__dirname,"droidpilot.token"),"utf8").trim()}
module.exports={call,sequence,connect,identity};
if(require.main===module){
 (async()=>{
  const token=identity(),action=process.argv[2];
  return action==="--ping-batch"?sequence(Array.from({length:20},()=>({action:"ping"})),token):
    call(action,token,8765,process.argv[3]?JSON.parse(process.argv[3]):undefined);
 })().then(r=>console.log(JSON.stringify(r))).catch(e=>{
  console.error(e.status?JSON.stringify({ok:false,status:e.status,code:e.code,error:e.message,data:e.data}):e.message);
  process.exitCode=1;
 });
}
