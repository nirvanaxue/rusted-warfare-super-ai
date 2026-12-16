"""Paired, same-seat comparisons. A draw/timeout never counts as a win."""
import argparse
import collections
import statistics
from .league import ROOT,arena,sha

SCORE=dict(win=1,loss=-1,timeout=0,draw=0)


def read(name):
    path=ROOT/name
    plan=arena.read(path/'plan.json')
    report=arena.read(path/'report.json')
    if sha(path/'plan.json')!=report['plan']:
        raise ValueError('Modified plan')
    return plan,report['rows']


def summarize(name,rows):
    hist=collections.Counter(x['outcome'] for x in rows)
    valid=sum(x['decisions'] for x in rows)
    examples=[e for x in rows for e in arena.read(arena.job(ROOT/name,x['index'])/'events.json')[1:]
              if len(e[-1])>1]
    return dict(games=len(rows),win=hist['win'],loss=hist['loss'],draw=hist['draw'],timeout=hist['timeout'],
                decisions=valid,choices=len(examples),different=sum(e[2]!=e[3] for e in examples),
                route_failures=sum(not e[4] for e in examples),score=sum(SCORE[x['outcome']] for x in rows))


def compare(names):
    source,baseline=read(names[0])
    runs={name:read(name) for name in names}
    for p,rows in runs.values():
        if (p['jobs']!=source['jobs'] or p['engine']!=source['engine'] or
            p['maps']!=source['maps'] or len(rows)!=len(baseline)):
            raise ValueError('Different fixtures or engines')
    # Reject both sides of a fixture if any controller lacks a verified recording.
    bad={i//2 for _,rows in runs.values() for i,r in enumerate(rows) if not r['replay_ok']}
    kept=[i for i in range(len(baseline)) if i//2 not in bad]
    if not kept:
        raise ValueError('No complete pairs')
    for i in kept:
        if baseline[i]['side']!=i%2 or baseline[i]['map']!=baseline[i^1]['map']:
            raise ValueError('Not side paired')
    result=dict(excluded_pairs=sorted(bad),fixtures=len(kept),results={})
    for name,(p,rows) in runs.items():
        selected=[rows[i] for i in kept]
        delta=[SCORE[rows[i]['outcome']]-SCORE[baseline[i]['outcome']] for i in kept]
        families=collections.defaultdict(list)
        for i,d in zip(kept,delta):
            families[p['maps'][rows[i]['map']]['family']].append(d)
        report=summarize(name,selected)
        report.update(better=sum(d>0 for d in delta),worse=sum(d<0 for d in delta),
                      same_commands=sum(rows[i]['command_sha']==baseline[i]['command_sha'] for i in kept),
                      family_delta=statistics.mean(statistics.mean(g) for g in families.values()),
                      families=len(families))
        print(name,report)
        result['results'][name]=dict(**report,by_map={k:summarize(name,[r for r in selected if r['map']==k])
                         for k in sorted({row['map'] for row in selected})},
                         by_opponent={k:summarize(name,[r for r in selected if r['opponent']==k])
                         for k in sorted({row['opponent'] for row in selected})})
    arena.write(ROOT/('compare-'+'-'.join(names)+'.json'),result)


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('runs',nargs='+')
    compare(parser.parse_args().runs)
