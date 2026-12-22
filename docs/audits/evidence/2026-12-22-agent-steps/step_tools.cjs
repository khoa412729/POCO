// Tools and prompts for "one short step at a time". No task knowledge: names are resolved and values are located by one short question to
// the same model, and the runner copies the value from the screen instead of letting the model retype it.
const norm=s=>String(s??'').replace(/\p{Cf}/gu,'').replace(/\s+/g,' ').trim();const lineNo=v=>{const m=norm(v).match(/^#?(\d+)(?!\S)/);return m?Number(m[1]):null};
const listing=items=>items.map((x,i)=>'#'+i+' '+x.label).join('\n');const HEAD='These are the elements on a phone screen. The phone UI language is Vietnamese.\n';
const flag=(x,f)=>(x.flags||[]).includes(f);const symbol=s=>({'*':'×','x':'×','/':'÷','−':'-'}[s]||s);
const exact=(q,items)=>{const all=items.map((it,i)=>({it,i})).filter(x=>x.it.label.toLowerCase()===norm(q).toLowerCase());return (all.find(x=>flag(x.it,'clickable')&&!flag(x.it,'editable'))||all.find(x=>flag(x.it,'clickable'))||all[0]||null)};
function make(E,ask){
  const old=n=>E.screenTools.find(t=>t.name===n),names={};
  const picked=(a,items)=>{if(!a)return null;let i=lineNo(a.line);if(i===null){const x=exact(a.line||a.text||'',items);i=x?x.i:lineNo(a.text)}return i!==null&&items[i]?{it:items[i],i}:null};
  // What the model calls X -> the element on this screen. The answer is kept, because a keypad asks for the same names again.
  async function byQuestion(want,items){const k=want+'|'+items.filter(x=>flag(x,'clickable')&&!flag(x,'editable')&&!/\d/.test(x.label)).map(x=>x.label).join('|');
    if(names[k]===undefined){const p=picked(await ask(HEAD+listing(items)+'\nWhich line is: '+symbol(want)+' ? Call choose with its line number.',[{name:'line',description:'Line number from the listing',required:true}]),items);names[k]=p?p.it.label:null}
    return names[k]===null?null:exact(names[k],items)}
  const tap={...old('tap'),async impl(a,ctx){const key=ctx.state.screen&&exact(a.text,ctx.state.screen.items);if(key&&flag(key.it,'clickable')&&!flag(key.it,'editable')&&E.base)return E.base.screenTools.find(t=>t.name==='tap').impl({index:key.i},ctx);
    const r=await old('tap').impl(a,ctx),s=ctx.state.screen;const e=r.error||(r.result||{}).error;if(!e||!s||!/^Nothing on the screen/.test(e))return r;
    const p=await byQuestion(norm(a.text),s.items);if(!p)return r;const again=await old('tap').impl({text:p.it.label},ctx);return again.result?{...again,result:{asked_for:a.text,...again.result}}:again}};
  const tap_keys={name:'tap_keys',description:'Tap several keys of the current screen one after another, for example on a calculator or a number pad. Returns the updated screen text.',params:[{name:'keys',description:'The keys in order, separated by spaces, e.g. clear 1 2 + 3 =',required:true}],
    async impl(a,ctx){const s=ctx.state.screen;if(!s)return {error:'No screen observed yet; call observe first'};const parts=norm(a.keys).split(' ').filter(Boolean).flatMap(k=>{const x=exact(k,s.items);return x&&(k.length===1||flag(x.it,'clickable'))?[k]:/^\p{L}{2,}$/u.test(k)?[k]:[...k]});if(!parts.length)return {error:'keys is empty'};
      const hits=[];for(const k of parts){const x=exact(k,s.items)||await byQuestion(k,s.items);if(!x)return {error:'No key named '+JSON.stringify(k)+' on the screen; nothing was tapped.'};hits.push(x.it)}
      const D=ctx.displays.app;const o=await ctx.sh(hits.map(({bounds:[l,t,r,b]})=>'input touchscreen -d '+D+' tap '+Math.round((l+r)/2)+' '+Math.round((t+b)/2)).join('; sleep 0.2; '),60000);if(/Unknown command|Error:|Exception|Usage:|^ERR/i.test(o))return {error:'tapping failed: '+o.slice(0,160)};
      const l=await old('observe').impl({},ctx);return l.result&&!l.result.error?{result:{tapped:hits.map(x=>x.label).join(' '),...l.result},detail:l.detail}:l}};
  const read_value={name:'read_value',description:'Read one value from the current screen exactly as shown and remember it for the later steps.',params:[{name:'what',description:'The value to read, e.g. battery level',required:true}],
    async impl(a,ctx){const what=norm(a.what);if(!what)return {error:'what is empty'};const l=await old('observe').impl({},ctx);if(l.result&&l.result.error)return l;const items=ctx.state.screen.items;
      const ans=await ask(HEAD+listing(items)+(ctx.state.step?'\nThe step being done: '+ctx.state.step:'')+'\nWhich line holds the value of: '+what+' ? When the name and its value are on two lines, the value is on the line after the name. Call choose with the line number of the value and the value.',[{name:'line',description:'Line number of the value',required:true},{name:'value',description:'Only the value that the step needs, copied from that line, e.g. 85 from "85 % charging"',required:true}]);
      const p=picked(ans,items);if(!p)return {error:'No line on this screen was found for '+JSON.stringify(what)};
      const v=norm(ans.value),label=norm(p.it.label);let value=v&&(' '+label+' ').includes(' '+v+' ')?v:label;const parts=label.split(' ');
      // The model gives the whole line back even when asked for a part of it. A choice between the parts is a question it answers well.
      if(value===label&&parts.length>1&&parts.length<7&&/\d/.test(label)){const c=await ask('A phone screen shows this line: '+label+'\n'+(ctx.state.step?'The step being done: '+ctx.state.step+'\n':'')+'The value needed is: '+what+'\nThe line has these parts:\n'+parts.map((x,i)=>'#'+i+' '+x).join('\n')+'\n#'+parts.length+' (the whole line)\nWhich one is the value needed, without anything else? Call choose with its line number.',[{name:'line',description:'Line number of the part',required:true}]);
        const n=c?lineNo(c.line):null;if(n!==null&&parts[n])value=parts[n]}
(ctx.state.values=ctx.state.values||{})[what]=value;return {result:{what,value,line:label},detail:{answer:ans}}}};
  const finish_step={name:'finish_step',description:'Call this when the step is done. If the step reads or computes a value, call read_value first.',params:[{name:'result',description:'What was done, in a few words',required:true}],impl:async a=>({result:{ok:true},stop:true})};
  // Text sent to a screen that has its own number keys may be shown but not used (Xiaomi's calculator), so numbers and signs are tapped there.
  const type_text={...old('type_text'),async impl(a,ctx){const s=ctx.state.screen,t=norm(a.text);const keypad=s&&[...'0123456789'].every(d=>s.items.some(x=>x.label===d&&flag(x,'clickable')&&!flag(x,'editable')));
    return keypad&&/^[\d\s.,+\-−*x×/÷()%=^]+$/.test(t)?tap_keys.impl({keys:t},ctx):old('type_text').impl(a,ctx)}};
  // The model often knows an app by the package name of another phone maker. One similar installed app is opened; several are only named.
  const launch_app={...old('launch_app'),async impl(a,ctx){const r=await old('launch_app').impl(a,ctx),m=String((r.result||{}).error||'').match(/similar name: ([\w.]+)\.$/);if(!m)return r;
    const again=await old('launch_app').impl({package:m[1]},ctx);return again.result&&again.result.started?{...again,result:{opened:m[1],note:String(a.package)+' is not installed',...again.result}}:r}};
  const mine={tap,type_text,launch_app};return {screen:[...E.screenTools.map(t=>mine[t.name]||t),tap_keys,read_value],finish_step}}
const STEPS=6,PLAN=[{name:'save_plan',description:'Save the steps of the task in order.',params:Array.from({length:STEPS},(_,i)=>({name:'step_'+(i+1),description:'Step '+(i+1)+(i?', if needed':''),required:i<2}))}];
const planGoal=task=>'Split a phone task into short steps. Do not do the task. Every step is done by a helper who sees only that step and the values read before, so each step must be complete by itself. One step uses one app or one file. Copy app names, formulas, file names and text formats exactly from the task.\nTask: '+task+'\nCall save_plan once with the steps in order.';
const stepsOf=args=>Array.from({length:STEPS},(_,i)=>norm((args||{})['step_'+(i+1)])).filter(s=>s&&!/^(none|n\/a|null|-)$/i.test(s));
const stepGoal=(pre,step,values,notes=[])=>{const v=Object.entries(values||{});return pre+'Do only this step: '+step+(v.length?'\nValues read before: '+v.map(([k,x])=>k+' = '+x).join('; ')+'.':'')+(notes.length?'\nReported by earlier steps: '+notes.join('; ')+'.':'')+'\nWhen it is done, call finish_step.'};
const FILL=[{name:'step',description:'The step with the values in it',required:true}],fillTool={name:'save_step',description:'Save the rewritten step.'};
const fillGoal=(step,values)=>'Rewrite one step of a phone task: put the known values in the places where the step names them. Change nothing else and do not do the step.\nStep: '+step+'\nKnown values: '+Object.entries(values).map(([k,x])=>k+' = '+x).join('; ')+'\nCall save_step once.';
const filled=(ans,step,values)=>{const t=norm((ans||{}).step);return t&&Object.values(values).some(v=>t.includes(v)&&!step.includes(v))?t:step};
module.exports={make,FILL,fillTool,fillGoal,filled,PLAN,planGoal,stepsOf,stepGoal,exact,norm,lineNo};
