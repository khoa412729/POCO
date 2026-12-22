// node test_screen.cjs - joining of text pieces that belong to one sentence. Bounds are made up in the shape Chrome reports; to be checked on a recorded screen.
const assert=require('assert');const {joinPieces}=require('./screen_text.cjs');
const n=(text,l,t,r,b,x={})=>({text,description:'',hint:'',clickable:false,editable:false,bounds:[l,t,r,b],...x});const texts=a=>a.map(x=>x.text);
const para=[n('Example Domains',20,100,300,130),n('A number of domains such as',20,160,330,184),n('example.com',334,160,450,184),n('and',454,160,494,184),n('example.org',498,160,620,184),n('are maintained for documentation purposes. These domains may be used.',20,160,700,240),n('We provide a web service.',20,270,400,294)];
const t={
 'pieces of one paragraph become one text'(){assert.deepStrictEqual(texts(joinPieces(para)),['Example Domains','A number of domains such as example.com and example.org are maintained for documentation purposes. These domains may be used.','We provide a web service.'])},
 'the joined text covers all its pieces'(){assert.deepStrictEqual(joinPieces(para)[1].bounds,[20,160,700,240])},
 'a setting and its value far to the right stay apart'(){const s=[n('Bluetooth',90,300,220,330),n('Tắt',600,300,640,330)];assert.deepStrictEqual(texts(joinPieces(s)),['Bluetooth','Tắt'])},
 'elements that can be tapped are never joined'(){const s=[n('Domains',20,10,90,30,{clickable:true}),n('Protocols',94,10,180,30,{clickable:true}),n('text',184,10,220,30)];assert.strictEqual(joinPieces(s).length,3)},
 'lines below each other stay apart'(){const s=[n('First line.',20,10,200,30),n('Second line.',20,34,200,54)];assert.strictEqual(joinPieces(s).length,2)},
 'a line made of pieces goes on in the next line'(){const s=[n('Example Domains',20,100,300,130),n('A number of domains such as',20,160,400,184),n('example.com',404,160,560,184),n('and',564,160,610,184),n('example.org',20,190,170,214),n('are maintained for documentation purposes.',174,190,690,214),n('We provide a web service.',20,250,400,274)];assert.deepStrictEqual(texts(joinPieces(s)),['Example Domains','A number of domains such as example.com and example.org are maintained for documentation purposes.','We provide a web service.'])},
 'a finished sentence made of pieces does not take the next line'(){const s=[n('See',20,10,60,30),n('RFC 6761.',64,10,160,30),n('Next line',20,36,160,56)];assert.strictEqual(joinPieces(s).length,2)},
 'a label and its value below it stay apart'(){const s=[n('Phiên bản Android',20,10,220,34),n('16 BP2A.250605.031.A3',20,38,300,62)];assert.strictEqual(joinPieces(s).length,2)},
 'nodes without text or bounds are kept as they are'(){const s=[n('',0,0,10,10),{text:'x'}];assert.strictEqual(joinPieces(s).length,2)},
 'the input is not changed'(){const c=JSON.stringify(para);joinPieces(para);assert.strictEqual(JSON.stringify(para),c)},
};
let bad=0;for(const [k,f] of Object.entries(t)){try{f();console.log('ok   '+k)}catch(e){bad++;console.log('FAIL '+k+': '+String(e.message).split('\n')[0].slice(0,160))}}console.log((Object.keys(t).length-bad)+'/'+Object.keys(t).length);process.exit(bad?1:0);
