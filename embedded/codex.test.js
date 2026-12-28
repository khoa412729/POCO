'use strict';
const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const os=require('node:os');
const path=require('node:path');
const cp=require('node:child_process');
const {environment}=require('./codex.cjs');

test('native launcher isolates Codex login and preserves authenticated app runtime path',()=>{
  const d=fs.mkdtempSync(path.join(os.tmpdir(),'native-codex-'));
  try{
    const files=['codex','helper','ca'].map(n=>path.join(d,n));for(const f of files)fs.writeFileSync(f,'test');
    const source={POCO_CODEX_BINARY:files[0],POCO_CODEX_HELPER:files[1],POCO_CODEX_CA:files[2],POCO_CODEX_HOME:path.join(d,'home'),POCO:'/app/poco.cjs'};
    const cfg=environment(source);
    assert.equal(cfg.env.CODEX_HOME,path.join(d,'home','.codex'));
    assert.equal(cfg.env.HOME,path.join(d,'home'));
    assert.equal(cfg.env.CODEX_CA_CERTIFICATE,files[2]);
    assert.equal(cfg.env.POCO,source.POCO);
    assert.throws(()=>environment({}),/not packaged/);
  }finally{fs.rmSync(d,{recursive:true,force:true});}
});
test('launcher forwards upstream stdio and supplies helper endpoint',()=>{
  const d=fs.mkdtempSync(path.join(os.tmpdir(),'native-codex-'));
  try{
    const binary=path.join(d,'codex'),helper=path.join(d,'helper'),ca=path.join(d,'ca');
    fs.writeFileSync(binary,'#!/bin/sh\nprintf "%s\\n" "$@"\ncat\n',{mode:0o700});
    fs.writeFileSync(helper,'#!/bin/sh\nprintf "http://127.0.0.1:12345\\n"\nwhile :; do sleep 1; done\n',{mode:0o700});
    fs.writeFileSync(ca,'root');
    const env={...process.env,POCO_CODEX_BINARY:binary,POCO_CODEX_HELPER:helper,POCO_CODEX_CA:ca,POCO_CODEX_HOME:path.join(d,'state')};
    const result=cp.spawnSync(process.execPath,[path.join(__dirname,'codex.cjs'),'app-server'],{env,input:'test-request\n',encoding:'utf8',timeout:7000});
    assert.equal(result.status,0,result.stderr||String(result.error));
    assert.match(result.stdout,/--code-mode-host\nhttp:\/\/127\.0\.0\.1:12345/);
    assert.match(result.stdout,/test-request/);
  }finally{fs.rmSync(d,{recursive:true,force:true});}
});
