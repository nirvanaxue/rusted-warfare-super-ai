"""Cross-check selected purchases against actual finalized native replay commands."""
from argparse import ArgumentParser
from collections import Counter
from .causal import data,ro
from .league import ROOT,arena,sha


def audit(name):
    selected=Counter()
    all_orders=Counter()
    actors=Counter()
    absent=[]
    for r,j,d,g in data(name):
        if not r['replay_ok']:continue
        p=d/'replays/match.replay'
        if sha(p)!=r['replay_sha']:raise ValueError('Replay changed')
        side=g['steps'][0][0]
        index={}
        for cmd in ro.inspect(p)['commands']:
            action=cmd.get('action_id','-1')
            if cmd['team']!=side or action=='-1':continue
            all_orders[action]+=1
            for producer in cmd['unit_ids']:
                index[cmd['tick'],producer]=action
        for seat,tick,execute,k,status in g['commits']:
            if status!=1:continue
            snapshot=g['steps'][(tick-25)//150]
            actor=snapshot[4][k]
            action=index.get((execute,actor))
            if not action:
                absent.append([r['index'],tick,execute,k])
                continue
            selected[action]+=1
            actors[k,action]+=1
    result=dict(matched=sum(selected.values()),not_found=absent,model=selected,all=all_orders,
                action_map=[[k,a,count] for (k,a),count in sorted(actors.items())])
    arena.write(ROOT/name/'receipts.json',result)
    print(name,result['matched'],len(absent),result['action_map'],flush=True)


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('names',nargs='+')
    for name in p.parse_args().names:audit(name)
