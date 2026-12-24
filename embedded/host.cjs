'use strict';
// Provide an independently named Android device to the upstream CLI.
const os = require('node:os');
const fs = require('node:fs');
const path = require('node:path');
const {isMainThread} = require('node:worker_threads');
// The Bionic build's system CA path belongs to its build prefix. Use the
// public roots distributed with Node for this app, retaining TLS verification.
const tls = require('node:tls');
tls.setDefaultCACertificates(tls.getCACertificates('bundled'));
const home = process.env.HOME;
// The upstream stdio server starts in its versioned installation directory.
// Keep user files in persistent HOME. Respect cwd in its child commands.
if(isMainThread && process.env.DC_REMOTE_DEVICE==='true' &&
    process.argv[1]?.endsWith('/@wonderwhy-er/desktop-commander/dist/index.js')) {
  process.chdir(home);
  // The existing stdio executor owns its child processes. Expose to the app's
  // status how many there are, and for the owner's screen which programs they
  // run, where, and since when; no argument, command line or output is saved.
  const cp = require('node:child_process');
  const {started} = require('./work.cjs');
  const work = path.join(home,'.nova-rdc-work');
  const active = new Set();
  const labels = new WeakMap();
  const identities = new WeakMap();
  const bootId=(()=>{try{return fs.readFileSync('/proc/sys/kernel/random/boot_id','utf8').trim()}catch{return null}})();
  const startTicks=pid=>{try{
    const stat=fs.readFileSync('/proc/'+pid+'/stat','utf8');
    return stat.slice(stat.lastIndexOf(')')+1).trim().split(/\s+/)[19]??null;
  }catch{return null}};
  const workerStart=startTicks(process.pid);
  const update=()=>{try{const tmp=work+'.'+process.pid;
    fs.writeFileSync(tmp,JSON.stringify({pid:process.pid,active:active.size,
      items:[...active].slice(-20).map(child=>labels.get(child)).filter(Boolean)}),{mode:0o600});fs.renameSync(tmp,work);
  }catch{}};
  update();
  const spawn=cp.spawn;
  cp.spawn=function(...args){
    const child=spawn.apply(this,args);
    let label={names:[],place:'phone'};try{label=started(args[0],args[1]);}catch{}
    labels.set(child,{names:label.names,place:label.place,since:Date.now()});
    active.add(child);identities.set(child,startTicks(child.pid));update();
    const done=()=>{active.delete(child);update();};
    child.once('exit',done);child.once('error',done);
    return child;
  };
  // Preserve the upstream process-tree termination semantics during full
  // service exit as well as individual kill_process requests.
  process.once('SIGTERM',async()=>{
    const requested=Date.now(), children=[...active];
    const receipt=path.join(home,'.nova-rdc-shutdown.json');
    const publish=(state,results=[])=>{
      try{
        const tmp=receipt+'.'+process.pid;
        const rows=children.map((child,i)=>({
          pid:child.pid??null, start_ticks:identities.get(child)??null, termination_request:results[i]?.status??null,
          exit_code:child.exitCode, signal:child.signalCode,
          local_exit_observed:child.exitCode!==null||child.signalCode!==null,
          remote_effect:'not_verified'
        }));
        fs.writeFileSync(tmp,JSON.stringify({state,requested_at_ms:requested,
          completed_at_ms:state==='completed'?Date.now():null,boot_id:bootId,worker_pid:process.pid,worker_start_ticks:workerStart,processes:rows}),{mode:0o600});
        fs.renameSync(tmp,receipt);
      }catch{}
    };
    publish('requested');
    let results=[];
    try {
      const {terminateProcessTree}=await import(path.join(path.dirname(process.argv[1]),'utils/process-tree.js'));
      results=await Promise.allSettled(children.map(child=>terminateProcessTree(child)));
      await Promise.all(children.map(child=>child.exitCode!==null||child.signalCode!==null?Promise.resolve():
        new Promise(resolve=>{const timer=setTimeout(resolve,1500);child.once('exit',()=>{clearTimeout(timer);resolve()});})));
    } finally { publish(children.every(ch=>ch.exitCode!==null||ch.signalCode!==null)?'completed':'partial',results);process.exit(0); }
  });
}
os.hostname = () => process.env.POCO_DEVICE_NAME || process.env.NOVA_DEVICE_NAME || 'POCO';
require('node:module').syncBuiltinESMExports();
// NODE_OPTIONS also preloads this file inside Sharp's Emscripten workers.
// Workers share their process's mask and Node rejects attempts to set it.
if (isMainThread) process.umask(0o077);
const file = path.join(home,'.nova-rdc-state');
function diagnostic(error) {
  const codes = ['ENOTFOUND','EAI_AGAIN','ENOENT','EACCES','EPERM','ECONNRESET','ECONNREFUSED','ETIMEDOUT',
                 'MODULE_NOT_FOUND','UNABLE_TO_GET_ISSUER_CERT_LOCALLY','UNABLE_TO_VERIFY_LEAF_SIGNATURE',
                 'CERT_HAS_EXPIRED','ERR_DLOPEN_FAILED','ERR_OSSL_EVP_UNSUPPORTED','ERR_SYSTEM_ERROR',
                 'EPIPE','EROFS','SELF_SIGNED_CERT_IN_CHAIN','ERR_INVALID_ARG_TYPE','ERR_ACCESS_DENIED',
                 'Connection closed','fetch failed','No such file','permission denied','not found'];
  const msg=String(error?.cause?.code||error?.code||error?.message||error);
  return codes.find(code=>msg.includes(code))||'UNKNOWN';
}
if(isMainThread && process.argv[2]==='remote' && process.env.DC_REMOTE_DEVICE!=='true') {
  const write=(step,issue)=>{try{fs.writeFileSync(file,JSON.stringify({step,issue}),{mode:0o600});}catch{}};
  write('node');
  let verification=false;
  for (const name of ['log','warn','error']) {
    const log=console[name].bind(console);
    console[name]=(...parts)=>{
      const message=parts.map(String).join(' ');
      // Only CLI lifecycle messages, never tool arguments/results or quoted command text.
      const line=message.split('\n',1)[0].trim().replace(/^\[\d{2}:\d{2}:\d{2}\]\s*/, '').trim();
      const event=line.replace(/^-\s*/, '').replace(/^(?:🚀|⏳|🔌|✅|🔐|❌)\s*/u, '');
      for(const [pattern,key] of [[/^Starting MCP Device\.\.\.$/,'device'],[/^Connecting to Local Desktop(?: Commander MCP)?(?:\.\.\.)?$/,'stdio'],
          [/^Connected to Desktop Commander MCP$/,'local_ready'],[/^Connecting to Remote MCP https:\/\//,'remote'],
          [/^Connected to Remote MCP$/,'remote_ready'],[/^Requesting device code(?:\.\.\.)?$/,'request_code'],
          [/^Device code received(?:[:.]|$)/,'authorization'],[/^(?:Device verified|Session restored)$/,'verified'],
          [/^(?:Status: Online|Device ready:|Desktop Commander Remote is connected|Channel subscribed(?: \(recovered after \d+ attempts?\))?)$/,'connected']]){
        if(pattern.test(event))write(key);
      }
      if(/^Device startup failed:/.test(event)) {
        let step;
        try{step=JSON.parse(fs.readFileSync(file)).step;}catch{}
        write(step,diagnostic(event));
      }
      // The CLI can decorate its console output. Send the unadorned
      // verification link only through the parent process pipe, never a file.
      if(message.includes('Verify this device in your browser')) verification=true;
      else if(verification && message.includes('https://')) {
        verification=false;
        const uri=new URL(message.slice(message.indexOf('https://')).trim().split(/\s/)[0]);
        if(uri.origin==='https://mcp.desktopcommander.app'){
          fs.writeSync(1,'Verify this device in your browser:\n'+uri.href+'\n');
          write('link_sent');
          return;
        }
      }
      log(...parts);
    };
  }
}
module.exports={diagnostic};
