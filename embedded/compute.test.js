// `poco.cjs exec` against an SSH server whose guest is this machine, with connections cut on purpose.
const {describe,test}=require('node:test');
const assert=require('node:assert/strict');
const crypto=require('node:crypto');
const fs=require('node:fs');
const net=require('node:net');
const os=require('node:os');
const path=require('node:path');
const {once}=require('node:events');
const {spawn,spawnSync}=require('node:child_process');
const {setTimeout:sleep}=require('node:timers/promises');
const {Server,utils}=require('ssh2');

// ssh2 makes a key that it cannot read once in about two hundred.
function keyPair() {
  for(;;){const pair=utils.generateKeyPairSync('ed25519');if(!(utils.parseKey(pair.private) instanceof Error))return pair;}
}
async function setup(t,{jobs=true}={}) {
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'pc-'));
  const at=(...names)=>path.join(home,...names);
  for(const folder of ['bin','app/compute','.nova-debian'])fs.mkdirSync(at(folder),{recursive:true});
  fs.writeFileSync(at('bin/sudo'),'#!/bin/sh\nexit 1\n',{mode:0o755});
  if(jobs)fs.symlinkSync(path.join(__dirname,'guest-system/job/poco-job'),at('bin/poco-job'));
  fs.copyFileSync(path.join(__dirname,'poco.cjs'),at('app/poco.cjs'));
  fs.copyFileSync(path.join(__dirname,'work.cjs'),at('app/work.cjs'));
  fs.symlinkSync(path.join(__dirname,'compute.cjs'),at('app/compute/compute.cjs'));
  fs.writeFileSync(at('app/poco-android.cjs'),'exports.identity=()=>"";exports.call=async()=>({data:{terminal:{resume:false}}});');
  const host=keyPair();
  fs.writeFileSync(at('.nova-debian/client'),keyPair().private,{mode:0o600});

  const env={HOME:home,PATH:at('bin')+':'+process.env.PATH,LANG:'C.UTF-8'};
  const clients=new Set(),commands=[],forwards=[],logins=[];
  const server=new Server({hostKeys:[host.private]},client=>{
    clients.add(client);
    client.on('ready',()=>logins.push(client));
    const listeners=[],pipes=[];
    client.on('error',()=>{});
    client.on('close',()=>{clients.delete(client);for(const x of listeners)x.close();for(const x of pipes)x.destroy();});
    client.on('authentication',c=>c.method==='none'?c.reject(['publickey']):c.accept());
    client.on('request',(accept,reject,name,data)=>{
      if(name!=='streamlocal-forward@openssh.com'){accept?.();return;}
      forwards.push(data.socketPath);
      const listener=net.createServer(socket=>client.openssh_forwardOutStreamLocal(data.socketPath,(e,channel)=>{
        if(e){socket.destroy();return;}
        socket.on('error',()=>{});channel.on('error',()=>{});
        socket.pipe(channel).pipe(socket);
      }));
      // Like OpenSSH without StreamLocalBindUnlink: a file left over is in the way.
      listener.on('error',()=>reject?.()).listen(data.socketPath,()=>{listeners.push(listener);accept?.();});
    });
    client.on('session',accept=>accept().on('exec',(accept,_,{command})=>{
      commands.push(command);
      const channel=accept();
      const child=spawn('/bin/bash',['-c',command],{env,cwd:home});
      pipes.push(child.stdin,child.stdout,child.stderr);
      for(const x of [child.stdin,channel])x.on('error',()=>{});
      channel.pipe(child.stdin);
      child.stdout.pipe(channel,{end:false});child.stderr.pipe(channel.stderr,{end:false});
      child.on('close',(code,signal)=>{
        try{if(signal)channel.exit(signal.slice(3),false,'');else channel.exit(code);channel.end();}catch{}
      });
    }));
  });
  server.listen(0,'127.0.0.1');
  await once(server,'listening');
  const key=utils.parseKey(host.private).getPublicSSH();
  fs.writeFileSync(at('.nova-debian/profile.json'),JSON.stringify({username:'droid',port:server.address().port,
    fingerprint:'SHA256:'+crypto.createHash('sha256').update(key).digest('base64').replace(/=+$/,'')}));

  const started=[];
  const cut=()=>{for(const client of clients)client._sock.destroy();};
  const records=()=>{try{return fs.readdirSync(at('.local/state/poco-jobs'));}catch{return [];}};
  const record=(id,name)=>JSON.parse(fs.readFileSync(at('.local/state/poco-jobs',id,name)));
  t.after(()=>{
    for(const child of started)child.kill('SIGKILL');
    cut();server.close();
    for(const id of records())try{process.kill(record(id,'job.json').runner,'SIGTERM');}catch{}
    fs.rmSync(home,{recursive:true,force:true});
  });
  const poco=(...args)=>{
    const child=spawn(process.execPath,[at('app/poco.cjs'),...args],{env:{...process.env,HOME:home,POCO_RECONNECT_MS:'1500'}});
    started.push(child);
    child.out='';child.err='';
    child.stdout.on('data',b=>{child.out+=b;});child.stderr.on('data',b=>{child.err+=b;});
    child.stdin.on('error',()=>{});
    child.done=once(child,'close').then(([code,signal])=>({code,signal,out:child.out,err:child.err}));
    child.says=async text=>{while(!child.out.includes(text)){assert.equal(child.exitCode,null,child.out+child.err);await sleep(10);}};
    return child;
  };
  const ask=async request=>{
    const child=poco('--json');
    child.stdin.end(JSON.stringify(request));
    return JSON.parse((await child.done).out);
  };
  // The app's own questions: one request a line, one answer a line, all to one process.
  const watch=()=>{
    const child=poco('--watch');
    let answered=0;
    child.asks=async request=>{
      child.stdin.write(JSON.stringify(request)+'\n');
      const at=answered++;
      while(child.out.split('\n').length<at+2){assert.equal(child.exitCode,null,child.out+child.err);await sleep(5);}
      return JSON.parse(child.out.split('\n')[at]);
    };
    return child;
  };
  const until=async check=>{for(let i=0;i<500;i++){const value=check();if(value)return value;await sleep(10);}assert.fail('never happened: '+check);};
  return {home,at,server,cut,commands,forwards,logins,poco,ask,watch,records,record,until};
}
const LINES='echo run >> runs; for i in 1 2 3 4 5 6 7 8; do echo line $i; echo note $i >&2; sleep .1; done; exit 4';
const all=word=>[1,2,3,4,5,6,7,8].map(i=>word+' '+i+'\n').join('');

describe('commands in Debian',{concurrency:5,timeout:40000},()=>{
test('a command keeps its output, errors, input and exit code',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','cat; echo out; echo err >&2; exit 5');
  child.stdin.end('typed\n');
  assert.deepEqual(await child.done,{code:5,signal:null,out:'typed\nout\n',err:'err\n'});
  await g.until(()=>!g.records().length);
});
test('a dropped connection loses nothing and runs nothing twice',async t=>{
  const g=await setup(t);
  const child=g.poco('exec',LINES);
  await child.says('line 2');
  g.cut();
  await child.says('line 5');
  g.cut();
  assert.deepEqual(await child.done,{code:4,signal:null,out:all('line'),err:all('note')});
  assert.equal(fs.readFileSync(g.at('runs'),'utf8'),'run\n');
});
test('input goes on after a drop',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','cat; echo end');
  child.stdin.write('before ');
  await child.says('before ');
  g.cut();
  child.stdin.end('after ');
  assert.deepEqual(await child.done,{code:0,signal:null,out:'before after end\n',err:''});
});
test('much input and output pass whole through a drop',async t=>{
  const g=await setup(t);
  const data=crypto.randomBytes(3<<20).toString('hex');
  const child=g.poco('exec','cat');
  child.stdin.end(data);
  await g.until(()=>child.out.length>1<<20);
  g.cut();
  const {code,out}=await child.done;
  assert.equal(code,0);
  assert.ok(out===data,`${out.length} of ${data.length} characters, or others`);
});
test('a request through the app gets one answer through a drop',async t=>{
  const g=await setup(t);
  const reply=g.ask({action:'exec',command:'cat; '+LINES,stdin:'typed\n'});
  await g.until(()=>fs.existsSync(g.at('runs')));
  g.cut();
  assert.deepEqual(await reply,{exit_code:4,signal:null,stdout:'typed\n'+all('line'),stderr:all('note')});
});
test('a command ended by a signal says which',async t=>{
  const g=await setup(t);
  assert.equal((await g.ask({action:'exec',command:'kill -SEGV $$'})).signal,'SEGV');
});
test('an open input does not hold up the end',async t=>{
  const g=await setup(t);
  assert.equal((await g.poco('exec','echo hi').done).out,'hi\n');
});
test('a guest without poco-job runs commands as before',async t=>{
  const g=await setup(t,{jobs:false});
  const child=g.poco('exec','cat; echo err >&2; exit 5');
  child.stdin.end('typed\n');
  assert.deepEqual(await child.done,{code:5,signal:null,out:'typed\n',err:'err\n'});
});
test('only a guest that started nothing gets the command again',async t=>{
  for(const [exit,answer] of [[69,{exit_code:0,out:'hi\n'}],[1,{exit_code:1,out:''}]]){
    const g=await setup(t,{jobs:false});
    fs.writeFileSync(g.at('bin/poco-job'),`#!/bin/sh\nexit ${exit}\n`,{mode:0o755});
    const {code,out}=await g.poco('exec','echo hi | tee -a ran').done;
    assert.equal(code,answer.exit_code);
    assert.equal(fs.existsSync(g.at('ran')),exit===69);
    if(exit===69)assert.equal(out,answer.out);
    else assert.deepEqual([JSON.parse(out).error,typeof JSON.parse(out).job],['COMMAND_OUTCOME_UNKNOWN','string']);
  }
});
test('a direct request leaves no job behind',async t=>{
  const g=await setup(t);
  assert.equal((await g.ask({action:'exec',command:'echo hi',direct:true})).stdout,'hi\n');
  assert.deepEqual(g.commands,['echo hi']);
});
test('ending the client ends the command',async t=>{
  const g=await setup(t);
  for(const signal of ['SIGINT','SIGTERM']){
    const child=g.poco('exec','echo $$; sleep 20');
    await child.says('\n');
    child.kill(signal);
    assert.notEqual((await child.done).code,0);
    assert.throws(()=>process.kill(Number(child.out),0),{code:'ESRCH'});
  }
});
test('ending the client while it reconnects ends the command',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','echo $$; sleep 20');
  await child.says('\n');
  g.cut();
  await sleep(50);
  child.kill('SIGTERM');
  await child.done;
  assert.throws(()=>process.kill(Number(child.out),0),{code:'ESRCH'});
});
test('input that has arrived is not kept',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','wc -c'),piece=Buffer.alloc(1<<20);
  for(let i=0;i<150;i++)if(!child.stdin.write(piece))await once(child.stdin,'drain');
  const peak=Number(/VmHWM:\s+(\d+)/.exec(fs.readFileSync(`/proc/${child.pid}/status`,'utf8'))[1])/1024;
  child.stdin.end();
  assert.equal((await child.done).out.trim(),String(150<<20));
  assert.ok(peak<170,`${peak} MB`);
});
test('a slow reader gets every line and no complaint',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','for i in $(seq 1 30000); do echo $i; done');
  child.stdout.pause();
  await sleep(700);
  child.stdout.resume();
  assert.deepEqual(await child.done,{code:0,signal:null,out:Array.from({length:30000},(_,i)=>i+1+'\n').join(''),err:''});
});
test('many small pieces at once wait for a slow reader together',async t=>{
  const g=await setup(t);
  fs.rmSync(g.at('bin/poco-job'));
  fs.writeFileSync(g.at('bin/poco-job'),`#!/usr/bin/env python3
import sys
w=sys.stdout.buffer
w.write(b'h {"stdin":0,"closed":false}\\n'+b'o 100\\n'.join([b'']+[b'x'*99+b'\\n']*20000)+b'x {"exit_code":0}\\n');w.flush()
sys.stdin.buffer.read(1)
`,{mode:0o755});
  const child=g.poco('exec','true');
  child.stdout.pause();
  await sleep(300);
  child.stdout.resume();
  const {err,out}=await child.done;
  assert.equal(err,'');
  assert.equal(out.length,2000000);
});
test('a reader that has seen enough ends the command',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','echo $$; while :; do echo more; sleep .02; done');
  await child.says('\n');
  child.stdout.destroy();
  await child.done;
  assert.throws(()=>process.kill(parseInt(child.out),0),{code:'ESRCH'});
});
test('a client that was killed leaves the command and its result',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','echo hi; sleep .5; exit 3');
  await child.says('hi');
  child.kill('SIGKILL');
  const [id]=g.records();
  await g.until(()=>fs.existsSync(g.at('.local/state/poco-jobs',id,'result.json')));
  assert.equal(g.record(id,'result.json').exit_code,3);
});
test('a command that the guest lost is cut off, not unknown',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','echo hi; sleep 20');
  await child.says('hi');
  const [id]=g.records();
  process.kill(g.record(id,'job.json').runner,'SIGKILL');
  const {code,out}=await child.done;
  const reply=JSON.parse(out.split('\n')[1]);
  assert.deepEqual([code,reply.error,reply.reason,reply.job],[1,'COMMAND_CUT_OFF','killed',id]);
});
test('a guest that does not come back leaves the job id',async t=>{
  const g=await setup(t);
  const child=g.poco('exec','echo hi; sleep 5');
  await child.says('hi');
  g.server.close();
  g.cut();
  const reply=JSON.parse((await child.done).out.split('\n')[1]);
  assert.equal(reply.error,'COMMAND_OUTCOME_UNKNOWN');
  assert.deepEqual([reply.job],g.records());
});
test('the way to Android comes back with the connection',async t=>{
  const g=await setup(t);
  const android=net.createServer(socket=>{socket.on('error',()=>{});socket.end('android\n');}).listen(8765,'127.0.0.1');
  await once(android,'listening');
  t.after(()=>android.close());
  fs.writeFileSync(g.at('ask.py'),[
    'import os, socket, time',
    'got = 0',
    'while got < 6:',
    '    try:',
    '        s = socket.socket(socket.AF_UNIX); s.settimeout(1); s.connect(os.environ["POCO_ANDROID_SOCKET"])',
    '        if s.recv(99) == b"android\\n": got += 1; print("answer", got, flush=True)',
    '    except OSError: pass',
    '    time.sleep(.1)'].join('\n'));
  const child=g.poco('exec-android','python3 ask.py');
  await child.says('answer 2');
  g.cut();
  const {code,out}=await child.done;
  assert.equal(code,0);
  assert.match(out,/answer 6\n$/);
  assert.equal(g.forwards.length,2);
  assert.equal(new Set(g.forwards).size,1);
  assert.equal(fs.existsSync(path.dirname(g.forwards[0])),false);
});
test('the app asks everything over one login',async t=>{
  const g=await setup(t),line=g.watch();
  for(let i=0;i<3;i++){
    const seen=await line.asks({action:'probe'});
    assert.match(seen.stdout,/^\w+\n\S+\n[0-9a-f-]{36}\n/);
  }
  assert.deepEqual(await line.asks({action:'exec',command:'echo hi; exit 3',direct:true}),{exit_code:3,signal:null,stdout:'hi\n',stderr:''});
  assert.equal(g.logins.length,1);
  line.stdin.end();
  assert.equal((await line.done).code,0);
});
test('a lost login is replaced and the question gets its answer',async t=>{
  const g=await setup(t),line=g.watch();
  await line.asks({action:'probe'});
  g.cut();
  assert.match((await line.asks({action:'probe'})).stdout,/[0-9a-f-]{36}/);
  assert.equal(g.logins.length,2);
});
test('a login that went silent is replaced',async t=>{
  const g=await setup(t),line=g.watch();
  await line.asks({action:'probe'});
  g.logins[0]._sock.pause();
  const start=performance.now();
  assert.match((await line.asks({action:'probe'})).stdout,/[0-9a-f-]{36}/);
  assert.ok(performance.now()-start<6000);
  assert.equal(g.logins.length,2);
});
test('a command that was sent is not sent again',async t=>{
  const g=await setup(t),line=g.watch();
  await line.asks({action:'probe'});
  const reply=line.asks({action:'exec',command:'echo run >> runs; sleep 5',direct:true});
  await g.until(()=>fs.existsSync(g.at('runs')));
  g.cut();
  assert.equal((await reply).error,'COMMAND_OUTCOME_UNKNOWN');
  assert.equal((await line.asks({action:'exec',command:'cat runs',direct:true})).stdout,'run\n');
});
test('a guest that is gone is told as before, and found again',async t=>{
  const g=await setup(t),line=g.watch();
  await line.asks({action:'probe'});
  const {port}=g.server.address();
  g.server.close();
  g.cut();
  assert.equal((await line.asks({action:'probe'})).error,'ECONNREFUSED');
  assert.equal((await line.asks({action:'probe'})).error,'ECONNREFUSED');
  g.server.listen(port,'127.0.0.1');
  await once(g.server,'listening');
  assert.equal(typeof (await line.asks({action:'probe'})).stdout,'string');
});
test('a key that cannot be read is not kept',t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'pc-'));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const {status,stdout,stderr}=spawnSync(process.execPath,['-e',`
    const {utils}=require('ssh2'),make=utils.generateKeyPairSync;let made=0;
    utils.generateKeyPairSync=(...args)=>made++?make(...args):{private:'-----BEGIN OPENSSH PRIVATE KEY-----\\nAAAA\\n-----END OPENSSH PRIVATE KEY-----\\n'};
    require('./compute.cjs').perform({action:'identity'}).then(r=>console.log(made>1,r.public_key));`],
    {cwd:__dirname,env:{...process.env,HOME:home},encoding:'utf8'});
  assert.equal(status,0,stderr);
  assert.match(stdout,/^true ssh-ed25519 /);
  assert.ok(!(utils.parseKey(fs.readFileSync(path.join(home,'.nova-debian/client'))) instanceof Error));
});
});
