// Chrome reports a paragraph with links or styled words as several text nodes ("A number of domains such as", "example.com", "and", ...).
// joinPieces puts neighbours in document order back together when both are plain text and the second starts on the line where the first ends:
// right after it, or wrapped to the left edge with its box still beginning on that line, or at the left edge of the
// next line when the line above already consists of pieces and its sentence is not finished. Nothing that can be tapped is joined.
const plain=n=>Array.isArray(n.bounds)&&!!String(n.text||'').trim()&&!n.clickable&&!n.editable&&!n.checkable;
function joinPieces(nodes,gap=14){const out=[];let line=null; // line: box of the last piece, which decides where the text goes on
  for(const n of nodes){const last=out[out.length-1];
    if(last&&line&&plain(n)){const [l,t,r,b]=n.bounds,[pl,pt,pr,pb]=line;const h=Math.min(pb-pt,b-t);const sameLine=Math.min(pb,b)-Math.max(pt,t)>=h/2&&Math.abs(t-pt)<=h/2;
      const follows=l>=pr-2&&l-pr<=gap;const wraps=l<pr&&b-t>(pb-pt)*1.5&&l<=last.bounds[0]+2;
      const goesOn=last.pieces>1&&l<=last.bounds[0]+2&&t>=pt+h/2&&t-pb<=h*0.7&&!/[.!?:]$/.test(String(last.text).trim());
      if((sameLine&&(follows||wraps))||goesOn){const o=last.bounds;out[out.length-1]={...last,text:String(last.text).trim()+' '+String(n.text).trim(),pieces:(last.pieces||1)+1,bounds:[Math.min(o[0],l),Math.min(o[1],t),Math.max(o[2],r),Math.max(o[3],b)]};line=b-t>(pb-pt)*1.5?null:n.bounds;continue}}
    out.push(n);line=plain(n)?n.bounds:null}
  return out}
module.exports={joinPieces};
