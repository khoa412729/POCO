"""Count the hand-written command lists of POCO. Reads the source only; run it from any folder."""
import re,json,subprocess,pathlib,ast
R=pathlib.Path(__file__).resolve().parents[4]; K=R/'app/src/main/kotlin/com/mobilemcp/pro'
rd=lambda p:p.read_text(encoding='utf8')
nc=rd(K/'service/NativeCapabilities.kt'); ws=rd(K/'server/WebSocketCommandServer.kt'); core=rd(K/'service/UniversalExecutionCore.kt')
ops=re.findall(r'"([a-z_]+)"',re.search(r'val operations=setOf\((.*?)\)\n',nc,re.S).group(1))
body=nc[nc.index('val result=when(op)'):nc.index('val state=result.get("install_state")')]
disp=set(re.findall(r'"([a-z_]+)"(?=(?:,"[a-z_]+")*->)',body))
print('native ops',len(ops),'dup',len(ops)-len(set(ops)),'advertised not dispatched',sorted(set(ops)-disp),'dispatched not advertised',sorted(disp-set(ops)))
lanes=re.findall(r'in setOf\(([^)]*)\)',ws)
for l in lanes: print('  lane literal:',re.findall(r'"([a-z_]+)"',l))
router=set()
for line in core.splitlines()[43:131]:
    m=re.match(r'\s{12}((?:"[a-z_]+",?)+)\s*->',line)
    if m: router|=set(re.findall(r'"([a-z_]+)"',m.group(1)))
print('router commands',len(router),sorted(router))
acts=set()
for line in core.splitlines()[240:400]:
    m=re.match(r'\s*((?:"[a-z_]+",?)+)\s*->',line)
    if m: acts|=set(re.findall(r'"([a-z_]+)"',m.group(1)))
acts-={'left','right','backspace'} # keys of input_key, not actions
acts|=set(re.findall(r'action=="([a-z_]+_xy)"',core))
print('ui_act actions seen',len(acts),sorted(acts))
cj=json.loads(rd(R/'runtime/commands.json')); print('client commands',len(cj),'wire targets',sorted({v[0] for v in cj.values()}),'router not reachable by a client name',sorted(router-{v[0] for v in cj.values()}))
# callers of each native op outside NativeCapabilities
files=[p for p in R.rglob('*') if p.suffix in('.kt','.java','.py','.cjs','.sh','.json','.yml') and '/docs/' not in str(p) and '/.git/' not in str(p) and '/build/' not in str(p)]
use={}
for o in ops:
    hit=set()
    for p in files:
        if p.name in('NativeCapabilities.kt','WebSocketCommandServer.kt'): continue
        t=rd(p)
        if re.search(r'''["']%s["']'''%o,t): hit.add(str(p.relative_to(R)).replace('app/src/main/kotlin/com/mobilemcp/pro/','app:'))
    use[o]=sorted(hit)
nouse=[o for o in ops if not use[o]]
print('ops with no literal caller in source',len(nouse),nouse)
onlytest=[o for o in ops if use[o] and all('test' in x.lower() for x in use[o])]
print('ops only in tests',onlytest)
ui=[o for o in ops if any('OperationsActivity' in x or 'MainActivity' in x or 'WirelessAdbActivity' in x for x in use[o])]
print('ops used by the app screens',len(ui))
mds=[p for p in R.rglob('*.md') if '/docs/a' not in str(p) and '/.git/' not in str(p)]
doc={o:[p.name for p in mds if re.search(r'\b%s\b'%o,rd(p))] for o in ops}
print('ops never named in a current guide',len([o for o in ops if not doc[o]]),[o for o in ops if not doc[o]])
