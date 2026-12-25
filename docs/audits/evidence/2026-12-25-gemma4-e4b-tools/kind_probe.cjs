// The value question of 22 December again, now through the real read_value: the model names the value and its kind, points at the line,
// and the program takes the value out. Sets: old = the six lines of 22 December; more = eight lines used to choose the wording of the
// kinds; check = ten lines written before that wording was changed and asked only once it was final.
// node kind_probe.cjs <model file> <label> <threads> <out> <old,more|check>
const fs=require('fs'),path=require('path');const SIM='../2026-12-24-gemma4-e4b-cloud/';const {probe}=require(SIM+'lib.cjs'),{openModel,agent,newStats}=require(SIM+'loop.cjs'),{exact}=require('./exact_tools.cjs');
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
const check=[
  {id:'app',line:'Phiên bản 12.4.1 (20261103)',what:'Thông tin ứng dụng',read:'Read the version number of the app from its info page.',want:'12.4.1'},
  {id:'total',line:'1.248.000 ₫',what:'Tổng tiền',read:'Read the total amount from the order page, as a number.',want:'1.248.000'},
  {id:'contact',line:'Trần Thị Bích 2',what:'Tên liên hệ',read:'Read the name of the contact from the contact page.',want:'Trần Thị Bích 2'},
  {id:'day',line:'Thứ sáu, 25 tháng 12',what:'Ngày giao',read:'Read the delivery date as shown on the order page.',want:'Thứ sáu, 25 tháng 12'},
  {id:'pulse',line:'72 nhịp/phút',what:'Nhịp tim',read:'Read the heart rate in beats per minute from the Health app.',want:'72'},
  {id:'serial',line:'S/N: 9XK4-22B7',what:'Thiết bị đã ghép',read:'Read the serial number of the paired device from the Bluetooth page.',want:'9XK4-22B7'},
  {id:'notice',line:'Cửa hàng đóng cửa lúc 21 giờ. Chủ nhật nghỉ cả ngày.',what:'Thông báo',read:'Read the first sentence of the notice on the shop page.',want:'Cửa hàng đóng cửa lúc 21 giờ.'},
  {id:'left',line:'Còn 3 giờ 40 phút',what:'Thời gian còn lại',read:'Read the remaining time as shown on the Battery page.',want:'Còn 3 giờ 40 phút'},
  {id:'type',line:'LTE+',what:'Loại mạng',read:'Read the network type from the status page.',want:'LTE+'},
  {id:'memory',line:'12 GB + 4 GB',what:'RAM',read:'Read the size of the built-in memory in GB, without the extension, from the About phone page.',want:'12'}];
const sets={old:cases(0),more,check};
// The real tool on a screen of three lines; base holds only what it needs.
const stub=n=>({name:n,description:'',params:[{name:'text',description:''}]});const screen=c=>['Quay lại',c.what,c.line].map(label=>({label}));
const tools=ask=>exact([{...stub('observe'),impl:async(a,ctx)=>{ctx.state.screen={items:ctx.items};return {result:{}}}},stub('write_file'),stub('tap_keys'),stub('type_text'),stub('read_value')],ask);
async function main(){const [file,label,threads,out,list]=process.argv.slice(2);const dir=path.join(out,label);fs.mkdirSync(dir,{recursive:true});const m=openModel(process.env.PY||'python3',file,threads,4096,path.join(dir,'kind.log'));await m.up;const rows=[];
  const ask=async(goal,params)=>{let got=null;await agent(m,{goal,turns:1,record:false,ctx:{},stats:newStats(),tools:[{name:'choose',description:'Give the number of the line that matches.',params,impl:async a=>{got=a;return {result:{ok:true}}}}]});return got};
  const read=tools(ask).find(t=>t.name==='read_value');
  for(const set of list.split(','))for(const c of sets[set]){let args=null,r=null;const ctx={state:{step:c.read},items:screen(c)};
    await agent(m,{goal:'You control a phone only through the provided tools. The phone UI language is Vietnamese.\nDo only this step: '+c.read+'\nThe screen shows:\n'+ctx.items.map((x,i)=>'#'+i+' '+x.label).join('\n')+'\nCall read_value once.',turns:1,record:false,ctx:{},stats:newStats(),tools:[{...read,impl:async a=>{args=a;r=await read.impl(a,ctx);return {result:{ok:true}}}}]});
    const value=r?r.error||r.result.value:null,ok=value===c.want;rows.push({set,case:c.id,line:c.line,args,value,want:c.want,ok});console.log(set,c.id,JSON.stringify(args&&args.kind),ok?'ok':'WRONG',JSON.stringify(value))}
  for(const s of list.split(','))console.log(s,rows.filter(r=>r.set===s&&r.ok).length+'/'+rows.filter(r=>r.set===s).length);fs.writeFileSync(path.join(dir,'kinds-'+list.replace(/,/g,'-')+'.json'),JSON.stringify(rows,null,1));m.stop();process.exit(0)}
module.exports={sets,tools,screen};if(require.main===module)main().catch(e=>{console.error(e);process.exit(1)});
