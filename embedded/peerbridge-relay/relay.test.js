const test=require("node:test");
const assert=require("node:assert/strict");
const fs=require("node:fs");
const path=require("node:path");
const vm=require("node:vm");

const SOURCE=fs.readFileSync(path.join(__dirname,"relay.cjs"),"utf8");
const SELF="10.9.9.25",GUEST="10.9.9.153";

// Loads the relay with fake net, os and fs modules. Hosts in `listening` accept
// connections on the relay port. On the phone the relay listens on 0.0.0.0, so
// its own tap address accepts them too.
function relay({cache,listening}){
  const files={},connects=[];let handler;
  const net={
    connect(port,host){
      connects.push(host);
      const listeners={};
      const s={host,
        setTimeout(){},destroy(){},resume(){},pipe(){},
        on(e,f){(listeners[e]??=[]).push(f);return s},
        once(e,f){return s.on(e,f)}};
      setImmediate(()=>(listeners[listening.has(host)?"connect":"error"]||[]).forEach(f=>f()));
      return s},
    createServer(h){handler=h;const srv={on:()=>srv,listen:(p,a,cb)=>cb()};return srv}};
  const os={networkInterfaces:()=>({lo:[{family:"IPv4",address:"127.0.0.1"}],avf_tap_fixed:[{family:"IPv4",address:SELF}]})};
  const cacheFile=path.join("/relay","guest-ip.txt");
  if(cache)files[cacheFile]=cache;
  const fakeFs={existsSync:f=>f in files,readFileSync:f=>files[f],writeFileSync:(f,v)=>{files[f]=v}};
  const modules={"node:net":net,"node:os":os,"node:fs":fakeFs,"node:path":path};
  vm.runInNewContext(SOURCE,{require:m=>modules[m],__dirname:"/relay",process:{env:{},exit(){}},console:{log(){},error(){}},setImmediate});
  // One client connection: resolves with the host it was forwarded to, or null if dropped.
  const connect=()=>new Promise(resolve=>{
    let pipedTo=null;
    const client={pause(){},on(){},resume(){},
      destroy(){resolve(null)},
      pipe(g){pipedTo=g.host;setImmediate(()=>resolve(pipedTo))}};
    handler(client)});
  return {connect,connects,cache:()=>files[cacheFile]};
}

test("a cached address of the relay itself is not taken for the guest",async()=>{
  // 21 December: after a phone restart the tap subnet changed and the scan cached
  // the phone's own tap address, so the relay connected to itself.
  const r=relay({cache:SELF,listening:new Set([SELF,GUEST])});
  assert.equal(await r.connect(),GUEST);
  assert.equal(r.cache(),GUEST);
  assert.ok(!r.connects.includes(SELF));
});

test("the scan skips the relay's own address after the subnet changes",async()=>{
  const r=relay({cache:"10.149.246.153",listening:new Set([SELF,GUEST])});
  assert.equal(await r.connect(),GUEST);
  assert.equal(r.cache(),GUEST);
});

test("a reachable cached guest is used without a scan",async()=>{
  const r=relay({cache:GUEST,listening:new Set([SELF,GUEST])});
  assert.equal(await r.connect(),GUEST);
  assert.deepEqual(r.connects,[GUEST,GUEST]);
});

test("no guest drops the client",async()=>{
  const r=relay({cache:GUEST,listening:new Set([SELF])});
  assert.equal(await r.connect(),null);
});
