'use strict';
// Names for the owner's screen: which programs run, and where. Arguments can hold private
// words, so they are left out; only a tool's own verb (git push) and a script's file name stay.
const VERBS=new Set(['git','gh','npm','npx','pnpm','yarn','gradle','gradlew','docker','systemctl','apt','apt-get','pip','pip3',
  'cargo','go','pm','am','cmd','svc','settings','dumpsys','adb','uv','rustup','tmux']);
const RUNNERS=new Set(['node','nodejs','python','python3','bash','sh','zsh','perl','ruby','java']);
const WRAPPERS=new Set(['sudo','nohup','env','timeout','nice','ionice','setsid','stdbuf','exec','command','time','then','do','else','if','while','until','!','{']);
const QUIET=new Set(['cd','export','set','unset','source','.','echo','printf','true','false',':','test','[','[[','sleep','read','local',
  'umask','trap','wait','fi','done','esac','}','pwd','for','case','in','shift','return','exit','alias','type','which']);
const base=word=>word.split('/').pop();
const plain=word=>/^[A-Za-z0-9_][\w.+-]{0,39}$/.test(word);

/** Commands of one shell text, each as its words. Quoted separators and here-documents do not split it. */
function commands(text) {
  text=String(text).slice(0,20000).replace(/<<-?\s*(['"]?)(\w+)\1([^\n]*)\n[\s\S]*?(?:\n\s*\2(?=\s|$)|$)/g,' $3\n').replace(/\\\n/g,' ');
  const out=[];let list=[],word=null,quote=null;
  const cut=()=>{if(word!==null)list.push(word);word=null;};
  const end=()=>{cut();if(list.length)out.push(list);list=[];};
  for(let i=0;i<text.length;i++){
    const ch=text[i];
    if(quote){
      if(ch===quote)quote=null;
      else if(ch==='\\'&&quote==='"'&&i+1<text.length)word+=text[++i];
      else word+=ch;
    } else if(ch==="'"||ch==='"'){quote=ch;word??='';}
    else if(ch==='\\'&&i+1<text.length)word=(word??'')+text[++i];
    else if(ch==='#'&&word===null){while(i<text.length&&text[i]!=='\n')i++;end();}
    else if('\n;&|()'.includes(ch)&&!(ch==='&'&&/[<>]$/.test(word??'')))end();
    else if(/\s/.test(ch))cut();
    else word=(word??'')+ch;
  }
  end();
  return out;
}

/** What one command is: the programs in it and the place they run in, `phone`, `shell` or `debian`. */
function describe(words,place='phone',depth=0) {
  let i=0;
  for(;i<words.length;i++){
    const w=words[i];
    if(/^\w+\+?=/.test(w)||WRAPPERS.has(base(w)))continue;
    if(i>0&&(/^-/.test(w)||/^\d+[smhd]?$/.test(w)))continue;
    if(/^\d*[<>]/.test(w)){if(/[<>&]$/.test(w))i++;continue;}
    break;
  }
  if(i>=words.length)return {names:[],place};
  const name=base(words[i]),rest=words.slice(i+1);
  if(depth<4){
    if(/^node(js)?$/.test(name)&&rest.length){
      if(/(POCO|NOVA)_TERMINAL\}?$|poco-terminal\.cjs$/.test(rest[0])){
        const c=rest.indexOf('-c');
        return c<0?{names:[],place:'shell'}:read(rest[c+1]??'','shell',depth+1);
      }
      if(/\$\{?(POCO|NOVA)\}?$|(poco|nova)\.cjs$/.test(rest[0])){
        if(/^(exec|exec-android|exec-android-tcp|pty)$/.test(rest[1]??''))return read(rest.slice(2).join(' '),'debian',depth+1);
        return {names:/^(put|get)$/.test(rest[1]??'')?['scp']:[],place:'debian'};
      }
    }
    if(/^(ba|z|da)?sh$/.test(name)){
      const c=rest.findIndex(w=>/^-\w*c$/.test(w));
      if(c>=0)return read(rest[c+1]??'',place,depth+1);
    }
  }
  if(!plain(name))return {names:[],place};
  if(QUIET.has(name))return {names:[],quiet:name,place};
  if(RUNNERS.has(name)){
    const file=rest.find(w=>!/^-/.test(w));
    return {names:[file&&/\.(py|sh|js|cjs|mjs|ts|pl|rb|jar)$/.test(file)&&plain(base(file))?base(file):name],place};
  }
  const verb=VERBS.has(name)?rest.find(w=>!/^-/.test(w)):undefined;
  return {names:[verb&&/^[a-z][a-z-]{1,23}$/.test(verb)?name+' '+verb:name],place};
}
/** The programs of a whole shell text, the first three different ones in order. */
function read(text,place='phone',depth=0) {
  const names=[];let quiet,where=place;
  for(const words of commands(text)){
    const one=describe(words,place,depth);
    if(one.place!==place)where=one.place;
    quiet??=one.quiet;
    for(const n of one.names)if(!names.includes(n)&&names.length<3)names.push(n);
  }
  return {names:names.length||!quiet?names:[quiet],place:where};
}
/** One started process, from the arguments of child_process.spawn. */
function started(file,args) {
  const words=[String(file),...(Array.isArray(args)?args.map(String):[])];
  // A bare command line is given whole when the caller asks for a shell.
  return words.length===1&&/\s/.test(words[0])?read(words[0]):describe(words);
}

// Programs in the guest that mean somebody is at work there. Services are left out: they run all day.
const GUEST=new Set(['claude','codex','Runner.Worker','git','gh','npm','npx','gradle','gradlew','java','apt','apt-get','dpkg','pip','pip3','cargo',
  'rustc','make','ninja','cmake','rsync','scp','curl','wget','ffmpeg','tesseract','python','python3','node','nodejs','docker','tar','unzip','zip','adb']);
const LIST='ps -eo pid=,ppid=,etimes=,unit:80=,args= --width 400';
/** The guest's work from `ps`: each program somebody started, and the one it is running for them now. */
function guest(output) {
  const rows=new Map();
  for(const line of String(output).split('\n')){
    const m=/^\s*(\d+)\s+(\d+)\s+(\d+)\s+(\S+)\s+(.+)$/.exec(line);if(!m)continue;
    const words=m[5].trim().split(/\s+/),name=base(words[0]).replace(/:$/,'');
    const script=RUNNERS.has(name)?words.slice(1).find(w=>!/^-/.test(w)):undefined;
    // poco-job only holds a command or waits for one: the command itself is the work.
    const job=[name,script&&base(script)].includes('poco-job');
    const known=job?null:[name,script&&base(script).replace(/\.(c|m)?js$/,'')].find(n=>['claude','codex'].includes(n))??(GUEST.has(name)?name:null);
    const service=/\.service$/.test(m[4])&&!/^user@/.test(m[4]);
    rows.set(m[1],{parent:m[2],seconds:Number(m[3]),known:service&&known!=='Runner.Worker'?null:known,words,service});
  }
  const own=row=>['claude','codex','Runner.Worker'].includes(row.known)?row.known:describe(row.words).names[0]??row.known;
  const top=new Map();
  for(const [pid,row] of rows){
    // Programs below the runner's worker belong to it although systemd files them under its service.
    let owner=row.known?pid:null,seen=0;
    for(let up=row.parent;rows.has(up)&&seen++<64;up=rows.get(up).parent)if(rows.get(up).known)owner=up;
    if(!owner)continue;
    const item=top.get(owner)??{name:own(rows.get(owner)),seconds:rows.get(owner).seconds};
    if(owner!==pid){
      const name=GUEST.has(base(row.words[0]))?describe(row.words).names[0]:undefined;
      if(name&&name!==item.name&&(item.age===undefined||row.seconds<=item.age)){item.doing=name;item.age=row.seconds;}
    }
    top.set(owner,item);
  }
  return [...top.values()].map(({name,seconds,doing})=>({name,seconds,...(doing?{doing}:{})})).slice(0,12);
}
module.exports={commands,describe,read,started,guest,LIST};
