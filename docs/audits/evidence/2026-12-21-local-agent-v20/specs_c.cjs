// C (memory study): three held-out tasks, each under four memory conditions. Same tools as the baseline (tools_lib.cjs).
// Conditions: none | generic (advice of similar length, no experience) | textual | structured. textual and structured carry the
// same facts from memory_c.json, which memory_extract.cjs built from the source runs before this batch and which stays frozen.
// Exports <task>__<condition>, e.g. c0_calc_mul__textual. Oracles run after the model finishes and are never shown to it.
const fs=require('fs'),path=require('path'),crypto=require('crypto');
const {screenTools,fileTools,registryTools}=require('./tools_lib.cjs');
const {quote}=require('./agent_run.cjs');
const sha=s=>crypto.createHash('sha256').update(s).digest('hex');
const sandboxOf=run=>'/data/local/tmp/poco-research-'+run.slice(0,8);
const PREAMBLE='You control a phone only through the provided tools. The phone UI language is Vietnamese. Use real observations from tools, never guess values. Do not ask the user questions. ';
const MEM=JSON.parse(fs.readFileSync(path.join(__dirname,'memory_c.json'),'utf8'));
const block=c=>c==='none'?'':(c==='generic'?MEM.generic:c==='textual'?MEM.textual:MEM.structured)+'\n\n';
async function mk(ctx,files={}){const sb=ctx.state.sandbox;await ctx.sh('rm -rf '+quote(sb)+' && mkdir -p '+quote(sb));
  for(const [n,c] of Object.entries(files)){await ctx.sh('cd '+quote(sb)+' && printf %s '+quote(Buffer.from(c).toString('base64'))+' | base64 -d > '+quote(n))}}
// Exact file read: ctx.sh() trims stdout, so the content travels as base64 (the earlier cat+marker form dropped the file's own
// trailing newline, which made the t2 oracle mark byte-identical files absent; found by review on PR #24).
const cat=async(ctx,rel)=>{const o=await ctx.sh('f='+quote(ctx.state.sandbox+'/'+rel)+'; if [ -f "$f" ]; then echo CAT_OK; base64 "$f"; else echo CAT_MISSING; fi');const ok=/^CAT_OK/.test(o);return {ok,text:ok?Buffer.from(o.replace(/^CAT_OK/,'').replace(/\s+/g,''),'base64').toString('utf8'):''}};
const seen=(ctx,needle)=>ctx.receipts.some(r=>!/file/.test(r.request.op)&&r.request.op!=='verify_goal'&&JSON.stringify(r.result||{}).includes(String(needle)));
const base=run=>({sandbox:sandboxOf(run),tools:[...screenTools,...fileTools(sandboxOf(run)),...registryTools]});
const T={};
// Calculator, multiplication (source tasks used addition). Operands from the run id.
T.c0_calc_mul=(run,c)=>{const h=crypto.createHash('sha256').update('c0'+run).digest(),a=12+h[0]%20,b=13+h[1]%30,expr=a+'x'+b,re=new RegExp('^product='+a+'x'+b+'=\\d+\\s*$');return {...base(run),name:'c0_calc_mul',condition:c,
  goal:()=>PREAMBLE+block(c)+'Task: use the Calculator app (package com.miui.calculator) to multiply '+a+' by '+b+', entering the digits and the operator one tap at a time and reading the result from the screen. Clear the calculator first if it shows an earlier expression. Then write the file product.txt in the task folder as exactly: product='+expr+'=<result> . Read product.txt back to verify and then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);ctx.state.expr=expr;ctx.state.condition=c;await mk(ctx)},
  verify:async ctx=>{const f=await cat(ctx,'product.txt');const un=[];if(!f.ok)un.push('product.txt not found');else if(!re.test(f.text))un.push('product.txt format is not product='+expr+'=<result>: '+JSON.stringify(f.text));return {complete:un.length===0,unmet:un.join(' | ')}},
  oracle:async ctx=>{const f=await cat(ctx,'product.txt');return {pass:f.ok&&f.text.trim()==='product='+expr+'='+(a*b),expected:'product='+expr+'='+(a*b),answer_seen_in_observation:seen(ctx,a*b),file:f.text}}}};
// Settings, a different field on the same About page.
T.c1_settings_patch=(run,c)=>({...base(run),name:'c1_settings_patch',condition:c,
  goal:()=>PREAMBLE+block(c)+'Task: in the Settings app (package com.android.settings) find the Android security update date and the OS version shown on the About phone page (in Vietnamese). Write the file about.txt in the task folder as exactly one line: patch=<date as shown>; os=<OS version as shown> . Read about.txt back to verify and then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);ctx.state.condition=c;await mk(ctx)},
  verify:async ctx=>{const f=await cat(ctx,'about.txt');const un=[];if(!f.ok)un.push('about.txt not found');else if(!/^patch=\S.*; os=\S.*$/.test(f.text.trim()))un.push('format must be patch=<date>; os=<version>; got '+JSON.stringify(f.text));return {complete:un.length===0,unmet:un.join(' | ')}},
  oracle:async ctx=>{const g=p=>ctx.sh('getprop '+p);const patch=(await g('ro.build.version.security_patch')).trim(),os=(await g('ro.mi.os.version.incremental')).trim().replace(/^OS/,'');const f=await cat(ctx,'about.txt');const m=f.text.trim().match(/^patch=(.+?); os=(.+)$/);
    const pOk=!!m&&m[1].trim()===patch,oOk=!!m&&m[2].includes(os.split('.').slice(0,4).join('.'));return {pass:pOk&&oOk,patch_ok:pOk,os_ok:oOk,expected:{patch,os},patch_seen_in_observation:seen(ctx,patch),file:f.text}}});
// Files, a different sorting rule and a count file instead of a checksum index.
const SEEDS={'a.md':'# a\n','b.csv':'x,y\n1,2\n','c.txt':'c\n','d.log':'started\n','e.json':'{"e":1}\n'};const DOCS=n=>/\.(md|csv)$/.test(n);
T.c2_files_ext=(run,c)=>({...base(run),name:'c2_files_ext',condition:c,
  goal:()=>PREAMBLE+block(c)+'Task: in the task folder, create two subfolders named docs and misc. Move every file whose name ends in .md or .csv into docs, and move every other file into misc. Then create the file count.txt in the task folder with exactly two lines: docs=<number of files in docs> and misc=<number of files in misc>. Verify by listing the folders, then finish.',
  setup:async ctx=>{ctx.state.sandbox=sandboxOf(run);ctx.state.condition=c;await mk(ctx,SEEDS)},
  verify:async ctx=>{const o=await ctx.sh('cd '+quote(ctx.state.sandbox)+' && ls -A');const un=[];const top=o.split('\n').filter(Boolean);const loose=top.filter(x=>!['docs','misc','count.txt'].includes(x));if(loose.length)un.push('files still loose in the task folder: '+loose.join(', '));if(!top.includes('count.txt'))un.push('count.txt missing');return {complete:un.length===0,unmet:un.join(' | ')}},
  oracle:async ctx=>{const files=[];for(const [n,c] of Object.entries(SEEDS)){const p=(DOCS(n)?'docs/':'misc/')+n;const r=await cat(ctx,p);files.push({path:p,present:r.ok&&r.text===c})}
    const nd=Object.keys(SEEDS).filter(DOCS).length,exp='docs='+nd+'\nmisc='+(Object.keys(SEEDS).length-nd);const f=await cat(ctx,'count.txt');const got=f.ok?f.text.split('\n').map(x=>x.trim()).filter(Boolean).join('\n'):null;
    return {pass:files.every(x=>x.present)&&got===exp,files_ok:files.every(x=>x.present),count_ok:got===exp,files,got,expected:exp}}});
for(const [k,f] of Object.entries(T))for(const c of ['none','generic','textual','structured'])exports[k+'__'+c]=run=>f(run,c);
exports.memory_sha256=sha(fs.readFileSync(path.join(__dirname,'memory_c.json')));
