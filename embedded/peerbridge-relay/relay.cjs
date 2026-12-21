"use strict";
// PeerBridge relay: LAN 0.0.0.0:48765 -> Debian guest sshd :48765.
// Identity is checked end-to-end by the pinned SSH host key, so finding the guest by port scan is safe.
const net=require("node:net"),os=require("node:os"),fs=require("node:fs"),path=require("node:path");
const PORT=48765,CACHE=path.join(__dirname,"guest-ip.txt");
let guest=process.env.PEER_GUEST||(fs.existsSync(CACHE)?fs.readFileSync(CACHE,"utf8").trim():"10.149.246.153");
const probe=(h,ms)=>new Promise(r=>{const s=net.connect(PORT,h);const d=ok=>{s.destroy();r(ok)};s.setTimeout(ms,()=>d(false));s.once("connect",()=>d(true));s.once("error",()=>d(false))});
// The relay listens on 0.0.0.0, so a probe of one of its own addresses reaches the relay itself.
const ownAddresses=()=>new Set(Object.values(os.networkInterfaces()).flat().filter(Boolean).map(a=>a.address));
async function findGuest(){
 const self=ownAddresses();
 if(!self.has(guest)&&await probe(guest,800))return guest;
 const subs=[];for(const[n,l]of Object.entries(os.networkInterfaces()))if(/avf|tap/i.test(n))for(const a of l||[])if(a.family==="IPv4")subs.push(a.address.split(".").slice(0,3).join("."));
 for(const s of subs){const hs=[];for(let i=1;i<255;i++)if(!self.has(s+"."+i))hs.push(s+"."+i);
  for(let i=0;i<hs.length;i+=64){const r=await Promise.all(hs.slice(i,i+64).map(async h=>(await probe(h,400))?h:null));const hit=r.find(Boolean);
   if(hit){guest=hit;try{fs.writeFileSync(CACHE,hit)}catch{}console.log(new Date().toISOString(),"guest ->",hit);return hit}}}
 return null;
}
net.createServer(async c=>{c.pause();c.on("error",()=>{});const h=await findGuest();if(!h)return c.destroy();
 const g=net.connect(PORT,h);const end=()=>{c.destroy();g.destroy()};g.on("error",end);c.on("close",end);g.on("close",end);c.pipe(g);g.pipe(c);c.resume()})
 .on("error",e=>{console.error(e.message);process.exit(1)})
 .listen(PORT,"0.0.0.0",()=>console.log(new Date().toISOString(),"relay up, guest",guest));
