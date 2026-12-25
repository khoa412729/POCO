// The value question again, now asked as a kind: the model calls read_value once for a line and the program takes the value out.
// The first six lines are those of 22 December; the other eight were not used while the tools were made.
// node kind_probe.cjs <model file> <label> <threads> <out>
const fs=require('fs'),path=require('path');const SIM='../2026-12-24-gemma4-e4b-cloud/';const {probe}=require(SIM+'lib.cjs'),{openModel,agent,newStats}=require(SIM+'loop.cjs'),{exact,partsOf,firstSentence,kindOf}=require('./exact_tools.cjs');
const {cases}=require('../2026-12-22-agent-steps/part_probe.cjs');
const more=[
  {id:'capacity',line:'6500mAh (typ)',what:'Pin',read:'Read the battery capacity in mAh from the specifications page.',want:'6500'},
  {id:'os',line:'3.0.309.0 (WQACNXM)',what:'Phiên bản OS',read:'Read the HyperOS version number from the About phone page of the Settings app.',want:'3.0.309.0'},
  {id:'heat',line:'35,2 °C · bình thường',what:'nhiệt độ pin',read:'Read the battery temperature from the Battery page.',want:'35,2'},
  {id:'model',line:'25113PN0EC Global',what:'Số máy',read:'Read the model number from the About phone page.',want:'25113PN0EC'},
  {id:'steps',line:'Hôm nay 6.482 bước',what:'số bước hôm nay',read:'Read how many steps were walked today from the Health app.',want:'6.482'},
  {id:'network',line:'Viettel 5G',what:'Nhà mạng',read:'Read the name shown for the mobile network from the status page.',want:'Viettel 5G'},
  {id:'news',line:'Trời mưa ở miền Bắc. Nhiệt độ giảm còn 14 độ vào ngày mai.',what:'đoạn đầu',read:'Read the first sentence of the first paragraph from the news page.',want:'Trời mưa ở miền Bắc.'},
  {id:'order',line:'Đơn hàng VN2612-884 đang giao',what:'mã đơn hàng',read:'Read the order code from the delivery page.',want:'VN2612-884'}];
const tool=()=>exact([{name:'write_file',description:'',params:[{name:'text',description:''}]},{name:'tap_keys',description:'',params:[{name:'keys',description:''}]},{name:'type_text',description:'',params:[{name:'text',description:''}]},{name:'read_value',description:'',params:[]}],null).find(t=>t.name==='read_value');
const take=(line,kind)=>kind==='all'?line:kind==='first sentence'?firstSentence(line):(p=>p.length===1?p[0]:p.join(' | '))([...new Set(partsOf(line,kind))]);
async function main(){const [file,label,threads,out]=process.argv.slice(2);const dir=path.join(out,label);fs.mkdirSync(dir,{recursive:true});const m=openModel(process.env.PY||'python3',file,threads,4096,path.join(dir,'kind.log'));await m.up;const rows=[],t={...tool()};
  for(const c of [...cases(0).map(x=>({...x,old:true})),...more]){let got=null;await agent(m,{goal:'You control a phone only through the provided tools. The phone UI language is Vietnamese.\nDo only this step: '+c.read+'\nThe screen shows these lines:\n#0 '+c.what+'\n#1 '+c.line+'\nCall read_value once.',turns:1,record:false,ctx:{},stats:newStats(),tools:[{...t,impl:async a=>{got=a;return {result:{ok:true}}}}]});
    const kind=got&&kindOf(got.kind),value=kind?take(c.line,kind):null;rows.push({case:c.id,old:!!c.old,line:c.line,kind:got&&got.kind,value,want:c.want,ok:value===c.want});console.log(c.id,JSON.stringify(got&&got.kind),value===c.want?'ok':'WRONG',JSON.stringify(value))}
  const n=f=>rows.filter(f).filter(r=>r.ok).length+'/'+rows.filter(f).length;console.log('old lines',n(r=>r.old),'new lines',n(r=>!r.old));fs.writeFileSync(path.join(dir,'kinds.json'),JSON.stringify(rows,null,1));m.stop();process.exit(0)}
module.exports={more,take};if(require.main===module)main().catch(e=>{console.error(e);process.exit(1)});
