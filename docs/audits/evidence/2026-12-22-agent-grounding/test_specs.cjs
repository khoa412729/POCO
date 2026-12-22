// node test_specs.cjs - task files without a phone: tool set of every task, and the browser oracle against a stubbed page.
process.env.POCO=process.env.POCO||'/none/poco-guest.cjs';const assert=require('assert'),fs=require('fs');const S=require('./specs_d.cjs');const run='ab'.repeat(16);
const page='<h1 id="a">Example Domains</h1><p>A number of domains such as example.com are kept. These may be used.</p>';
const ctxWith=file=>({state:{sandbox:'/x'},receipts:[],sh:async()=>file==null?'CAT_MISSING':'CAT_OK\n'+Buffer.from(file).toString('base64')});
const oracle=async(html,file)=>{global.fetch=async()=>({ok:true,text:async()=>html});return S.t3b_browser(run,{}).oracle(ctxWith(file))};
const t={
 async 'every task has the text-only tap and all other tools'(){for(const n of ['t0_calc','t1_settings','t3b_browser','t4_multiapp']){const s=S[n](run,{});assert.strictEqual(s.tools.length,12,n);assert.deepStrictEqual(s.tools.find(x=>x.name==='tap').params.map(p=>p.name),['text'],n)}},
 async 'the goals of the old tasks are unchanged'(){const B=require('../2026-12-21-local-agent-v20/specs_b.cjs');for(const n of ['t0_calc','t1_settings','t4_multiapp'])assert.strictEqual(S[n](run,{}).goal({state:{}}),B[n](run,{}).goal({state:{}}),n)},
 async 'the browser goal names the new page and no answer'(){const g=S.t3b_browser(run,{}).goal({state:{}});assert(/iana\.org\/help\/example-domains/.test(g));assert(!/A number of/.test(g))},
 async 'right file passes'(){assert.strictEqual((await oracle(page,'heading=Example Domains\nsentence=A number of domains such as example.com are kept.\n')).pass,true)},
 async 'paragraph written as heading fails'(){const o=await oracle(page,'heading=A number of domains such as example.com are kept.\nsentence=A number of domains such as example.com are kept.');assert.strictEqual(o.pass,false);assert.strictEqual(o.sentence_ok,true)},
 async 'a page that lost its heading is reported as invalid, not as a failure'(){const o=await oracle('<p>x.</p>','heading=x\nsentence=x.');assert.strictEqual(o.valid,false);assert.strictEqual(o.pass,null)},
 async 'missing file fails'(){assert.strictEqual((await oracle(page,null)).pass,false)},
};
(async()=>{let bad=0;for(const [n,f] of Object.entries(t)){try{await f();console.log('ok   '+n)}catch(e){bad++;console.log('FAIL '+n+': '+String(e.message).split('\n')[0].slice(0,160))}}console.log((Object.keys(t).length-bad)+'/'+Object.keys(t).length);process.exit(bad?1:0)})();
