// node test_grounding.cjs  - runs without a phone. Fixture screens below are shortened copies of recorded listings.
const assert=require('assert'),L=require('./grounding_lib.cjs');
const settings=['#0 Cài đặt','#1 Cài đặt tìm kiếm','#2 Giới thiệu điện thoại','#3 Trình cập nhật ứng dụng hệ thống','#4 Trạng thái bảo mật','#5 Wi-Fi','#6 [wifi-ssid]','#7 Bluetooth'].join('\n');
const calc=['#0 Thêm [clickable]','#1 xóa [clickable]','#2 xóa [clickable]','#3 chia [clickable]','#4 7 [clickable]','#5 nhân [clickable]','#6 trừ [clickable]','#7 cộng [clickable]','#8 bằng [clickable]'].join('\n');
const t={
 'parse keeps labels without flags'(){assert.deepStrictEqual(L.parse(calc)[7],{i:7,label:'cộng'})},
 'a page without a heading makes the browser task invalid'(){assert.strictEqual(L.pageTruth('<title>Example Domain</title><p>This domain is for use. Second.</p>').valid,false)},
 'heading and first sentence come from the page source'(){assert.deepStrictEqual(L.pageTruth('<h1 id="x">Example  <b>Domains</b></h1><p>A number of domains such as example.com and example.org are kept. These may be used.</p>'),{valid:true,heading:'Example Domains',sentence:'A number of domains such as example.com and example.org are kept.'})},
 'browser answer is scored against the page'(){const T={valid:true,heading:'Example Domains',sentence:'A b c.'};assert.strictEqual(L.scorePage('heading=Example Domains\nsentence=A b c.\n',T).pass,true);assert.strictEqual(L.scorePage('heading=A b c.\nsentence=A b c.',T).pass,false);assert.strictEqual(L.scorePage('',T).pass,false)},
 'a tap is resolved by number'(){assert.strictEqual(L.tapped({index:'3'},settings),'Trình cập nhật ứng dụng hệ thống')},
 'a tap is resolved by text, exact before partial'(){assert.strictEqual(L.tapped({text:'cài đặt'},settings),'Cài đặt');assert.strictEqual(L.tapped({text:'giới thiệu'},settings),'Giới thiệu điện thoại')},
 'an unknown line or text resolves to nothing'(){assert.strictEqual(L.tapped({index:'99'},settings),null);assert.strictEqual(L.tapped({text:'About phone'},settings),null);assert.strictEqual(L.tapped({},settings),null)},
 'a line number is read with or without its hash and label'(){assert.deepStrictEqual(['3','#3','#33 cộng','#17 phần trăm [clickable]',' 5 '].map(L.lineNo),[3,3,33,17,5]);assert.deepStrictEqual(['cộng','',null,undefined].map(L.lineNo),[null,null,null,null])},
 'an answer such as "#1 xóa" is scored by its line'(){assert.strictEqual(L.tapped({index:'#7 cộng'},calc),'cộng')},
 'the varied goals differ from each other only in the formula'(){const g='x compute (version*17+6), entering';const v=Array.from({length:8},(_,i)=>L.vary(g,i));assert.strictEqual(new Set(v).size,8);for(const x of v)assert.strictEqual(x.replace(/version\*\d+\+\d+/,'F'),'x compute (F), entering')},
 'first tap is found after other calls'(){assert.deepStrictEqual(L.firstTap([{request:{op:'launch_app',args:{}}},{request:{op:'tap',args:{index:'2'}}}]),{index:'2'});assert.strictEqual(L.firstTap([{request:{op:'observe',args:{}}}]),null)},
 'every target names a line that exists exactly as listed'(){for(const [want,label] of L.TARGETS.calc)if(['+','=','-'].includes(want))assert(L.parse(calc).some(x=>x.label===label),want)},
 'only targets present on the recorded screen are asked'(){assert.deepStrictEqual(L.usable('settings',settings).map(x=>x[0]).includes('About phone'),true);assert.strictEqual(L.usable('calc',settings).length,0)},
};
let bad=0;for(const [n,f] of Object.entries(t)){try{f();console.log('ok   '+n)}catch(e){bad++;console.log('FAIL '+n+': '+String(e.message).split('\n')[0])}}
console.log((Object.keys(t).length-bad)+'/'+Object.keys(t).length);process.exit(bad?1:0);
