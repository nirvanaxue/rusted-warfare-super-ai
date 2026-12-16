"""Side-paired comparisons, including baseline rates on exactly the same retained fixtures."""
import argparse
from collections import Counter,defaultdict
import statistics
from .fieldstats import load_batch, ARENA,arena,tag,SCORE,bound


def group(items,ids):
    families=defaultdict(list)
    for key in ids:
        families[items[key]['family']].append(SCORE[items[key]['outcome']])
    return {k:statistics.mean(v) for k,v in families.items()}


def compare(names,ref='observe',partial=False):
    plans={}
    arms=defaultdict(dict)
    for n in names:
        p,rows=load_batch(n,partial)
        for r in rows:
            k=tag(r)
            j=p['jobs'][r['index']]['match']
            if plans.setdefault(k,j)!=j:raise ValueError(('incompatible room',k))
            if k in arms[r['arm']]:raise ValueError(('duplicate',n,k,r['arm']))
            arms[r['arm']][k]=r
    control=arms[ref]
    if not control:raise ValueError('missing control')
    result={}
    for name,rs in arms.items():
        if name==ref:continue
        paired=sorted([k for k in rs if all(x.get(kk,{}).get('verified') for kk in
                       (k, (*k[:-1],1-k[-1])) for x in (control,rs))])
        if not paired:continue
        z=group(control,paired)
        a=group(rs,paired)
        def tally(source,keys):
            return dict(Counter(source[k]['outcome'] for k in keys))
        paired_delta=bound([v-z[k] for k,v in a.items()])
        ta,tz=tally(rs,paired),tally(control,paired)
        timeout=(ta.get('timeout',0)-tz.get('timeout',0))/len(paired)
        row=dict(fixtures=len(paired),families=len(z),baseline=tz,results=ta,base_score=bound(list(z.values())),
                 score=bound(list(a.values())),delta=paired_delta,timeout_delta=round(timeout,5),
                 changes=sum(control[k]['command_sha']!=rs[k]['command_sha'] for k in paired),
                 issued=sum(rs[k]['issued'] for k in paired),rejects=sum(rs[k]['rejections'] for k in paired),
                 per_family={k:[z[k],a[k]] for k in z})
        for by,col in [('opponents',2),('positions',4),('spawns',1)]:
            row[by]={}
            for val in sorted({k[col] for k in paired}):
                sel=[k for k in paired if k[col]==val]
                orig=group(control,sel)
                alt=group(rs,sel)
                row[by][val]=dict(n=len(sel),baseline=tally(control,sel),results=tally(rs,sel),
                                  score=bound(list(alt.values())),delta=bound([alt[k]-orig[k] for k in orig]))
        result[name]=row
        print(name,len(paired),tz,'->',ta,'score',row['score'],'diff',row['delta'],'timeout',row['timeout_delta'])
    return result


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('names',nargs='+')
    p.add_argument('--base',default='observe')
    p.add_argument('--out')
    p.add_argument('--partial',action='store_true')
    a=p.parse_args()
    result=compare(a.names,a.base,a.partial)
    if a.out:arena.write(ARENA/(a.out+'.json'),result)
