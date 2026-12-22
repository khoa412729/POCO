// Task specs for the v20 data-driven loop. Each factory(run, opts) -> spec. Ground-truth oracles are evaluated by Node AFTER the model
// finishes and are never shown to the model. verify() gives only structural feedback (what a runtime could check without ground truth).
const crypto=require('crypto');
const {screenTools,fileTools,registryTools,strip}=require('./tools_lib_b.cjs');
const {clip,quote}=require('./agent_run.cjs');
const sha=s=>crypto.createHash('sha256').update(s).digest('hex');
const sandboxOf=run=>'/data/local/tmp/poco-research-'+run.slice(0,8);
const PREAMBLE='You control a phone only through the provided tools. The phone UI language is Vietnamese. Use real observations from tools, never guess values. Do not ask the user questions. ';

async function mk(ctx,files={}){const sb=ctx.state.sandbox;await ctx.sh('rm -rf '+quote(sb)+' && mkdir -p '+quote(sb));
  for(const [n,c] of Object.entries(files)){await ctx.sh('cd '+quote(sb)+' && printf %s '+quote(Buffer.from(c).toString('base64'))+' | base64 -d > '+quote(n))}}
// Exact file read: ctx.sh() trims stdout, so the content travels as base64 (the earlier cat+marker form dropped the file's own
// trailing newline, which made the t2 oracle mark byte-identical files absent; found by review on PR #24).
const cat=async(ctx,rel)=>{const o=await ctx.sh('f='+quote(ctx.state.sandbox+'/'+rel)+'; if [ -f "$f" ]; then echo CAT_OK; base64 "$f"; else echo CAT_MISSING; fi');const ok=/^CAT_OK/.test(o);return {ok,text:ok?Buffer.from(o.replace(/^CAT_OK/,'').replace(/\s+/g,''),'base64').toString('utf8'):''}};
// Post-hoc grounding metric (evaluation only, never shown to the model): did the needle appear in any non-file tool observation?
const seen=(ctx,needle)=>ctx.receipts.some(r=>!/file/.test(r.request.op)&&r.request.op!=='verify_goal'&&JSON.stringify(r.result||{}).includes(String(needle)));
const truth=async ctx=>{const g=p=>ctx.sh('getprop '+p);return {android:await g('ro.build.version.release'),marketname:await g('ro.product.marketname'),model:await g('ro.product.model'),device_name:await ctx.sh('settings get global device_name'),hyperos:await g('ro.mi.os.version.name')}};
const base=(run,extra)=>{const sb=sandboxOf(run);return {sandbox:sb,tools:[...screenTools,...fileTools(sb),...registryTools],...extra}};

// T0: control — the old Calculator task expressed with the generic tool set (no task-specific tools).
// Operands are derived from the run id so the answer cannot be read from the Calculator history left by earlier runs
// (t0a, 21:57 ICT, passed the oracle by copying "17+28= 45" from that history after its own attempt showed an error).
const operands=run=>{const h=crypto.createHash('sha256').update(run).digest();return [23+h[0]%70,14+h[1]%80]};
exports.t0_calc=(run)=>{const [a,b]=operands(run),expr=a+'+'+b,re=new RegExp('^calculation='+a+'\\+'+b+'=\\d+\\s*$');return {...base(run),name:'t0_calc_generic',
  goal:()=>PREAMBLE+'Task: use the Calculator app (package com.miui.calculator) to compute '+expr+', entering the digits one tap at a time and reading the result from the screen. Clear the calculator first if it shows an earlier expression. Then write the result into the file result.txt in the task folder as exactly: calculation='+expr+'=<result> . Read result.txt back to verify and then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);ctx.state.expr=expr;await mk(ctx)},
  verify:async ctx=>{const f=await cat(ctx,'result.txt');const un=[];if(!f.ok)un.push('result.txt not found');else if(!re.test(f.text))un.push('result.txt format is not calculation='+expr+'=<result>: '+JSON.stringify(f.text));return {complete:un.length===0,unmet:un.join(' | '),observed_file:f.ok?f.text:null}},
  oracle:async ctx=>{const f=await cat(ctx,'result.txt');return {pass:f.ok&&f.text.trim()==='calculation='+expr+'='+(a+b),expected:'calculation='+expr+'='+(a+b),answer_seen_in_observation:seen(ctx,a+b),file:f.text}}}};

// T1: Settings navigation — unseen app, Vietnamese UI.
exports.t1_settings=(run)=>({...base(run),name:'t1_settings_about',
  goal:()=>PREAMBLE+'Task: find out which Android version this phone runs and its device name by reading the Settings app (package com.android.settings). Look for an "About phone" style page (in Vietnamese). Then write one line into the file result.txt in the task folder in exactly this format: android=<number>; device=<name as displayed in Settings> . Read result.txt back to verify and then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);await mk(ctx)},
  verify:async ctx=>{const f=await cat(ctx,'result.txt');const un=[];if(!f.ok)un.push('result.txt not found');else if(!/^android=\d+(\.\d+)*; device=.+$/.test(f.text.trim()))un.push('format must be android=<number>; device=<name>; got '+JSON.stringify(f.text));return {complete:un.length===0,unmet:un.join(' | '),observed_file:f.ok?f.text:null}},
  oracle:async ctx=>{const t=await truth(ctx);ctx.state.truth=t;const f=await cat(ctx,'result.txt');const m=f.text.trim().match(/^android=(\d+(?:\.\d+)*); device=(.+)$/);
    const verOk=!!m&&(m[1]===t.android||m[1].split('.')[0]===t.android);const names=[t.marketname,t.device_name,t.model].filter(x=>x&&!/^ERR|^null/.test(x)).map(x=>x.toLowerCase());const devOk=!!m&&names.some(n=>m[2].toLowerCase().includes(n)||n.includes(m[2].toLowerCase()));
    return {pass:verOk&&devOk,version_ok:verOk,device_ok:devOk,file:f.text,truth:t}}});

// T2: file management — multi-step state change inside a sandbox.
const SEEDS={'report.txt':'Quarterly numbers: 1 2 3\n','todo.txt':'buy milk\nwrite doc\n','data.csv':'a,b\n1,2\n','photo.jpg':'JPEGDATA-0001','notes.md':'# notes\nremember\n'};
exports.t2_files=(run)=>({...base(run),name:'t2_files_organize',
  goal:()=>PREAMBLE+'Task: in the task folder, create two subfolders named text and other. Move every file whose name ends in .txt into text, and move every other file into other. Then create the file index.txt in the task folder with one line per moved file formatted exactly "<subfolder>/<filename> <sha256 of that file>", sorted alphabetically by that path. Verify by listing the folders and recomputing the checksums, then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);await mk(ctx,SEEDS)},
  verify:async ctx=>{const o=await ctx.sh('cd '+quote(ctx.state.sandbox)+' && ls -A; echo ---; ls -A text other 2>&1');const un=[];const top=o.split('---')[0].split('\n').filter(Boolean);const loose=top.filter(x=>!['text','other','index.txt'].includes(x));if(loose.length)un.push('files still loose in the task folder: '+loose.join(', '));if(!top.includes('index.txt'))un.push('index.txt missing');return {complete:un.length===0,unmet:un.join(' | ')}},
  oracle:async ctx=>{const exp=Object.entries(SEEDS).map(([n,c])=>[(n.endsWith('.txt')?'text/':'other/')+n,sha(c)]).sort((a,b)=>a[0]<b[0]?-1:1).map(x=>x[0]+' '+x[1]);const idx=await cat(ctx,'index.txt');const got=idx.ok?idx.text.split('\n').map(x=>x.trim()).filter(Boolean):[];
    const files=[];for(const [n,c] of Object.entries(SEEDS)){const p=(n.endsWith('.txt')?'text/':'other/')+n;const r=await cat(ctx,p);files.push({path:p,present:r.ok&&r.text===c})}
    return {pass:files.every(f=>f.present)&&JSON.stringify(got)===JSON.stringify(exp),files_ok:files.every(f=>f.present),index_ok:JSON.stringify(got)===JSON.stringify(exp),files,got,exp}}});

// T3: browser / online app.
exports.t3_browser=(run)=>({...base(run),name:'t3_browser_read',
  goal:()=>PREAMBLE+'Task: open the web page https://example.com in the phone browser, read its main heading and the first sentence of its first paragraph from the screen, and write them to web.txt in the task folder as two lines: heading=<heading> and sentence=<first sentence>. Read web.txt back to verify and then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);await mk(ctx)},
  verify:async ctx=>{const f=await cat(ctx,'web.txt');const un=[];if(!f.ok)un.push('web.txt not found');else{if(!/^heading=.+/m.test(f.text))un.push('missing heading= line');if(!/^sentence=.+/m.test(f.text))un.push('missing sentence= line')}return {complete:un.length===0,unmet:un.join(' | '),observed_file:f.ok?f.text:null}},
  oracle:async ctx=>{const f=await cat(ctx,'web.txt');const h=(f.text.match(/^heading=(.*)$/m)||[])[1]||'',s=(f.text.match(/^sentence=(.*)$/m)||[])[1]||'';return {pass:/^example domain$/i.test(h.trim())&&/this domain is for use in (illustrative|documentation)/i.test(s)||/this domain is for use in/i.test(s)&&/^example domain$/i.test(h.trim()),heading:h,sentence:s,file:f.text}}});

// T4: multi-app, dependent state: Settings -> Calculator -> file.
// Multiplier and addend are derived from the run id (see operands() above) so the result is not already in the Calculator history.
exports.t4_multiapp=(run)=>{const h=crypto.createHash('sha256').update('t4'+run).digest(),mul=11+h[0]%20,add=3+h[1]%9;return {...base(run),name:'t4_settings_calc_file',
  goal:()=>PREAMBLE+'Task: (1) Read the Android version number from the About phone page of the Settings app. (2) Use the Calculator app to compute (version*'+mul+'+'+add+'), entering digits and operators one tap at a time; clear the calculator first if it shows an earlier expression. (3) Write result.txt in the task folder as exactly: version=<version>; result=<calculator result> . Read result.txt back to verify and then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);ctx.state.formula='version*'+mul+'+'+add;await mk(ctx)},
  verify:async ctx=>{const f=await cat(ctx,'result.txt');const un=[];if(!f.ok)un.push('result.txt not found');else if(!/^version=\d+(\.\d+)*; result=-?\d+\s*$/.test(f.text))un.push('format must be version=<number>; result=<number>; got '+JSON.stringify(f.text));return {complete:un.length===0,unmet:un.join(' | '),observed_file:f.ok?f.text:null}},
  oracle:async ctx=>{const t=await truth(ctx);const v=parseInt(t.android,10);const f=await cat(ctx,'result.txt');const m=f.text.trim().match(/^version=(\d+(?:\.\d+)*); result=(-?\d+)$/);return {pass:!!m&&parseInt(m[1],10)===v&&Number(m[2])===v*mul+add,expected:'version='+v+'; result='+(v*mul+add),formula:ctx.state.formula,version_seen_in_observation:seen(ctx,'Android '+t.android)||seen(ctx,t.android),result_seen_in_observation:seen(ctx,v*mul+add),file:f.text,truth:t}}}};
