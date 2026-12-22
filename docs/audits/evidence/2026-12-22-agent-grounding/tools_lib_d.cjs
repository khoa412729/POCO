// v20d tools: tools_lib_b with one different tool. tap takes the visible text only, and an unknown name is answered with the
// names that are on the screen, so that the model can pick the one it means ("+" is listed as "cộng" in the calculator).
const fs=require('fs'),path=require('path');const near=f=>[process.env.S2,process.cwd(),path.join(__dirname,'../2026-12-21-local-agent-v20')].filter(Boolean).map(d=>path.join(d,f)).find(fs.existsSync);
const b=require(near('tools_lib_b.cjs'));const old=b.screenTools.find(t=>t.name==='tap');
const names=ctx=>{const it=(ctx.state.screen&&ctx.state.screen.items)||[];return [...new Set(it.map(x=>x.label))].slice(0,45).join(', ')};
const tap={name:'tap',description:'Tap an element of the latest screen listing, chosen by its visible text. Returns the updated screen text.',params:[{name:'text',description:'Visible text of the element exactly as listed',required:true}],
 async impl(a,ctx){const r=await old.impl({text:a.text},ctx);const e=r&&r.error;if(e&&/^No element with text/.test(e))return {error:'Nothing on the screen is named '+JSON.stringify(String(a.text))+'. Which of these names means the same? '+names(ctx)+'. Call tap again with that name.'};return r}};
module.exports={...b,screenTools:b.screenTools.map(t=>t.name==='tap'?tap:t)};
