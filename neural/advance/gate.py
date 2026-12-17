"""Lock the new duel before running it. All deltas are within-map, within-seed and within-seat."""
from __future__ import annotations
from pathlib import Path
from collections import Counter,defaultdict
from statistics import mean,median
import argparse,math
from .schedule import key,run,ARENA,arena,sha,b,RELEASE21
from .metrics import matched,summary,label,run as analyze
from ..fieldstats import load_batch,tag
from ..town.score import compare

def inputs():
    local=Path(__file__).parent
    return {f.name:sha(f)for f in [local/'gate.py',local/'schedule.py',local/'worlds.py',local/'metrics.py',
              local/'data.py',local.parent/'field.py',local.parent/'town/score.py',local.parent/'field_gate.py']}

def lock(name,version,arm,series,against,seed,income,seconds):
    manifest=ARENA/('x_'+series+'.json')
    layouts=arena.read(manifest)
    root=ARENA/('town_x_'+name)
    reg=ARENA/('x_protocol_'+name+'.json')
    if root.exists() or reg.exists():raise ValueError('new name required')
    d=ARENA/'build'/('town_roomX'+version)
    engine=arena.read(d/'build.json')['engine']
    if engine!=b.fingerprint(d/'classes'):raise ValueError('wrong simulator')
    if len(set(u['sha']for u in layouts))!=len(layouts) or len(set(u['family']for u in layouts))*2!=len(layouts):
        raise ValueError('map overlap')
    if any(sorted(u['seat'] for u in layouts if u['family']==k)!=[1,3]for k in set(u['family']for u in layouts)):
        raise ValueError('variant error')
    model=arena.read(ARENA/'town_follow.json')
    weights=dict(model['models'],clash=sha(ARENA/'weights/clash2/clash.bin'))
    conf=dict(name=name,build=version,engine=engine,arm=arm,candidate=key(arm),reference=RELEASE21,files=inputs(),
              layout=series,manifest=sha(manifest),maps=len(layouts),terrain=Counter(u['terrain'] for u in layouts),
              weights=weights,seed=seed,against=against,rate=income,seconds=seconds,
              matches=4*len(layouts)*len(against.split(',')),comparison='same map, opponent, seat, credits, fog and seed',
              endpoints=[1200,1800,seconds],primary=1800,replicates=10000,unresolved_score=.5,
              strength_rule='positive lower paired confidence limit overall at 30 and 60 minutes and no negative mean by terrain at 60',
              outcome='inconclusive comparison keeps the earlier mode and does not establish superiority')
    arena.write(reg,conf)
    print('Frozen',name,sha(reg),conf['matches'],flush=True)
    return conf

def schedule(name,workers):
    file=ARENA/('x_protocol_'+name+'.json')
    q=arena.read(file)
    m=ARENA/('x_'+q['layout']+'.json')
    if q['files']!=inputs() or sha(m)!=q['manifest']:raise ValueError('source drift')
    run(q['name'],q['build'],'base,'+q['arm'],'district',q['against'],q['seconds'],workers,q['seed'],
        manifest=m,income=q['rate'],weight='clash2')

def evaluate(name):
    n='town_x_'+name
    path=ARENA/n
    reg=ARENA/('x_protocol_'+name+'.json')
    q=arena.read(reg)
    p,r=load_batch(n)
    m=ARENA/('x_'+q['layout']+'.json')
    if q['files']!=inputs() or q['engine']!=p['engine'] or q['weights']!=p['models'] or q['manifest']!=sha(m) or p['maps']!=arena.read(m):
        raise ValueError('candidate drift')
    from ..layouts import FOLDER
    if any(sha(FOLDER/u['name'])!=u['sha']for u in p['maps']):raise ValueError('map drift')
    if len(r)!=q['matches'] or not all(z['verified'] and z['seed']==q['seed']+z['map'] for z in r):raise ValueError('incomplete')
    for a in p['jobs']:
        rule=a['match']
        if rule.get('income',1)!=q['rate'] or rule['seconds']!=q['seconds'] or 'role_fixture'in rule or rule['peace_seconds']:
            raise ValueError('room settings changed')
    groups=[{tag(v):v for v in r if v['arm']==a} for a in (q['candidate'],q['reference'])]
    if groups[0].keys()!=groups[1].keys() or len(groups[0])*2!=len(r):raise ValueError('broken pairs')
    all_pairs=[(a,groups[1][k])for k,a in groups[0].items()]
    bymap={i['id']:i for i in p['maps']}
    if {a['opp']for a,_ in all_pairs}!=set(q['against'].split(',')):raise ValueError('opponents')
    data=analyze(name,False,q['replicates'])
    metrics={v['idx']:v for v in data['rows']}
    z={}
    for subset in ['all','land','water',*q['against'].split(',')]:
        g=[(v,w) for v,w in all_pairs if subset in ('all',v['opp'],bymap[v['map']]['terrain'])]
        if not g:continue
        result=matched(g,metrics,q['seconds'],q['replicates'])
        result['new']=summary([metrics[a['index']]for a,_ in g])
        result['old']=summary([metrics[a['index']]for _,a in g])
        result['unique']=[len(set(row[k]['command_sha'] for row in g))for k in [0,1]]
        z[subset]=result
        for t in ('1800',str(q['seconds'])):
            u=result['times'][t];print(subset,t,u['new'],u['base'],u['delta'],flush=True)
    direct={s:compare([(a,b)for a,b in all_pairs if bymap[a['map']]['style']==s],q['seconds'],3000)
             for s in sorted(set(m['style']for m in bymap.values()))}
    improve=all(z['all']['times'][t]['delta'][1]>0 for t in ('1800',str(q['seconds']))) and all(
        z[s]['times'][str(q['seconds'])]['delta'][0]>=0 for s in ('land','water'))
    out=dict(protocol=q,registration=sha(reg),source=sha(path/'report.json'),results=z,by_style=direct,
             strength=improve)
    arena.write(path/'evaluation.json',out)
    return out

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('action',choices=['start','resume','evaluate']);p.add_argument('name')
    p.add_argument('--arm');p.add_argument('--version');p.add_argument('--series',default='evaluation')
    p.add_argument('--against',default='v021,v111')
    p.add_argument('--seed',type=int,default=514718)
    p.add_argument('--income',type=float,default=2.5)
    p.add_argument('--seconds',type=int,default=3600)
    p.add_argument('--workers',type=int,default=11)
    args=p.parse_args()
    if args.action=='start':lock(args.name,args.version,args.arm,args.series,args.against,args.seed,args.income,args.seconds)
    if args.action!='evaluate':schedule(args.name,args.workers)
    evaluate(args.name)
