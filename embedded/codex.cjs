'use strict';
// The upstream App Server and Code Mode host run as ordinary children of the
// existing Android Node/RDC process. All application state stays in one login.
const {spawn}=require('node:child_process');
const fs=require('node:fs');
const path=require('node:path');
const readline=require('node:readline');

function environment(source=process.env) {
  const {POCO_CODEX_BINARY:binary,POCO_CODEX_HELPER:helper,POCO_CODEX_HOME:home,POCO_CODEX_CA:ca}=source;
  if (![binary,helper,home,ca].every(Boolean)) throw Error('Native Codex is not packaged or prepared');
  for(const file of [binary,helper,ca])fs.accessSync(file,fs.constants.R_OK);
  const env={...source,HOME:home,CODEX_HOME:path.join(home,'.codex'),TMPDIR:path.join(home,'tmp'),SHELL:'/system/bin/sh',CODEX_CA_CERTIFICATE:ca};
  fs.mkdirSync(env.CODEX_HOME,{recursive:true,mode:0o700});fs.mkdirSync(env.TMPDIR,{recursive:true,mode:0o700});
  return {binary,helper,home,env};
}
function exit(child) {
  return new Promise((resolve,reject)=>{child.once('error',reject);child.once('exit',(code,signal)=>resolve(code??(signal?1:0)));});
}
function stop(child){if(child&&child.exitCode===null&&child.signalCode===null)child.kill('SIGTERM');}
async function appServer(config,args) {
  const options={env:config.env,cwd:config.home};
  let helper,server;
  const terminate=()=>{stop(server);stop(helper);};
  for(const signal of ['SIGTERM','SIGINT','SIGHUP'])process.on(signal,terminate);
  try{
    helper=spawn(config.helper,['--listen','grpc://127.0.0.1:0'],{...options,stdio:['ignore','pipe','inherit']});
    const line=readline.createInterface({input:helper.stdout});
    const endpoint=await new Promise((resolve,reject)=>{
      helper.once('error',reject);helper.once('exit',()=>reject(Error('Code Mode host exited before reporting endpoint')));
      line.once('line',resolve);
      // A helper which failed to publish its endpoint is a startup failure.
      const timer=setTimeout(()=>reject(Error('Code Mode host did not publish endpoint')),30000);
      timer.unref();
    });
    if(!/^http:\/\/127\.0\.0\.1:\d+$/.test(endpoint))throw Error('Unexpected Code Mode host endpoint');
    // Keep draining stdout, including after the endpoint line.
    server=spawn(config.binary,['--enable','code_mode_host','app-server','--listen','stdio://','--code-mode-host',endpoint,...args],{...options,stdio:'inherit'});
    helper.once('exit',()=>stop(server));
    return await exit(server);
  }finally{
    terminate();
    for(const signal of ['SIGTERM','SIGINT','SIGHUP'])process.removeListener(signal,terminate);
  }
}
async function main(args,source=process.env) {
  const config=environment(source);
  if(args[0]==='app-server')return appServer(config,args.slice(1));
  // Direct CLI commands preserve their normal exit status and authentication.
  const child=spawn(config.binary,args,{env:config.env,cwd:config.home,stdio:'inherit'});
  const terminate=()=>stop(child);
  for(const signal of ['SIGTERM','SIGINT','SIGHUP'])process.on(signal,terminate);
  try{return await exit(child)}finally{for(const signal of ['SIGTERM','SIGINT','SIGHUP'])process.removeListener(signal,terminate);}
}
module.exports={environment,appServer,main};
if(require.main===module)main(process.argv.slice(2)).then(code=>{process.exitCode=code;}).catch(e=>{console.error(e.message);process.exitCode=1;});
