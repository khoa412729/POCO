// v20e tasks: goals, set-up and oracles of specs_d with every tool taken from tools_lib_e. specs_d replaced only tap, so the corrected
// launch_app and open_url of tools_lib_d were tested but not used in the runs t4-d1, t3b-d1 and t0-d1.
const D=require('./specs_d.cjs'),E=require('./tools_lib_e.cjs');const sandboxOf=run=>'/data/local/tmp/poco-research-'+run.slice(0,8);
for(const n of Object.keys(D))exports[n]=(run,opts)=>({...D[n](run,opts),tools:[...E.screenTools,...E.fileTools(sandboxOf(run)),...E.registryTools]});
