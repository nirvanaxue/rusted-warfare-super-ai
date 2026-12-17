"""Public aggregate receipts. Exclude raw games, commands, personal paths, and credentials."""
from __future__ import annotations
import re,sys,statistics as st
from collections import Counter
from .series import A,ROOT,BASE,sha,arena,b,schedule,tag,load_batch
from ..town.score import compare
from ..fieldstats import log
from ..advance.data import parse
from ..town.human import LOCAL

def ledger():
    data={}
    for n in ['microStocks','microDistricts','microDrill','microReserve','cycleStocks','cycleDistricts',
              'cycleDrill','cycleReserve','macro']:
        path=ROOT/n
        q=arena.read(path/'status.json')
        if q['done']!=q['total'] or q.get('mismatch',0) or q.get('drift',0):raise ValueError(n)
        data[n]=dict(matches=q['total'],good=q['good'],skipped=q.get('skip',0),branches=q['branches'],
                     plan=sha(path/'plan.json'))
    return data
def stats(name,late=False):
    n='town_x_'+name
    plan,rs=load_batch(n)
    if not all(x['verified'] for x in rs):raise ValueError(n)
    sample=dict(build=plan['build'],engine=plan['engine'],weights=plan['models'].get('moves'),games=len(rs),
         verified=len(rs),hash=sha(A/n/'report.json'),rows=[])
    for j in rs:
        loc=A/n/('match-%04d'%j['index'])
        if sha(loc/'replays/match.replay')!=j['replay']:raise ValueError('replay')
        result=arena.read(loc/'result.json')
        if result['fog']!='line-of-sight' or result['peace_seconds']!=0:raise ValueError('rules')
        if ('stage' not in j and (result['start_credits']!=[4000,4000] or result['income']!=(1.0 if name=='standard'else 2.5))):raise ValueError('room')
        expected=[1.,1.]
        if name in ('finalPlus','revPlus','orePlus'):expected[j['side']]=1.5
        if expected!=result['team_income_factors']:raise ValueError('income')
        r=dict(map=j['map'],seed=j['seed'],side=j['side'],seat=j['seat'],start=j.get('stage',0),
               outcome=j['outcome'],tick=j['ticks'],opponent=j['opp'],orders=j['commands'],
               mode=j['arm'].removeprefix(schedule.key(BASE)))
        if r['start']>=3600:raise ValueError('excluded scene')
        if late:
            t=log(n,j);opp=j['seat']-j['team']
            enemy,_,_=parse(t,opp)
            r['down']=next(((k-25)//60-r['start']for k,v in enemy.items()if not v['hq']),None)
            r['till_end']=None if r['down']==None else round(j['ticks']/60-r['down'],1)
            arcs=[int(s)for s in re.findall(rf'^X_ARC {j["team"]} (\d+) ',t,re.M)]
            r['first_wave']=round(arcs[0]/60-r['start'],1)if arcs else None
            r['waves']=len(arcs)
            r['asw']=t.count('\nX_ASW '+str(j['team'])+' ')
            r['escort']=t.count('\nB_COVER '+str(j['team'])+' ')
            r['moves']=t.count('\nB_MOVE '+str(j['team'])+' ')
        if name.startswith('ore'):
            txt=log(n,j)
            r['mine_orders']=[list(map(int,line.split()[2:])) for line in txt.splitlines()
                if line.startswith('B_ORE '+str(j['team'])+' ')]
            r['deferred']=txt.count('\nB_DEFER '+str(j['team'])+' ')
            r['generator_probe']=re.findall(r'^ORE_REQUEST (true|false) ',txt,re.M)
            series=parse(txt,j['team'])[0]
            r['income_by_second']={sec:series[(sec+r['start'])*60+25]['income'] for sec in [0,30,60,90,120,600] if (sec+r['start'])*60+25 in series}
        sample['rows'].append(r)
    sample['record']=dict(Counter(v['outcome']for v in sample['rows']))
    return sample
def summary(name):
    q=arena.read(ROOT/(name+'.score.json'))
    scores={}
    for recipe,groups in q['comparison'].items():
        scores[recipe]={}
        for typ,z in groups.items():
            metrics={}
            for minute in ('6','10','15','20','30'):
                if minute not in z['checkpoints']:continue
                m=z['checkpoints'][minute]
                metrics[minute]=dict(pairs=m['n'],**{
                    k:[m['old']['mean'][k],m['new']['mean'][k]] for k in
                    ('income','mines','value','army','heavy','strike','ground','cover','engaging','engaging_last120')})
            scores[recipe][typ]=dict(times=z['times'],force=metrics,
              movement=z['new']['orders_by_action'],active=z['new']['involved'],events=z['new']['events'],
              paired_wins_secs=z['both_won'])
    return dict(scores=scores,passed=q['passed'],protocol=q['protocol'],source=q['source'])
def without():
    control={tag(u):u for u in load_batch('town_x_extraSupply')[1]}
    samples=load_batch('town_x_extraNext')[1]
    return compare([(v,control[tag(v)])for v in samples],3600,10000)
def device(label,notes):
    app=b.ROOT/'.local/ct024-release'
    bench=LOCAL/('client-escort-'+label)
    cert=arena.read(app/'verified.json')
    if cert['android_sha256']!=sha(app/'RW1.15-CrimsonTide-v0.2.4.apk'):raise ValueError('unsigned or changed')
    if cert['policy']!=arena.read(b.ROOT/'android/models/manifest.json'):raise ValueError('wrong package')
    if cert['policy']['engine']!=arena.read(bench/'policy.json')['engine']:raise ValueError('wrong Android code')
    phone=arena.read(bench/'report.json')
    if len(phone)!=3 or any(not r['equal']or r['trained']['sha']!=r['mobile']['sha']for r in phone):
        raise ValueError('cross-runtime mismatch')
    report=arena.read(app/'reader.json')
    if not all(row['identical'] and row['matches'] for row in report.values()) or len(report)!=2:
        raise ValueError('incomplete recording validation')
    local=b.ROOT/'.local/branch'
    trace=(local/notes).read_text('utf8')
    if 'CT3_FALLBACK' in trace or 'FATAL EXCEPTION' in trace:raise ValueError('device failure')
    if 'CT3_MODELS_OK '+cert['policy']['arm'] not in trace:raise ValueError('device identity')
    stage=0;controllers={};times={}
    for l in trace.splitlines():
        if 'TIDE_RULES team=1 code=95 upgraded=true rate=1.00' in l:stage=95
        if 'TIDE_RULES team=1 code=96 upgraded=true rate=1.50' in l:stage=96
        if stage and 'CT3_DECISION 1 'in l:controllers[stage]=True
        if stage and 'CT3_MOVES_READY 1 'in l:times[stage]=int(l.split()[-1])
    if len(controllers)!=2:raise ValueError('one mode missing')
    return dict(**cert,android_model_called=times,device='Android 13 x86_64 emulator',receipt_count=len(controllers),
           desktop_comparison=phone,native_replay=report,arm_physical_test=False)
def data(final=False):
    weights=A/'weights'/'branchCombined'
    test=arena.read(weights/'jointReserve.json')
    parity=arena.read(weights/'parity.json')
    merged={k:arena.read(ROOT/('joint'+k)/'done.json')for k in ('Stocks','Districts','Drill','Reserve')}
    recorded={key:arena.read(ROOT/'audit'/(key+'.json')) for key in ('microStocks','microDistricts')}
    audit=[u for sub in recorded.values()for u in sub.values()]
    if not all(z['ok'] and not z['errors']and not z['rc'] for z in audit):raise ValueError('fork replay drift')
    models={name:arena.read(A/'weights'/name/'fit.json') for name in ['branchPilot','branchField','branchMixed','branchDualReal','branchCombined']}
    if any(parity['weights']!=v for v in (models['branchCombined']['sha'],test['weights'],sha(weights/'moves.bin'))):
        raise ValueError('wrong training output')
    doc=dict(branches=ledger(),merged=merged,validation=models,action_parity=parity,action_test=test,
        mid_windows=arena.read(ROOT/'macro/analysis.json')['changes'],
        game_audit=dict(replays=len(audit),matches=sum(r['checked']for r in audit),errors=sum(r['errors']for r in audit)),
        origin={n:arena.read(ROOT/n/'status.json')for n in ('stocks','districts','reserve')},
        selection={n:summary(n)for n in ('mid1','mid2','mid3','mid4')},
        field={n:summary(n)for n in ('eqNext','extraNext','extraSupply')},ablation=without())
    if (ROOT/'confirmNext.score.json').is_file():doc['field']['confirmNext']=summary('confirmNext')
    elif final:raise ValueError('final test pending')
    doc['regressions']={}
    for n in ('oldlong','coast1','coast2','coast3','coast4','nowShore','nowTank','newlong','revShore','revLong',
              'finalDuel','revDuel','finalPlus','finalFair','revPlus','revFair','tankPrior','revTank','altSeats','standard','shorePrior',
              'oreFair','orePlus','oreCheck','oreGate'):
        if (A/('town_x_'+n)/'report.json').exists():
            doc['regressions'][n]=stats(n,n not in ('finalDuel','revDuel','finalPlus','finalFair','revPlus','revFair','oreFair','orePlus'))
    if final:
        required={'revDuel':32,'revShore':3,'revLong':6,'revTank':5,'altSeats':48,'revPlus':32,'revFair':32,'standard':32}
        for n,count in required.items():
            if doc['regressions'][n]['games']!=count:raise ValueError('wrong series count '+n)
            if doc['regressions'][n]['engine']!=arena.read(ROOT/'confirmNext.lock.json')['engine']:
                raise ValueError('wrong contender '+n)
        past=doc['regressions']['shorePrior']
        if past['engine']!=arena.read(A/'build/town_roomX24/build.json')['engine'] or past['games']!=3:
            raise ValueError('wrong historical control')
        fog=arena.read(A/'ore24_probe/report.json')
        if len(fog['rows'])!=8 or not all(q['same'] for q in fog['rows']):raise ValueError('unseen opening')
        if fog['arm']!=arena.read(b.ROOT/'android/models/manifest.json')['arm']:raise ValueError('wrong observation policy')
        doc['fog']=dict(maps=8,snapshots=sum(r['snapshots']for r in fog['rows']),all_equal=True)
    return doc
if __name__=='__main__':
    out=data('final' in sys.argv)
    if 'final' in sys.argv:
        release=device('ore24','oreTrace.txt')
        gate=out['regressions']['oreGate']['rows']
        if len(gate)!=8:raise ValueError('missing mine pairs')
        count=0
        for before,after in zip(gate[::2],gate[1::2]):
            if before['generator_probe']==['true']:
                assert after['generator_probe']==['false'] and after['deferred'] and after['mine_orders'][0][-1]==1
                count+=1
        assert count==3
        out['mine_probe_confirmed']=count
        for before,after in [('revFair','oreFair'),('revPlus','orePlus')]:
            left={tag(r):r for r in load_batch('town_x_'+before)[1]}
            right={tag(r):r for r in load_batch('town_x_'+after)[1]}
            assert left.keys()==right.keys()
            out['regressions'][after]['changed_commands']=sum(left[k]['command_sha']!=u['command_sha'] for k,u in right.items())
        for n,k in [('oreFair',32),('orePlus',32),('oreCheck',8)]:
            sub=out['regressions'][n]
            if sub['games']!=k or sub['engine']!=release['policy']['engine']:raise ValueError(n)
        out['mine_revision']='Production-only follow-up after confirmation. Compare oreFair and orePlus separately to revFair and revPlus.'
        out.update(release)
        arena.write(b.ROOT/'reports/tide-v024.json',out)
    else:arena.write(ROOT/'review.json',out)
    print('Checked',len(out['regressions']),'batches',out['game_audit'])
