"use strict";
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const result=data=>({status:"COMPLETED",data});
const refusal=(code,message)=>Object.assign(Error(message),{code,status:"FAILED"});
const one=(nodes,what,code="NODE_NOT_OBSERVED")=>{
 if(nodes.length!==1)throw refusal(code,what+(nodes.length?` ambiguous: ${nodes.length} matches`:" absent"));
 return nodes[0];
};
const holds=(a,b)=>a[0]<=b[0]&&a[1]<=b[1]&&a[2]>=b[2]&&a[3]>=b[3];
// A label is often not pressable itself; the innermost box around it is.
function pressable(nodes,found){
 const takes=nodes.filter(n=>n.clickable&&n.enabled);
 const direct=takes.filter(n=>found.includes(n));
 if(direct.length||found.length!==1||!found[0].bounds)return direct;
 const around=takes.filter(n=>n.bounds&&holds(n.bounds,found[0].bounds));
 return around.filter(n=>around.every(o=>holds(o.bounds,n.bounds)));
}
function element(n){
 const [left,top,right,bottom]=n.bounds;
 return {...n,className:n.class,viewId:n.view_id,contentDescription:n.description,bounds:{left,top,right,bottom}};
}
function matches(n,p){
 const fields={className:"class",viewId:"view_id",contentDescription:"description",text:"text",
   hint:"hint",description:"description",view_id:"view_id",node:"id",clickable:"clickable",editable:"editable"};
 const keys=Object.keys(fields).filter(k=>p[k]!=null);
 return keys.length>0 && keys.every(k=>n[fields[k]]===p[k]);
}
// An app from before the codes sends only these sentences.
const oldSentences={"No isolated display session":"DISPLAY_UNAVAILABLE","Window geometry changed":"GEOMETRY_CHANGED",
 "Node changed":"NODE_CHANGED","Node no longer exists":"NODE_GONE","Target observation changed":"OBSERVATION_CHANGED"};
const codeOf=error=>error.code??oldSentences[error.message];
const stale=["GEOMETRY_CHANGED","NODE_CHANGED","NODE_GONE","OBSERVATION_CHANGED"];
async function legacy(action,p,send,deadline){
 const target={package:p.package,display_id:p.display_id};
 const observe=async()=>{
  let f;
  try{f=(await send("ui_observe",{...target,include_text:true,observation_budget:p.observation_budget})).data;}
  catch(e){
   if(target.display_id!=null||!target.package||codeOf(e)!=="DISPLAY_UNAVAILABLE")throw e;
   const launch=(await send("ui_open",{package:target.package})).data;
   target.display_id=launch.display_id;
   f=(await send("ui_observe",{...target,include_text:true,observation_budget:p.observation_budget})).data;
  }
  if(target.display_id==null && f.geometry?.display_id!=null)target.display_id=f.geometry.display_id;
  if(!f.snapshot||!f.package||(target.package&&target.package!==f.package))throw refusal("WINDOW_CHANGED","Window changed");
  target.package=f.package;
  while(f.has_more){
   const offset=f.next_offset;
   const page=(await send("ui_observe",{...target,page_snapshot:f.snapshot,page_offset:offset})).data;
   if(page.package!==f.package||page.snapshot!==f.snapshot||page.page_offset!==f.nodes.length||!page.nodes.length)throw refusal("OBSERVATION_CHANGED","Observation page changed");
   f.nodes.push(...page.nodes);
   f.has_more=page.has_more;f.next_offset=page.next_offset;
  }
  return f;
 };
 const act=(frame,node,kind,effect,extra={})=>send("ui_act",{...extra,...target,snapshot:frame.snapshot,node:node?.id,action:kind,effect});
 const until=async(test,end=deadline)=>{
  do{
   const f=await observe();
   if(test(f))return f;
   await sleep(Math.min(100,Math.max(0,end-Date.now())));
  }while(Date.now()<end);
 };
 if(action==="wait"){
  const f=await until(x=>x.nodes.some(n=>matches(n,p)),Math.min(deadline,Date.now()+(p.timeout??p.timeout_ms??5000)));
  return result({found:!!f});
 }
 if(action==="screenshot" && p.snapshot)return send("ui_screenshot",p);
 const kinds={tap:"tap_xy","long-press":"long_xy",pinch:"pinch_xy",swipe:"swipe_xy",click:"click",
             "set-text":"set_text","type-text":"commit_input",scroll:"scroll_"+(p.direction??"forward")};
 const kind=kinds[action];
 const params={...p,x:p.x??p.startX??p.centerX,y:p.y??p.startY??p.centerY,end_x:p.end_x??p.endX,
  end_y:p.end_y??p.endY,start_radius:p.start_radius??p.startRadius,end_radius:p.end_radius??p.endRadius};
 const effect=p.effect??(action.endsWith("-text")?"edit":"navigate");
 if(action.endsWith("-text")&&typeof p.text!=="string")throw refusal("INVALID_ARGUMENT","Text required");
 // A caller-supplied snapshot must never be replaced with a new target.
 if(kind&&p.snapshot)return send("ui_act",{...params,action:kind,effect});
 let f=await observe();
 if(action==="tree")return result({...f,tree:{children:f.nodes.map(element)}});
 if(action==="screenshot")return send("ui_screenshot",{...target,snapshot:f.snapshot});
 if(action==="find"){
  const hits=f.nodes.filter(n=>matches(n,p));
  return result({count:hits.length,elements:hits.slice(0,p.maxResults??hits.length).map(element),snapshot:f.snapshot,package:f.package});
 }
 if(action==="focus")return result({element:element(one(f.nodes.filter(n=>n.focused),"Focus"))});
 let node;
 if(action==="click")node=one(pressable(f.nodes,f.nodes.filter(n=>matches(n,p))),"Clickable target");
 if(action==="scroll")node=one(f.nodes.filter(n=>n.scrollable&&(!p.node||n.id===p.node)),"Scroll target");
 if(action.endsWith("-text")){
  const focused=frame=>one(frame.nodes.filter(n=>n.editable&&n.focused&&n.enabled&&(!p.node||n.id===p.node)),"Focused editor","EDITOR_REQUIRED");
  node=focused(f);
  const window=f.window;
  const editor=frame=>{
   const n=focused(frame);
   if(frame.window!==window||n.view_id!==node.view_id||n.class!==node.class||n.hint!==node.hint)throw refusal("INPUT_CHANGED","Editor changed");
   return n;
  };
  const initial=node;
  const settled=frame=>{
   const n=editor(frame);
   const b=frame.geometry?.window_bounds;
   if(!b||!n.bounds)return true;
   const [l,t,r,d]=n.bounds;
   return r>b[0]&&d>b[1]&&l<b[2]&&t<b[3];
  };
  if(!settled(f)){
   f=await until(settled);
   if(!f||editor(f).text!==initial.text)throw refusal("INPUT_CHANGED","Editor changed during transition");
   node=editor(f);
  }
  const old=node.showing_hint?"":node.text;
  let wanted=p.text;
  if(action==="type-text"){
   if(node.text_complete!==true||node.selection_start<0||node.selection_end<node.selection_start)throw refusal("SELECTION_UNAVAILABLE","Selection unavailable");
   wanted=old.slice(0,node.selection_start)+p.text+old.slice(node.selection_end);
  }
  const response=await act(f,node,action==="type-text"&&target.display_id?"set_text":kind,effect,
       {...params,text:target.display_id?wanted:p.text});
  const observed=await until(frame=>{
   const n=editor(frame);
   return n.text_complete && (n.showing_hint?"":n.text)===wanted;
  },Math.min(deadline,Date.now()+Math.max(0,p.wait_ms??1500)));
  if(!observed)throw refusal("OUTCOME_UNCERTAIN","Edit dispatched; readback uncertain");
  return result({...response.data,outcome_verified:true});
 }
 if(!kind)throw refusal("UNKNOWN_COMMAND","Unsupported command");
 try{return await act(f,node,kind,effect,params)}
 catch(error){
  // As in Agent.act, only reacquire a semantic target rejected before dispatch.
  // A keyboard transition may change bounds while leaving the editor unchanged.
  if(!node||!stale.includes(codeOf(error)))throw error;
  const fields=["view_id","class","text","description","hint","editable","enabled","focused","clickable","selection_start","selection_end"];
  const identical=n=>fields.every(key=>node[key]===n[key]);
  if(f.nodes.filter(identical).length!==1)throw error;
  const next=await observe();
  const candidates=next.nodes.filter(identical);
  if(next.window!==f.window||candidates.length!==1)throw error;
  return act(next,candidates[0],kind,effect,params);
 }
}
module.exports={legacy};
