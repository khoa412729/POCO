// v20d tools: tools_lib_b with three different tools.
// - tap takes the visible text only. An unknown name is answered with the names that are on the screen, so that the model can pick
//   the one it means ("+" is listed as "cộng" in the calculator). Part of a name matches only as whole words: in tools_lib_b "0"
//   tapped "3.0.309.0" and "=" tapped the result line.
// - launch_app and open_url say so when Android did not open the app. tools_lib_b answered started:true with the previous app's
//   screen, because a failed `am start` comes back as "ERR Command failed" and only "Error" was looked for.
const fs=require('fs'),path=require('path');const near=f=>[process.env.S2,process.cwd(),path.join(__dirname,'../2026-12-21-local-agent-v20')].filter(Boolean).map(d=>path.join(d,f)).find(fs.existsSync);
const build=b=>{const old=n=>b.screenTools.find(t=>t.name===n);const low=s=>b.strip(s).toLowerCase();
const names=items=>[...new Set(items.map(x=>x.label))].slice(0,45).join(', ');
function resolve(text,items){const q=low(text),all=items.map((it,i)=>({it,i}));const best=l=>{const c=l.filter(x=>(x.it.flags||[]).includes('clickable'));return c.length?c:l};
  const exact=all.filter(x=>low(x.it.label)===q);if(exact.length)return {i:best(exact)[0].i};
  const part=q.length<2?[]:best(all.filter(x=>(' '+low(x.it.label)+' ').includes(' '+q+' ')));if(part.length===1)return {i:part[0].i};
  return part.length?{error:JSON.stringify(text)+' is part of several names: '+names(part.map(x=>x.it))+'. Call tap again with one full name.'}
    :{error:'Nothing on the screen is named '+JSON.stringify(text)+'. Which of these names means the same? '+names(items)+'. Call tap again with that name.'}}
const tap={name:'tap',description:'Tap an element of the latest screen listing, chosen by its visible text. Returns the updated screen text.',params:[{name:'text',description:'Visible text of the element exactly as listed',required:true}],
  async impl(a,ctx){const s=ctx.state.screen;if(!s)return {error:'No screen observed yet; call observe first'};const text=b.strip(a.text);if(!text)return {error:'text is empty'};const r=resolve(text,s.items);return r.error?{error:r.error}:old('tap').impl({index:r.i},ctx)}};
const opened=r=>/Status: (ok|timeout)/.test((r.detail||{}).am||'');
async function similar(pkg,ctx){const words=pkg.toLowerCase().split('.').map(w=>w.replace(/\d+$/,'')).filter(w=>w.length>3&&!['android','google','xiaomi'].includes(w));if(!words.length)return '';
  const all=(await ctx.sh('pm list packages')).split('\n').map(l=>l.replace(/^package:/,'').trim()).filter(p=>/^[\w.]+$/.test(p));const hit=all.filter(p=>words.some(w=>p.toLowerCase().includes(w))).slice(0,6);return hit.length?' Installed packages with a similar name: '+hit.join(', ')+'.':''}
const launch_app={...old('launch_app'),async impl(a,ctx){const r=await old('launch_app').impl(a,ctx);if(r.error||opened(r))return r;const pkg=String(a.package).trim();
  return {result:{started:false,error:'App '+pkg+' was not opened; the screen still shows the previous app.'+await similar(pkg,ctx)},detail:r.detail}}};
const open_url={...old('open_url'),async impl(a,ctx){const r=await old('open_url').impl(a,ctx);if(r.error||opened(r))return r;return {result:{started:false,error:'The page was not opened; the screen still shows the previous app.'},detail:r.detail}}};
const mine={tap,launch_app,open_url};
return {...b,resolve,screenTools:b.screenTools.map(t=>mine[t.name]||t)}};
module.exports={...build(require(near('tools_lib_b.cjs'))),build}; // build(base) puts the same tools on another base (tools_lib_e.cjs)
