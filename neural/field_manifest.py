"""Summarize frozen evaluation provenance from local files. Omit raw commands and player data."""
import argparse
import json
from pathlib import Path
from collections import Counter
from .field import ARENA,arena,sha,command_hash,b
from .fieldstats import load_batch
from .recheck import accepted
from .field_gate import LOCK,MANIFEST,at


def model_files():
    out={}
    for name in ('look0','look1','look111','projects0','projects1','trained1','trained2','field_m0','field_m1'):
        p=ARENA/'weights'/name
        meta=arena.read(p/'metrics.json')
        fn='risk.bin' if name.startswith('field') else 'forecast.bin' if name.startswith('look') else 'actor.bin'
        if sha(p/fn)!=meta.get('weights',meta.get('sha')):raise ValueError('invalid model '+name)
        out[name]={'weights':sha(p/fn),'bytes':(p/fn).stat().st_size}
        if (p/'parity.json').exists():out[name]['parity']=arena.read(p/'parity.json')
    return out


def evaluate(files):
    key='external_eval'
    p,rs=load_batch(key)
    f=arena.read(LOCK)
    if (f['models']!={k:sha(ARENA/key/(k+'.bin')) for k in p['models']}
        or p['engine']!=f['engine'] or sha(MANIFEST)!=f['manifest']
        or p['engine']!=b.fingerprint(ARENA/'build'/p['build']/'classes')):
        raise ValueError('changed control')
    if f['models']['net0']!=files['projects0']['weights']:raise ValueError('actor')
    if f['models']['look0']!=files['look0']['weights']:raise ValueError('features')
    summary=arena.read(ARENA/key/'decision.json')
    if summary['locked']!=sha(LOCK) or summary['report']!=sha(ARENA/key/'report.json'):
        raise ValueError('decision provenance')
    seen=set()
    maximum=0
    counts=0
    for row in rs:
        job=p['jobs'][row['index']]
        identity=tuple(row[k] for k in ('map','side','seat','opp','arm'))
        if identity in seen:raise ValueError(identity)
        seen.add(identity)
        d=arena.job(ARENA/key,row['index'])
        result=arena.read(d/'result.json')
        if arena.read(d/'match.json')!=job['match']:raise ValueError('different match')
        expected=result['outcome']
        if expected=='win' and result['winner']!=row['side']:expected='loss'
        if row['outcome']!=expected or row['ticks']!=result['ticks']:raise ValueError('score')
        if not row['verified'] or sha(d/'engine.log')!=row['log']:raise ValueError('invalid log')
        rep=d/result['replay']
        if sha(rep)!=row['replay'] or command_hash(rep)!=(row['commands'],row['command_sha']):
            raise ValueError('bad replay')
        if (result['team_income_factors']!=[1,1] or result['seats']!=[0,row['seat']] or
            result['start_credits']!=[4000,4000] or result['starting_visible_enemies']!=[0,0]
            or result['start_units']!=[1,1] or result['fog']!='line-of-sight' or result['income']!=2.5):
            raise ValueError('wrong room')
        maximum=max(maximum,*result['peak_units'])
        counts+=row['commands']
        if len(seen)%64==0:print('Audited',len(seen),flush=True)
    assert len(seen)==384
    return dict(lock=f,decision=summary,audited=len(seen),peak_units=maximum,commands=counts,
                profile=arena.read(ARENA/key/'activity.json')['summary'])


def validate(args):
    root=b.ROOT/'reports'
    file=root/'ct3-field-02.json'
    if args.seal:
        models=model_files()
        base=dict(models=models,external=evaluate(models))
    else:
        base=arena.read(file)
        ext=base['external']
        if (ext['decision']!=arena.read(ARENA/'external_eval/decision.json')
            or ext['decision']['report']!=sha(ARENA/'external_eval/report.json') or ext['lock']!=arena.read(LOCK)):
            raise ValueError('evaluation changed')
    runs={}
    omitted=[]
    for p in sorted(ARENA.iterdir()):
        if not p.is_dir() or p.name in ('weights','build'):continue
        if not (p/'plan.json').exists() or not (p/'report.json').exists():
            omitted.append(p.name)
            continue
        plan,rows=load_batch(p.name)
        ok=sum(accepted(p.name,r) for r in rows)
        runs[p.name]=dict(report=sha(p/'report.json'),plan=sha(p/'plan.json'),engine=plan['engine'],
                          games=len(rows),native_first_pass=sum(r['verified'] for r in rows),verified=ok)
        if ok!=len(rows):raise ValueError((p.name,'unverified',len(rows)-ok))
    base['runs']=runs
    base['excluded_directories']=omitted
    base['counts']=dict(rows=sum(r['games'] for r in runs.values()),first_pass=sum(r['native_first_pass'] for r in runs.values()),
                        verified=sum(r['verified'] for r in runs.values()))
    base['diagnostic_only']=['reserveTest','shelter','waves','pilot']
    base['replay_writer']=arena.read(ARENA.parent/'drain1/report.json')
    base['visibility']=arena.read(ARENA/'fog0/report.json')
    base['alignment']=arena.read(ARENA/'foundation/alignment.json')
    base['cases']=arena.read(ARENA/'long_cases.json')
    base['durations']={k:arena.read(ARENA/k/'activity.json')['summary'] for k in ['long_base','long_train','overtime']}
    base['native_orders']=arena.read(ARENA/'external_eval/orders.json')
    for path in ('watchdog','reserve_review','guard_final','offseat','pilot_safety','pilot_long','full_dev','archive_test'):
        if (ARENA/(path+'.json')).exists():
            stats=arena.read(ARENA/(path+'.json'))
            base[path]=stats.get('summary',stats)
    base['casebook_sha256']=sha(root/'ct3-review.html')
    base['eligibility']='local_experiment_only'
    arena.write(file,base)
    print(base['counts'],'omitted',omitted)


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--seal',action='store_true')
    validate(parser.parse_args())
