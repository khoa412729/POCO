// List runs of the 22 Dec queues (v20b, C, t3/t4 repeats) that have at least one screen-off sample, as task:suffix lines, and set each
// run dir aside as screenoff-<dir>. The rule does not look at the verdict. --dry lists without renaming.
const fs=require('fs'),dry=process.argv.includes('--dry');
for(const d of fs.readdirSync('.').sort()){
  const m=d.match(/^((?:t0_calc)-(?:b\d+)|(?:c\d_\w+)-(?:r\d+)|(?:t[34]_\w+)-(?:r\d+))-[0-9a-f]{32}$/);if(!m||!fs.existsSync(d+'/summary.json'))continue;
  let r=[];try{r=JSON.parse(fs.readFileSync(d+'/resources.json','utf8'));r=Array.isArray(r)?r:(r.samples||[])}catch{}
  if(!r.some(x=>x.interactive===false))continue;
  if(!dry)fs.renameSync(d,'screenoff-'+d);
  const i=m[1].lastIndexOf('-');console.log(m[1].slice(0,i)+':'+m[1].slice(i+1));
}
