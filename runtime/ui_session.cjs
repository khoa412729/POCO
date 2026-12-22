"use strict";
const readline=require("node:readline");
const {connect,identity}=require("./poco-android.cjs");

function handshakeError(err) {
 const message=String(err?.message||"");
 if(["ECONNREFUSED","ECONNRESET","ETIMEDOUT","EHOSTUNREACH","EPIPE"].includes(err?.code)||
    message==="Opening handshake has timed out")return "Session handshake transient; no dispatch";
 if(/Unexpected server response: (401|403)(?:$|\b)/.test(message))return "Session authorization rejected; no retry";
 return "Session connection failed; no retry";
}

async function serve(input,write,open=()=>connect(identity())) {
 let session;
 try {
  for await(const line of input){
   try {
    const req=JSON.parse(line);
    // Reconnect only at a request boundary. A lost reply never replays input.
    if(!session?.isOpen()){
     session?.close();
     try {session=await open()}
     catch(err){write({ok:false,error:handshakeError(err)});continue}
     // The Android clock probe is also this request's authenticated ping.
     // Only the request opening the socket can use it. Later pings go on wire.
     if(req.action==="ping" && req.params==null && session.initialPing){
      write(session.initialPing);continue;
     }
    }
    write(await session.execute(req.action,req.params));
   } catch(e) {
    write({ok:false,error:String(e.message).slice(0,200),status:e.status,code:e.code,data:e.data});
   }
  }
 }finally{session?.close()}
}

module.exports={serve};
if(require.main===module){
 const input=readline.createInterface({input:process.stdin,crlfDelay:Infinity,terminal:false});
 serve(input,result=>console.log(JSON.stringify(result))).catch(()=>{
  console.log(JSON.stringify({ok:false,error:"Session failed; outcome uncertain"}));
  process.exitCode=1;
 });
}
