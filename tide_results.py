"""Build a public aggregate from local round 0.1.8 leagues, excluding all human orders and paths."""
import json
import collections
from pathlib import Path
import hashlib
import argparse
import re

ROOT=Path(__file__).resolve().parent
RUNS=ROOT/"runs"
SRC=ROOT/"overlay/core/src/main/java/com/corrodinggames/rts/game/ai/custom/training"


def digest(f):
    with f.open('rb') as stream:
        return hashlib.file_digest(stream,"sha256").hexdigest()


def counts(rows):
    outcomes=collections.Counter(x['outcome'] for x in rows)
    return dict(games=len(rows),win=outcomes['win'],loss=outcomes['loss'],timeout=outcomes['timeout'],
                draw=outcomes['draw'],replays=sum(r['replay_ok'] for r in rows))


def check_sources(d, final):
    """The second run adds one conditional. Verify the exact delta before reusing unaffected rows."""
    for src in SRC.glob('*.java'):
        if src.name=='TrainingStrategy.java':
            continue
        text=src.read_text('utf8')
        if not final:
            if src.name=='TidePlan.java':
                text=''.join(line for line in text.splitlines(keepends=True)
                             if 'shortList' not in line and '// A short list of potential' not in line)
            if src.name=='TideIndustry.java':
                text=text.replace(' && !p.shortList','').replace('!p.shortList && ','')
            if src.name=='CrimsonEconomy.java':
                text=text.replace(' && !plan.shortList','')
        assert text==(d/'sources'/src.name).read_text('utf8'),src.name


def build_run(name, maps, prior):
    d=RUNS/('tide-v18-'+name)
    report=json.loads((d/'report.json').read_bytes())
    plan=json.loads((d/'plan.json').read_bytes())
    assert plan['maps']==maps and plan['fingerprint']==report['fingerprint']
    assert len(plan['jobs'])==len(report['rows'])
    if (d/'sources').exists():
        check_sources(d,name in ('selected','confirm'))
    outcomes=[]
    for i,r in enumerate(report['rows']):
        j=plan['jobs'][i]
        assert i==r['index'] and r['outcome'] in ['win','draw','timeout','loss']
        assert all(j[k]==r[k] for k in ('policy','opponent','map','side'))
        path=d/f'match-{i:04d}'
        text=(path/'engine.log').read_text('utf8',errors='replace')
        s=r['side']
        terrain=re.search(rf'TIDE_TERRAIN team={s} local=(\d+) island=(\w+)',text)
        sites=re.search(rf'TIDE_BRIEF team={s} candidates=(\d+)',text)
        assert terrain and sites
        changed=terrain[2]=='false' and int(terrain[1])<5 and 0<int(sites[1])<=3
        if name=='selected':
            assert changed and f'TIDE_OPENING team={s} scoutFirst=true' in text
        if name in ('return','confirm'):
            assert not changed
        data=json.loads((path/'result.json').read_bytes())
        assert data['map']=='maps/skirmish/'+maps[r['map']] and data['status']=='valid'
        assert data['seed']==r['seed'] and data['fog']=='line-of-sight' and data['start_credits']==[4000,4000]
        assert data['income']==2.5 and data['peace_seconds']==0
        expected=[1,1]
        if r['policy']=='plus':
            expected[r['side']]=1.5
        assert data['team_income_factors']==expected
        assert r['outcome']==('loss' if data['outcome']=='win' and data['winner']!=r['side'] else data['outcome'])
        assert (path / data['replay']).stat().st_size>0
        row={k:r[k] for k in ('map','policy','opponent','side','outcome','seconds','replay_ok')}
        outcomes.append(dict(row,short_list=changed,seed=r['seed']))
    if name in ('direct','old'):
        assert {(r['map'],r['side']) for r in outcomes}=={(n,s) for n in range(49) for s in (0,1)}
        assert len(outcomes)==98
    cfg=plan['config']
    group=dict(run=name,seed=cfg['seeds'],seconds=cfg['seconds'],fingerprint=report['fingerprint'],
               summary=counts(outcomes),rows=outcomes)
    if name=='old':
        last=prior["groups"]["equal"]
        assert int(group["seed"])==prior["seed"] and group["seconds"]==prior["sim_seconds"]
        pairs=collections.Counter()
        for previous,new in zip(last["rows"],outcomes,strict=True):
            assert (previous['map'],previous['side'],previous['opponent'])==(new['map'],new['side'],new['opponent'])
            pairs[previous["outcome"]+"_to_"+new["outcome"]]+=1
        group["paired_v017"]=dict(pairs)
    if name=='direct':
        # Development maps include both the land and the water sweeps and both layouts with the dense opening.
        used={3,22,2,19,4,31,6,38,45,14,0,11,26,27,15,32,29,35,20,21}
        group['other_maps']=counts([row for row in outcomes if row['map'] not in used])
    return group


def audit(apk, names):
    prior=json.loads((ROOT/'reports/tide-v017.json').read_bytes())
    maps=prior['maps']
    groups={k:build_run(k,maps,prior) for k in names}
    combined={}
    if 'selected' in groups:
        for key in ('direct','old'):
            if key not in groups:
                continue
            previous=groups[key]['rows']
            changed={(r['map'],r['side']):r for r in groups['selected']['rows']
                     if r['opponent']==previous[0]['opponent']}
            assert set(changed)=={(r['map'],r['side']) for r in previous if r['short_list']}
            rows=[changed.get((r['map'],r['side']),r) for r in previous]
            combined[key]=dict(summary=counts(rows),retested=len(changed),unchanged=len(rows)-len(changed))
            if key=='old':
                older=prior['groups']['equal']['rows']
                assert all(r['seed']==prior['seed'] for r in rows)
                combined[key]['pairs']=dict(collections.Counter(a['outcome']+'_to_'+b['outcome']
                                                                for a,b in zip(older,rows,strict=True)))
    return dict(version='0.1.8',android_sha256=digest(apk),maps=maps,income=2.5,
                fog="line-of-sight",start_credits=4000,groups=groups,combined=combined)


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument('apk',type=Path)
    parser.add_argument('--groups',default='direct,old,return,selected,confirm')
    parser.add_argument('--save',type=Path)
    args=parser.parse_args()
    result=audit(args.apk,args.groups.split(','))
    print(result['combined'])
    for k,g in result['groups'].items():
        print(k,g['summary'],g.get('other_maps',''),g.get('paired_v017',''))
    if args.save:
        args.save.write_text(json.dumps(result,indent=2,ensure_ascii=False)+'\n',encoding='utf8',newline='\n')
