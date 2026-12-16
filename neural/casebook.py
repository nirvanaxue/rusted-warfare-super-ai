"""Local interactive evidence from validated game telemetry, stripped of raw IDs and commands."""
from collections import Counter
import json
import re
from pathlib import Path
from .activity import pulses,totals,diagnose
from .fieldstats import ARENA,arena,log,load_batch,sha


def compact(series):
    # 15 s bins. Damage and movement from the previous 120 s, strength from the latest available sample.
    data=[]
    for i in sorted(set(range(0,len(series),3)) | {len(series)-1}):
        stop=i+1
        row=series[stop-1]
        recent=series[max(0,stop-24):stop]
        data.append([row['tick']//60,sum(r['dealt'] for r in recent),row['strike'],row['army'],row['mines'],
                     row['towers'],row['cash'],row['remote'],sum(r['outward'] for r in recent),
                     sum(r['damage'] for r in recent),row['idle']])
    return data


def render():
    cases=[]
    names={}
    tally=Counter()
    for run in ['long_base','long_train','overtime']:
        plan,rows=load_batch(run)
        act=arena.read(ARENA/run/'activity.json')['rows']
        lookup={a['index']:a for a in act}
        for r in rows:
            if not r['verified']:continue
            d=arena.job(ARENA/run,r['index'])
            if sha(d/'replays/match.replay')!=r['replay']:raise ValueError('changed replay')
            labels=lookup[r['index']]
            s=log(run,r)
            by_side=pulses(s)
            waves=[compact(by_side[k]) for k in [r['side'],1-r['side']]]
            if not all(waves):raise ValueError('missing telemetry')
            end=round(r['ticks']/60)
            checkpoints={int(k)//60:v['state'] for k,v in labels['checkpoints'].items()}
            if run!='overtime':
                tally['games']+=1
                for minute,status in checkpoints.items():
                    tally[f'open{minute}']+=1
                    if status=='fighting':tally[f'fight{minute}']+=1
                    if r['outcome']!='timeout':tally[f'finished{minute}']+=1
            m=r['map']
            names[m]=re.sub(r'\s*\[by.*$','',re.sub(r'^\[.*?\]','',plan['maps'][m]['name'])[:-4],
                            flags=re.I).strip().replace('_',' ')
            cases.append(dict(id=m,arm='extended' if run=='overtime' else r['arm'],side=r['side'],end=end,
                              status=r['outcome'],samples=waves,cutoffs=checkpoints,quiet=labels['max_both_still'],
                              source=f"{run} / {r['index']:04d}"))
    # Two supplementary traces share the full prefix and use seats 1 and 4. Exclude from totals.
    from .causal import prefix
    special='reserve_positions'
    sp,rr=load_batch(special)
    names[999]='Volcano Crater · 1 对 4 号位'
    digests=[]
    for r in rr:
        if (r['map'],r['side'],r['seat'])!=(39,0,3) or r['arm'] not in ('net0','net0+watchdog'):continue
        if not r['verified']:raise ValueError('invalid case study')
        d=arena.job(ARENA/special,r['index'])
        rep=d/'replays/match.replay'
        if sha(rep)!=r['replay']:raise ValueError(rep)
        digests.append(prefix(rep,54725))
        streams=pulses(log(special,r))
        from .activity import dry_spells
        cases.append(dict(id=999,arm='turn0' if r['arm']=='net0' else 'turn1',side=0,end=round(r['ticks']/60),
                         status=r['outcome'],samples=[compact(streams[k]) for k in [0,3]],cutoffs={},
                         quiet=dry_spells([streams[0],streams[3]])[1],source=f"{special} / {r['index']:04d}"))
    if len(digests)!=2 or digests[0]!=digests[1]:raise ValueError('prefix mismatch')
    if len(cases)!=len({(c['id'],c['arm'],c['side']) for c in cases}):raise ValueError('duplicate case')
    # An independent 32-fixture defense drill, separate from the 228 games above.
    responses=[]
    for arm,records in arena.read(ARENA/'recovery/response.json')['by_arm'].items():
        for r in records:
            for w in r['opportunities']:
                responses.append(dict(arm=arm,map=r['map'],side=r['side'],opp=r['opp'],
                                      start=w['tick']//60,status=w['status'],count=w['survivors'],
                                      left=w.get('crossed'),hit=w.get('fought'),first=w.get('launch_s')))
    reserve=arena.read(ARENA/'reserve_review.json')
    experiment={}
    for arm,title in [('net0+reserveTest','只留守'),('net0+reserveTest+watchdog','停滞后出击'),
                      ('net0+reserveTest+mobilize','扩大编队')]:
        trial=reserve['records'][arm]
        if len(trial)!=8 or not all(r['verified_prefix'] for r in trial):
            raise ValueError('Unverified intervention')
        experiment[title]=[dict(id=r['map'],side=r['side'],outcome=r['outcome'],end=round(r['tick']/60),
            dry=r['longest_no_damage'],sorties=r['sorties'],contact=r['contact'],loss=r['loss'])
            for r in trial]
    obj=dict(games=cases,names=names,summary=tally,responses=responses,experiment=experiment)
    html=Path(__file__).with_name('casebook.html').read_text('utf8')
    out=arena.ROOT/'reports/ct3-review.html'
    out.write_text(html.replace('/*GAME_DATA*/null',json.dumps(obj,ensure_ascii=False,separators=(',',':')).replace('</','<\\/')),
                   encoding='utf8',newline='\n')
    print(out,out.stat().st_size,tally,sha(out))


if __name__=='__main__':render()
