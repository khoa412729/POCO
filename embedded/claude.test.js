'use strict';
const {test}=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),os=require('node:os'),path=require('node:path');
const {environment,main}=require('./claude.cjs');
test('native Claude uses its own state and scoped glibc with system trust',()=>{
  const d=fs.mkdtempSync(path.join(os.tmpdir(),'native-claude-'));
  try{
    const binary=path.join(d,'claude'),ca=path.join(d,'ca'),resolv=path.join(d,'resolv'),lib=path.join(d,'lib');
    for(const p of [binary,ca,resolv])fs.writeFileSync(p,'fixture');
    fs.mkdirSync(lib);
    const c=environment({POCO_CLAUDE_BINARY:binary,POCO_CLAUDE_HOME:path.join(d,'home'),POCO_CLAUDE_LIB:lib,POCO_CLAUDE_CA:ca,POCO_CLAUDE_RESOLV:resolv,POCO:'/app/poco.cjs',LD_LIBRARY_PATH:'/bionic',LD_PRELOAD:'/bionic/preload'});
    assert.equal(c.env.CLAUDE_CONFIG_DIR,path.join(d,'home','.claude'));assert.equal(c.env.LD_LIBRARY_PATH,lib);
    assert.equal(c.env.POCO_CLAUDE_CHILD_LD_LIBRARY_PATH,'/bionic');assert.equal(c.env.LD_PRELOAD,path.join(lib,'libpoco_claude_compat.so'));
    assert.equal(c.env.NODE_EXTRA_CA_CERTS,ca);assert.equal(c.env.POCO,'/app/poco.cjs');
    const shell = environment({...c.env, POCO_CLAUDE_BASH:process.execPath, LD_LIBRARY_PATH:'/bionic'});
    assert.equal(shell.env.SHELL, process.execPath);
    assert.equal(shell.env.POCO_CLAUDE_CHILD_LD_LIBRARY_PATH, path.dirname(process.execPath)+':/bionic');
    assert.equal(shell.env.LD_LIBRARY_PATH, lib);
    assert.throws(()=>environment({}),/not packaged/);
  }finally{fs.rmSync(d,{recursive:true,force:true});}
});
test('native launcher preserves CLI exit status without a JSON computing request',async()=>{
  const d=fs.mkdtempSync(path.join(os.tmpdir(),'native-claude-'));
  try{
    const ca=path.join(d,'ca'),resolv=path.join(d,'resolv');fs.writeFileSync(ca,'fixture');fs.writeFileSync(resolv,'fixture');
    const env={...process.env,POCO_CLAUDE_BINARY:'/bin/sh',POCO_CLAUDE_HOME:path.join(d,'home'),POCO_CLAUDE_LIB:d,POCO_CLAUDE_CA:ca,POCO_CLAUDE_RESOLV:resolv};
    assert.equal(await main(['-c','exit 7'],env),7);
  }finally{fs.rmSync(d,{recursive:true,force:true});}
});
