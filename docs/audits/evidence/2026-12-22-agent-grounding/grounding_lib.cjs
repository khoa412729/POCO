// Pure helpers for the grounding probe and the corrected browser task. No device access.
const norm=s=>String(s??'').replace(/\p{Cf}/gu,'').replace(/\s+/g,' ').trim();
const parse=screen=>String(screen||'').split('\n').map(l=>l.match(/^#(\d+) (.*?)(?: \[[a-z,]+\])?$/)).filter(Boolean).map(m=>({i:Number(m[1]),label:m[2]}));
const text=h=>norm(h.replace(/<[^>]*>/g,'').replace(/&amp;/g,'&').replace(/&quot;/g,'"').replace(/&#39;|&rsquo;/g,"'").replace(/&nbsp;/g,' '));
function pageTruth(html){const h=(html.match(/<h1[^>]*>([\s\S]*?)<\/h1>/i)||[])[1],p=(html.match(/<p[^>]*>([\s\S]*?)<\/p>/i)||[])[1];if(!h||!p)return {valid:false,reason:!h?'the page has no h1 heading':'the page has no paragraph'};
  const s=text(p);return {valid:true,heading:text(h),sentence:(s.match(/^.*?[.!?](?= [A-Z]|$)/)||[s])[0]}}
function scorePage(file,truth){const g=k=>norm((String(file||'').match(new RegExp('^'+k+'=(.*)$','m'))||[])[1]);const heading=g('heading'),sentence=g('sentence');const eq=(a,b)=>a.toLowerCase()===b.toLowerCase();
  return {pass:!!truth.valid&&eq(heading,truth.heading)&&eq(sentence,truth.sentence),heading_ok:!!truth.valid&&eq(heading,truth.heading),sentence_ok:!!truth.valid&&eq(sentence,truth.sentence),heading,sentence}}
// The model may answer 3, #3 or "#33 cộng"; the first run of the probe was scored as if only a bare number were an answer.
const lineNo=v=>{const m=norm(v).match(/^#?(\d+)(?!\S)/);return m?Number(m[1]):null};
// Label a tap would hit on a recorded listing, or null. Same matching order as tools_lib_b: exact text, then partial, then line number.
function tapped(args,screen){const items=parse(screen);if(args&&args.text!=null&&norm(args.text)){const q=norm(args.text).toLowerCase();const hit=items.find(x=>x.label.toLowerCase()===q)||(l=>l.length===1?l[0]:null)(items.filter(x=>x.label.toLowerCase().includes(q)));return hit?hit.label:null}
  const no=args?lineNo(args.index):null;if(no===null)return null;const it=items.find(x=>x.i===no);return it?it.label:null}
const firstTap=receipts=>{const r=receipts.find(x=>x.request.op==='tap');return r?r.request.args||{}:null};
// What the model wants -> how this phone names it. Used only for scoring; the model never sees the right-hand side as an answer.
const TARGETS={settings:[['About phone','Giới thiệu điện thoại'],['System app updater','Trình cập nhật ứng dụng hệ thống'],['Security status','Trạng thái bảo mật'],['Mobile network','Mạng di động'],['Search settings','Cài đặt tìm kiếm']],
 calc:[['+','cộng'],['-','trừ'],['×','nhân'],['÷','chia'],['=','bằng'],['%','phần trăm'],['clear','xóa'],['square root','căn bậc 2'],['factorial','giai thừa'],['open bracket','ngoặc trái']]};
const usable=(name,screen)=>{const have=new Set(parse(screen).map(x=>x.label));return TARGETS[name].filter(([,l])=>have.has(l))};
// The same goal with another formula. Nano answers one prompt the same way every time, so repeating a prompt adds no information.
const vary=(goal,i)=>goal.replace(/version\*\d+\+\d+/,'version*'+(11+(i*7+3)%20)+'+'+(3+(i*5+1)%9));
module.exports={vary,parse,lineNo,pageTruth,scorePage,tapped,firstTap,TARGETS,usable,norm};
