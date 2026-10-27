#!/usr/bin/env python3
"""Uses real DOMjudge, PostgreSQL, compiler and a local fault proxy. Run initial only once.
Setup fixtures with live-domjudge-lifecycle.py --running, then push and problems phases.
Keep work-dir private: it contains generated contestant credentials.
"""
import json, sys, time, io, zipfile, base64, datetime as dt, requests, subprocess
from bs4 import BeautifulSoup
import argparse, pathlib
parser=argparse.ArgumentParser(description="Opt-in running-contest account synchronization tests; use disposable NVLC fixtures only")
parser.add_argument('phase',choices=['initial','edit','late','repair'])
parser.add_argument('--stage',choices=['1','2'],default='1')
parser.add_argument('--work-dir',type=pathlib.Path,required=True)
parser.add_argument('--backend',default='http://127.0.0.1:18800')
parser.add_argument('--oj',default='http://127.0.0.1:18081')
args=parser.parse_args()
ROOT=args.work_dir.resolve();STATE=json.loads((ROOT/'state.json').read_text());PRIVATE=json.loads((ROOT/'connection-private.json').read_text())
assert STATE['prefix'].startswith('NVLC') and STATE['prefix'].isalnum()
PLATFORM=args.backend.rstrip('/');OJ=args.oj.rstrip('/')
platform=requests.Session();oj=requests.Session();oj.auth=(PRIVATE['oj_user'],PRIVATE['oj_password'])
def save(): (ROOT/'state.json').write_text(json.dumps(STATE,indent=2),encoding='utf-8')
def check(label,condition,detail=None):
    event={'check':label,'pass':bool(condition),'detail':detail}
    print(json.dumps(event,ensure_ascii=True),flush=True)
    with (ROOT/'account-checks.jsonl').open('a',encoding='utf-8') as stream:stream.write(json.dumps(event,ensure_ascii=False)+'\n')
    if not condition:raise AssertionError(label)
def call(method,path,body=None,expected=200):
    response=platform.request(method,PLATFORM+path,json=body,timeout=90)
    if response.status_code!=expected:raise AssertionError(f'{method} {path}: {response.status_code}: {response.text[:1000]}')
    return response.json() if response.content else None
def dj(method,path,**kwargs):
    response=oj.request(method,OJ+path,timeout=90,**kwargs)
    if not response.ok:raise AssertionError(f'OJ {method} {path}: {response.status_code}: {response.text[:1000]}')
    return response.json()
def endpoint(s):return '/api/contests/'+str(STATE['contest'])+'/'+s
call('POST','/api/auth/login',{'username':'admin','password':PRIVATE['backend_password']})

def identities():
    users={u['username']:int(u['userid']) for u in dj('GET','/api/v4/users') if u['username'].startswith(STATE['prefix'])}
    return {t['id']:{'team':int(t['teamid']),'user':users.get(t['id'])} for t in dj('GET','/api/v4/teams') if t['id'].startswith(STATE['prefix'])}
def histories():
    prefix='/api/v4/contests/'+STATE['prefix']
    return {'submissions':dj('GET',prefix+'/submissions'),'judgements':dj('GET',prefix+'/judgements'),
            'scores':{r['team_id']:r['score'] for r in dj('GET',prefix+'/scoreboard')['rows']}}
def preserve():
    ids=identities();check('all original Team/User numeric IDs preserved',all(ids.get(k)==v for k,v in STATE['original_ids'].items()))
    h=histories();old=STATE['original_history']
    check('old submissions and judgements unchanged',h['submissions']==old['submissions'] and h['judgements']==old['judgements'])
    check('old scores unchanged',all(h['scores'][k]==v for k,v in old['scores'].items()))
    accounts={a['username']:a for a in call('GET',endpoint('accounts'))}
    check('old passwords and seat numbers preserved',all(accounts[k]['password']==v['password'] and accounts[k]['seat_label']==v['seat'] for k,v in STATE['original_accounts'].items()))
def push(expected_failed=0):
    call('POST',endpoint('push-to-oj')+'?account_type=all')
    for _ in range(160):
        status=call('GET',endpoint('push-status')+'?account_type=all')
        if status['status'] in ['completed','failed']:break
        time.sleep(.4)
    check('synchronization result '+str(expected_failed),status['failed']==expected_failed and (expected_failed>0 or not status['errors']),status)
    return status
def web_login():
    page=oj.get(OJ+'/login');html=BeautifulSoup(page.text,'html.parser')
    r=oj.post(OJ+'/login',data={'_username':PRIVATE['oj_user'],'_password':PRIVATE['oj_password'],'_csrf_token':html.select_one('input[name="_csrf_token"]')['value']})
    assert r.ok and not r.url.endswith('/login')
def initial():
    call('PUT',endpoint('status'),{'status':'running'})
    state=dj('GET','/api/v4/contests/'+STATE['prefix']+'/state')
    check('contest really running on OJ',bool(state.get('started')) and not state.get('ended'),state)
    ids=[]
    for person,minute,accepted in [('Alice',10,True),('Bob',20,False),('Bob',30,True)]:
        code=(ROOT/'accepted.c').read_text() if accepted else '#include <stdio.h>\nint main(){puts("wrong");}'
        z=io.BytesIO()
        with zipfile.ZipFile(z,'w') as output:output.writestr('main.c',code)
        result=dj('POST','/api/v4/contests/'+STATE['prefix']+'/submissions',json={'team_id':STATE['names'][person],
            'problem_id':STATE['problems']['A']['id'],'language_id':'c',
            'time':(dt.datetime.fromisoformat(STATE['start'])+dt.timedelta(minutes=minute)).isoformat(),
            'files':[{'data':base64.b64encode(z.getvalue()).decode(),'mime':'application/zip'}]})
        ids.append(result['id'])
    for _ in range(120):
        h=histories()
        if len([r for r in h['judgements'] if r.get('end_time')])==3:break
        time.sleep(.5)
    check('real AC WA AC before account updates',[r['judgement_type_id'] for r in h['judgements']]==['AC','WA','AC'])
    STATE['original_ids']=identities();STATE['original_history']=h
    STATE['original_accounts']={a['username']:{'password':a['password'],'seat':a['seat_label']} for a in call('GET',endpoint('accounts'))};save()
def edit():
    original=STATE['names']['Alice'];rows=call('GET','/api/registrations/forms/'+str(STATE['form'])+'/records')
    record=next(r for r in rows if r['data']['name']=='Alice');STATE['alice_record']=record['id'];save()
    call('PATCH',f'/api/registrations/forms/{STATE["form"]}/records/{record["id"]}',{'data':{'name':'Alice修正','school':'更正大学'}})
    dirty=[a for a in call('GET',endpoint('accounts')) if a['push_status']=='pending']
    check('only edited contestant accounts marked dirty',len(dirty)==2 and all(a['username'] in [original,STATE['prefix']+'-001'] for a in dirty))
    push();remote=next(t for t in dj('GET','/api/v4/teams') if t['id']==original)
    user=next(u for u in dj('GET','/api/v4/users') if u['username']==original)
    check('name and school updated in place',remote['name']=='更正大学-Alice修正' and user['name']=='更正大学-Alice修正',{'teamid':remote['teamid'],'userid':user['userid']})
    creds=STATE['original_accounts'][original]
    session=requests.Session();page=BeautifulSoup(session.get(OJ+'/login').text,'html.parser')
    login=session.post(OJ+'/login',data={'_username':original,'_password':creds['password'],'_csrf_token':page.select_one('input[name="_csrf_token"]')['value']})
    check('old competitor password still works',login.status_code==200 and login.url.endswith('/team'))
    call('PATCH',f'/api/registrations/forms/{STATE["form"]}/records/{record["id"]}',{'data':{'phone':'local note'}})
    check('local-only edit does not dirty OJ account',all(a['push_status']=='pushed' for a in call('GET',endpoint('accounts'))))
    preserve()
def late():
    stage=args.stage;mode='before' if stage in ['1','3'] else 'after';name='Late'+stage
    call('POST',f'/api/registrations/forms/{STATE["form"]}/import',{'source':'S','mode':'append','records':[{'name':name,'school':STATE['prefix']+'School'}]})
    call('POST',f'/api/rooms/{STATE["rooms"][0]}/seats/batch-upsert',{'items':[{'x':3+int(stage),'y':1,'seat_no':98+int(stage)}]})
    result=call('POST',endpoint('generate-accounts'),{})
    check('only one new formal account generated '+stage,result['generated_count']==1,result)
    result=call('POST',endpoint('assign-seats')+'?mode=sequential')
    check('only new contestant gets a seat '+stage,result['assigned_count']==1,result)
    rows=call('GET',endpoint('accounts'));account=next(a for a in rows if a['display_name'].endswith('-'+name))
    check('warmup accounts not added after start '+stage,len([a for a in rows if a['account_type']=='warmup'])==6)
    (ROOT/'fault.json').write_text(json.dumps({'path':'/api/v4/users','username':account['username'],'remaining':1,'mode':mode}))
    push(expected_failed=1)
    failed=identities()[account['username']]
    check('partial success retained '+stage,failed['team'] is not None and (failed['user'] is not None)==(mode=='after'),failed)
    push()
    retried=identities()[account['username']]
    check('retry retains partial resource IDs '+stage,retried['team']==failed['team'] and (failed['user'] is None or retried['user']==failed['user']),retried)
    preserve()
def repair():
    web_login();uid=STATE['original_ids'][STATE['names']['Alice']]['user'];url=OJ+f'/jury/users/{uid}/edit'
    h=BeautifulSoup(oj.get(url).text,'html.parser');form=[]
    for e in h.select('input[name],select[name],textarea[name]'):
        name=e['name'];typ=e.get('type','')
        if not name.startswith('user[') or typ in ['file','submit'] or (typ in ['checkbox','radio'] and not e.has_attr('checked')):continue
        if e.name=='select':form.extend((name,v.get('value','')) for v in e.select('option[selected]'));continue
        form.append((name,'' if typ=='password' else e.get('value','')))
    form=[(k,v) for k,v in form if k!='user[name]']+[('user[name]','External drift'),('user[save]','')]
    response=oj.post(url,data=form);assert response.ok and not response.url.endswith('/edit')
    sentinel=STATE['prefix']+'2Foreign'
    dj('POST','/api/v4/teams',data={'id':sentinel,'name':'Independent sentinel'})
    before=identities();result=call('GET',endpoint('verify-push')+'?account_type=all')
    check('verification detects presentation drift',any(r['username']==STATE['names']['Alice'] for r in result['issues']))
    check('verification is read only',all(a['push_status']=='pushed' for a in call('GET',endpoint('accounts'))))
    result=call('POST',endpoint('fix-push')+'?account_type=all')
    check('repair preserves tracking and does not delete orphans',result['fixed']==len([k for k in before if k!=sentinel]) and result['deleted_orphans']==0,result)
    push();preserve()
    result=call('GET',endpoint('verify-push')+'?account_type=all')
    check('resynchronized accounts pass verification',not result['issues'],result)
    current=identities();check('all identities including sentinel preserved by repair',all(current.get(k)==v for k,v in before.items()))
    events=[json.loads(line) for line in (ROOT/'proxy-events.jsonl').read_text().splitlines()]
    check('no delete requests during normal synchronization',not any(e['method']=='DELETE' or e['path'].endswith('/delete') for e in events))
globals()[args.phase]()
