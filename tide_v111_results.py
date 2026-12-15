"""Check 0.1.11 game results. Do not bundle player recordings, coordinates, logs or command streams."""
import argparse
import hashlib
import json
from pathlib import Path
from tide_v110_results import summary

ROOT=Path(__file__).resolve().parent
SRC=ROOT/'overlay/core/src/main/java/com/corrodinggames/rts/game/ai/custom/training'
DEV={3,5,12,19,22,31,38,45}
REF='b6a7228daf7102ea777e044054a661fd942208f02f0d9e79d6153c601065cd3c'


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream,'sha256').hexdigest()


def read_group(name,maps):
    root=ROOT/'runs'/('tide-v111-'+name)
    plan=json.loads((root/'plan.json').read_bytes())
    report=json.loads((root/'report.json').read_bytes())
    assert len(report['rows'])==len(plan['jobs'])
    assert plan['maps']==maps and report['fingerprint']==plan['fingerprint']
    if (root/'sources').exists():
        for file in SRC.glob('*.java'):
            if file.name!='TrainingStrategy.java':
                assert file.read_bytes()==(root/'sources'/file.name).read_bytes(),file.name
    seats=[0,plan['config']['second_seat']]
    rows=[]
    keys=set()
    for i,r in enumerate(report['rows']):
        job=plan['jobs'][i]
        assert i==r['index'] and all(job[k]==r[k] for k in ('policy','opponent','map','side'))
        s=r['side']
        key=(r['map'],s,r['policy'],r['opponent'],r['seed'])
        assert key not in keys
        keys.add(key)
        folder=root/f'match-{i:04d}'
        data=json.loads((folder/'result.json').read_bytes())
        assert data['status']=='valid' and data['seats']==seats and data['start_credits']==[4000,4000]
        assert data['income']==2.5 and data['fog']=='line-of-sight' and data['peace_seconds']==0
        assert data['map']=='maps/skirmish/'+maps[r['map']] and data['seed']==r['seed']
        factors=[1,1]
        if r['policy']=='plus':
            factors[s]=1.5
        # The recorder omits the optional rate array when neither alias starts
        # with crimson-ii and the engine already checked both factors as 1.
        if 'team_income_factors' not in data:
            assert r['policy']=='ref110' and r['opponent']=='bastion' and factors==[1,1]
        else:
            assert data['team_income_factors']==factors
        assert (folder/data['replay']).stat().st_size>0
        assert r['outcome'] in ('win','loss','timeout','draw')
        assert r['outcome']==('loss' if data['outcome']=='win' and data['winner']!=s else data['outcome'])
        info={k:r[k] for k in ('index','map','side','policy','opponent','seed','seconds','outcome','island','replay_ok')}
        if name=='desert':
            tr=json.loads((folder/'replay-trace.json').read_bytes())
            for tick in [7200,14400,21600]:
                frame=next((frame for frame in tr if frame['tick']==tick),None)
                if frame is not None:
                    assert [t['side'] for t in frame['teams']]==seats
                    info[f'mines_{tick//60}s']=[sum(n for k,n in t['units'].items() if k.startswith('extractor'))
                                               for t in frame['teams']]
        rows.append(info)
    assert all((m,1-s,p,o,seed) in keys for m,s,p,o,seed in keys)
    if name in ('full','control'):
        opp='ref110' if name=='full' else 'old'
        assert len(rows)==98 and {(r['map'],r['side'],r['policy'],r['opponent']) for r in rows}=={
            (m,s,'new',opp) for m in range(49) for s in (0,1)}
    return dict(run=name,seats=seats,limit=plan['config']['seconds'],fingerprint=report['fingerprint'],
                summary=summary(rows),by_side=[summary([r for r in rows if r['side']==s]) for s in (0,1)],
                other_maps=summary([r for r in rows if r['map'] not in DEV]),rows=rows)


def audit(apk,names):
    prior=json.loads((ROOT/'reports/tide-v0110.json').read_bytes())
    assert digest(ROOT/'.local/release-train-v0.1.10/Crimson-Tide-II-v0.1.10-source.zip')==REF
    out=dict(version='0.1.11',maps=prior['maps'],android_sha256=digest(apk),ref110_sha256=REF,
             development=sorted(DEV),starting_credits=4000,income=2.5,fog='line-of-sight',groups={})
    for name in names:
        group=read_group(name,out['maps'])
        if name=='control':
            old=prior['groups']['control']
            pairs={}
            for a,b in zip(old['rows'],group['rows'],strict=True):
                assert all(a[k]==b[k] for k in ('map','side','opponent'))
                assert b['seed']==int(prior['groups']['control']['seed'])
                key=a['outcome']+'_to_'+b['outcome']
                pairs[key]=pairs.get(key,0)+1
            group['changes']=pairs
        out['groups'][name]=group
        print(name,group['summary'])
        if name=='full':
            print('other maps',group['other_maps'],'sides',group['by_side'])
        if name=='control':
            print('changes',group['changes'])
    return out


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('apk',type=Path)
    parser.add_argument('--groups',default='full,control,desert,shore,nuclear')
    parser.add_argument('--save',type=Path)
    args=parser.parse_args()
    out=audit(args.apk,args.groups.split(','))
    if args.save:
        args.save.write_text(json.dumps(out,indent=2,ensure_ascii=False)+'\n',encoding='utf8',newline='\n')
