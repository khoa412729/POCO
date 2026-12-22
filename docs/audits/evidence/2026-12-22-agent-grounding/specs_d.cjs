// v20d tasks: t0, t1 and t4 exactly as in specs_b with the text-only tap, and t3b, the browser task on a page that has a heading.
const fs=require('fs'),path=require('path');const near=f=>[process.env.S2,process.cwd(),path.join(__dirname,'../2026-12-21-local-agent-v20')].filter(Boolean).map(d=>path.join(d,f)).find(fs.existsSync);
const B=require(near('specs_b.cjs')),D=require('./tools_lib_d.cjs'),L=require('./grounding_lib.cjs');const tap=D.screenTools.find(t=>t.name==='tap');
const swap=f=>(run,opts)=>{const s=f(run,opts);return {...s,tools:s.tools.map(t=>t.name==='tap'?tap:t)}};
for(const n of ['t0_calc','t1_settings','t4_multiapp'])exports[n]=swap(B[n]);
const URL_='https://www.iana.org/help/example-domains';
exports.t3b_browser=(run,opts)=>{const s=swap(B.t3_browser)(run,opts);const goal=s.goal({state:{}}).replace('https://example.com',URL_);
  const cat=async ctx=>{const o=await ctx.sh('f='+ctx.state.sandbox+'/web.txt; if [ -f "$f" ]; then echo CAT_OK; base64 "$f"; else echo CAT_MISSING; fi');return /^CAT_OK/.test(o)?Buffer.from(o.replace(/^CAT_OK/,'').replace(/\s+/g,''),'base64').toString('utf8'):''};
  return {...s,name:'t3b_browser_read',goal:()=>goal,
    // Truth is read from the live page after the run, so a changed page shows up as an invalid task and not as a model failure.
    oracle:async ctx=>{const file=await cat(ctx);const truth=L.pageTruth(await (await fetch(URL_)).text());if(!truth.valid)return {pass:null,valid:false,reason:truth.reason,file};return {valid:true,...L.scorePage(file,truth),truth,file}}}};
