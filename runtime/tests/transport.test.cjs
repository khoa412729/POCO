const test=require("node:test");
const assert=require("node:assert/strict");
const fs=require("node:fs"),path=require("node:path");
const WS=require("ws");
const {call,connect,sequence}=require("../poco-android.cjs");
const aliases=require("../commands.json");
const {legacy}=require("../legacy.cjs");
const token="0".repeat(64);
async function server(t,respond) {
 const wss=new WS.Server({host:"127.0.0.1",port:0});
 const sent=[];
 wss.on("connection",ws=>ws.on("message",data=>{
  const req=JSON.parse(data);
  sent.push(req);
  const response=respond(req,sent.length);
  if(response)ws.send(JSON.stringify({id:req.id,...response}));
  else ws.close();
 }));
 await new Promise(resolve=>wss.once("listening",resolve));
 t.after(()=>wss.close());
 return {sent,port:wss.address().port};
}
test("single, batch and persistent callers share framing and retry only pre-admission busy", async t=>{
 for(const mode of ["call","sequence","session"]) {
  const {sent,port}=await server(t,(req,n)=>n===1?
   {success:false,error:"Busy: request not queued"}:{success:true,status:"COMPLETED",data:{pong:true}});
  let result;
  if(mode==="call")result=await call("ping",token,port);
  if(mode==="sequence")[result]=await sequence([{action:"ping"}],token,port);
  if(mode==="session"){
   const s=await connect(token,port);
   try{result=await s.execute("ping",null)}finally{s.close()}
  }
  assert.equal(result.data.pong,true);
  assert.deepEqual(sent[0].params,{});
  assert.equal(sent.length,2);
  assert.deepEqual(sent[0],sent[1]);
 }
});
test("a closed connection, uncertain effect or mismatched response is never retried",async t=>{
 for(const failure of [null,{success:false,error:"uncertain"},{success:true,id:"wrong"}]){
  const {sent,port}=await server(t,()=>failure);
  await assert.rejects(call("act",token,port,{}));
  assert.equal(sent.length,1);
 }
});
test("every wire name exists in the native router",()=>{
 const source=process.env.POCO_SOURCE_ROOT || process.env.NOVA_SOURCE_ROOT || path.resolve(__dirname,"../..");
 const dir=path.resolve(source,"app/src/main/kotlin/com/mobilemcp/pro/service");
 const router=fs.readFileSync(path.join(dir,"UniversalExecutionCore.kt"),"utf8");
 const cases=router.slice(router.indexOf("when(r.command)"),router.indexOf("else -> fail(\"Unknown command"));
 for(const [alias,[command]] of Object.entries(aliases))assert.ok(cases.includes('"'+command+'"'),alias);
});
test("paged find uses original ids and supplies legacy bounds", async()=>{
 const send=async(command,p)=>{
  assert.equal(command,"ui_observe");
  if(p.page_snapshot)assert.equal(p.page_offset,1);
  return {data:{package:"test.app",snapshot:"s",page_offset:p.page_offset??0,has_more:!p.page_snapshot,next_offset:1,
   nodes:[{id:p.page_snapshot?"two":"one",bounds:[5,6,7,8],text:p.page_snapshot?"Việt":"Next"}]}};
 };
 const {data}=await legacy("find",{text:"Việt"},send,Date.now()+1000);
 assert.equal(data.count,1);
 assert.equal(data.elements[0].id,"two");
 assert.equal(data.elements[0].bounds.right,7);
});
test("legacy action with supplied snapshot never reobserves or silently changes targets",async()=>{
 const send=async(command,p)=>{
  assert.equal(command,"ui_act");assert.equal(p.action,"click");
  assert.equal(p.node,"n1");assert.equal(p.snapshot,"old");assert.equal(p.effect,"navigate");
  throw Error("Node changed");
 };
 await assert.rejects(legacy("click",{snapshot:"old",node:"n1"},send,Date.now()+500),/Node changed/);
});
test("an incomplete text edit cannot clear a field",async()=>{
 let called=false;
 await assert.rejects(legacy("set-text",{snapshot:"s",node:"n"},async()=>{called=true},Date.now()+500),/Text required/);
 assert.equal(called,false);
});
test("page gaps do not produce partial search results",async()=>{
 const send=async(c,p)=>({data:{package:"a",snapshot:"s",nodes:[{id:"x"}],
  has_more:!p.page_snapshot,next_offset:1,page_offset:p.page_snapshot?2:0}});
 await assert.rejects(legacy("find",{text:"x"},send,Date.now()+500),/page changed/);
});

test("persistent transport replaces a lost socket only for the next request",async t=>{
 const {serve}=require("../ui_session.cjs");
 const {sent,port}=await server(t,(req,n)=>n===1?null:{success:true,data:{pong:true}});
 const results=[];
 await serve(['{"action":"act"}','{"action":"ping"}'],r=>results.push(r),()=>connect(token,port));
 assert.deepEqual(sent.map(r=>r.command),["ui_act","ping"]);
 assert.match(results[0].error,/outcome uncertain/);
 assert.equal(results[1].data.pong,true);
});

test("connection refusal and authorization are classified without dispatch",async()=>{
 const {serve}=require("../ui_session.cjs");
 const results=[];
 let n=0;
 await serve(['{"action":"act"}','{"action":"act"}'],r=>results.push(r),async()=>{
  if(++n===1)throw Object.assign(Error("unavailable"),{code:"ECONNREFUSED"});
  throw Error("Unexpected server response: 403");
 });
 assert.equal(n,2);
 assert.equal(results[0].error,"Session handshake transient; no dispatch");
 assert.equal(results[1].error,"Session authorization rejected; no retry");
});

test("a failure carries its short code through every caller",async t=>{
 const {serve}=require("../ui_session.cjs");
 const refused={success:false,status:"FAILED",code:"INVALID_ARGUMENT",error:"Invalid argument: package",data:{argument:"package"}};
 const {port}=await server(t,()=>refused);
 await assert.rejects(call("act",token,port,{}),{code:"INVALID_ARGUMENT",status:"FAILED",message:"Invalid argument: package"});
 const [step]=await sequence([{action:"act"}],token,port);
 assert.equal(step.code,"INVALID_ARGUMENT");
 assert.equal(step.data.argument,"package");
 const results=[];
 await serve(['{"action":"act"}'],r=>results.push(r),()=>connect(token,port));
 assert.equal(results[0].code,"INVALID_ARGUMENT");
 assert.equal(results[0].error,"Invalid argument: package");
});

test("a busy answer is recognized by its code, whatever the sentence says",async t=>{
 const {sent,port}=await server(t,(req,n)=>n===1?
  {success:false,code:"BUSY",error:"Đang bận"}:{success:true,status:"COMPLETED",data:{pong:true}});
 assert.equal((await call("ping",token,port)).data.pong,true);
 assert.equal(sent.length,2);
});

test("legacy actions follow codes and still accept an older app's sentences",async()=>{
 const rejected=[Object.assign(Error("moved"),{code:"NODE_CHANGED"}),Error("Node changed")];
 for(const error of rejected){
  let acts=0;
  const send=async command=>{
   if(command==="ui_act"){if(++acts===1)throw error;return {status:"DISPATCHED",data:{performed:"click"}};}
   return {data:{package:"test.app",window:1,snapshot:"s"+acts,geometry:{display_id:4},
    nodes:[{id:"n"+acts,text:"Next",clickable:true,enabled:true}]}};
  };
  await legacy("click",{text:"Next"},send,Date.now()+1000);
  assert.equal(acts,2);
 }
 for(const error of [Object.assign(Error("none"),{code:"DISPLAY_UNAVAILABLE"}),Error("No isolated display session")]){
  let opened=0,seen=0;
  const send=async command=>{
   if(command==="ui_open"){opened++;return {data:{display_id:4}};}
   if(!seen++)throw error;
   return {data:{package:"test.app",window:1,snapshot:"s",geometry:{display_id:4},nodes:[{id:"n",text:"Next",bounds:[1,2,3,4]}]}};
  };
  const {data}=await legacy("find",{package:"test.app",text:"Next"},send,Date.now()+1000);
  assert.equal(opened,1);assert.equal(data.count,1);
 }
});

async function launcher(t,answer,args){
 const {execFile}=require("node:child_process");
 const dir=fs.mkdtempSync(path.join(require("node:os").tmpdir(),"poco-launcher-"));
 t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
 fs.mkdirSync(path.join(dir,"compute"));
 fs.copyFileSync(path.resolve(__dirname,"../../embedded/poco.cjs"),path.join(dir,"poco.cjs"));
 fs.writeFileSync(path.join(dir,"poco-android.cjs"),`
  exports.identity=()=>"";
  exports.call=async(command,token,port,p)=>{
   if(p.action==="status")return {data:{terminal:{resume:true}}};
   const r=${JSON.stringify(answer)};
   if(r.code)throw Object.assign(Error(r.error),r);
   return r;
  };`);
 fs.writeFileSync(path.join(dir,"compute/compute.cjs"),
  `exports.perform=async(p,stream,wake)=>{process.stdout.write("woke "+await wake());return {exit_code:0}};`);
 return new Promise(resolve=>execFile(process.execPath,[path.join(dir,"poco.cjs"),...args],
  (error,stdout)=>resolve({code:error?.code??0,stdout})));
}
test("a refused start does not break the command that would have woken Debian",async t=>{
 const wake=async answer=>(await launcher(t,answer,["exec","id"])).stdout;
 assert.equal(await wake({status:"PENDING",data:{launch:"background_requested"}}),"woke true");
 assert.equal(await wake({code:"VM_STATE_UNKNOWN",status:"FAILED",error:"x",data:{launch:"vm_state_unknown"}}),"woke false");
});
test("the launcher prints why the app refused",async t=>{
 const r=await launcher(t,{code:"ADB_NOT_CONNECTED",status:"FAILED",error:"ADB is not connected",data:{connected:false}},["android","capability",'{"op":"adb_connect"}']);
 assert.equal(r.code,1);
 const reply=JSON.parse(r.stdout);
 assert.equal(reply.error,"ADB_NOT_CONNECTED");
 assert.equal(reply.message,"ADB is not connected");
 assert.equal(reply.status,"FAILED");
 assert.equal(reply.data.connected,false);
});

test("a rejected action leaves an open socket usable",async t=>{
 const {serve}=require("../ui_session.cjs");
 const {sent,port}=await server(t,(req,n)=>n===1?
  {success:false,error:"Requested window unavailable"}:{success:true,data:{pong:true}});
 let opened=0;
 const results=[];
 await serve(['{"action":"observe"}','{"action":"ping"}'],r=>results.push(r),()=>{
  opened++;return connect(token,port);
 });
 assert.equal(opened,1);
 assert.equal(sent.length,2);
 assert.equal(results[0].ok,false);
 assert.equal(results[1].data.pong,true);
});

test("terminal exit completes a short command even when EOF crosses the exit frame", async t=>{
 const {spawn}=require("node:child_process");
 const {once}=require("node:events");
 const dir=fs.mkdtempSync(path.join(require("node:os").tmpdir(),"poco-terminal-"));
 t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
 fs.copyFileSync(path.resolve(__dirname,"../poco-terminal.cjs"),path.join(dir,"terminal.cjs"));
 fs.writeFileSync(path.join(dir,"droidpilot.token"),token,{mode:0o600});
 const wss=new WS.Server({host:"127.0.0.1",port:0});
 await once(wss,"listening");
 t.after(()=>wss.close());
 wss.on("connection",ws=>ws.once("message",data=>{
  assert.equal(JSON.parse(data).params.op,"open");
  for(const event of [{event:"ready"},{event:"stdout",data:Buffer.from("reply").toString("base64")},
                      {event:"exit",code:7},{event:"error",message:"Terminal not open"}])
   ws.send(JSON.stringify(event));
 }));
 const env={...process.env,POCO_PORT:String(wss.address().port),
            NODE_PATH:path.dirname(path.dirname(require.resolve("ws/package.json")))};
 const child=spawn(process.execPath,[path.join(dir,"terminal.cjs"),"-c","exit 7"],{env,timeout:8000});
 const closed=once(child,"close");
 let out="",err="";
 child.stdout.on("data",chunk=>out+=chunk);
 child.stderr.on("data",chunk=>err+=chunk);
 child.stdin.end();
 assert.equal((await closed)[0],7);
 assert.equal(out,"reply");
 assert.equal(err,"");
});

test("Unix transport samples Android clock before dispatch even when guest time differs",async t=>{
 const os=require("node:os");
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),"poco-clock-"));
 const sock=path.join(dir,"bridge.sock");
 const before=process.env.NOVA_ANDROID_SOCKET;
 const http=require("node:http").createServer();
 const wss=new WS.Server({server:http});
 const hostOffset=38000;
 const seen=[];
 wss.on("connection",ws=>ws.on("message",b=>{
  const req=JSON.parse(b);seen.push(req);
  ws.send(JSON.stringify({id:req.id,success:true,data:{pong:true,server_time_ms:Date.now()+hostOffset}}));
 }));
 await new Promise(r=>http.listen(sock,r));
 process.env.NOVA_ANDROID_SOCKET=sock;
 t.after(()=>{if(before===undefined)delete process.env.NOVA_ANDROID_SOCKET;else process.env.NOVA_ANDROID_SOCKET=before;wss.close();http.close();fs.rmSync(dir,{recursive:true,force:true})});
 const r=await call("ping",token);
 assert.equal(r.data.pong,true);assert.equal(seen.length,2);
 assert.equal(seen[0].expiresAtMs,undefined);
 assert.ok(seen[1].expiresAtMs-Date.now()>hostOffset+10000);
 const results=[];
 await require("../ui_session.cjs").serve(['{"action":"ping"}','{"action":"ping"}'],
    r=>results.push(r),()=>connect(token));
 assert.equal(seen.length,4);
 assert.ok(results.every(r=>r.ok && r.action==="ping" && r.data.pong));
 assert.equal(seen[2].expiresAtMs,undefined);
 assert.ok(seen[3].expiresAtMs-Date.now()>hostOffset+10000);
});

test("a click on a label presses the row around it",async()=>{
 const label={id:"label",text:"Wi-Fi",clickable:false,enabled:true,bounds:[80,120,300,160]};
 const row={id:"row",clickable:true,enabled:true,bounds:[0,100,700,200]};
 const page={id:"page",clickable:true,enabled:true,bounds:[0,0,700,900]};
 const across={id:"across",clickable:true,enabled:true,bounds:[60,0,400,900]};
 const click=async nodes=>{
  let pressed;
  await legacy("click",{text:"Wi-Fi"},async(command,p)=>{
   if(command==="ui_act"){pressed=p.node;return {status:"DISPATCHED",data:{}};}
   return {data:{package:"test.app",window:1,snapshot:"s",geometry:{display_id:4},nodes}};
  },Date.now()+500);
  return pressed;
 };
 assert.equal(await click([row,label]),"row");
 assert.equal(await click([page,row,label]),"row");
 assert.equal(await click([row,{...label,clickable:true}]),"label");
 for(const nodes of [[label],[row,across,label],[row,label,{...label,id:"b"}],[{...row,enabled:false},label]])
  await assert.rejects(click(nodes),{code:"NODE_NOT_OBSERVED"});
});
test("short commands refuse with a code",async()=>{
 const seen=nodes=>async()=>({data:{package:"test.app",window:1,snapshot:"s",geometry:{display_id:4},nodes}});
 const button={id:"b",text:"OK",clickable:true,enabled:true,bounds:[0,0,9,9]};
 await assert.rejects(legacy("click",{text:"No"},seen([button]),Date.now()+500),{code:"NODE_NOT_OBSERVED",message:"Clickable target absent"});
 await assert.rejects(legacy("click",{text:"OK"},seen([button,{...button,id:"c"}]),Date.now()+500),{code:"NODE_NOT_OBSERVED",message:"Clickable target ambiguous: 2 matches"});
 await assert.rejects(legacy("scroll",{},seen([button]),Date.now()+500),{code:"NODE_NOT_OBSERVED"});
 await assert.rejects(legacy("set-text",{text:"a"},seen([button]),Date.now()+500),{code:"EDITOR_REQUIRED"});
 await assert.rejects(legacy("set-text",{},seen([button]),Date.now()+500),{code:"INVALID_ARGUMENT"});
});
