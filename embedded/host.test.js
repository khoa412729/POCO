const test=require("node:test");
const assert=require("node:assert/strict");
const fs=require("node:fs");
const path=require("node:path");
const os=require("node:os");
const {spawnSync}=require("node:child_process");

test("timestamped device authorization is passed to the parent, absent from status",t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),"poco-host-"));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const example="https://mcp.desktopcommander.app/example?test=fixture";
  // Android starts the remote CLI itself. Only its stdio worker and descendants
  // inherit DC_REMOTE_DEVICE, including a test launched from an RDC session.
  const env={...process.env,HOME:home};
  delete env.DC_REMOTE_DEVICE;
  const result=spawnSync(process.execPath,["-e",[
    'require("./host.cjs");',
    'console.log("[01:23:45]    1. Verify this device in your browser:");',
    'console.log("[01:23:45]     "+process.argv[3]);'
  ].join("\n"),"poco","remote",example],{cwd:__dirname,env,encoding:"utf8"});
  assert.equal(result.status,0);
  assert.ok(result.stdout.split("\n").includes(example));
  assert.deepEqual(JSON.parse(fs.readFileSync(path.join(home,".nova-rdc-state"))),{step:"link_sent"});
});

test("remote stdio starts in persistent HOME without overriding nested commands",t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),"poco-cwd-"));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  for(const [script,expected] of [
    ["/payload/node_modules/@wonderwhy-er/desktop-commander/dist/index.js",home],
    ["/some/project/index.js",__dirname]
  ]){
    const r=spawnSync(process.execPath,["-e",'require("./host.cjs");console.log(process.cwd())',script],
      {cwd:__dirname,env:{...process.env,HOME:home,DC_REMOTE_DEVICE:"true"},encoding:"utf8"});
    assert.equal(r.status,0,r.stderr);
    assert.equal(r.stdout.trim(),expected);
  }
});

test("a nested command with a remote argument cannot overwrite device state",t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),"poco-child-"));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const file=path.join(home,".nova-rdc-state");
  fs.writeFileSync(file,JSON.stringify({step:"connected"}));
  const r=spawnSync(process.execPath,["-e",'require("./host.cjs");console.log("Requesting device code")',"child","remote"],
    {cwd:__dirname,env:{...process.env,HOME:home,DC_REMOTE_DEVICE:"true"},encoding:"utf8"});
  assert.equal(r.status,0,r.stderr);
  assert.deepEqual(JSON.parse(fs.readFileSync(file)),{step:"connected"});
});

test('worker reports running child count and clears it on exit',t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'poco-work-'));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const r=spawnSync(process.execPath,['-e',[
    'require("./host.cjs");',
    'const cp=require("node:child_process"),fs=require("node:fs"),a=require("node:assert/strict");',
    'const state=()=>JSON.parse(fs.readFileSync(process.env.HOME+"/.nova-rdc-work"));',
    'const p=cp.spawn(process.execPath,["-e","setTimeout(()=>{},150)"]);',
    'a.equal(state().active,1);a.deepEqual(state().items[0].names,["node"]);a.equal(JSON.stringify(state()).includes("setTimeout"),false);p.on("close",()=>{a.equal(state().active,0);console.log("WORK_COUNT_OK")});'
  ].join('\n'),'/payload/node_modules/@wonderwhy-er/desktop-commander/dist/index.js'],
    {cwd:__dirname,env:{...process.env,HOME:home,DC_REMOTE_DEVICE:'true'},encoding:'utf8'});
  assert.equal(r.status,0,r.stderr);assert.match(r.stdout,/WORK_COUNT_OK/);
});

test('shutdown receipt distinguishes local exit from unverified remote effects', async t=>{
  const {spawn}=require('node:child_process'),{once}=require('node:events');
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'poco-receipt-'));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const entry=path.join(home,'node_modules/@wonderwhy-er/desktop-commander/dist/index.js');
  fs.mkdirSync(path.join(path.dirname(entry),'utils'),{recursive:true});
  fs.writeFileSync(path.join(path.dirname(entry),'package.json'),'{"type":"module"}');
  fs.writeFileSync(path.join(path.dirname(entry),'utils/process-tree.js'),
    "export async function terminateProcessTree(child){child.kill('SIGTERM');}");
  const worker=spawn(process.execPath,['-e',[
    'require('+JSON.stringify(path.join(__dirname,'host.cjs'))+');',
    'const child=require("node:child_process").spawn(process.execPath,["-e","setTimeout(()=>{},60000)"]);',
    'console.log(child.pid);'
  ].join('\n'),entry],{cwd:__dirname,env:{...process.env,HOME:home,DC_REMOTE_DEVICE:'true'},stdio:['ignore','pipe','pipe']});
  const exited=once(worker,'exit');
  const [line]=await once(worker.stdout,'data');
  const pid=Number(String(line).trim());
  assert.ok(pid>0);
  worker.kill('SIGTERM');
  const [code]=await exited;
  assert.equal(code,0);
  const receipt=JSON.parse(fs.readFileSync(path.join(home,'.nova-rdc-shutdown.json')));
  assert.equal(receipt.state,'completed');
  assert.equal(receipt.processes.length,1);
  assert.equal(receipt.processes[0].pid,pid);
  assert.equal(receipt.processes[0].local_exit_observed,true);
  assert.equal(receipt.processes[0].remote_effect,'not_verified');
});

test('AVF route discovery uses only valid neighbors on the actual VM link',()=>{
 const {sameLink,neighborHosts}=require('./compute.cjs');
 const link={address:'10.110.134.97',netmask:'255.255.255.0'};
 assert.equal(sameLink('10.110.134.153',link),true);
 for(const host of ['10.110.134.97','10.110.134.0','10.110.134.255','192.168.1.85','127.0.0.1','invalid'])
  assert.equal(sameLink(host,link),false);
 assert.deepEqual(neighborHosts('10.110.134.153 lladdr aa:bb:cc:dd:ee:ff REACHABLE\n10.110.134.11 FAILED\n192.168.1.1 lladdr aa:bb:cc:dd:ee:ff STALE\n10.110.134.153 lladdr aa:bb:cc:dd:ee:ff STALE',link),['10.110.134.153']);
});


test('AVF links put the paired guest subnet first, on any tap or address',()=>{
 const {guestLinks}=require('./compute.cjs');
 const v4=(address)=>({address,netmask:'255.255.255.0',family:'IPv4',internal:false});
 const interfaces={
  avf_tap0:[v4('10.0.2.1')],
  wlan0:[v4('10.110.134.20')],
  avf_tap1:[{address:'fe80::1',netmask:'ffff:ffff:ffff:ffff::',family:'IPv6',internal:false},v4('10.20.0.1'),v4('10.110.134.97')],
 };
 assert.deepEqual(guestLinks('10.110.134.153',interfaces).map(x=>[x.name,x.address]),
  [['avf_tap1','10.110.134.97'],['avf_tap0','10.0.2.1'],['avf_tap1','10.20.0.1']]);
 // No saved address on any tap keeps interface order for discovery; no tap is no route.
 assert.deepEqual(guestLinks('192.168.1.85',interfaces).map(x=>x.address),['10.0.2.1','10.20.0.1','10.110.134.97']);
 assert.deepEqual(guestLinks('10.110.134.153',{wlan0:[v4('10.110.134.20')]}),[]);
});

test('RDC status recognizes real lifecycle lines, ignores tool payload, and clears a recovered DNS error',t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'poco-dns-'));
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}));
  const env={...process.env,HOME:home}; delete env.DC_REMOTE_DEVICE;
  const result=spawnSync(process.execPath,['-e',[
    'require("./host.cjs");',
    'const fs=require("node:fs"),a=require("node:assert/strict");',
    'const state=()=>JSON.parse(fs.readFileSync(process.env.HOME+"/.nova-rdc-state"));',
    'console.log("[02:00:00] - ❌ Device startup failed: getaddrinfo ENOTFOUND example.com");',
    'a.equal(state().issue,"ENOTFOUND");',
    'console.log("[02:00:00] 🔧 Received tool call abc: echo Status: Online");',
    'a.equal(state().issue,"ENOTFOUND");',
    'console.log("[02:00:01] ✅ Channel subscribed (recovered after 2 attempts)");',
    'a.deepEqual(state(),{step:"connected"});',
    'console.log("[02:00:02] [DEBUG] Calling MCP tool: echo Device startup failed: ENOTFOUND");',
    'a.deepEqual(state(),{step:"connected"});'
  ].join("\n"),"poco","remote"],{cwd:__dirname,env,encoding:"utf8"});
  assert.equal(result.status,0,result.stderr);
});

test('preloaded worker threads inherit the private mask without taking over RDC', t => {
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'poco-thread-'));
  t.after(() => fs.rmSync(home, {recursive: true, force: true}));
  const child = spawnSync(process.execPath, ['-e', `
    const {Worker} = require('node:worker_threads');
    const worker = new Worker(
      'require("node:worker_threads").parentPort.postMessage(process.umask())',
      {eval: true}
    );
    worker.on('message', mask => console.log(JSON.stringify([process.umask(), mask])));
  `], {
    env: {...process.env, HOME: home, NODE_OPTIONS: '--require=' + JSON.stringify(path.join(__dirname,'host.cjs'))},
    encoding: 'utf8'
  });
  assert.equal(child.status, 0, child.stderr);
  assert.deepEqual(JSON.parse(child.stdout), [0o077, 0o077]);
  assert.deepEqual(fs.readdirSync(home), []);
});

test('the owner sees program names and places, never arguments',()=>{
  const {read,started,guest}=require('./work.cjs');
  const phone='node "$POCO" exec "cd ~/x && TOKEN=abc git push -u origin private && gh pr create --title hello" </dev/null';
  assert.deepEqual(read(phone),{names:['git push','gh pr'],place:'debian'});
  assert.deepEqual(read('node "$POCO_TERMINAL" -c "dumpsys battery; pm path com.x" </dev/null'),{names:['dumpsys battery','pm path'],place:'shell'});
  assert.deepEqual(started('/system/bin/sh',['-c','sudo timeout 60 python3 -u tests/device_ui.py --key hunter']),{names:['device_ui.py'],place:'phone'});
  assert.deepEqual(read('cat <<EOF > /tmp/x\npassword hunter\nEOF\nls'),{names:['cat','ls'],place:'phone'});
  assert.deepEqual(read('sleep 20'),{names:['sleep'],place:'phone'});
  assert.deepEqual(guest([
    ' 1 0 90000 init.scope /sbin/init',' 60 1 80000 agent.service python3 agent.py',
    ' 100 1 3600 session-4.scope claude --resume secret',' 101 100 20 session-4.scope /bin/bash -c git push',' 102 101 19 session-4.scope git push origin private',
    ' 200 1 9000 actions.runner.x.service /home/u/bin/Runner.Listener run',' 201 200 300 actions.runner.x.service /home/u/bin/Runner.Worker spawn',
    ' 202 201 200 actions.runner.x.service /usr/bin/java -Xmx org.gradle.Daemon',' 300 50 5 session-9.scope python3 -c secret'].join('\n')),
    [{name:'claude',seconds:3600,doing:'git push'},{name:'Runner.Worker',seconds:300,doing:'java'},{name:'python3',seconds:5}]);
  // A job is the program it runs, not poco-job around it. Waiting for one is not work.
  assert.deepEqual(guest([
    ' 10 1 700 poco-job-a.scope /usr/bin/python3 -IS /usr/local/bin/poco-job run secret',' 11 10 700 poco-job-a.scope /bin/bash -c make secret',
    ' 12 11 699 poco-job-a.scope make -j8',' 13 12 4 poco-job-a.scope npm ci --token secret',
    ' 20 1 60 session-3.scope /usr/bin/python3 -IS /usr/local/bin/poco-job serve',' 21 1 60 session-4.scope python3 /usr/local/bin/poco-job follow a'].join('\n')),
    [{name:'make',seconds:699,doing:'npm ci'}]);
});
