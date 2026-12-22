// v20e tools: the tools of v20d on tools_base_e.cjs. tap first asks what the model is looking for on this screen, then for the text
// (one-step probe, variant H). The answer to looking_for is recorded and not checked.
const d=require('./tools_lib_d.cjs').build(require('./tools_base_e.cjs'));const old=d.screenTools.find(t=>t.name==='tap');
const tap={...old,params:[{name:'looking_for',description:'What you need to find on this screen for the current step, in your own words',required:true},{name:'text',description:'Visible text of the element that matches it, exactly as listed',required:true}]};
module.exports={...d,screenTools:d.screenTools.map(t=>t.name==='tap'?tap:t)};
