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
// sort, uniq and sed print a changed copy; the model takes the file itself for changed
const printsOnly=c=>String(c??'').split(/&&|;|\n/).map(x=>x.trim()).find(x=>/^(sort|uniq|sed)\s+.*\S/.test(x)&&!/[|>]/.test(x)&&!/\s-(\w*o|i)\b|--output|--in-place/.test(x));
const KINDS=['number','code','text','first sentence'],kindOf=k=>{k=norm(k).toLowerCase();return k===''||k==='all'?'text':KINDS.find(x=>k===x||k===x.replace(' ','_'))};
const LINE=[{name:'line',description:'Line number',required:true}];
// base: the tools of the short-step runner (step_tools.make); ask: one short question to the same model
function exact(base,ask){const get=n=>base.find(t=>t.name===n);const values=ctx=>ctx.state.values=ctx.state.values||{};const lines=ctx=>ctx.state.lines=ctx.state.lines||{};
  const read_value={name:'read_value',description:'Read one value from the current screen and keep it under a short name. The program copies it exactly. Afterwards write {name} where the value belongs, in write_file, tap_keys or type_text.',params:[
      {name:'what',description:'The value to read, by its label on the screen, e.g. battery level',required:true},{name:'kind',description:'number = a number alone, without its unit or other words: a version, a level, an amount; code = letters and digits joined together: a build, model or order code; text = the line as shown: a name, a date, a heading; first sentence = the first sentence of a paragraph',required:true},{name:'name',description:'Short name to keep it under, e.g. level',required:true}],
    async impl(a,ctx){const what=norm(a.what),kind=kindOf(a.kind),name=norm(a.name).replace(/[{}]/g,'')||what;if(!what)return {error:'what is empty'};if(!kind)return {error:'kind must be one of: '+KINDS.join(', ')};
      const l=await get('observe').impl({},ctx);if(l.result&&l.result.error)return l;const items=ctx.state.screen.items;
      const at=i=>items[i]?norm(items[i].label):'',exactly=kind==='number'||kind==='code',same=items.findIndex((x,i)=>at(i).toLowerCase()===what.toLowerCase());
      // what may be the words of a line itself. A sentence is its own value; a short line may also be the name of the next one, so the model says which.
      let n=null;if(same>=0&&!exactly)n=!at(same+1)||/[.!?]$/.test(at(same))?same:same+(lineNo((await ask('Two lines of a phone screen:\n#0 '+at(same)+'\n#1 '+at(same+1)+'\nOne of them will be kept under the name: '+name+'. Which one is the value itself, and not only its name? Call choose with its line number.',LINE)||{}).line)===1?1:0);
      else n=lineNo((await ask('These are the elements on a phone screen. The phone UI language is Vietnamese.\n'+items.map((x,i)=>'#'+i+' '+x.label).join('\n')+(ctx.state.step?'\nThe step being done: '+ctx.state.step:'')+'\nWhich line holds the value of: '+what+' ? Give the line of the value itself, not the line of its name: the value is on the line after the name. Call choose with its line number.',LINE)||{}).line);
      if(n===null||!items[n])return {error:'No line on this screen was found for '+JSON.stringify(what)};
      // The model often points at the name of a value. The value then stands on the next line, or after a sum that has no single number.
      let k=n;if(exactly&&at(k).toLowerCase()===what.toLowerCase()&&at(k+1))k++;if(exactly&&!partsOf(at(k),kind).length&&partsOf(at(k+1),kind).length)k++;const line=at(k);let value=line;
      if(kind==='first sentence')value=firstSentence(line);
      if(exactly){const p=[...new Set(partsOf(line,kind))];if(!p.length)return {error:'The line '+JSON.stringify(line)+' has no '+kind+'. Ask for another value or another kind.'};
        let i=0;if(p.length>1){i=lineNo((await ask('A phone screen shows this line: '+line+'\nThe value needed is: '+what+'\n'+p.map((x,k)=>'#'+k+' '+x).join('\n')+'\nWhich one is it? Call choose with its line number.',LINE)||{}).line);if(i===null||!p[i])return {error:'The line '+JSON.stringify(line)+' has several: '+p.join(' | ')+'. Say more exactly which one is needed.'}}
        value=p[i]}
      values(ctx)[name]=value;lines(ctx)[name]=line;return {result:{kept:'{'+name+'}',value,line}}}};
  const filling=(t,key,more={})=>({...t,...more,async impl(a,ctx){const f=fill(a[key],values(ctx));return f.error?{error:f.error}:t.impl({...a,[key]:f.text},ctx)}});
  const note=' {name} stands for a value kept with read_value.';const describe=(t,k)=>({description:t.description+note,params:t.params.map(p=>p.name===k?{...p,description:p.description+'; may contain {name}'}:p)});
  const w=get('write_file');const write_file={...filling(w,'text'),description:w.description+note,params:[...describe(w,'text').params,{name:'sort',description:'yes = the program sorts the lines alphabetically',required:false}],
    async impl(a,ctx){const f=fill(a.text,values(ctx));return f.error?{error:f.error}:w.impl({name:a.name,text:/^(yes|true|1)$/i.test(norm(a.sort))?sortLines(f.text):f.text},ctx)}};
  // On a screen with its own number keys only numbers can be tapped. A kept value with letters then stands for the only number of its line,
  // and from there on the name holds that number. A kept value beside another number needs a sign between them.
  const keypad=ctx=>{const s=ctx.state.screen;return !!s&&[...'0123456789'].every(d=>s.items.some(x=>x.label===d))};
  const asKeys=(keys,ctx)=>{const notes=[],text=String(keys??'');const open=text.replace(/(\{[^{}]+\})\s*(?=[\d{])/g,'$1 ? ').replace(/(\d)\s*(?=\{)/g,'$1 ? ');
    if(open!==text)return {error:'A sign is missing where ? stands: '+norm(open)+' Nothing was tapped. Call again with the sign in place of ?.'};
    for(const [,n] of text.matchAll(/\{([^{}]+)\}/g)){const k=norm(n),v=values(ctx)[k];if(v===undefined||!letter.test(v))continue;const line=lines(ctx)[k],p=[...new Set(partsOf(line,'number'))];
      if(p.length!==1)return {error:'Only numbers and signs can be tapped here, but {'+k+'} is '+JSON.stringify(v)+(p.length?', and its line has several numbers: '+p.join(' | ')+'. Type the one needed.':', without a number.')+' Nothing was tapped.'};
      values(ctx)[k]=p[0];notes.push('{'+k+'} is now '+p[0]+', the only number in '+JSON.stringify(line)+'.')}
    return {note:notes.join(' ')}};
  const mine={read_value,write_file};for(const [n,k] of [['tap_keys','keys'],['type_text','text']]){const f=filling(get(n),k,describe(get(n),k));
    mine[n]={...f,async impl(a,ctx){const c=keypad(ctx)&&(n==='tap_keys'||/^[\d\s.,+\-−*x×/÷()%=^]*$/.test(String(a[k]??'').replace(/\{[^{}]+\}/g,'')))?asKeys(a[k],ctx):{};if(c.error)return {error:c.error};const r=await f.impl(a,ctx);return c.note&&r.result?{...r,result:{note:c.note,...r.result}}:r}}}
  const sh=get('shell');if(sh)mine.shell={...sh,async impl(a,ctx){const r=await sh.impl(a,ctx),c=printsOnly(a.command);return c&&r.result?{...r,result:{...r.result,note:JSON.stringify(c)+' only printed a changed copy. The file is as it was before. To change it, write the output to the file.'}}:r}};
  return base.map(t=>mine[t.name]||t)}
module.exports={exact,printsOnly,partsOf,firstSentence,fill,sortLines,kindOf};
