// A simulated phone for the tools of 22 December (tools_lib_e.cjs, step_tools.cjs), which run on it unchanged. It answers the three calls
// those tools make: ctx.sh (a real Android shell, mksh + toybox, as user nobody without network), ctx.android('observe') and ctx.cap.
// Screens follow the texts published in evidence/2026-12-21-local-agent-v20; rows that were cut there are filled in by hand.
const fs=require('fs'),path=require('path'),{execFile}=require('child_process'),{promisify}=require('util');const ex=promisify(execFile);
const BIN=process.env.SIM_BIN||'/data/sim'; // must be readable by nobody
const TERM='node /data/user/0/com.mobilemcp.pro/no_backup/computing/runtime-3d2cc41562132985df235ecada59cb56a4b3cecd41381306b7fe59099be86a74/poco-terminal.cjs -T -c ';
const N=(text,x,y,w=300,h=34,f={})=>({text,description:'',hint:'',clickable:false,editable:false,checked:false,selected:false,bounds:[x,y,x+w,y+h],...f});const C={clickable:true};
const BACK=()=>N('Quay lại',10,40,50,50,C);
// ---- Settings
const HOME=[['Cài đặt'],['Cài đặt tìm kiếm'],['Giới thiệu điện thoại'],['Trình cập nhật ứng dụng hệ thống'],['Trạng thái bảo mật'],['Wi-Fi','[wifi-ssid]'],['Bluetooth','Tắt'],['Mạng di động'],['Điểm phát sóng di động','Tắt'],['Kết nối khác'],['Màn hình khóa'],['Màn hình'],['Âm thanh và rung']];
const HOME2=[['Màn hình'],['Âm thanh và rung'],['Thông báo và thanh trạng thái'],['Màn hình chính'],['Hình nền và cá nhân hóa'],['Mật khẩu và bảo mật'],['Pin'],['Ứng dụng'],['Cài đặt bổ sung'],['Google'],['Tài khoản và đồng bộ hóa']];
const rows=(l,y0=60)=>l.flatMap(([a,b],i)=>[N(a,90,y0+i*88),...(b?[N(b,560,y0+i*88,120)]:[])]);
const ABOUT=()=>[BACK(),N('3.0.309.0',60,120,300,120,C),N('3.0.309.0',60,260),N('Tên thiết bị',60,360),N('X8 Pro',60,400),N('Bộ nhớ',60,480),N('194,0GB/528GB (16GB có mở rộng lưu trữ)',60,520,560),N('Phiên bản OS (dành cho POCO)',60,600),N('3.0.309.0',60,640),N('Phiên bản Android',60,720),N('16 BP2A.250605.031.A3',60,760),N('Cập nhật bảo mật Android',60,840),N('2026-11-01',60,880),N('Thông số kỹ thuật chi tiết',60,960),N('Trạng thái và thông tin khác',60,1040)];
const PAGES={'Trình cập nhật ứng dụng hệ thống':['Trình cập nhật ứng dụng hệ thống','Các ứng dụng hệ thống đã được cập nhật'],'Trạng thái bảo mật':['Trạng thái bảo mật','Thiết bị được bảo vệ','Bản cập nhật bảo mật: 2026-11-01'],'Wi-Fi':['Wi-Fi','[wifi-ssid]','Đã kết nối','Thêm mạng'],'Bluetooth':['Bluetooth','Tắt'],'Mạng di động':['Mạng di động','SIM 1','Thẻ SIM chưa được lắp'],'Màn hình':['Màn hình','Chế độ sáng','Chế độ tối','Mức độ sáng'],'Pin':['Pin','85 %','Trình tiết kiệm pin'],'Ứng dụng':['Ứng dụng','Quản lý ứng dụng','Quyền'],'Cài đặt bổ sung':['Cài đặt bổ sung','Ngày và giờ','Ngôn ngữ và nhập liệu','Trợ năng'],
 'Thông số kỹ thuật chi tiết':['Thông số kỹ thuật chi tiết','Bộ xử lý','Dimensity 8500 Ultra','Pin','6500mAh (typ)','Phiên bản Android','16 BP2A.250605.031.A3'],'Trạng thái và thông tin khác':['Trạng thái và thông tin khác','Trạng thái SIM','Thời gian hoạt động']};
const plainPage=l=>[BACK(),...l.map((t,i)=>N(t,90,120+i*88,400))];
class Settings{constructor(){this.pkg='com.android.settings';this.stack=['home'];this.q=''}
  get top(){return this.stack[this.stack.length-1]}
  nodes(){const t=this.top;if(t==='home')return rows(HOME);if(t==='home2')return rows(HOME2);if(t==='about')return ABOUT();
    if(t==='search')return [BACK(),N(this.q||'Tìm kiếm trong Cài đặt',90,60,500,40,{clickable:true,editable:true}),...(this.q?(/android|about|phone|version|gi|đi|phi/i.test(this.q)?['Giới thiệu điện thoại','Phiên bản Android']:['Không có kết quả']).map((x,i)=>N(x,90,180+i*88)):[])];return plainPage(PAGES[t]||[t])}
  tap(n){const t=n.text;if(t==='Quay lại')return this.back();if(this.top==='home2'&&t==='Cài đặt')return;if(t==='Cài đặt tìm kiếm'){this.q='';this.stack.push('search');return}
    if((t==='Giới thiệu điện thoại'||t==='Phiên bản Android'&&this.top==='search'))return void this.stack.push('about');
    if(this.top.startsWith('home')&&t!=='Cài đặt'&&!/^(\[wifi-ssid\]|Tắt)$/.test(t))return void this.stack.push(t);if(this.top==='about'&&PAGES[t])return void this.stack.push(t);if(this.top==='about'&&n.clickable)return void this.stack.push('Trình cập nhật ứng dụng hệ thống')}
  type(s){if(this.top==='search')this.q+=s}
  scroll(d){if(this.top==='home'&&d>0)this.stack[this.stack.length-1]='home2';else if(this.top==='home2'&&d<0)this.stack[this.stack.length-1]='home'}
  back(){if(this.stack.length>1)this.stack.pop();else if(this.top==='home2')this.stack=['home'];else return 'exit'}}
// ---- Calculator: text put in with `input text` is shown but not used by its keys, as on the phone
const OPS={'cộng':'+','trừ':'-','nhân':'×','chia':'÷'};
const calcValue=e=>{let s=e.replace(/[+\-×÷]+$/,'').replace(/×/g,'*').replace(/÷/g,'/').replace(/,/g,'.').replace(/(\d+(?:\.\d+)?)%/g,'($1/100)');if(!/^[\d+\-*/.()]+$/.test(s))return null;s=s.replace(/(^|[^\d.])0+(?=\d)/g,'$1');try{const v=Function('"use strict";return ('+s+')')();return Number.isFinite(v)?String(Math.round(v*1e8)/1e8).replace('.',','):null}catch{return null}};
class Calc{constructor(left){this.pkg='com.miui.calculator';this.expr=left||'0';this.typed=null;this.done=false;this.history=[]}
  nodes(){const out=[N('Thêm',620,40,60,50,C),N('Thu nhỏ',690,40,30,50,C),N('Máy tính',200,60,140,40,{selected:true}),...(this.history.length?[N('Chuyển đổi',360,60,140)]:[])];let y=120;for(const h of this.history.slice(-3)){out.push(N(h,300,y,380));y+=60}
    const shown=this.typed??this.expr;out.push(N(shown,300,y,380,60,{clickable:true,editable:true}));y+=80;if(this.typed===null&&/[+\-×÷%]/.test(this.expr))out.push(N('= '+(calcValue(this.expr)??'Lỗi'),300,y,380,50,C));
    const K=[['xóa','xóa','phần trăm','chia'],['7','8','9','nhân'],['4','5','6','trừ'],['1','2','3','cộng'],['Khoa học','0',',','bằng']];K.forEach((r,i)=>r.forEach((k,j)=>out.push(N(k,20+j*175,560+i*135,155,115,{...C,key:i?k:['clear','del','%','÷'][j]}))));return out}
  tap(n){const k=n.key;if(!k||k==='Khoa học')return;const had=this.typed!==null;this.typed=null;
    if(k==='clear'){if(this.expr==='0'&&!had)this.history=[];this.expr='0';this.done=false;return}if(k==='del'){this.expr=this.expr.slice(0,-1)||'0';this.done=false;return}
    if(k==='bằng'){if(/[+\-×÷%]/.test(this.expr))this.done=true;return}
    const op=OPS[k]||(/^[÷]$/.test(k)?k:null);
    if(this.done){const v=calcValue(this.expr);this.history.push(this.expr+'= '+(v??'Lỗi'));this.expr=op||k==='%'?(v??'0'):'0';this.done=false}
    if(op){this.expr=this.expr.replace(/[+\-×÷]$/,'')+op;return}if(this.expr==='0'&&/\d/.test(k))this.expr=k;else this.expr+=k}
  type(s){this.typed=(this.typed??this.expr)+s} scroll(){} back(){return 'exit'}}
// ---- Browser
const text=h=>h.replace(/<[^>]*>/g,'').replace(/\s+/g,' ').trim();
class Chrome{constructor(url){this.pkg='com.android.chrome';this.url=url;this.y=0;this.hist=[]}
  bar(){return [N('Trang chủ',10,40,50,50,C),N(this.url.replace(/^https?:\/\/(www\.)?/,''),80,40,420,50,{clickable:true,editable:true}),N('Chuyển đổi hoặc quản lý thẻ',540,40,60,50,C),N('Tùy chỉnh và kiểm soát Google Chrome',640,40,60,50,C)]}
  doc(){if(/iana\.org\/help\/example-domains/.test(this.url))return [N('Homepage',36,130,200,50,C),N('Domains',36,200,130,34,C),N('Protocols',200,200,130,34,C),N('Numbers',364,200,130,34,C),N('About',528,200,130,34,C),N('Instructions and Guides',36,256,300,30,C),N('Example Domains',36,300,648,48),
    N('A number of domains such as',36,373,343,35),N('example.com',378,373,160,35),N('and',537,373,51,35),N('example.org',36,406,160,35),N('are maintained for documentation purposes. These domains may be used as illustrative examples in documents without prior coordination with us. They are not available for registration or transfer.',36,406,630,200),
    N('We provide a web service on the example domain hosts to provide basic information on the purpose of the domain. These web services are provided as best effort, but are not designed to support production applications. We strongly recommend you do not design applications that require the example domains to have operating HTTP service.',36,630,648,300),N('Further Reading',36,960,648,40),
    N('IANA-managed Reserved Domains',60,1020,500,34,C),N('Special-Use Domain Names',60,1070,400,34,C),N('(RFC 6761)',470,1070,150),N('Reserved Top Level DNS Names',60,1120,440,34,C),N('(RFC 2606)',510,1120,150),N('Last revised 2026-09-27.',36,1180,400),N('Domain Names',36,1300,300,34,C),N('Number Resources',36,1400,300,34,C),N('Protocols',36,1500,300,34,C),N('About Us',36,1600,300,34,C),N('Privacy Policy',36,1700,300,34,C)];
    if(/example\.(com|org)/.test(this.url))return [N('This domain is for use in documentation examples without needing permission. This is not a service, please avoid using it for testing and monitoring.',36,200,640,140),N('Learn more',36,380,160,34,C)];
    if(this.url==='chrome://newtab')return [N('Tìm kiếm hoặc nhập URL',60,400,600,60,{clickable:true,editable:true})];return [N('Không thể truy cập trang web này',36,300,600,40),N('Hãy kiểm tra kết nối mạng.',36,360,600)]}
  nodes(){return [...this.bar(),...this.doc().map(n=>({...n,bounds:[n.bounds[0],n.bounds[1]-this.y,n.bounds[2],n.bounds[3]-this.y]})).filter(n=>n.bounds[3]>110&&n.bounds[1]<1240)]}
  go(u){this.hist.push(this.url);this.url=u;this.y=0}
  tap(n){if(n.text==='Trang chủ')return this.go('chrome://newtab');if(n.text==='IANA-managed Reserved Domains')return this.go('https://www.iana.org/domains/reserved');if(n.text==='Learn more')return this.go('https://www.iana.org/help/example-domains')}
  type(){} scroll(d){const max=/iana\.org\/help/.test(this.url)?560:0;this.y=Math.max(0,Math.min(max,this.y+d*560))} back(){if(this.hist.length){this.url=this.hist.pop();this.y=0}else return 'exit'}}
class Plain{constructor(pkg,l){this.pkg=pkg;this.l=l}nodes(){return this.l.map((t,i)=>N(t,60,120+i*90,400,60,i?C:{}))}tap(){}type(){}scroll(){}back(){return 'exit'}}
const LAUNCHER=()=>new Plain('com.miui.home',['Màn hình chính','Cài đặt','Máy tính','Chrome']);

function makePhone(run,dir,{left='83+'}={}){
  const ev=path.join('/data/local/tmp','.ev-'+run.slice(0,8)+'-'+Math.random().toString(36).slice(2));let app=LAUNCHER();const apps={};
  const apply=l=>{const [k,...r]=l.split(' ');const a=r.join(' ');
    if(k==='launch'){apps[a]=apps[a]||(a==='com.android.settings'?new Settings():a==='com.miui.calculator'?new Calc(left):a==='com.android.chrome'?new Chrome('chrome://newtab'):new Plain(a,[a.split('.').pop()]));app=apps[a]}
    else if(k==='url'){app=apps['com.android.chrome']=new Chrome(a)}else if(k==='stop'){if(app.pkg===a)app=LAUNCHER();delete apps[a]}
    else if(k==='input'){let m;if((m=a.match(/\btap (-?[\d.]+) (-?[\d.]+)/))){const [x,y]=[+m[1],+m[2]];const hits=app.nodes().filter(n=>x>=n.bounds[0]&&x<=n.bounds[2]&&y>=n.bounds[1]&&y<=n.bounds[3]);const h=hits.find(n=>n.clickable)||hits[0];if(h){if(app.tap(h)==='exit')app=LAUNCHER()}}
      else if((m=a.match(/\bswipe [\d.]+ ([\d.]+) [\d.]+ ([\d.]+)/)))app.scroll(+m[1]>+m[2]?1:-1);else if(/KEYCODE_BACK|keyevent 4\b/.test(a)){if(app.back()==='exit')app=LAUNCHER()}else if(/KEYCODE_HOME|keyevent 3\b/.test(a))app=LAUNCHER();else if((m=a.match(/\btext (.*)$/)))app.type(m[1].replace(/%s/g,' '))}};
  const ctx={run,dir,receipts:[],workers:[],state:{},displays:{},opts:{},t0:Date.now(),save(n,o){fs.writeFileSync(path.join(dir,n),typeof o==='string'?o:JSON.stringify(o,null,1))},
    async sh(cmd,to=25000){fs.writeFileSync(ev,'');fs.chmodSync(ev,0o666);let out;const env=['PATH='+BIN+'/fakebin:'+BIN+'/tb','SIM_EVENTS='+ev,'HOME=/data/local/tmp','TMPDIR=/data/local/tmp','LC_ALL=C.UTF-8'];
      try{out=(await ex('unshare',['-n','setpriv','--reuid=65534','--regid=65534','--clear-groups','env','-i',...env,'/usr/bin/timeout','-k','2',String(Math.ceil(to/1000)),'/usr/bin/mksh','-c',cmd],{timeout:to+5000,maxBuffer:16*1024*1024,cwd:'/data/local/tmp'})).stdout.trim()}
      catch(e){out='ERR '+String(e.stderr||'Command failed: '+TERM+cmd+'\n').replace(/\/usr\/bin\/mksh/g,'/system/bin/sh').slice(0,500)}
      const l=fs.readFileSync(ev,'utf8').split('\n').filter(Boolean);fs.rmSync(ev,{force:true});for(const x of l)apply(x);return out},
    async android(op,a){if(op==='observe')return {package:app.pkg,truncated:false,nodes:app.nodes().map(({key,...n})=>n)};if(op==='capability')return ctx.cap(a.op,a);throw Error('not simulated: '+op)},
    async cap(op){const o={device:{model:'SIM-X8PRO',android_release:'16',sdk:36,battery_level:85,charging:true,available_ram_bytes:4200000000},network:{transports:['WIFI'],validated:true},connectivity:{wifi:true,bluetooth:false,airplane:false},audio_get:{stream:'music',level:6,max:15},catalog:{count:0},jobs:{jobs:[]},media_list:{items:[]},embedded_shell_status:{connected:true}}[op];if(!o)throw Error('not simulated: '+op);return o},
    async display(){return 43}};
  return {ctx,app:()=>app}}
module.exports={makePhone,calcValue};
