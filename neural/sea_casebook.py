"""Standalone local time series. Only same-room pairs. No game assets or command streams in the document."""
from __future__ import annotations
from functools import lru_cache
import argparse
import json
import re
from pathlib import Path
from .activity import pulses
from .fieldstats import load_batch,log,tag,ARENA,arena,sha
from .sea_gate import LOCK
from .field_gate import at
from .maritime import group

OUTPUT=Path(__file__).resolve().parent.parent/'reports/ct3-sea-review.html'
KEYS='mines workers towers army air navy cash dealt'.split()
NAMES={3:'Fire Bridge',6:'Lake',11:'Depth Charges',12:'Desert',20:'Nuclear war',23:'Shore to Shore',
       27:'Huge Subdivide',32:'Lava Bio-grid',38:'Volcano',39:'Volcano Crater',43:'Large Lava Divide'}
BASE='net0'


@lru_cache(None)
def batch(name):
    return load_batch(name)


def table(name,arm):
    return {tag(r):r for r in batch(name)[1] if r['verified'] and r['arm']==arm}


def trace(name,r):
    s=log(name,r)
    series=pulses(s)
    events=[]
    def event(t,title):
        events.append([round(int(t)/60,1),title])
    own=series[r['team']]
    enemy=series[0 if r['team'] else r['seat']]
    assert [x['tick'] for x in own]==[x['tick'] for x in enemy]
    data=[[round(x['tick']/60,1)]+[x[k] for k in KEYS]+[y[k] for k in ('mines','army','cash','dealt')]
          for x,y in zip(own,enemy)]
    for key,title in [('mines','首矿投产'),('towers','首座防御完工'),('air','首个空中作战单位'),('navy','首个水面或水下作战单位')]:
        f=next((x for x in own if x[key]>0),None)
        if f:event(f['tick'],title)
    for k,title in [('TRIP','工程师首次跨区派工'),('NEAR','工程师首次靠近目标'),('GAIN','首座异区矿投产'),
                    ('REINVEST','首次动用扩产预算'),('NAVAL_EFFECT','首次观测到舰艇造成伤害')]:
        f=re.search(r'^SEA_'+k+r' (\d+)',s,re.M)
        if f:event(f[1],title)
    first=re.search(r'^F_ORDER (\d+) \d+ \d+ build seaFactory ',s,re.M)
    if first:event(first[1],'下达船厂建造命令')
    for t,size in re.findall(r'^SEA_WAVE (\d+) (\d+) ',s,re.M):
        event(t,f'组织侧翼出击，主力 {size} 个单位')
    for t,reason,reached,amount in re.findall(r'^SEA_WAVE_END (\d+) (\w+) (\w+) (\d+) ',s,re.M):
        event(t,('抵达目标区' if reached=='true' else '未抵达目标区')+f'，本次观测伤害 {amount}')
    for t,u,done,state in re.findall(r'^F_STATUS (\d+) 12 (\d+) (\d+) (finished|lost|not_started) ',s,re.M):
        if int(t)<6000:event(done,'争矿塔'+dict(finished='完工',lost='损失',not_started='未开工')[state])
    event(r['ticks'],dict(win='胜利',loss='落败',timeout='到观察上限仍未决',draw='游戏判平')[r['outcome']])
    return dict(source=name+' #'+str(r['index']),arm=r['arm'],end=round(r['ticks']/60,1),
                result=r['outcome'],data=data,events=sorted(events))


def cases(names,a,b,category,keys=None,seat_id=1):
    first,second=names
    old,new=table(first,a),table(second,b)
    result=[]
    for k in sorted(old.keys() & new.keys()):
        m,seat,opp,seed,side=k
        if opp!='v111' or seat!=seat_id or keys and m not in keys:continue
        x,y=old[k],new[k]
        spec=[batch(n)[0]['jobs'][r['index']]['match'] for n,r in ((first,x),(second,y))]
        if spec[0]!=spec[1] or x['team']!=y['team']:raise ValueError('Different room')
        result.append(dict(name=NAMES.get(m,'布局 '+str(m)),side=side,label=category,seed=seed,seat=seat,
                           old=trace(first,x),new=trace(second,y)))
    return result


def fixtures():
    arm=arena.read(LOCK)['arm']
    results=[]
    for ref,chosen in [('overtime','sea_mass'),('sea_ice','sea_ice')]:
        results+=cases((ref,chosen),BASE,BASE+'+seaScale+seaMass','长局破局')
    results+=cases(('overtime','sea_latejoint'),BASE,BASE+'+seaPier+seaM0+seaScale+seaMass','海陆联合')
    results+=cases(('sea_home','sea_trials'),BASE,arm,'海陆联合',set(NAMES))
    if (ARENA/'sea_confirm/gate.json').exists():
        results+=cases(('sea_confirm','sea_confirm'),BASE,arm,'陆图回退',{4013},3)
    if (ARENA/'sea_dispute/report.json').exists():
        for strategy,title in [('+seaReact','争矿建塔'),('+seaSafe','优先稳矿')]:
            results+=cases(('sea_dispute','sea_dispute'),arm,arm+strategy,title,{12,3,38})
    if (ARENA/'sea_operations/report.json').exists():
        results+=cases(('sea_operations','sea_operations'),arm,arm+'+seaPick+seaAlert+seaCrew+seaDip',
                       '辅助分支',{20,23,12})
    if (ARENA/'sea_shore/report.json').exists():
        for seat in (2,3):
            results+=cases(('sea_shore','sea_shore'),arm,arm+'+seaIsland','补舰节奏 · 对位 '+str(seat+1),{23},seat)
    return results


def board():
    root=ARENA/'sea_confirm'
    gate=arena.read(root/'gate.json')
    if gate['lock']!=sha(LOCK) or gate['report']!=sha(root/'report.json'):raise ValueError('stale gate')
    p,rs=batch(root.name)
    metrics=arena.read(root/'sea.json')['rows']
    samples={r['index']:r for r in metrics}
    rows=[]
    for order in ['v111','v110']:
        for t in (900,1800,3600):
            for kind in ['all','water','land']:
                z=gate['scores'][str(t)][order+'_'+kind]
                rows.append(dict(opp=order,t=t,k=kind,old=z['reference'],new=z['candidate'],
                            total=z['games'],delta=z['paired_delta'],mean=z['direct']))
    sea=[]
    for arm in [BASE,gate['arm']]:
        picked=[samples[r['index']] for r in rs if r['arm']==arm and r['family'] not in gate['excluded']
                and r['split']=='blind_sea']
        sea.append(group(picked))
    fresh=ARENA/'sea_landcheck/followup.json'
    contrast=arena.read(ARENA/'sea_contrast.json')
    return dict(rows=rows,sea=sea,passed=gate['passed'],
                intermediate=contrast['groups']['without_net'],cross=contrast['paired']['without_net']['3600'],
                inland=arena.read(fresh)['summary'] if fresh.exists() else None)


def render(preview=False):
    report=dict(games=fixtures(),board=None if preview else board())
    page=Path(__file__).with_suffix('.html').read_text('utf8')
    marker='/*__DATA__*/'
    assert page.count(marker)==1
    page=page.replace(marker,json.dumps(report,separators=(',',':'),ensure_ascii=False).replace('</','<\\/'))
    path=OUTPUT if not preview else ARENA/'sea_preview.html'
    path.write_text(page,'utf8',newline='\n')
    print('cases',len(report['games']),path.stat().st_size,sha(path))


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--preview',action='store_true')
    render(p.parse_args().preview)
