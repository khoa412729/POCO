// node test_tools_e.cjs - the third version of the research tools (tools_lib_e, specs_e) without a phone.
const wait=global.setTimeout;global.setTimeout=(f,ms,...a)=>wait(f,0,...a);process.env.POCO=process.env.POCO||'/none/poco-guest.cjs';
const assert=require('assert');const E=require('./tools_lib_e.cjs'),S=require('./specs_e.cjs');const tool=n=>E.screenTools.find(t=>t.name===n);
const n=(text,l,t,r,b,x={})=>({text,description:'',hint:'',clickable:false,editable:false,bounds:[l,t,r,b],...x});
const long='are maintained for documentation purposes. These domains may be used as illustrative examples in documents without prior coordination with us.';
const page=[n('Example Domains',20,100,300,130),n('A number of domains such as',20,160,330,184),n('example.com',334,160,450,184),n('and',454,160,494,184),n('example.org',498,160,620,184),n(long,20,160,700,240)];
const phone=(nodes,reply=()=>'Status: ok')=>{const sent=[];return {sent,ctx:{displays:{app:7},state:{size:[720,1280]},opts:{},sh:async c=>{sent.push(c);return reply(c)},android:async()=>({nodes,package:'x'})}}};
const texts=run=>JSON.stringify(Object.keys(S).map(k=>S[k](run,{}).tools.map(t=>[t.name,t.description,t.params])));
const t={
 async 'tool texts are the same in every run'(){assert.strictEqual(texts('ab'.repeat(16)),texts('0f'.repeat(16)))},
 async 'file tools still work in the folder of their run'(){const p=phone([]);const w=S.t0_calc('ab'.repeat(16),{}).tools.find(x=>x.name==='write_file');await w.impl({name:'a.txt',text:'x'},p.ctx);assert(/poco-research-abababab/.test(p.sent[0]),p.sent[0])},
 async 'a sentence in pieces is shown as one line, uncut'(){const p=phone(page);const r=await tool('observe').impl({},p.ctx);const l=r.result.screen.split('\n');assert.strictEqual(l.length,2);assert.strictEqual(l[1],'#1 A number of domains such as example.com and example.org '+long)},
 async 'long names of things that can be tapped are still cut'(){const p=phone([n('x'.repeat(200),0,0,50,20,{clickable:true})]);const r=await tool('observe').impl({},p.ctx);assert(r.result.screen.length<130)},
 async 'tap asks what is looked for, then for the text'(){assert.deepStrictEqual(tool('tap').params.map(p=>[p.name,p.required]),[['looking_for',true],['text',true]])},
 async 'tap works without looking_for'(){const p=phone([n('Giới thiệu điện thoại',0,0,50,20)]);await tool('observe').impl({},p.ctx);const r=await tool('tap').impl({text:'Giới thiệu điện thoại'},p.ctx);assert.strictEqual(r.result.tapped,'Giới thiệu điện thoại')},
 async 'the tasks use every corrected tool'(){for(const k of Object.keys(S)){const s=S[k]('ab'.repeat(16),{});assert.strictEqual(s.tools.length,12,k);for(const m of ['tap','launch_app','open_url'])assert.strictEqual(s.tools.find(x=>x.name===m).impl,tool(m).impl,k+' '+m)}},
 async 'an app that did not open is reported by the task tool'(){const p=phone([],c=>/^am start/.test(c)?'ERR Command failed: am start':'');const r=await S.t4_multiapp('ab'.repeat(16),{}).tools.find(x=>x.name==='launch_app').impl({package:'com.android.calculator2'},p.ctx);assert.strictEqual(r.result.started,false)},
};
(async()=>{let bad=0;for(const [k,f] of Object.entries(t)){try{await f();console.log('ok   '+k)}catch(e){bad++;console.log('FAIL '+k+': '+String(e.message).split('\n')[0].slice(0,200))}}console.log((Object.keys(t).length-bad)+'/'+Object.keys(t).length);process.exit(bad?1:0)})();
