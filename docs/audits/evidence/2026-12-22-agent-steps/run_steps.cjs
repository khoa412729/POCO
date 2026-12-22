// node steps/run_steps.cjs <specs> <task> <tag> <out dir>   (from claude-s2 on the phone)
// 1. Nano splits the task into steps (one short run). 2. Every step is a run of its own: its text and the values read so far, nothing else.
// 3. Set-up and oracle are those of the task; the oracle runs after the last step and is never shown to the model.
const fs=require('fs'),path=require('path'),crypto=require('crypto');const T=require('./step_tools.cjs');
async function runSteps({spec,ctx,E,S,log}){
  const goal=spec.goal(ctx),cut=goal.indexOf('Task: ');const pre=goal.slice(0,cut),task=goal.slice(cut+6);ctx.state.values={};
  const kit=T.make(E,(g,p)=>S.ask(g,p));const extra=spec.tools.filter(t=>!E.screenTools.some(x=>x.name===t.name));const tools=[...kit.screen,...extra,kit.finish_step];
  let steps=[];const plan=await S.model({goal:T.planGoal(task),turns:2,tools:T.PLAN.map(t=>({...t,impl:async a=>{steps=T.stepsOf(a);return {result:{saved:steps.length},stop:true}}}))});
  log('PLAN '+JSON.stringify(steps));const done=[],notes=[];if(!steps.length)return {steps,done,failure:'no plan: '+(plan.text||plan.end)};
  for(const [i,text] of steps.entries()){let step=text;if(Object.keys(ctx.state.values).length){step=T.filled(await S.ask(T.fillGoal(text,ctx.state.values),T.FILL,T.fillTool),text,ctx.state.values)}
    log('STEP '+(i+1)+'/'+steps.length+' '+step+' | values '+JSON.stringify(ctx.state.values));ctx.state.screen=null;ctx.state.step=step;const known=Object.keys(ctx.state.values).length;
    let stops=0;const onStop=()=>++stops>2?{complete:true}:{complete:false,unmet:'This step is not done yet: finish_step was not called. Look at the last tool result and go on.'};
    const go=()=>S.model({goal:T.stepGoal(pre,step,ctx.state.values,notes),tools,onStop});let r=await go();if(r.end==='stalled'){log('  the model did not answer in time; the step starts once more');stops=0;r=await go()}
    done.push({step,end:r.end,calls:r.calls.length,ms:r.ms,text:r.text});log('  -> '+r.end);const said=r.calls.filter(c=>c.op==='finish_step').map(c=>T.norm(c.args.result))[0];if(said&&Object.keys(ctx.state.values).length===known)notes.push(said);
    if(r.end!=='finished')return {steps,done,failure:'step '+(i+1)+': '+r.end}}
  return {steps,done,failure:null}}
module.exports={runSteps};
if(require.main===module)(async()=>{const [specs,task,tag,out]=process.argv.slice(2);const here=process.env.S2||process.cwd();const {makeCtx}=require(path.join(here,'agent_run2.cjs')),session=require('./session.cjs');
  const E={...require(path.join(here,'grd/tools_lib_e.cjs')),base:require(path.join(here,'grd/tools_base_e.cjs'))},run=crypto.randomUUID().replace(/-/g,''),spec=require(path.resolve(specs))[task](run,{});const dir=path.join(out,tag+'-'+run);fs.mkdirSync(dir,{recursive:true});
  const ctx=makeCtx(run,dir);ctx.opts={};const lines=[],log=s=>{const l=new Date(Date.now()+7*3600e3).toISOString().slice(11,19)+' '+s;lines.push(l);console.log(l);fs.writeFileSync(path.join(dir,'steps.log'),lines.join('\n')+'\n')};let S,r={failure:'not started'},oracle=null;
  try{if(spec.setup)await spec.setup(ctx);const research=await ctx.display('1080x1920/320');S=session(ctx,{research,log});await S.stop();log('TASK '+spec.goal(ctx).replace(/^.*?Task: /,''));r=await runSteps({spec,ctx,E,S,log})}
  catch(e){r={...r,failure:String(e.stack||e).slice(0,600)}}
  finally{try{oracle=await spec.oracle(ctx)}catch(e){oracle={error:String(e.message||e)}}let st={};if(S){st=await S.finish();await S.stop()}
    const sum={run,task,tag,runner:'run_steps',...r,values:ctx.state.values,oracle,model_runs:st.runs,model_turns:st.turns,inference_ms_sum:st.infer_ms,receipts:ctx.receipts.length,sequence:ctx.receipts.map(x=>x.request.op),elapsed_s:Math.round((Date.now()-ctx.t0)/1000)};
    ctx.save('summary.json',sum);log('SUMMARY failure='+JSON.stringify(sum.failure)+' oracle='+JSON.stringify(oracle&&{pass:oracle.pass,expected:oracle.expected,file:oracle.file,result_seen:oracle.result_seen_in_observation})+' calls='+sum.receipts+' runs='+st.runs+' infer='+st.infer_ms+' s='+sum.elapsed_s);
    for(const w of ctx.workers.reverse()){try{w.stdin.end()}catch{}await new Promise(r=>setTimeout(r,600));if(w.exitCode===null)w.kill()}process.exit(0)}})();
