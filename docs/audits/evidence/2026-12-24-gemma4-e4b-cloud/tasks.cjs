// whole(): one long goal with general tools. steps(): the short-step runner of 22 December. Both end with the oracle of the task.
const fs=require('fs'),path=require('path'),crypto=require('crypto');const {E,specs,runSteps}=require('./lib.cjs'),{makePhone}=require('./phone_sim.cjs'),{agent,newStats}=require('./loop.cjs');
// RUN_SET keeps the tests' folders apart from those of a trial that runs at the same time.
const runId=(task,i)=>crypto.createHash('sha256').update((process.env.RUN_SET||'e4b-trial')+' '+task+' '+i).digest('hex').slice(0,32);
const LEFT=['83+','0','12+7'];
async function one(kind,model,task,i,out,opts={}){const run=runId(task,i),dir=path.join(out,kind+'-'+task+'-'+i);fs.mkdirSync(dir,{recursive:true});const {ctx}=makePhone(run,dir,{left:LEFT[i%3]}),spec=specs[task](run,{}),stats=newStats(),lines=[],log=s=>{lines.push(s);fs.writeFileSync(path.join(dir,'run.log'),lines.join('\n')+'\n')};let r,t=Date.now();
  await spec.setup(ctx);const goal=spec.goal(ctx);log('GOAL '+goal);
  try{if(kind==='whole')r=await agent(model,{goal,tools:spec.tools,verify:()=>spec.verify(ctx),ctx,log,opts,stats});
    else{const S={model:({goal,tools,turns=25,onStop})=>agent(model,{goal,tools,turns,same:4,verify:onStop?async()=>onStop():null,ctx,log,opts,stats}),
        ask:async(goal,params,{name='choose',description='Give the number of the line that matches.'}={})=>{let got=null;const r=await agent(model,{goal,turns:1,record:false,ctx,log,opts,stats,tools:[{name,description,params,impl:async a=>{got=a;return {result:{ok:true}}}}]});return got||(r.text?{text:r.text}:null)}};
      r=await runSteps({spec,ctx,E,S,log});r.end=r.failure||'finished'}}catch(e){r={end:'ERROR '+String(e.stack||e).slice(0,400)}}
  const oracle=await spec.oracle(ctx);const ops=ctx.receipts.map(x=>x.request.op);const shown=oracle.answer_seen_in_observation??oracle.result_seen_in_observation;
  const sum={kind,task,i,run,pass:oracle.pass===true,shown,end:r.end,calls:ops.filter(x=>x!=='verify_goal').length,errors:ctx.receipts.filter(x=>x.result&&x.result.error).length,s:Math.round((Date.now()-t)/1000),...stats,file:oracle.file??oracle.got,expected:oracle.expected,...(oracle.files_ok!==undefined?{files_ok:oracle.files_ok,index_ok:oracle.index_ok}:{}),...(kind==='steps'?{plan:r.steps,values:ctx.state.values}:{}),sequence:ctx.receipts.map(x=>x.request.op+' '+Object.values(x.request.args||{}).map(v=>String(v).slice(0,60)).join('|'))};
  fs.writeFileSync(path.join(dir,'summary.json'),JSON.stringify(sum,null,1));fs.writeFileSync(path.join(dir,'receipts.json'),JSON.stringify(ctx.receipts,null,1));log('ORACLE '+JSON.stringify(oracle));await ctx.sh('rm -rf '+ctx.state.sandbox);return sum}
module.exports={one,runId};
