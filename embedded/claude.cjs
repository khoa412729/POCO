'use strict';
// Claude Code is a child of the existing Android Node/RDC shell.
const {spawn}=require('node:child_process');
const fs=require('node:fs');
const path=require('node:path');
function environment(source=process.env) {
  const {POCO_CLAUDE_BINARY:binary,POCO_CLAUDE_HOME:home,POCO_CLAUDE_LIB:lib,POCO_CLAUDE_CA:ca,POCO_CLAUDE_RESOLV:resolv}=source;
  if (![binary,home,lib,ca,resolv].every(Boolean)) throw Error('Native Claude is not packaged or prepared');
  for (const f of [binary,lib,ca,resolv]) fs.accessSync(f,fs.constants.R_OK);
  const env={...source,HOME:home,CLAUDE_CONFIG_DIR:path.join(home,'.claude'),TMPDIR:path.join(home,'tmp'),
    CLAUDE_CODE_TMPDIR:path.join(home,'tmp'),SHELL:source.SHELL||'/system/bin/sh',
    SSL_CERT_FILE:ca,NODE_EXTRA_CA_CERTS:ca,CLAUDE_RESOLV_REDIRECT:resolv,
    POCO_CLAUDE_CHILD_LD_LIBRARY_PATH:source.LD_LIBRARY_PATH||'',LD_LIBRARY_PATH:lib,
    DISABLE_AUTOUPDATER:'1'};
  if (source.POCO_CLAUDE_BASH) {
    const shell = source.POCO_CLAUDE_BASH;
    fs.accessSync(shell, fs.constants.X_OK);
    env.SHELL = shell;
    env.PATH = [path.dirname(shell), source.PATH].filter(Boolean).join(':');
    env.POCO_CLAUDE_CHILD_LD_LIBRARY_PATH =
      [path.dirname(shell), source.LD_LIBRARY_PATH].filter(Boolean).join(':');
  }
  // Avoid applying Android's Bionic preloads to the glibc executable.
  env.LD_PRELOAD=path.join(lib,'libpoco_claude_compat.so');
  fs.mkdirSync(env.CLAUDE_CONFIG_DIR,{recursive:true,mode:0o700});fs.mkdirSync(env.TMPDIR,{recursive:true,mode:0o700});
  return {binary,home,env};
}
async function main(args,source=process.env) {
  const c=environment(source);
  const child=spawn(c.binary,args,{env:c.env,cwd:c.home,stdio:'inherit'});
  const terminate=()=>{if(child.exitCode===null&&child.signalCode===null)child.kill('SIGTERM');};
  for(const signal of ['SIGTERM','SIGINT','SIGHUP'])process.on(signal,terminate);
  try{return await new Promise((resolve,reject)=>{child.once('error',reject);child.once('exit',(code)=>resolve(code??1));});}
  finally{for(const signal of ['SIGTERM','SIGINT','SIGHUP'])process.removeListener(signal,terminate);}
}
module.exports={environment,main};
if(require.main===module)main(process.argv.slice(2)).then(code=>{process.exitCode=code;}).catch(e=>{console.error(e.message);process.exitCode=1;});
