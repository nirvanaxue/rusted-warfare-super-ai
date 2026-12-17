"""Reconcile the field manifests, common rooms, issuer events, and full replay audit."""
from __future__ import annotations
import sys,re,statistics as st
from .series import *
from ..advance.metrics import score,matched,summary
from ..layouts import FOLDER
from ..fieldstats import tag,log
from ..town.score import compare

def data(n):
    run='town_x_'+n
    folder=A/run
    p,rows=load_batch(run)
    if len(rows)!=len(p['jobs']) or not all(r['verified'] for r in rows):raise ValueError('quarantine invalid jobs')
    scores={}
    for r in rows:
        key=r['index'];loc=folder/('match-%04d'%key)
        if sha(loc/'replays/match.replay')!=r['replay']:raise ValueError('changed replay')
        item=score(run,r)
        txt=log(run,r)
        moves=Counter(int(i) for i in re.findall(rf'^B_MOVE {r["team"]} \d+ (\d+) ',txt,re.M))
        item['moves']=dict(moves);item['triggers']=sum(moves.values())
        for prefix in ['B_FORGE','B_CHASE','R_FINISH','R_ARMOR','R_LINE','R_DODGE','X_SWEEP']:
            item['events'][prefix]=txt.count('\n'+prefix+' '+str(r['team'])+' ')
        scores[key]=item
    groups={}
    for r in rows:
        pair=groups.setdefault(r['arm'],{})
        if tag(r) in pair:raise ValueError('duplicate comparison')
        pair[tag(r)]=dict(r,settings=p['jobs'][r['index']]['match'],key=r['index'])
    return p,groups,scores

def digest(vs):
    return {k:v for k,v in summary(vs).items()if k!='orders'}|dict(orders_by_action=sum(
        (Counter(it['moves'])for it in vs),Counter()),involved=sum(1 for r in vs if r['triggers']))
def match(new,old,scores,time,draws):
    pairs=[]
    for k,u in new.items():
        v=old[k]
        if u['settings']!=v['settings'] or u['family']!=v['family']:raise ValueError(k)
        pairs.append((u,v))
    result=matched(pairs,scores,time,draws)
    for i,role in enumerate(('new','old')):
        events=[scores[q[i]['index']]for q in pairs]
        result[role]=digest(events)
        result[role]['after_hq']=[round(v['time']-v['hq_down'],1)for v in events if v['hq_down'] is not None and v['outcome']=='win']
    return result
def evaluate(name,base='devPrior',part='dev'):
    q=arena.read(ROOT/('branch_'+part+'.json'))
    layout=arena.read(A/('x_branch_'+part+'.json'))
    region={r['id']:r['terrain']for r in layout}
    if sha(A/('x_branch_'+part+'.json'))!=q['manifest'] or any(sha(FOLDER/r['name'])!=r['sha'] for r in layout):
        raise ValueError('map changed')
    locked=part!='dev'
    plan,groups,scores=data(name)
    p,old,ref=data(base)
    if len(old)!=1 or p['engine']!=ENGINE or set(old)!={schedule.key(BASE)}:raise ValueError('unmatched baseline')
    orig=list(old.values())[0]
    for r in orig.values():
        r['index']+=100000
    for i,o in ref.items():scores[i+100000]=o
    if locked:
        lock=arena.read(ROOT/(name+'.lock.json'))
        if lock['compare']!=q or set(groups)!={schedule.key(lock['policy'])} or lock['engine']!=plan['engine']:
            raise ValueError('changed contender')
        if b.fingerprint(A/'build'/plan['build']/'classes')!=lock['engine']:raise ValueError('build changed')
        missing=dict(p['models'])
        if lock['net']:missing.update(moves=lock['weights'])
        if plan['models']!=missing:raise ValueError('unregistered weights')
        if p['maps']!=layout or plan['maps']!=layout or len(orig)!=q['count']*len(q['opponents'].split(','))*2:
            raise ValueError('wrong arena')
        if any(r['seed']!=q['seed']+r['map'] or r['settings']['seconds']!=q['time'] or r['settings']['income']!=q['income'] or r['settings']['peace_seconds'] or 'role_fixture'in r['settings'] for r in orig.values()):
            raise ValueError('wrong room')
    result={}
    for arm,g in groups.items():
        if locked and g.keys()!=orig.keys():raise ValueError('missing pairs')
        outcomes={}
        for group in ['all','land','water',*q['opponents'].split(',')]:
            cand={k:u for k,u in g.items()if group in ['all',region[u['map']],u['opp']]}
            if not cand:continue
            info=match(cand,orig,scores,q['time'],10000 if locked else 1000)
            outcomes[group]=info
        title=arm.removeprefix(schedule.key(BASE)).replace('+sea','+').strip('+') or 'base'
        result[title]=outcomes
        main=outcomes['all']
        print(title,main['times'][str(q['time'])]['new'],'B',main['new']['involved'],main['times'][str(q['time'])]['delta'])
        if '10' in main['checkpoints']:
            t=main['checkpoints']['10']
            print('10m pairs',t['n'],[(k,round(t['old']['mean'][k]),round(t['new']['mean'][k]))for k in ('income','strike','heavy','engaging_last120')])
        if locked:
            print('base',main['times']['3600']['base'])
            for r in ('land','water'):print(r,outcomes[r]['times']['3600']['base'],outcomes[r]['times']['3600']['new'])
    passed=False
    if locked:
        o=list(result.values())[0]
        passed=all(o['all']['times'][t]['delta'][1]>0 for t in ['1800','3600']) and all(
             o[group]['times']['3600']['delta'][0]>=0 for group in ('land','water'))
        print('gate',passed)
    doc=dict(comparison=result,primary=part,passed=passed if locked else None,protocol=q,
             source={k:sha(A/('town_x_'+k)/'report.json')for k in (name,base)})
    arena.write(ROOT/(name+'.score.json'),doc)
    return doc
if __name__=='__main__':evaluate(*sys.argv[1:])
