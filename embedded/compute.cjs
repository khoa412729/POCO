'use strict';
const {Client,utils} = require('ssh2');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const os = require('node:os');
const net = require('node:net');
const {execFile} = require('node:child_process');
const {pipeline} = require('node:stream/promises');
const {once} = require('node:events');
const {promisify} = require('node:util');
const {setTimeout: sleep} = require('node:timers/promises');
const dir = path.join(process.env.HOME, '.nova-debian');
const identity = path.join(dir,'client');
const profile = path.join(dir,'profile.json');
const failure = code => Object.assign(new Error(code),{code});

function provision() {
  fs.mkdirSync(dir,{recursive:true,mode:0o700});
  if (!fs.existsSync(identity)) {
    // ssh2 1.17 makes a key that it cannot read once in about two hundred.
    let pair;
    do pair = utils.generateKeyPairSync('ed25519'); while(utils.parseKey(pair.private) instanceof Error);
    try { fs.writeFileSync(identity,pair.private,{mode:0o600,flag:'wx'}); }
    catch(e) { if(e.code!=='EEXIST')throw e; }
  }
  const key = utils.parseKey(fs.readFileSync(identity));
  if(key instanceof Error) throw key;
  return {public_key:key.type+' '+key.getPublicSSH().toString('base64')+' poco-android'};
}

function configure({username,port,fingerprint}) {
  if(typeof username!=='string' || !username.trim() || !Number.isInteger(port) || port<1 || port>65535 ||
     !/^SHA256:[A-Za-z0-9+/]{43}$/.test(fingerprint)) throw failure('INVALID_PROFILE');
  const pub = provision();
  writeProfile({username,port,fingerprint});
  return pub;
}
function writeProfile(value) {
  const temp = profile+'.'+crypto.randomUUID();
  fs.writeFileSync(temp,JSON.stringify(value),{mode:0o600,flag:'wx'});
  fs.renameSync(temp,profile);
}

// The already-running Debian ssh.service is reachable on the AVF VM link.
// Discover only neighbors on that link, never scan a LAN or accept a new key.
function ipv4Number(address) {
  return address.split('.').reduce((n,x)=>(n*256+Number(x))>>>0,0);
}
function sameLink(host,local) {
  if(!net.isIPv4(host)||!net.isIPv4(local?.address)||!net.isIPv4(local?.netmask))return false;
  const a=ipv4Number(host), b=ipv4Number(local.address), mask=ipv4Number(local.netmask);
  return a!==b && (a&mask)===(b&mask) && (a&~mask)!==0 && ((a|mask)>>>0)!==0xffffffff;
}
// Every IPv4 address on an AVF tap. The paired guest's subnet comes first, so a second
// tap (or a second address) cannot hide the guest that holds the pinned host key.
function guestLinks(host,interfaces=os.networkInterfaces()) {
  const links=Object.entries(interfaces).filter(([name])=>name.startsWith('avf_tap'))
    .flatMap(([name,addresses])=>addresses.filter(x=>x.family==='IPv4'&&!x.internal).map(x=>({name,...x})));
  return [...links.filter(link=>sameLink(host,link)),...links.filter(link=>!sameLink(host,link))];
}
function neighborHosts(output,link) {
  return [...new Set(output.split(/\r?\n/).map(line=>line.trim().split(/\s+/))
    .filter(parts=>parts.includes('lladdr')&&!parts.includes('FAILED')&&!parts.includes('INCOMPLETE'))
    .map(parts=>parts[0]).filter(host=>sameLink(host,link)))];
}
async function discoverGuest(link) {
  const terminal=process.env.POCO_TERMINAL || process.env.NOVA_TERMINAL;
  if(!terminal)return [];
  try {
    const {stdout}=await promisify(execFile)(process.execPath,[terminal,'-c',
      'ip -4 neigh show dev '+link.name],{timeout:5000,maxBuffer:16384});
    return neighborHosts(stdout,link);
  } catch {return [];}
}
const retryable = e => ['ECONNREFUSED','ECONNRESET','ETIMEDOUT','EPIPE','EHOSTUNREACH','ENETUNREACH','GUEST_ROUTE_UNAVAILABLE'].includes(e.code);
async function connect(settings) {
  if(!settings&&!fs.existsSync(profile)) throw failure('NOT_CONFIGURED');
  const config=settings??JSON.parse(fs.readFileSync(profile));
  if(config.transport!=='avf')return await connectAt(config,'127.0.0.1');
  const links=guestLinks(config.host);
  if(!links.length)throw failure('GUEST_ROUTE_UNAVAILABLE');
  let last=failure('GUEST_ROUTE_UNAVAILABLE');
  const tried=new Set();
  const attempt=async (host,link)=>{
    if(!sameLink(host,link)||tried.has(host))return null;
    tried.add(host);
    try {
      const c=await connectAt(config,host,link.address);
      c.guestHost=host;
      // Refresh the last successful route after a VM address change.
      if(!settings&&config.host!==host) {
        try {
          const current=JSON.parse(fs.readFileSync(profile));
          if(current.transport==='avf'&&current.username===config.username&&current.fingerprint===config.fingerprint&&current.port===config.port)
            writeProfile({...current,host});
        } catch {} // A valid authenticated connection does not depend on cache persistence.
      }
      return c;
    } catch(e){if(!retryable(e))throw e;last=e;return null;}
  };
  for(const link of links){
    const c=await attempt(config.host,link);
    if(c)return c;
  }
  for(const link of links)
    for(const host of await discoverGuest(link)){
      const c=await attempt(host,link);
      if(c)return c;
    }
  throw last;
}
async function connectAt({username,port,fingerprint},host,localAddress) {
  const c = new Client();
  let rejected = false;
  c.on('error',()=>{}); // surfaced by ready or the active channel
  const ready = once(c,'ready');
  try {
    c.connect({host,username,port,...(localAddress?{localAddress,readyTimeout:4000}:{}),privateKey:fs.readFileSync(identity),
      keepaliveInterval:12000,algorithms:{serverHostKey:['ssh-ed25519']},
      hostVerifier:key=>{
        rejected = 'SHA256:'+crypto.createHash('sha256').update(key).digest('base64url')
          .replaceAll('-','+').replaceAll('_','/') !== fingerprint;
        return !rejected;
      }});
    await ready;
    // Forwarded interactive replies share this TCP stream. Waiting for a
    // delayed ACK between short SSH packets adds a full pause to each probe.
    c.setNoDelay(true);
    return c;
  } catch(e) {
    c.destroy();
    if(rejected) throw failure('HOST_KEY_MISMATCH');
    if(e.level==='client-authentication') throw failure('AUTH_FAILED');
    if(e.level==='client-timeout') throw failure('ETIMEDOUT');
    throw e;
  }
}

async function run(c, command, {pty,stdin,stream=false}={}) {
  const opt = pty ? {pty:{term:process.env.TERM||'xterm',rows:process.stdout.rows||24,cols:process.stdout.columns||80}} : {};
  const ch = await promisify(c.exec.bind(c))(command,opt);
  const out=[],err=[];
  const resize = () => ch.setWindow(process.stdout.rows||24,process.stdout.columns||80,0,0);
  const closed = once(ch,'close');
  if(stream) {
    ch.pipe(process.stdout,{end:false});ch.stderr.pipe(process.stderr,{end:false});
    if(pty)process.stdout.on('resize',resize);
    process.stdin.pipe(ch);
  } else {
    ch.on('data',b=>out.push(b));ch.stderr.on('data',b=>err.push(b));
    ch.end(stdin??'');
  }
  try {
    // ssh2 repeats the exit tuple on close after stdout drains. A fast
    // command can emit exit before the promise continuation attaches.
    const [code,signal]=await closed;
    if(code==null && !signal) throw failure('COMMAND_OUTCOME_UNKNOWN');
    return {exit_code:code??null,signal:signal??null,stdout:Buffer.concat(out).toString(),stderr:Buffer.concat(err).toString()};
  } finally {
    process.stdout.off('resize',resize);
    if(stream){process.stdin.unpipe(ch);process.stdin.pause();}
  }
}

// Ways back to Android for the time of one command. Each opens again on every connection.
function relay(open,sockets) {
  const channel=open(),socket=net.connect(8765,'127.0.0.1');
  sockets.add(socket);
  socket.on('error',()=>channel.destroy());
  channel.on('error',()=>socket.destroy());
  socket.on('close',()=>{sockets.delete(socket);channel.destroy();});
  channel.on('close',()=>socket.destroy());
  channel.pipe(socket).pipe(channel);
}
function tcpWay() {
  const sockets=new Set();
  const arrive=(info,accept,reject)=>info.destPort===8765?relay(accept,sockets):reject();
  return {
    command:text=>text,
    async open(c){c.on('tcp connection',arrive);await promisify(c.forwardIn.bind(c))('127.0.0.1',8765);},
    async close(c){
      c.off('tcp connection',arrive);
      for(const socket of sockets)socket.destroy();
      await promisify(c.unforwardIn.bind(c))('127.0.0.1',8765);
    },
  };
}
// A private per-request UNIX socket avoids creating a guest TCP listening
// port (which Android Terminal would advertise for host forwarding).
const shellQuote = value => "'" + String(value).replaceAll("'", "'\\''") + "'";
async function socketWay(c) {
  const prepared=await run(c,'mktemp -d /tmp/poco-android.XXXXXXXX');
  if(prepared.exit_code!==0)throw failure('GUEST_SOCKET_SETUP_FAILED');
  const dir=prepared.stdout.trim(),socketPath=dir+'/android.sock',sockets=new Set();
  const arrive=(info,accept,reject)=>info.socketPath===socketPath?relay(accept,sockets):reject();
  return {
    command:text=>'export POCO_ANDROID_SOCKET='+shellQuote(socketPath)+' NOVA_ANDROID_SOCKET='+shellQuote(socketPath)+';\n'+text,
    async open(c,again){
      // sshd leaves the file of a dropped connection, and it is in the way of the next one.
      if(again)await run(c,'rm -f -- '+shellQuote(socketPath));
      c.on('unix connection',arrive);
      await promisify(c.openssh_forwardInStreamLocal.bind(c))(socketPath);
    },
    async close(c){
      c.off('unix connection',arrive);
      for(const socket of sockets)socket.destroy();
      await promisify(c.openssh_unforwardInStreamLocal.bind(c))(socketPath).catch(()=>{});
      await run(c,'rm -f -- '+shellQuote(socketPath)+'; rmdir -- '+shellQuote(dir)).catch(()=>{});
    },
  };
}

// A command as a job in the guest: a dropped connection ends neither the command nor what it says,
// and a new connection goes on where the last one stopped. guest-system/job/poco-job has the frames.
const SERVE='exec poco-job serve', NO_JOB=[69,127], PIECE=65536; // 127: the guest has no poco-job
const RECONNECT_MS=Number(process.env.POCO_RECONNECT_MS||120000);
class Job {
  constructor(command,{stream,stdin}) {
    Object.assign(this,{id:crypto.randomUUID(),command,stream,at:{o:0,e:0},said:{o:[],e:[]},known:false,ending:false,channel:null,full:new Set()});
    // Input from byte `had` on: what the guest has not confirmed, it may ask for again.
    this.input=[];this.had=0;this.inputEnded=!stream;
    if(!stream){if(stdin)this.input.push(Buffer.from(stdin));return;}
    this.listeners=[[process.stdin,'data',b=>{this.input.push(b);this.feed(b);this.flow();}],
      [process.stdin,'end',()=>{this.inputEnded=true;this.send('c\n');}],
      [process,'SIGINT',()=>this.stop()],[process,'SIGTERM',()=>this.stop()],[process.stdout,'error',()=>this.stop()]];
    for(const [source,event,f] of this.listeners)source.on(event,f);
    process.stdin.pause();
  }
  send(data){if(this.channel?.writable)this.channel.write(data);}
  feed(data) {
    for(let i=0;i<data.length;i+=PIECE){
      const piece=data.subarray(i,i+PIECE);
      this.send('i '+piece.length+'\n');
      this.send(piece);
    }
  }
  /** Read on from the caller, once the connection has room. */
  flow() {
    if(!this.stream)return;
    if(this.channel?.writableNeedDrain){
      process.stdin.pause();
      this.channel.once('drain',()=>process.stdin.resume());
    } else process.stdin.resume();
  }
  /** The guest has the input up to here. */
  taken(count) {
    while(this.input.length&&this.had+this.input[0].length<=count)this.had+=this.input.shift().length;
  }
  /** The caller wants no more of it. Asked twice, only this client ends. */
  stop() {
    if(this.ending)process.exit(1);
    this.ending=true;
    this.channel?.resume(); // it may be waiting for a reader that is gone
    this.send('t\n');
  }
  say(kind,data) {
    this.at[kind]+=data.length;
    if(!this.stream)this.said[kind].push(data);
    else if(!this.ending){
      const to=kind==='o'?process.stdout:process.stderr;
      if(to.write(data))return;
      this.channel.pause();
      // One piece from the guest can hold many of these. They wait for the reader together.
      if(this.full.has(to))return;
      this.full.add(to);
      to.once('drain',()=>{this.full.delete(to);if(!this.full.size)this.channel?.resume();});
    }
  }
  /** The guest is there and has `stdin` bytes of the input. */
  hello({stdin,closed}) {
    this.known=true;
    if(this.ending)this.send('t\n');
    if(!closed){
      this.taken(stdin);
      let skip=stdin-this.had;
      for(const data of this.input){this.feed(data.subarray(skip));skip=0;}
      if(this.inputEnded)this.send('c\n');
    }
    this.flow();
  }
  /** One connection's part. Resolves with the result; CONNECTION_LOST means come back. */
  async attach(c) {
    const ch=await promisify(c.exec.bind(c))(SERVE).catch(()=>{throw failure('CONNECTION_LOST');});
    ch.on('error',()=>{});ch.stderr.resume();
    this.channel=ch;
    try {
      return await new Promise((resolve,reject)=>{
        let left=Buffer.alloc(0);
        ch.on('data',data=>{
          left=left.length?Buffer.concat([left,data]):data;
          for(let end;(end=left.indexOf(10))>=0;){
            const kind=String.fromCharCode(left[0]),value=left.toString('utf8',2,end++);
            const size='oe'.includes(kind)?Number(value):0;
            if(left.length<end+size)return;
            if(size)this.say(kind,left.subarray(end,end+size));
            left=left.subarray(end+size);
            if(kind==='h')this.hello(JSON.parse(value));
            if(kind==='a')this.taken(Number(value));
            if(kind==='x'){ch.write('k\n');resolve(JSON.parse(value));}
          }
        });
        ch.on('close',code=>reject(Object.assign(failure(code==null?'CONNECTION_LOST':
          !this.known&&NO_JOB.includes(code)?'NO_JOB':'COMMAND_OUTCOME_UNKNOWN'),{job:this.id})));
        ch.write(JSON.stringify({id:this.id,command:this.command,out:this.at.o,err:this.at.e,start:!this.known})+'\n');
      });
    } finally {
      this.channel=null;
      if(this.stream)process.stdin.pause();
    }
  }
  answer({state,exit_code,signal,reason,error}) {
    if(state==='cut')throw Object.assign(failure('COMMAND_CUT_OFF'),{job:this.id,reason});
    if(state==='unknown')throw Object.assign(failure('COMMAND_OUTCOME_UNKNOWN'),{job:this.id});
    if(state==='failed'){this.say('e',Buffer.from(error+'\n'));exit_code=126;signal=null;}
    return {exit_code,signal,stdout:Buffer.concat(this.said.o).toString(),stderr:Buffer.concat(this.said.e).toString()};
  }
  release() {
    for(const [source,event,f] of this.listeners??[])source.off(event,f);
    if(this.stream)process.stdin.pause();
  }
}
/** Runs a command on `link.c`, which is replaced when the connection drops. */
async function execute(link,action,text,{stream,stdin,direct}) {
  const way=action==='exec-android'?await socketWay(link.c):action==='exec-android-tcp'?tcpWay():null;
  const command=way?way.command(text):text;
  await way?.open(link.c);
  try {
    if(direct)return await run(link.c,command,{stream,stdin});
    const job=new Job(command,{stream,stdin});
    try {
      for(;;){
        try{return job.answer(await job.attach(link.c));}
        catch(e){
          if(e.code==='NO_JOB')break;
          if(e.code!=='CONNECTION_LOST')throw e;
        }
        link.c.destroy();
        try{
          link.c=await reach(RECONNECT_MS);
          await way?.open(link.c,true);
        }catch{throw Object.assign(failure('COMMAND_OUTCOME_UNKNOWN'),{job:job.id});}
      }
    } finally {job.release();}
    return await run(link.c,command,{stream,stdin});
  } finally {await way?.close(link.c).catch(()=>{});}
}

async function transfer(c,op,local,remote) {
  const s = await promisify(c.sftp.bind(c))();
  const hash = crypto.createHash('sha256');
  // SFTP v3 rename on OpenSSH uses link(2), unsupported on Android's shared
  // VirtioFS. Reserve the final name exclusively and remove only our own partial.
  const tmp = op==='put'?remote:local+'.poco-'+crypto.randomUUID();
  let created=false;
  try {
    const src = op==='put'?fs.createReadStream(local):s.createReadStream(remote);
    const dst = op==='put'?s.createWriteStream(tmp,{flags:'wx',mode:0o600}):fs.createWriteStream(tmp,{flags:'wx',mode:0o600});
    dst.once('open',()=>{created=true;});
    let bytes=0;
    src.on('data',chunk=>{hash.update(chunk);bytes+=chunk.length;});
    await pipeline(src,dst);
    if(op==='get'){fs.copyFileSync(tmp,local,fs.constants.COPYFILE_EXCL);fs.unlinkSync(tmp);}
    return {bytes,sha256:hash.digest('hex')};
  } catch(e) {
    if(op==='put'){
      if(created)await promisify(s.unlink.bind(s))(tmp).catch(()=>{});
    } else fs.rmSync(tmp,{force:true});
    throw e;
  } finally {s.end();}
}

async function exercise(c) {
  const ch=await promisify(c.exec.bind(c))('stty size; read x; stty size; echo "LINE:$x"',{pty:{rows:25,cols:83}});
  let data='';
  const closed=once(ch,'close');
  const first=once(ch,'data');
  ch.on('data',b=>{data+=b;});
  await first;
  ch.setWindow(39,106,0,0);
  ch.write('POCO-PTY\n');
  await closed;
  const commands=await Promise.all([0,1,2,3].map(i=>run(c,'printf '+i)));
  return {pty:/25 83/.test(data)&&/39 106/.test(data)&&data.includes('LINE:POCO-PTY'),
          concurrent:commands.every((r,i)=>r.stdout===String(i)&&r.exit_code===0)};
}

/** A connection, tried again for `windowMs` while the guest is away. `wake` may start the guest once. */
async function reach(windowMs,wake) {
  const start=performance.now();
  for(let delay=200;;delay=Math.min(2500,delay*2)){
    try{return await connect();}
    catch(e){
      if(!retryable(e))throw e;
      if(wake){
        const requested=await wake();
        wake=null;
        if(requested)windowMs=Math.max(windowMs,Number(process.env.POCO_VM_WAIT_MS||process.env.NOVA_VM_WAIT_MS||60000));
      }
      if(performance.now()-start+delay>windowMs)throw e;
      await sleep(delay);
    }
  }
}
async function answer(link,p,{stream=false,work}={}) {
  const c=link.c;
  if(p.action==='probe'){
    const direct=JSON.parse(fs.readFileSync(profile)).transport==='avf';
    const seen=await run(c,'id -un; uname -m; cat /proc/sys/kernel/random/boot_id; systemctl is-active '+(direct?'ssh.service':'nova-debian-bridge.service'));
    // For the owner's screen: names of the programs at work in the guest, without their arguments.
    if(work&&seen.exit_code===0)await run(c,work.LIST).then(r=>{seen.work=work.guest(r.stdout);}).catch(()=>{});
    return seen;
  }
  if(p.action==='exercise')return await exercise(c);
  if(['put','get'].includes(p.action))return await transfer(c,p.action,p.local,p.remote);
  // A terminal is a live conversation: it ends with its connection.
  if(p.action==='pty')return await run(c,p.command,{stream,pty:true,stdin:p.stdin});
  if(p.action==='exec'||p.action==='exec-android'||p.action==='exec-android-tcp')
    return await execute(link,p.action,p.command,{stream,stdin:p.stdin,direct:p.direct});
  throw failure('UNKNOWN_ACTION');
}
async function perform(p,stream=false,wake,work) {
  if(p.action==='identity')return provision();
  if(p.action==='configure')return configure(p);
  const link={c:await reach(Number(p.wait_ms||0),wake)};
  try{return await answer(link,p,{stream,work});}
  finally {link.c.end();}
}

/**
 * Answers one question after another over one login. The app looks at the guest every ten seconds, and
 * each login of its own ran the guest's session set-up, filled its journal and woke its processor.
 */
const SILENT_MS=3000;
function watcher(work) {
  let held=null;
  const drop=()=>{held?.destroy();held=null;};
  const open=async()=>{
    const c=await reach(0);
    c.on('close',()=>{if(held===c)held=null;});
    return held=c;
  };
  return async p=>{
    for(;;){
      const kept=held!==null,c=held??await open();
      // A guest that went away without a word leaves a login that never answers.
      const timer=kept&&p.action==='probe'?setTimeout(()=>c.destroy(),SILENT_MS):null;
      try{return await answer({c},p,{work});}
      catch(e){
        if(held===c)drop();
        // Only looking is done again. A command may have run.
        if(kept&&p.action==='probe')continue;
        throw e;
      } finally {clearTimeout(timer);}
    }
  };
}
module.exports={perform,watcher,sameLink,neighborHosts,guestLinks};
