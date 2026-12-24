import json,sys
for r in json.load(open(sys.argv[1])):
    q,x=r['request'],r['result']
    if not isinstance(x,dict): print(q['op'],json.dumps(q['args'],ensure_ascii=False)[:150],'=>',str(x)[:100]); continue
    s=str(x.get('screen','')); d=[l.replace(' [clickable,editable]','').replace(' [clickable]','') for l in s.split('\n') if 'editable' in l or l.split(' ')[1:2]==['=']]
    print(q['op'],json.dumps(q['args'],ensure_ascii=False)[:150],'=>',(x.get('error') or x.get('tapped') or x.get('value') or '')[:110],d[:2])
