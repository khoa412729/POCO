// The exact parts of a phone task, done by the program instead of the model: taking a number, a code or a sentence out of a screen line,
// copying it where it is used, and sorting lines. No task knowledge: the model says what it wants and of which kind; the program does the rest.
const T=require('../2026-12-22-agent-steps/step_tools.cjs');const {norm,lineNo}=T;
const tokens=l=>norm(l).split(/[\s()]+/).filter(Boolean),digit=/\d/,letter=/\p{L}/u;
// number: 85 from "85 % charging", 6500 from "6500mAh"; a group that starts with letters or has letters between digits is a code, not a number
const numbers=l=>tokens(l).flatMap(t=>t.split('/')).map(t=>t.replace(/^[=:]+|[,.;:]+$/g,'').match(/^([-−]?\d+(?:[.,]\d+)*)(?:\p{L}*|%|°\p{L}?)$/u)).filter(Boolean).map(m=>m[1]);
const codes=l=>{const all=tokens(l).filter(t=>digit.test(t)),mixed=all.filter(t=>letter.test(t));return mixed.length?mixed:all};
const partsOf=(l,kind)=>kind==='number'?numbers(l):codes(l);
const firstSentence=l=>(norm(l).match(/^.*?[.!?](?= \p{Lu}|$)/u)||[norm(l)])[0];
const fill=(text,values)=>{const missing=[];const out=String(text??'').replace(/\{([\p{L}_][\p{L}\d_ ]*)\}/gu,(m,n)=>{const v=values[norm(n)];if(v===undefined){missing.push(norm(n));return m}return v});
  return missing.length?{error:'No value is kept under the name '+missing.join(', ')+'. Kept: '+(Object.keys(values).join(', ')||'none')+'. Call read_value first.'}:{text:out}};
const sortLines=s=>{const end=/\n$/.test(s);return s.split('\n').filter((x,i,a)=>x||i<a.length-1).sort().join('\n')+(end?'\n':'')};
const KINDS=['number','code','first sentence','all'],kindOf=k=>{k=norm(k).toLowerCase();return k===''?'all':KINDS.find(x=>k===x||k===x.replace(' ','_'))};
const LINE=[{name:'line',description:'Line number',required:true}];
// base: the tools of the short-step runner (step_tools.make); ask: one short question to the same model
function exact(base,ask){const get=n=>base.find(t=>t.name===n);const values=ctx=>ctx.state.values=ctx.state.values||{};
  const read_value={name:'read_value',description:'Read one value from the current screen and keep it under a short name. The program copies it exactly. Afterwards write {name} where the value belongs, in write_file, tap_keys or type_text.',params:[
      {name:'what',description:'The value to read, by its label on the screen, e.g. battery level',required:true},{name:'kind',description:'number = only the number, e.g. 85 from "85 % charging"; code = one group of letters and digits; first sentence; all = the whole line',required:true},{name:'name',description:'Short name to keep it under, e.g. level',required:true}],
    async impl(a,ctx){const what=norm(a.what),kind=kindOf(a.kind),name=norm(a.name).replace(/[{}]/g,'')||what;if(!what)return {error:'what is empty'};if(!kind)return {error:'kind must be one of: '+KINDS.join(', ')};
      const l=await get('observe').impl({},ctx);if(l.result&&l.result.error)return l;const items=ctx.state.screen.items;
      const n=lineNo((await ask('These are the elements on a phone screen. The phone UI language is Vietnamese.\n'+items.map((x,i)=>'#'+i+' '+x.label).join('\n')+(ctx.state.step?'\nThe step being done: '+ctx.state.step:'')+'\nWhich line holds the value of: '+what+' ? When the name and its value are on two lines, the value is on the line after the name. Call choose with its line number.',LINE)||{}).line);
      if(n===null||!items[n])return {error:'No line on this screen was found for '+JSON.stringify(what)};const line=norm(items[n].label);let value=line;
      if(kind==='first sentence')value=firstSentence(line);
      if(kind==='number'||kind==='code'){const p=[...new Set(partsOf(line,kind))];if(!p.length)return {error:'The line '+JSON.stringify(line)+' has no '+kind+'. Ask for another value or another kind.'};
        let i=0;if(p.length>1){i=lineNo((await ask('A phone screen shows this line: '+line+'\nThe value needed is: '+what+'\n'+p.map((x,k)=>'#'+k+' '+x).join('\n')+'\nWhich one is it? Call choose with its line number.',LINE)||{}).line);if(i===null||!p[i])return {error:'The line '+JSON.stringify(line)+' has several: '+p.join(' | ')+'. Say more exactly which one is needed.'}}
        value=p[i]}
      values(ctx)[name]=value;return {result:{kept:'{'+name+'}',value,line}}}};
  const filling=(t,key,more={})=>({...t,...more,async impl(a,ctx){const f=fill(a[key],values(ctx));return f.error?{error:f.error}:t.impl({...a,[key]:f.text},ctx)}});
  const note=' {name} stands for a value kept with read_value.';const describe=(t,k)=>({description:t.description+note,params:t.params.map(p=>p.name===k?{...p,description:p.description+'; may contain {name}'}:p)});
  const w=get('write_file');const write_file={...filling(w,'text'),description:w.description+note,params:[...describe(w,'text').params,{name:'sort',description:'yes = the program sorts the lines alphabetically',required:false}],
    async impl(a,ctx){const f=fill(a.text,values(ctx));return f.error?{error:f.error}:w.impl({name:a.name,text:/^(yes|true|1)$/i.test(norm(a.sort))?sortLines(f.text):f.text},ctx)}};
  const mine={read_value,write_file};for(const [n,k] of [['tap_keys','keys'],['type_text','text']])mine[n]=filling(get(n),k,describe(get(n),k));
  return base.map(t=>mine[t.name]||t)}
module.exports={exact,partsOf,firstSentence,fill,sortLines,kindOf};
