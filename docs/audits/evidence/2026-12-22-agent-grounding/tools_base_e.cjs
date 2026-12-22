// Copy of tools_lib_b.cjs for v20e with four changes: sentences that arrive in pieces are joined (screen_text.cjs), text that cannot be
// tapped is cut at 400 characters instead of 90, and the tool texts do not name the task folder (its random name changed the prompt in every run),
// and the receipts on the phone keep the raw pieces with their bounds (never shown to the model).
// Generic, task-agnostic tools for the v20 agent loop (research). Each tool returns {result, detail}. No task-specific action chains.
// v20b variant (tools_lib_b.cjs): tap also accepts the element's visible text, because v20 runs tapped wrong line numbers
// (t0_calc-r1 entered 3,8,3 for 84+88 after the listing switched between OCR and a11y numbering). All other tools are unchanged.
// Perception (opts.perception): 'a11y' (default) = POCO accessibility tree of the task-owned virtual display, which works while the
// device is locked since the runtime's own lock guard was removed (rebirth efa9c6e); 'ocr' = framebuffer capture + native ML Kit OCR.
// If the accessibility read fails, the tool falls back to OCR and says so in detail.meta. Input = shell `input` on that display.
const fs=require('fs'),path=require('path'),crypto=require('crypto');
const near=f=>[process.env.S2,process.cwd(),path.join(__dirname,'../2026-12-21-local-agent-v20')].filter(Boolean).map(d=>path.join(d,f)).find(fs.existsSync);
const {clip,sleep,quote,sha}=require(near('agent_run.cjs'));const {joinPieces}=require('./screen_text.cjs');
const strip=s=>String(s||'').replace(/\p{Cf}/gu,'').replace(/\s+/g,' ').trim();

// ---- virtual display / framebuffer / OCR
async function ensureDisplay(ctx){if(ctx.displays.app==null){ctx.displays.app=await ctx.display('720x1280/240');ctx.state.app_display=ctx.displays.app;ctx.state.size=[720,1280]}return ctx.displays.app}
async function sfCandidates(ctx){const D=ctx.displays.app;const dd=await ctx.sh('dumpsys display | grep -E "mBaseDisplayInfo=DisplayInfo\\{.*displayId '+D+',"|head -1');const nm=(dd.match(/DisplayInfo\{"([^"]*)"/)||[])[1];
  const sf=await ctx.sh('dumpsys SurfaceFlinger --display-id');return [...sf.matchAll(/Display (\d+) \(Virtual display\): displayName="([^"]*)"/g)].filter(m=>m[2]===nm).map(m=>m[1])}
async function capture(ctx){
  await ensureDisplay(ctx);const dims=ctx.state.size;const t=Date.now();
  const tryIds=ctx.state.sf?[ctx.state.sf]:await sfCandidates(ctx);
  for(const id of tryIds){const b64=await ctx.sh('screencap -d '+id+' -p | base64 -w0',30000);if(b64.startsWith('ERR')||b64.length<1000)continue;const p=Buffer.from(b64,'base64');
    if(p.readUInt32BE(16)===dims[0]&&p.readUInt32BE(20)===dims[1]){ctx.state.sf=id;return {png:p,ms:Date.now()-t}}}
  throw Error('framebuffer capture failed (candidates '+tryIds.join(',')+')')}
async function ocrPng(ctx,png){
  const t=Date.now(),id=crypto.randomUUID().replace(/-/g,''),nm='scr-'+id.slice(0,12)+'.png',h=sha(png);
  const b=await ctx.cap('file_begin',{transfer_id:id,name:nm,size:png.length,sha256:h});
  if(b.state==='READY'){for(let off=b.offset;off<png.length;off+=32000){const c=png.subarray(off,Math.min(png.length,off+32000));const r=await ctx.cap('file_chunk',{transfer_id:id,offset:off,data_b64:c.toString('base64')});if(!r.accepted)throw Error('chunk rejected')}await ctx.cap('file_finish',{transfer_id:id})}
  const r=await ctx.cap('image_ocr',{name:nm});
  try{await ctx.cap('file_remove',{name:nm})}catch{}
  // group OCR words into lines (block,line) with union bounds
  const lines=new Map();for(const w of r.words||[]){if(!w.bounds)continue;const k=(w.line||[0,0]).join(':');const L=lines.get(k)||{words:[],b:[1e9,1e9,0,0]};L.words.push(w.text);L.b=[Math.min(L.b[0],w.bounds[0]),Math.min(L.b[1],w.bounds[1]),Math.max(L.b[2],w.bounds[2]),Math.max(L.b[3],w.bounds[3])];lines.set(k,L)}
  const items=[...lines.values()].map(L=>({label:clip(strip(L.words.join(' ')),90),bounds:L.b,flags:[]})).filter(x=>x.label).sort((a,b)=>a.bounds[1]-b.bounds[1]||a.bounds[0]-b.bounds[0]);
  return {items,ms:Date.now()-t,ocr_ms:r.elapsed_ms,raw_chars:(r.text||'').length}}
async function lookA11y(ctx){
  const D=await ensureDisplay(ctx);const t=Date.now();const r=await ctx.android('observe',{display_id:D,include_text:true});
  const items=joinPieces(r.nodes||[]).filter(n=>Array.isArray(n.bounds)&&strip(n.text||n.description||n.hint)).map(n=>({label:clip(strip(n.text||n.description||n.hint),n.clickable||n.editable?90:400),bounds:n.bounds,flags:[n.clickable&&'clickable',n.editable&&'editable',n.checked&&'checked',n.selected&&'selected'].filter(Boolean)})).sort((a,b)=>a.bounds[1]-b.bounds[1]||a.bounds[0]-b.bounds[0]);
  return {items,ms:Date.now()-t,package:r.package,truncated:r.truncated,raw:(r.nodes||[]).map(n=>[strip(n.text||n.description||n.hint),n.bounds,n.clickable?1:0])}}
function render(items,extra={}){const lines=items.slice(0,60).map((it,i)=>'#'+i+' '+it.label+(it.flags&&it.flags.length?' ['+it.flags.join(',')+']':''));return {items:Math.min(items.length,60),screen:lines.join('\n'),...extra}}
async function look(ctx){
  try{let items=null,meta;
    if(((ctx.opts&&ctx.opts.perception)||'a11y')==='a11y'){try{const o=await lookA11y(ctx);if(o.items.length){items=o.items;meta={perception:'a11y',observe_ms:o.ms,package:o.package,truncated:o.truncated,raw:o.raw}}else ctx.state.a11y_error='empty tree'}catch(e){ctx.state.a11y_error=clip(e.stdout||e.message,160)}}
    if(!items){const c=await capture(ctx);const o=await ocrPng(ctx,c.png);items=o.items;ctx.state.last_png=c.png;meta={perception:'ocr',capture_ms:c.ms,ocr_total_ms:o.ms,ocr_ms:o.ocr_ms,png_bytes:c.png.length,a11y_error:ctx.state.a11y_error}}
    items=items.slice(0,60);ctx.state.screen={items,at:Date.now()};ctx.state.perf=meta;return {out:render(items),meta}}
  catch(e){return {error:'screen read failed: '+clip(e.stderr||e.message,200)}}}
const inp=(ctx,src,rest)=>ctx.sh('input '+src+' -d '+ctx.displays.app+' '+rest);
async function tapXY(ctx,x,y){const o=await inp(ctx,'touchscreen','tap '+Math.round(x)+' '+Math.round(y));if(/Unknown command|Error:|Exception|Usage:/i.test(o))throw Error('input failed: '+clip(o,200));return o}
const sig=items=>(items||[]).map(x=>x.label).join('|');

const screenTools=[
 {name:'launch_app',description:'Start an Android app by package name (e.g. com.android.settings, com.miui.calculator, com.android.chrome). Returns the text visible on the agent screen afterwards.',params:[{name:'package',description:'Android package name',required:true}],
  async impl(a,ctx){const D=await ensureDisplay(ctx);const pkg=String(a.package||'').trim();if(!/^[A-Za-z0-9_.]{3,160}$/.test(pkg))return {error:'invalid package name'};
    const o=await ctx.sh('am start -W --display '+D+' -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p '+pkg);await sleep(2600);const l=await look(ctx);return {result:{started:!/Error|Exception|does not exist/i.test(o),...(l.error?{error:l.error}:l.out)},detail:{am:clip(o,400),meta:l.meta}}}},
 {name:'open_url',description:'Open a web address (http/https) in the phone browser on the agent screen. Returns the text visible afterwards.',params:[{name:'url',description:'Full URL starting with https://',required:true}],
  async impl(a,ctx){const D=await ensureDisplay(ctx);const u=String(a.url||'').trim();if(!/^https?:\/\/[^\s'"`$;|&<>]+$/.test(u))return {error:'invalid url'};
    const o=await ctx.sh('am start -W --display '+D+' -a android.intent.action.VIEW -d '+quote(u));await sleep(5000);const l=await look(ctx);return {result:{started:!/Error|Exception/i.test(o),...(l.error?{error:l.error}:l.out)},detail:{am:clip(o,400),meta:l.meta}}}},
 {name:'observe',description:'Read the text currently visible on the agent screen as numbered lines. Tap an element by its text or its line number.',params:[],
  async impl(a,ctx){await ensureDisplay(ctx);const l=await look(ctx);return {result:l.error?{error:l.error}:l.out,detail:{meta:l.meta}}}},
 {name:'tap',description:'Tap an element of the latest screen listing, chosen by its visible text (preferred) or by its line number. Returns the updated screen text.',params:[{name:'text',description:'Visible text of the element exactly as listed, e.g. 8 or bằng',required:false},{name:'index',description:'Line number from the latest screen listing (used when text is not given)',required:false}],
  async impl(a,ctx){const s=ctx.state.screen;if(!s)return {error:'No screen observed yet; call observe first'};let i,how='index';
    if(a.text!=null&&strip(String(a.text))){const q=strip(String(a.text)).toLowerCase(),all=s.items.map((it,k)=>[it,k]);const ex=all.filter(([it])=>it.label.toLowerCase()===q);const pool=ex.length?ex:all.filter(([it])=>it.label.toLowerCase().includes(q));
      if(!pool.length)return {error:'No element with text '+JSON.stringify(String(a.text))+' on the latest screen; call observe to see the current listing'};
      const cl=pool.filter(([it])=>it.flags&&it.flags.includes('clickable')),c=cl.length?cl:pool;
      if(!ex.length&&c.length>1)return {error:'Text '+JSON.stringify(String(a.text))+' matches several elements: '+c.slice(0,8).map(([it,k])=>'#'+k+' '+it.label).join(', ')+'; give the exact text or the line number'};
      i=c[0][1];how=ex.length?'text-exact':'text-contains'}
    else{i=Number(a.index);if(!Number.isInteger(i)||!s.items[i])return {error:'No line #'+a.index+'; valid 0..'+(s.items.length-1)}}
    const it=s.items[i];const before=sig(s.items);const [x1,y1,x2,y2]=it.bounds;await tapXY(ctx,(x1+x2)/2,(y1+y2)/2);await sleep(1300);const l=await look(ctx);
    return {result:l.error?{error:l.error}:{tapped:it.label,line:i,screen_changed:sig(ctx.state.screen.items)!==before,...l.out},detail:{target:it,how,meta:l.meta}}}},
 {name:'scroll',description:'Scroll the current screen. direction "down" shows later content, "up" goes back. Returns the updated screen text.',params:[{name:'direction',description:'down or up',required:true}],
  async impl(a,ctx){await ensureDisplay(ctx);const [w,h]=ctx.state.size;const dn=String(a.direction).toLowerCase()!=='up';const y1=Math.round(h*(dn?0.72:0.28)),y2=Math.round(h*(dn?0.28:0.72));
    const before=sig(ctx.state.screen&&ctx.state.screen.items);const o=await inp(ctx,'touchscreen','swipe '+Math.round(w/2)+' '+y1+' '+Math.round(w/2)+' '+y2+' 350');await sleep(1100);const l=await look(ctx);return {result:l.error?{error:l.error}:{scrolled:dn?'down':'up',screen_changed:sig(ctx.state.screen.items)!==before,...l.out},detail:{input:clip(o,200),meta:l.meta}}}},
 {name:'back',description:'Press the Back button on the agent screen. Returns the updated screen text.',params:[],
  async impl(a,ctx){await ensureDisplay(ctx);const o=await inp(ctx,'keyboard','keyevent KEYCODE_BACK');await sleep(1100);const l=await look(ctx);return {result:l.error?{error:l.error}:l.out,detail:{input:clip(o,200),meta:l.meta}}}},
 {name:'type_text',description:'Type text into the currently focused text field on the agent screen (tap the field first). Returns the updated screen text.',params:[{name:'text',description:'Text to type (no newlines)',required:true}],
  async impl(a,ctx){await ensureDisplay(ctx);const t=String(a.text||'').replace(/[^\x20-\x7e]/g,'').replace(/ /g,'%s').slice(0,200);const o=await inp(ctx,'keyboard','text '+quote(t));await sleep(900);const l=await look(ctx);return {result:l.error?{error:l.error}:{typed:a.text,...l.out},detail:{input:clip(o,200),meta:l.meta}}}},
];

const fileTools=sandbox=>[
 {name:'shell',description:'Run one shell command on the phone (Android toybox sh). Working directory is the task folder. Returns output followed by [exit=N].',params:[{name:'command',description:'Shell command, e.g. ls -la, mkdir x, mv a b, sha256sum f, cat f',required:true}],
  async impl(a,ctx){const cmd=String(a.command||'');const o=await ctx.sh('cd '+quote(sandbox)+' && ( '+cmd+' ) 2>&1; echo "[exit=$?]"',30000);return {result:{output:clip(o,1800)},detail:{command:cmd}}}},
 {name:'write_file',description:'Create or overwrite a text file inside the task folder. The name may include subfolders that already exist.',params:[{name:'name',description:'File name relative to the task folder',required:true},{name:'text',description:'Exact file content',required:true}],
  async impl(a,ctx){const name=String(a.name||'');if(!/^[A-Za-z0-9_.\-\/]{1,100}$/.test(name)||name.includes('..')||name.startsWith('/'))return {error:'invalid name'};
    const b64=Buffer.from(String(a.text??'')).toString('base64');const o=await ctx.sh('cd '+quote(sandbox)+' && printf %s '+quote(b64)+' | base64 -d > '+quote(name)+' && sha256sum '+quote(name));return {result:{written:!/ERR|No such/.test(o),output:clip(o,300)},detail:{}}}},
 {name:'read_file',description:'Read a text file inside the task folder.',params:[{name:'name',description:'File name relative to the task folder',required:true}],
  async impl(a,ctx){const name=String(a.name||'');if(!/^[A-Za-z0-9_.\-\/]{1,100}$/.test(name)||name.includes('..')||name.startsWith('/'))return {error:'invalid name'};const o=await ctx.sh('cd '+quote(sandbox)+' && head -c 3000 '+quote(name)+' 2>&1');return {result:{text:o},detail:{}}}},
];

const READONLY_OPS=['device','network','connectivity','audio_get','catalog','jobs','media_list','embedded_shell_status'];
function flatShort(r){const o={};for(const [k,v] of Object.entries(r||{})){o[k]=(typeof v==='object'&&v!==null)?clip(JSON.stringify(v),300):v}return o}
const registryTools=[
 {name:'list_capabilities',description:'List the names of native phone capabilities that call_capability can invoke (read-only): device state, network, audio level, job list...',params:[],
  async impl(a,ctx){return {result:{capabilities:READONLY_OPS.join(', '),usage:'call_capability(op, args_json)'}}}},
 {name:'call_capability',description:'Invoke a read-only native phone capability by name. args_json is a JSON object string with its arguments, e.g. {"stream":"music"} for audio_get.',params:[{name:'op',description:'Capability name from list_capabilities',required:true},{name:'args_json',description:'JSON object string of arguments, or {}',required:false}],
  async impl(a,ctx){const op=String(a.op||'');if(!READONLY_OPS.includes(op))return {error:'capability not exposed to this task: '+op+'. Available: '+READONLY_OPS.join(', ')};let args={};try{args=a.args_json?JSON.parse(a.args_json):{}}catch{return {error:'args_json is not valid JSON'}}
    const r=await ctx.cap(op,args);return {result:{...flatShort(r)},detail:{raw:r}}}},
];

module.exports={look,capture,ocrPng,screenTools,fileTools,registryTools,READONLY_OPS,strip,ensureDisplay};
