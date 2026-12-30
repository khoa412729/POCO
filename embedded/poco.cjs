'use strict';
const fs = require('node:fs');
const [action,...args]=process.argv.slice(2);
async function main(){
  const api=action==='--json';
  const p=api?JSON.parse(fs.readFileSync(0,'utf8')):{action,command:args.join(' '),local:args[0],remote:args[1]};
  // AI-Workspace lives in Debian. Keep native auth and the guest profile isolated.
  if (action === 'claude-workspace') {
    const quote = value => "'" + value.replaceAll("'", `'"'"'`) + "'";
    p.action = 'exec';
    p.command = 'cd "$HOME/AI-Workspace/Repositories/POCO-main" && exec "$HOME/.local/bin/claude" ' +
      args.map(quote).join(' ');
  }
  if(p.action==='node')return {version:process.version,uid:process.getuid(),arch:process.arch,platform:process.platform};
  if(p.action==='diagnostics'){
    const path=require('node:path');
    const {diagnostic}=require('./host.cjs');
    const state={home:require('node:os').homedir()===process.env.HOME, node:process.versions.node};
    try{state.remote=JSON.parse(fs.readFileSync(path.join(process.env.HOME,'.nova-rdc-state')));}catch{}
    try{state.ssh2=typeof require('./compute/compute.cjs').perform;}catch(e){state.ssh2=diagnostic(e);}
    try{
      const r=await fetch('https://mcp.desktopcommander.app/',{method:'HEAD',signal:AbortSignal.timeout(7000)});
      state.tls=r.status;
    }catch(e){state.tls=diagnostic(e);}
    try{
      const test=require('node:child_process').spawnSync(process.execPath,['-p','process.getuid()'],{encoding:'utf8'});
      state.child=test.stdout?.trim()===String(process.getuid());state.child_exit=test.status;
    }catch(e){state.child=diagnostic(e);}
    return state;
  }
  // Native Codex is a streaming shell command, not a JSON computing action.
  if(action==='codex'||action==='claude'){
    const child=require('node:child_process').spawn(process.execPath,[require('node:path').join(__dirname,action+'.cjs'),...args],{stdio:'inherit'});
    process.exitCode=await new Promise((resolve,reject)=>{child.once('error',reject);child.once('exit',(code)=>resolve(code??1));});return;
  }
  if(p.action==='android'){
    const dc=require('./poco-android.cjs');
    return (await dc.call(args[0],dc.identity(),8765,args[1]?JSON.parse(args[1]):{})).data;
  }
  if(!p.action)return {actions:['node','codex <args>','claude <args>','claude-workspace <args> (Debian)','android <operation> [json]','probe','exec <command>','exec-android <command>','exec-android-tcp <command>','pty <command>','put <local> <remote>','get <local> <remote>','exercise']};
  const stream=!api&&['exec','exec-android','exec-android-tcp','pty'].includes(p.action);
  const wake=async()=>{
    const dc=require('./poco-android.cjs');
    const call=async action=>(await dc.call('capability',dc.identity(),8765,{op:'computing',action})).data;
    if(!(await call('status')).terminal.resume)return false;
    // A refused start still reports the state it found.
    const state=await call('vm_start').catch(e=>{if(e.data)return e.data;throw e;});
    return ['background_requested','guest_service_active'].includes(state.launch)||state.exit_code===0;
  };
  // Never wake for a status query, and never replay an admitted operation.
  const r=await require('./compute/compute.cjs').perform(p,stream,!api&&p.action!=='probe'?wake:null,api?require('./work.cjs'):null);
  if(stream){process.exitCode=r.exit_code??1;return;}
  return r;
}
/** What went wrong, without private words. */
function trouble(e){
  const syscall=e.syscall||'';
  const scope=e.path?.startsWith(process.env.HOME)?'home':e.path?.startsWith('/data/data/com.termux')?'builder':e.path?'system':undefined;
  const source=String(e.stack).split('\n').slice(1,5).map(s=>s.match(/[a-zA-Z0-9_.-]+\.[cm]?js:\d+/)?.[0]).filter(Boolean);
  // An answer from the app: its code, its sentence and what it measured.
  if(e.status)return {error:e.code||e.name,message:e.message,status:e.status,data:e.data};
  return {error:e.code||e.level||e.name,job:e.job,reason:e.reason,syscall,scope,source};
}
/** The app's own questions, one a line, answered in turn until it closes the input. */
async function watch(){
  const ask=require('./compute/compute.cjs').watcher(require('./work.cjs'));
  for await(const line of require('node:readline').createInterface({input:process.stdin}))
    console.log(JSON.stringify(await ask(JSON.parse(line)).catch(trouble)));
  process.exit(0);
}
if(action==='--watch')watch();
else main().then(r=>{if(r)console.log(JSON.stringify(r));}).catch(e=>{console.log(JSON.stringify(trouble(e)));process.exitCode=1;});
