"""Reconstruct the recurrent league ledger and check the reward and trajectory boundaries."""
from collections import Counter,defaultdict
from argparse import ArgumentParser
import math
from .causal import data
from .league import ROOT,arena,sha


def group(opp):
    if opp in ('history','early'):return opp
    if opp in ('bastion','mech','guard'):return 'specialist'
    return 'classic'


def audit(source,output):
    root=ROOT/source
    model=ROOT/output
    plan=arena.read(root/'plan.json')
    report=arena.read(root/'report.json')
    metrics=arena.read(model/'metrics.json')
    parent=ROOT/metrics['prior']
    if (metrics['data']!=sha(root/'report.json') or plan['models']['actor']!=sha(parent/'actor.bin')
            or plan['models']['opponent']!=sha(parent/'actor.bin')
            or metrics['engine']!=plan['engine'] or metrics['actor']!=sha(model/'actor.bin')):
        raise ValueError('Checkpoint provenance failure')
    games=steps=choices=reward=committed=failed=changed=holds=0
    excluded=[]
    matches=defaultdict(Counter)
    slots=Counter()
    episodes=[]
    for r,j,d,g in data(source):
        if not r['replay_ok'] or not r['direct_factors']:
            excluded.append([r['index'],r['issue'],r['native_check']])
            continue
        games+=1
        matches[j['opponent']][r['outcome']]+=1
        end={'win':1,'loss':-1,'timeout':0,'draw':0}[r['outcome']]
        reward+=end
        actions=g['steps']
        if actions[0][2][30:32]!=[0,0] or actions[0][1]!=25:raise ValueError('Initial state')
        orders={e[1]:e for e in g['commits']}
        if len(orders)!=len(g['commits']):raise ValueError('Duplicate receipt')
        for e in actions:
            seat,t,x,m,ids,target,pick,lp,v,enabled,valid=e
            steps+=1
            if lp>1e-6 or not math.isfinite(v) or any(bool(valid[i])!=bool(m[i]) for i in range(1,len(m))):
                raise ValueError('Invalid mask or probability')
            if not enabled:
                if sum(m)!=1 or pick!=0:raise ValueError('Unlogged action')
                continue
            choices+=1
            slots[pick]+=1
            changed+=int(target!=pick)
            if pick and ids[pick] not in valid[pick]:raise ValueError('Unbound action')
            if t not in orders:
                if t+25>=r['ticks']:failed+=1;continue
                raise ValueError('Missing receipt')
            actor,decision,executed,a,result=orders[t]
            if actor!=seat or a!=pick or executed!=t+25:raise ValueError('Wrong timing')
            if result<0:failed+=1
            elif result==0:holds+=1
            else:committed+=1
        episodes.append(dict(index=r['index'],side=r['side'],map=r['map'],opponent=r['opponent'],
                        first_tick=25,last_tick=actions[-1][1],frames=r['ticks'],steps=len(actions),
                        outcome=r['outcome'],reward=end,sha=r['budget_sha']))
    if [games,steps,choices,reward]!=[metrics['batch'][k] for k in ('games','steps','choices','terminal_reward')]:
        raise ValueError('Training totals differ from verified episodes')
    mix=Counter(group(j['opponent']) for j in plan['jobs'])
    if mix!=dict(history=12,early=8,classic=10,specialist=10):raise ValueError('Unplanned league mix')
    result=dict(seed=plan['config']['seed'],scheduled=mix,models=plan['models'],verified=games,
                excluded=excluded,rewards=reward,steps=steps,choices=choices,orders=committed,
                held=holds,failed=failed,changes=changed,actions=slots,matrix=matches,
                policy_hash=metrics['actor'],checkpoint_sha=sha(model/'checkpoint.pt'),
                last_epoch=metrics['history'][-1],consistency=metrics['parity'],episodes=episodes)
    arena.write(model/'league.json',result)
    print({k:v for k,v in result.items() if k in ('verified','rewards','steps','choices','orders','held','failed','changes','matrix')})


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('source')
    p.add_argument('model')
    a=p.parse_args()
    audit(a.source,a.model)
