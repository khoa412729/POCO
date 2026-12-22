// Re-score finished t2 runs with the fixed `cat` (specs.cjs 0721e70f…) against each run's kept sandbox.
// Writes rescore_t2.json next to summary.json; summary.json keeps the original verdict.
// Usage: node rescore_t2.cjs <t2 run dir>...
const fs=require('fs'),path=require('path'),crypto=require('crypto');
const {makeCtx}=require('./agent_run.cjs');const specs=require('./specs.cjs');
const specSha=crypto.createHash('sha256').update(fs.readFileSync(path.join(__dirname,'specs.cjs'))).digest('hex');
(async()=>{const out=[];
  for(const d of process.argv.slice(2)){const s=JSON.parse(fs.readFileSync(path.join(d,'summary.json'),'utf8'));
    const ctx=makeCtx(s.run,path.resolve(d));ctx.state.sandbox=s.state.sandbox;const o=await specs.t2_files(s.run).oracle(ctx);const so=s.oracle||{};
    const r={dir:path.basename(d),run:s.run,sandbox:s.state.sandbox,specs_sha256:specSha,at:new Date().toISOString(),
      original:{pass:so.pass,files_ok:so.files_ok,index_ok:so.index_ok},rescored:{pass:o.pass,files_ok:o.files_ok,index_ok:o.index_ok,files:o.files,got:o.got,exp:o.exp}};
    fs.writeFileSync(path.join(d,'rescore_t2.json'),JSON.stringify(r,null,1));out.push({dir:r.dir,original:r.original,rescored:{pass:o.pass,files_ok:o.files_ok,index_ok:o.index_ok}})}
  console.log(JSON.stringify(out,null,1))})().catch(e=>{console.error(e);process.exit(1)});
