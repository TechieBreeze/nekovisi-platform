#!/usr/bin/env python3
"""Run only against a disposable backend and an explicitly authorized local DOMjudge.
Requires requests and beautifulsoup4. Credentials/state must remain in an ignored
work directory. Existing fixture IDs are checkpointed so failed phases can resume.
The archive phase deliberately removes this run's remote teams/users/contests.
"""
import argparse, json, os, pathlib, datetime as dt, time, requests, io, zipfile, base64
from bs4 import BeautifulSoup

parser = argparse.ArgumentParser(description="Opt-in real DOMjudge lifecycle validation; mutates only newly created NVLC fixtures")
parser.add_argument('phase', choices=['setup','configure','push','seating','problems','submit','judgements','snapshot','reject_unfinalized','finalize','archive','offline'])
parser.add_argument('--work-dir', type=pathlib.Path, required=True, help='Private ignored directory for fixture state and credentials')
parser.add_argument('--backend', default='http://127.0.0.1:18800')
parser.add_argument('--oj', default='http://127.0.0.1')
parser.add_argument('--running', action='store_true', help='Create a currently running OJ contest for account update tests')
args = parser.parse_args()
ROOT = args.work_dir.resolve()
ROOT.mkdir(parents=True, exist_ok=True)
private_file = ROOT / 'connection-private.json'
PRIVATE = json.loads(private_file.read_text()) if private_file.exists() else {
    'backend_password': os.environ['LIVE_BACKEND_PASSWORD'],
    'oj_user': os.environ['LIVE_OJ_USER'], 'oj_password': os.environ['LIVE_OJ_PASSWORD']}

STATE = json.loads((ROOT / 'state.json').read_text()) if (ROOT / 'state.json').exists() else {}
PLATFORM = args.backend.rstrip('/')
OJ = args.oj.rstrip('/')
platform = requests.Session()
oj = requests.Session()
oj.auth = (PRIVATE['oj_user'], PRIVATE['oj_password'])

def save(): (ROOT / 'state.json').write_text(json.dumps(STATE, indent=2), encoding='utf-8')
def check(label, condition, detail=None):
    print(json.dumps({'check':label, 'pass':bool(condition), 'detail':detail}, ensure_ascii=True), flush=True)
    with (ROOT / 'checks.jsonl').open('a', encoding='utf-8') as file:
        file.write(json.dumps({'check':label,'pass':bool(condition),'detail':detail},ensure_ascii=False)+'\n')
    if not condition: raise AssertionError(label)
def call(method,path,body=None,expected=200):
    r=platform.request(method,PLATFORM+path,json=body,timeout=90)
    if r.status_code != expected:
        raise AssertionError(f'{method} {path}: {r.status_code}: {r.text[:1500]}')
    return r.json() if r.content else None
def dj(method,path,**kwargs):
    r=oj.request(method,OJ+path,timeout=90,**kwargs)
    if not r.ok: raise AssertionError(f'OJ {method} {path}: {r.status_code}: {r.text[:1500]}')
    return r.json()
def endpoint(s): return '/api/contests/'+str(STATE['contest'])+'/'+s
def setup():
    STATE['prefix']='NVLC'+dt.datetime.now().strftime('%m%d%H%M%S');save()
    prefix=STATE['prefix']
    config=call('POST','/api/oj-configs/',{'name':prefix,'base_url':OJ,'username':PRIVATE['oj_user'],'password':PRIVATE['oj_password'],'oj_type':'domjudge'})
    STATE['config']=config['id'];save()
    form=call('POST','/api/registrations/forms',{'name':prefix,'fields':[{'key':k,'label':label,'type':'text','required':True} for k,label in [('name','姓名'),('school','学校')]]},201)
    STATE['form']=form['id'];save()
    for source,names in [('S',['Alice','Bob','Eve']),('J',['Carol','Dave','Zero'])]:
        call('POST',f'/api/registrations/forms/{form["id"]}/import',{'source':source,'records':[{'name':n,'school':prefix+'School'} for n in names]})
        call('PUT',f'/api/registrations/forms/{form["id"]}/source-group',{'source':source,'group':'Senior' if source=='S' else 'Junior'})
    STATE['rooms']=[]
    for label,numbers in [('Senior',[7,11,42]),('Junior',[3,13,37])]:
        room=call('POST','/api/rooms/',{'name':prefix+'-'+label});STATE['rooms'].append(room['id']);save()
        call('POST',f'/api/rooms/{room["id"]}/seats/batch-upsert',{'items':[{'x':i+1,'y':1,'seat_no':n} for i,n in enumerate(numbers)]})
    start=dt.datetime.now(dt.timezone.utc)-dt.timedelta(hours=1 if args.running else 3)
    STATE['start']=start.isoformat();save()
    contest=call('POST','/api/contests/',{'name':prefix,'prefix':prefix,'form_id':STATE['form'],'oj_config_id':STATE['config'],
        'room_ids':STATE['rooms'],'start_time':STATE['start'],'duration':'2:00:00','freeze_duration':'1:00:00',
        'warmup_start_time':(start-dt.timedelta(hours=3)).isoformat(),'warmup_duration':'1:00:00','password_length':10,'penalty_time':20})
    STATE['contest']=contest['id'];save()
    check('formal and warmup contests created',contest['oj_contest_id']==prefix and contest['oj_warmup_id']==prefix+'-warmup')
    configure()

def configure():
    prefix=STATE['prefix']
    sync=call('POST',endpoint('create-oj-contests'));check('repeat sync including Web settings',not sync['errors'],sync)
    call('PUT',endpoint('group-mappings'),{'mappings':[{'group_name':g,'room_ids':[r]} for g,r in zip(['Senior','Junior'],STATE['rooms'])]})
    generated=call('POST',endpoint('generate-accounts'),{})
    check('formal and warmup generated',generated['generated_count']==12,generated)
    result=call('POST',endpoint('assign-seats')+'?mode=sequential')
    check('all six assigned',result['assigned_count']==6,result)
    accounts=call('GET',endpoint('accounts'))
    STATE['account_ids']=[a['id'] for a in accounts]
    STATE['credentials']={a['username']:a['password'] for a in accounts}
    STATE['names']={a['display_name'].split('-')[-1]:a['username'] for a in accounts if a['account_type']=='contest'}
    save()
    check('seat numbers used',set(str(a['seat_label']) for a in accounts)=={'7','11','42','3','13','37'})
    call('PUT',endpoint('medal-config'),{'mode':'count','gold':0,'silver':0,'bronze':0,'groups':{'Senior':{'gold':1,'silver':1,'bronze':0},'Junior':{'gold':1,'silver':1,'bronze':0}}})
    print(json.dumps({'state':{k:v for k,v in STATE.items() if k not in ['credentials']}}),flush=True)

def seating():
    rows=call('GET',endpoint('accounts'))
    check('pushed accounts keep passwords and new seat links',all(a['push_status']=='pushed' and a['seat_label'] is not None and STATE['credentials'][a['username']]==a['password'] for a in rows))

def push():
    call('POST',endpoint('push-to-oj')+'?account_type=all')
    deadline=time.monotonic()+100
    while time.monotonic()<deadline:
        status=call('GET',endpoint('push-status')+'?account_type=all')
        if status['status'] in ['completed','failed']: break
        time.sleep(.5)
    check('push completed with zero failures',status['status']=='completed' and status['failed']==0 and not status['errors'],status)
    teams=dj('GET','/api/v4/contests/'+STATE['prefix']+'/teams')
    check('formal contest only contains formal teams',len(teams)==6 and all(not t['id'].startswith(STATE['prefix']+'-') for t in teams),[t['id'] for t in teams])
    call('POST',endpoint('assign-seats')+'?force=true&mode=sequential')
    seating()

def problems():
    STATE.setdefault('problems',{})
    original=zipfile.ZipFile(ROOT/'hello.zip')
    for label in ['A','B','C']:
        external=STATE['prefix'].lower()+label.lower()
        if label in STATE['problems']: continue
        output=io.BytesIO()
        with zipfile.ZipFile(output,'w',zipfile.ZIP_DEFLATED) as archive:
            for name in original.namelist():
                if name=='problem.yaml': continue
                archive.writestr(name,original.read(name))
            archive.writestr('problem.yaml','name: '+STATE['prefix']+' '+label+'\n')
            archive.writestr('domjudge-problem.ini','externalid="'+external+'"\nshort-name="'+label+'"\nname="'+STATE['prefix']+' '+label+'"\ntimelimit=1\n')
        result=dj('POST','/api/v4/contests/'+STATE['prefix']+'/problems',files={'zip':(external+'.zip',output.getvalue(),'application/zip')})
        check('import problem '+label,not result['messages'].get('danger'),result)
        STATE['problems'][label]={'id':external,'numeric_id':result['problem_id']};save()
    rows=dj('GET','/api/v4/contests/'+STATE['prefix']+'/problems')
    check('three real problems attached',len(rows)==3,[{'id':p['id'],'label':p['label']} for p in rows])

def submit():
    STATE.setdefault('submissions',[])
    call('PUT',endpoint('status'),{'status':'running'})
    accepted=(ROOT/'accepted.c').read_text()
    codes={'AC':accepted,'WA':'#include <stdio.h>\nint main(){puts("wrong");return 0;}','CE':'int main( {'}
    plans=[('Alice','A',10,'AC'),('Bob','A',20,'WA'),('Bob','A',30,'AC'),('Carol','A',40,'AC'),
           ('Eve','A',70,'AC'),('Dave','A',75,'WA'),('Alice','B',80,'WA'),('Eve','B',85,'AC'),
           ('Carol','B',90,'AC'),('Alice','B',95,'AC'),('Bob','B',100,'CE'),('Bob','B',105,'AC'),('Dave','C',110,'AC')]
    for name,label,minute,verdict in plans:
        output=io.BytesIO()
        with zipfile.ZipFile(output,'w') as archive: archive.writestr('main.c',codes[verdict])
        result=dj('POST','/api/v4/contests/'+STATE['prefix']+'/submissions',json={'team_id':STATE['names'][name],
            'problem_id':STATE['problems'][label]['id'],'language_id':'c',
            'time':(dt.datetime.fromisoformat(STATE['start'])+dt.timedelta(minutes=minute)).isoformat(),
            'files':[{'data':base64.b64encode(output.getvalue()).decode(),'mime':'application/zip'}]})
        STATE['submissions'].append({'id':result['id'],'expected':verdict});save()
        print(json.dumps({'submission':result['id'],'expected':verdict}),flush=True)

def judgements():
    deadline=time.monotonic()+150
    while time.monotonic()<deadline:
        rows=dj('GET','/api/v4/contests/'+STATE['prefix']+'/judgements')
        completed={r['submission_id']:r.get('judgement_type_id') for r in rows if r.get('end_time')}
        if len(completed)>=len(STATE['submissions']): break
        time.sleep(1)
    check('judgehost produced all expected verdicts',all(completed.get(r['id'])==r['expected'] for r in STATE['submissions']),completed)
    result=dj('GET','/api/v4/contests/'+STATE['prefix']+'/scoreboard')
    (ROOT/'oj-scoreboard-before-finalize.json').write_text(json.dumps(result,indent=2))
    print(json.dumps({'scores':result.get('rows')},ensure_ascii=True),flush=True)

def snapshot():
    result=call('POST','/api/rollcall/snapshot/'+str(STATE['contest'])+'?slot=1&overwrite=true')
    check('frozen snapshot built',result['freeze_enabled'] and result['pending_count']>0,result)
    data=call('GET','/api/rollcall/slots/1')['data']
    names=STATE['names'];STATE['before_snapshot']=data;save()
    check('zero submission team retained',names['Zero'] in data['initialOrder'])
    check('first blood after freeze hidden initially',all(not data['results'][names[n]][p].get('fts') for n,p in [('Eve','B'),('Dave','C')]))
    check('CE does not add a penalty',data['finalResults'][names['Bob']]['B']['penalty']==105,data['finalResults'][names['Bob']]['B'])
    check('recomputed terminal order matches real OJ',data['finalOrder']==[r['team_id'] for r in dj('GET','/api/v4/contests/'+STATE['prefix']+'/scoreboard')['rows']],data['finalOrder'])
    expected={names['Alice']:'gold',names['Eve']:'silver',names['Bob']:None,names['Carol']:'gold',names['Dave']:'silver',names['Zero']:None}
    check('independent grouped awards including zero quotas',data['medals']==expected,data['medals'])

def poll_cleanup():
    deadline=time.monotonic()+100
    while time.monotonic()<deadline:
        task=call('GET',endpoint('cleanup-status'))
        if task['status'] in ['completed','failed']:return task
        time.sleep(.5)
    raise TimeoutError('cleanup did not terminate')

def reject_unfinalized():
    call('PUT',endpoint('status'),{'status':'finished'})
    call('PUT',endpoint('status'),{'status':'archived'})
    task=poll_cleanup()
    check('unfinalized OJ archive rejected',task['status']=='failed',task)
    check('failed archive keeps finished state',call('GET','/api/contests/'+str(STATE['contest']))['status']=='finished')
    check('failed archive keeps all remote teams',len(dj('GET','/api/v4/contests/'+STATE['prefix']+'/teams'))==6)

def finalize():
    page=oj.get(OJ+'/login');h=BeautifulSoup(page.text,'html.parser')
    token=h.select_one('input[name="_csrf_token"]')['value']
    response=oj.post(OJ+'/login',data={'_username':PRIVATE['oj_user'],'_password':PRIVATE['oj_password'],'_csrf_token':token},timeout=30)
    check('jury login',not response.url.endswith('/login'),response.status_code)
    contest=dj('GET','/api/v4/contests/'+STATE['prefix']);url=OJ+'/jury/contests/'+str(contest['cid'])+'/finalize'
    page=oj.get(url);h=BeautifulSoup(page.text,'html.parser');form=h.select_one('form[name="finalize_contest"]')
    if form is None:raise AssertionError('finalize form unavailable: '+h.get_text(' ',strip=True)[-1800:])
    data={e['name']:e.get('value','') for e in form.select('input[name],button[name]')}
    data['finalize_contest[b]']='0';data['finalize_contest[finalizecomment]']='Nekovisi isolated lifecycle '+STATE['prefix']
    response=oj.post(url,data=data,timeout=30)
    check('jury finalize action accepted',response.ok and not response.url.endswith('/finalize'),{'status':response.status_code,'url':response.url})
    state=dj('GET','/api/v4/contests/'+STATE['prefix']+'/state')
    check('OJ marks contest finalized',bool(state.get('finalized')),state)

def archive():
    call('PUT',endpoint('status'),{'status':'archived'})
    task=poll_cleanup();check('real archive cleanup completed',task['status']=='completed' and task['failed']==0 and not task['errors'],task)
    contest=call('GET','/api/contests/'+str(STATE['contest']))
    check('archived and remote IDs cleared',contest['status']=='archived' and contest['oj_contest_id'] is None and contest['oj_warmup_id'] is None,contest['status'])
    stored=call('GET',endpoint('archive'))
    check('archive preserves judged event feed and all accounts',len(stored['accounts'])==12 and bool(stored['event_feed']) and stored['rollcall']['finalOrder']==STATE['before_snapshot']['finalOrder'])
    check('registration frozen',call('GET','/api/registrations/forms/'+str(STATE['form']))['frozen'])
    for suffix in ['', '-warmup']:
        response=oj.get(OJ+'/api/v4/contests/'+STATE['prefix']+suffix,timeout=15)
        check('remote contest removed '+suffix,response.status_code==404,response.status_code)
    allteams=dj('GET','/api/v4/teams');allusers=dj('GET','/api/v4/users')
    check('test teams and users actually removed',not any(r['id'].startswith(STATE['prefix']) for r in allteams) and not any(r['username'].startswith(STATE['prefix']) for r in allusers))
    rebuilt=call('POST','/api/rollcall/snapshot/'+str(STATE['contest'])+'?slot=2')
    check('rollcall reads permanent archive after OJ deletion',rebuilt.get('source')=='archive',rebuilt)
    data=call('GET','/api/rollcall/slots/2')['data']
    check('offline rollcall data exactly matches captured snapshot',data==stored['rollcall'])

def offline():
    stored=call('GET',endpoint('archive'))
    result=call('POST','/api/rollcall/snapshot/'+str(STATE['contest'])+'?slot=3&overwrite=true')
    check('offline replay source is immutable archive',result.get('source')=='archive',result)
    check('offline replay data unchanged',call('GET','/api/rollcall/slots/3')['data']==stored['rollcall'])

call('POST','/api/auth/login',{'username':'admin','password':PRIVATE['backend_password']})
globals()[args.phase]()
