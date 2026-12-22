// E1b: whole phone offline, on battery, locked, held awake by one wake lock (WakeHold). Usage: node e1b.cjs <window seconds> <spec:task>...
// The network is cut only if the wake lock is confirmed. Two independent timers turn it back on: WakeHold (shell user) and a detached node process.
// Only what was on before is turned on again.
const fs=require('fs'),path=require('path'),{spawn,execFile}=require('child_process'),{promisify}=require('util'),ex=promisify(execFile);
const term=path.join(path.dirname(process.env.POCO),'poco-terminal.cjs'),W=Number(process.argv[2]||420),tasks=process.argv.slice(3),id=new Date().toISOString().replace(/[-:T]/g,'').slice(0,14);
const dir=path.join(__dirname,'e1b-'+id);fs.mkdirSync(dir);const T0=Date.now(),tl=[],sleep=ms=>new Promise(r=>setTimeout(r,ms));
const log=(ev,data)=>{tl.push({t_s:+((Date.now()-T0)/1000).toFixed(1),iso:new Date().toISOString(),ev,data});fs.writeFileSync(path.join(dir,'timeline.json'),JSON.stringify(tl,null,1))};
const sh=async(c,to=20000)=>{try{return (await ex('node',[term,'-T','-c',c],{timeout:to,maxBuffer:8e6})).stdout.trim()}catch(e){return 'ERR '+String(e.stderr||e.message).slice(0,200)}};
const dev=async()=>{try{const d=JSON.parse((await ex('node',[process.env.POCO,'android','capability','{"op":"device"}'],{timeout:20000,maxBuffer:8e6})).stdout);return {transports:d.network&&d.network.transports,validated:d.network&&d.network.validated,interactive:d.interactive,locked:d.locked,battery:d.battery_level}}catch(e){return {error:String(e.message).slice(0,120)}}};
const net=async()=>{const r={};try{const c=new AbortController(),t=setTimeout(()=>c.abort(),4000);r.http=(await fetch('https://connectivitycheck.gstatic.com/generate_204',{signal:c.signal})).status;clearTimeout(t)}catch(e){r.http='FAIL '+(e.cause&&e.cause.code||e.name)}r.ping=(await sh('ping -c 1 -W 2 8.8.8.8 2>&1 | tail -1',8000));return r};
(async()=>{
 const wifi=await sh('settings get global wifi_on'),data=await sh('settings get global mobile_data');const back=[wifi!=='0'&&'svc wifi enable',data==='1'&&'svc data enable'].filter(Boolean).join('; ')||'true';
 log('start',{window_s:W,tasks,wifi,data,back,pid:process.pid});log('before',{dev:await dev(),net:await net()});
 await sh("mkdir -p /data/local/tmp/poco-wh; CLASSPATH=/data/local/tmp/poco-wh/wh.zip setsid nohup app_process / WakeHold "+W+" dim '"+back+"' > /data/local/tmp/poco-wh/log.txt 2>&1 &");await sleep(4000);
 const held=await sh('cat /data/local/tmp/poco-wh/log.txt; dumpsys power | grep -E "poco-research|mWakefulness="');log('wake_lock',held);if(!/WAKE_LOCK.*poco-research/.test(held)||!/Awake/.test(held)){log('abort','no wake lock, network not touched');await sh('touch /data/local/tmp/wh_stop');return}
 const dm=spawn('node',['-e',"setTimeout(()=>require('child_process').execFile('node',[process.argv[1],'-T','-c',process.argv[2]],()=>{require('fs').appendFileSync(process.argv[3],'fired '+new Date().toISOString());process.exit(0)}),"+(W+20)*1000+")",term,back,path.join(dir,'deadman.log')],{detached:true,stdio:'ignore'});dm.unref();log('deadman',{pid:dm.pid,s:W+20});
 try{
  log('cut',await sh('svc wifi disable; svc data disable; echo rc=$?'));let d;for(let i=0;i<20;i++){await sleep(1000);d=await dev();if(d.transports&&!d.transports.length)break}const n=await net();log('offline',{dev:d,net:n});if(typeof n.http==='number')throw Error('still online, tasks not run');
  for(const t of tasks){const left=W-45-(Date.now()-T0)/1000;if(left<100){log('skip',{t,left});continue}const [spec,name]=t.split(':'),tag='e1b_'+name+'-'+id,fd=fs.openSync(path.join(dir,name+'.out'),'w');
   const h=spawn('node',['agent_run2.cjs',spec,'--task',name,'--tag',tag,'--stuck','0'],{cwd:__dirname,stdio:['ignore',fd,fd]});log('task_start',{t,pid:h.pid});
   const r=await new Promise(res=>{const k=setTimeout(async()=>{h.kill();await sh('am force-stop local.poco.research');res('stopped at the window limit')},left*1000);h.on('exit',c=>{clearTimeout(k);res('exit '+c)})});log('task_end',{t,r,dev:await dev(),net:await net()})}
 }catch(e){log('error',String(e))}
 finally{log('restore',await sh(back+'; echo rc=$?'));let s;for(let i=0;i<90;i++){s=await dev();if(s.validated)break;await sleep(1000)}log('online',{dev:s,net:await net()});await sh('touch /data/local/tmp/wh_stop');try{process.kill(dm.pid)}catch{}log('done')}
})().catch(async e=>{log('fatal',String(e.stack));await sh('svc wifi enable; svc data enable')});
