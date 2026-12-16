"""Isolated stress tests. Compare the actual prefix rather than assuming that equal seeds suffice."""
from collections import Counter
import re
from .activity import ARENA,arena,load_batch,log,pulses,dry_spells,totals,diagnose,prefix
from .reaction import one
from .fieldstats import tag
from .recheck import accepted


def run_idle(names):
    root=ARENA/'idle_watch'
    bp,base=load_batch('idle_watch')
    refs={tag(r):r for r in base if accepted('idle_watch',r) and r['arm']=='net0+reserveTest'}
    assert len(refs)==8
    report={}
    for n in names:
        plan,rs=load_batch(n)
        for r in rs:
            if not accepted(n,r):raise ValueError(('unverified',n,r['index']))
            s=log(n,r)
            streams=pulses(s)
            ours=streams[r['team']]
            rival=streams[1-r['team']]
            ref=refs[tag(r)]
            if plan['jobs'][r['index']]['match']!=bp['jobs'][ref['index']]['match']:raise ValueError('mismatch')
            times=[int(t) for t in re.findall(r'^(?:PROBE|SORTIE|REFORM) \d+ (\d+)',s,re.M)]
            t=min(times) if times else r['ticks']
            old=arena.job(root,ref['index'])/'replays/match.replay'
            new=arena.job(ARENA/n,r['index'])/'replays/match.replay'
            same=prefix(old,t)==prefix(new,t)
            if not same:raise ValueError(('Different start',n,r['index'],t))
            engagement=one(n,r)
            tasks=engagement['launches']
            before,still=dry_spells((ours,rival))
            combat=sum(q['dealt'] for q in ours)
            arrivals=sum(q.get('arrived',False) for q in tasks)
            occurred=sum(q.get('damage',0)>0 for q in tasks)
            full=[q for q in tasks if q['reason']!='cut']
            returned=sum(q['reason']=='loss' for q in tasks)
            all_contact=sum(q['dealt']>0 for q in ours)
            item=dict(map=r['map'],side=r['side'],index=r['index'],outcome=r['outcome'],tick=r['ticks'],
                      first_changed=t if times else None,verified_prefix=same,sorties=len(tasks),
                      complete_tasks=len(full),arrivals=arrivals,contact=occurred,loss=returned,
                      probes=s.count('\nPROBE '),longest_no_damage=before,longest_quiet=still,
                      action_intervals=all_contact,all_damage=combat,force_peak=max(q['strike'] for q in ours),
                      outgoing_damage=sum(q.get('damage',0) for q in tasks))
            report.setdefault(r['arm'],[]).append(item)
    summary={}
    for arm,rows in report.items():
        s={k:sum(z[k] for z in rows) for k in ('sorties','complete_tasks','arrivals','contact','loss','outgoing_damage','probes')}
        s.update(games=len(rows),with_sortie=sum(r['sorties']>0 for r in rows),
                 with_contact=sum(r['contact']>0 for r in rows),
                 mean_dry_seconds=sum(z['longest_no_damage'] for z in rows)/len(rows),
                 results=Counter(r['outcome'] for r in rows))
        print(arm,s)
        summary[arm]=s
    arena.write(ARENA/'reserve_review.json',dict(summary=summary,records=report))


def endgames(names):
    output={}
    ref={tag(r):r for r in load_batch('overtime')[1]}
    for name in names:
        p,rs=load_batch(name)
        summary=[]
        for r in rs:
            if not r['verified']:raise ValueError(('unverified game',name,r['index']))
            prior=ref[tag(r)]
            orig=arena.job(ARENA/'overtime',prior['index'])/'replays/match.replay'
            latest=arena.job(ARENA/name,r['index'])/'replays/match.replay'
            start=prefix(latest,72000)==prefix(orig,72000)
            if not start:raise ValueError((name,'different first 20 minutes'))
            s=log(name,r)
            endings=re.findall(r'^LATE_END (.*)$',s,re.M)
            events=re.findall(r'^LATE_FORM (\d+) ',s,re.M)
            stopped=re.findall(r'^LATE_HALTED (\d+)',s,re.M)
            if stopped and int(events[-1])>=int(stopped[0]):raise ValueError('repeated a halted action')
            state=diagnose(*(totals(q[-24:]) for q in pulses(s).values()))
            summary.append(dict(side=r['side'],outcome=r['outcome'],seconds=r['ticks']/60,tail=state,prefix=start,
                                started=len(events),completed=len(endings),causes=Counter(e.split()[1] for e in endings),
                                reached=sum(e.endswith('true') for e in endings),blocked=len(stopped),
                                investments=s.count('\nLATE_INVEST ')))
        print(name,summary)
        output[name]=summary
    arena.write(ARENA/'long_cases.json',output)


if __name__=='__main__':
    import sys
    if sys.argv[1]=='idle':run_idle(sys.argv[2:])
    else:endgames(sys.argv[2:])
