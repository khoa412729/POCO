// node test_tap.cjs - the text-only tap and the two launch tools against a fake phone (no device). TOOLS=<lib> selects the library under test.
const wait=global.setTimeout;global.setTimeout=(f,ms,...a)=>wait(f,0,...a); // the pauses for a real screen are not needed here
process.env.POCO=process.env.POCO||'/none/poco-guest.cjs';const assert=require('assert'),path=require('path');const lib=require(path.resolve(process.env.TOOLS||'./tools_lib_d.cjs'));const tap=lib.screenTools.find(t=>t.name==='tap');
const node=(text,y,extra={})=>({text,bounds:[0,y,100,y+20],...extra});
function phone(nodes,reply=()=>''){const sent=[];return {sent,ctx:{displays:{app:7},state:{size:[720,1280]},opts:{},sh:async c=>{sent.push(c);return reply(c)},android:async()=>({nodes,package:'com.android.settings'})}}}
const launch=async(name,args,reply)=>{const p=phone(settings,reply);const r=await lib.screenTools.find(t=>t.name===name).impl(args,p.ctx);return r.result||r};
const failed='ERR Command failed: node /x/poco-terminal.cjs -T -c am start -W -p com.android.calculator2\n',ok='Starting: Intent { }\nStatus: ok\nActivity: a/.b\nComplete';
const calc=[node('7',0,{clickable:true}),node('nhân',40,{clickable:true}),node('cộng',80,{clickable:true}),node('bằng',120,{clickable:true}),node('sin',160,{clickable:true})];
const settings=[node('Cài đặt',0),node('Cài đặt tìm kiếm',40),node('Giới thiệu điện thoại',80)];
const run=async(nodes,args)=>{const p=phone(nodes);await lib.look(p.ctx);const r=await tap.impl(args,p.ctx);return {r:r.result||r,sent:p.sent.filter(c=>/ tap /.test(c))}};
const t={
 async 'only the visible text is asked for, and it is required'(){assert.deepStrictEqual(tap.params.map(p=>[p.name,p.required]),[['text',true]])},
 async 'an exact name is tapped at its centre'(){const {r,sent}=await run(calc,{text:'cộng'});assert.strictEqual(r.tapped,'cộng');assert(/ tap 50 90$/.test(sent[0]),sent[0])},
 async 'an exact name wins over a longer one'(){const {r}=await run(settings,{text:'Cài đặt'});assert.strictEqual(r.tapped,'Cài đặt')},
 async 'rows without a clickable flag are offered too'(){const {r}=await run([node('Quay lại',0,{clickable:true}),...settings.map((n,i)=>({...n,bounds:[0,40+i*40,100,60+i*40]}))],{text:'About phone'});assert(/Giới thiệu điện thoại/.test(r.error),r.error)},
 async 'a digit does not match inside a version number'(){const {r,sent}=await run([node('3.0.309.0',0,{clickable:true})],{text:'0'});assert.strictEqual(sent.length,0);assert(r.error)},
 async 'a symbol does not match inside a result line'(){const {r,sent}=await run([node('= 1',0,{clickable:true}),node('bằng',40,{clickable:true})],{text:'='});assert.strictEqual(sent.length,0);assert(r.error)},
 async 'whole words of a longer name still match'(){const {r}=await run(settings,{text:'giới thiệu'});assert.strictEqual(r.tapped,'Giới thiệu điện thoại')},
 async 'several matches are listed and nothing is tapped'(){const {r,sent}=await run([node('Cài đặt mạng',0),node('Cài đặt âm thanh',40)],{text:'cài đặt'});assert.strictEqual(sent.length,0);assert(/Cài đặt mạng/.test(r.error)&&/Cài đặt âm thanh/.test(r.error),r.error)},
 async 'an app that cannot be opened is reported as not opened, with similar packages'(){const r=await launch('launch_app',{package:'com.android.calculator2'},c=>/^am start/.test(c)?failed:/pm list packages/.test(c)?'package:com.miui.calculator\npackage:com.android.settings':'');assert.notStrictEqual(r.started,true);assert(/not opened/.test(r.error)&&/com\.miui\.calculator/.test(r.error)&&!/com\.android\.settings,/.test(r.error.split('similar')[1]||''),r.error);assert(!r.screen,'no screen of another app')},
 async 'an app that opens is reported with its screen'(){const r=await launch('launch_app',{package:'com.android.settings'},c=>/^am start/.test(c)?ok:'');assert.strictEqual(r.started,true);assert(/Giới thiệu/.test(r.screen))},
 async 'a page that cannot be opened is reported as not opened'(){const r=await launch('open_url',{url:'https://example.com'},c=>/^am start/.test(c)?failed:'');assert.notStrictEqual(r.started,true);assert(/not opened/.test(r.error),JSON.stringify(r).slice(0,90))},
 async 'an unknown name taps nothing and asks which listed name is meant'(){const {r,sent}=await run(calc,{text:'+'});assert.strictEqual(sent.length,0);assert(/"\+"/.test(r.error)&&/cộng/.test(r.error)&&/bằng/.test(r.error),r.error)},
};
(async()=>{let bad=0;for(const [n,f] of Object.entries(t)){try{await f();console.log('ok   '+n)}catch(e){bad++;console.log('FAIL '+n+': '+String(e.message).split('\n')[0].slice(0,160))}}console.log((Object.keys(t).length-bad)+'/'+Object.keys(t).length);process.exit(bad?1:0)})();
