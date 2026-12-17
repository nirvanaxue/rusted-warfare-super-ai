"""Build a local only comparison of matched, verified simulations. No raw human commands."""
from __future__ import annotations
from collections import Counter
from pathlib import Path
import json,argparse,re
from .data import parse,FIELDS
from ..field import RELEASE21,ARENA,arena,b,sha
from ..fieldstats import load_batch,tag,log
from ..town.human import LOCAL

COLUMNS='income cash mines fabs plants hq posts aa army value health_value strike ground cover air heavy engaging armed_missiles'.split()

def compress(n,q):
    txt=log(n,q)
    if not q['verified']:raise ValueError('native verification')
    start=q.get('stage',0)
    side=q['team']
    enemy=0 if side else q['seat']
    A,M,_=parse(txt,side);B,_,_=parse(txt,enemy)
    rows=[]
    for t,r in A.items():
        top=sorted(M.get(t-(t-25)%900,{}).items(),key=lambda s:-s[1])[:8]
        few=lambda v:[v[k] for k in COLUMNS]
        rows.append([few(r),few(B[t]),top])
    events=[]
    for l in txt.splitlines():
        if not l.startswith(('X_ARC ','X_TARGET ','X_FOCUS ','X_BREAK ','X_DEPTH ','LATE_CONTACT ')):continue
        p=l.split()
        if p[0]=='LATE_CONTACT':
            if int(p[3])>=6:events.append([int(p[1])//60-start,'接应',int(p[3])])
        elif int(p[1])==side:
            if p[0]=='X_ARC':events.append([int(p[2])//60-start,'机群出发',int(p[3])])
            elif p[0]=='X_FOCUS' and int(p[3])>=3:events.append([int(p[2])//60-start,'集火',int(p[3])])
            elif p[0]=='X_BREAK' and int(p[3])>=3:events.append([int(p[2])//60-start,'短撤',int(p[3])])
            elif p[0]=='X_DEPTH' and int(p[4])>0:events.append([int(p[2])//60-start,'反潜进入射程',int(p[4])])
    down=next((i*5 for i,v in enumerate(rows) if not v[1][5]),None)
    if down is not None:events.append([down,'敌方总部消失',0])
    return dict(start=start,finish=round(q['ticks']/60),outcome=q['outcome'],down=down,data=rows,events=sorted(events))

def cohort(batch):
    n='town_x_'+batch
    p,r=load_batch(n)
    q=arena.read(b.ROOT/'android/models/manifest.json')
    runtime={k:v for k,v in p['models'].items() if k!='lesson' and not k.startswith('stage')}
    if p['engine']!=q['engine'] or runtime!=q['models'] or not all(s['verified']for s in r):
        raise ValueError('not the release')
    first={tag(v):v for v in r if v['arm']==RELEASE21}
    second={tag(v):v for v in r if v['arm']==q['arm']}
    if first.keys()!=second.keys():raise ValueError('check matches')
    return n,[(first[k],v) for k,v in second.items()]

def main(early=False):
    groups=[]
    for name,title in (('shore','Shore to Shore'),('island','Big Island'),('update','独立对照')):
        if name!='shore' and early:continue
        n,pairs=cohort(name)
        if name=='update':
            t=arena.read(ARENA/n/'plan.json')
            dry={v['id'] for v in t['maps'] if v['terrain']=='land'}
            pairs=[p for p in pairs if p[0]['map']in dry]
            longer=lambda p:min(r['ticks'] for r in p)
            result=[]
            for initial,after in [('loss','win'),('win','loss'),('win','win'),('loss','loss')]:
                options=[item for item in pairs if item[0]['outcome']==initial and item[1]['outcome']==after]
                if options:result.append(max(options,key=longer))
            pairs=result
        for first,second in pairs:
            label=(title+' · 第 '+str(first['stage']//60)+' 分钟接手' if name!='update'
                   else '陆图 '+str(first['map'])+' · 对 '+{'v021':'旧版','v020':'较早版本','v111':'历史对手'}[first['opp']]+' · 席位 '+str(first['team']+1))
            groups.append(dict(title=label,kind=name,games=[compress(n,v)for v in (first,second)]))
    html=Path(__file__).with_name('view.html').read_text('utf8')
    out=LOCAL/('Crimson-III-022'+('-preview' if early else '')+'.html')
    blob=json.dumps(groups,ensure_ascii=False,separators=(',',':')).replace('</','<\\/')
    out.write_text(html.replace('/*DATA*/',blob),'utf8',newline='\n')
    print(len(groups),sha(out),out)

if __name__=='__main__':
    a=argparse.ArgumentParser();a.add_argument('--early',action='store_true')
    main(a.parse_args().early)
