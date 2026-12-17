"""Public aggregates only. Private spatial histories, replay files and input paths stay in runs."""
from __future__ import annotations
from collections import Counter,defaultdict
from pathlib import Path
from statistics import mean
import json,math,re
from .human import LOCAL
from .gate import PROTOCOL,NAME,MANIFEST
from .score import compare,stats
from ..field import RELEASE20,ARENA,b,arena,sha
from ..fieldstats import load_batch,tag,log


def checks():
    record=arena.read(PROTOCOL)
    active=record['candidate']
    hist=arena.read(ARENA/'town_check.json')
    for entry in hist['sets']:
        if entry['report']!=sha(ARENA/entry['name']/'report.json'):raise ValueError('Changed audit input')
    if hist['counts']['invalid']:raise ValueError('Review exceptions first')
    verification=arena.read(ARENA/NAME/'gate.json')
    if (verification['registration']!=sha(PROTOCOL) or verification['report']!=sha(ARENA/NAME/'report.json')
        or verification['excluded']):raise ValueError('decision drift')
    return record,active,hist,verification


def signals(samples):
    response=[]
    for item in samples.values():
        if '10' not in item['checkpoints']:continue
        response.append(item['checkpoints']['10'])
    return response


def aggregate(role):
    if not role:return None
    keys=('peak_army','peak_attack','peak_cover','peak_post','peak_fab','peak_t3','peak_crew','peak_aa',
          'peak_gun','peak_upgrade','peak_ground','peak_air','peak_land','peak_forward')
    result={k:round(mean(d[k]for d in role),4)for k in keys}
    result['games']=len(role)
    result['outcomes']=Counter(d['outcome']for d in role)
    result['any_forward']=sum(d['peak_forward']>0 for d in role)
    for k in ('late_defended','exposure','alignment','late_posts','late_aa','late_idle'):
        numerator,denominator=map(sum,zip(*(s[k]for s in role)))
        result[k]=dict(num=numerator,den=denominator,ratio=numerator/denominator if denominator else None,
                        games=sum(x[k][1]>0 for x in role))
    for k in ['plots','grades','neural','waves','signals','aborted']:
        result[k]=sum(s.get(k,0)for s in role)
    return result


def diagnostics(name,active):
    p,rs=load_batch(name)
    if any(not r['verified'] for r in rs):raise ValueError('invalid pair in '+name)
    root=ARENA/name
    metrics=arena.read(root/'metrics.json')
    if sha(root/'report.json')!=metrics['source']:raise ValueError('mismatch')
    items={q['idx']:q for q in metrics['rows']}
    old={tag(r):r for r in rs if r['arm']==RELEASE20}
    new={tag(r):r for r in rs if r['arm']==active}
    if old.keys()!=new.keys() or not new:raise ValueError(name)
    pairs=[(v,old[k])for k,v in new.items()]
    if any(p['jobs'][x['index']]['match']!=p['jobs'][y['index']]['match']for x,y in pairs):
        raise ValueError('mismatched fixture')
    end=p['jobs'][0]['match']['seconds']
    out=dict(finish=compare(pairs,end,10000),limit=end,
               controls=aggregate([items[b['index']] for _,b in pairs]),
               selected=aggregate([items[a['index']] for a,_ in pairs]))
    if out['selected']['waves']:
        sizes=[int(v) for r in new.values() for v in re.findall(
               rf"^TOWN_RESERVE {r['team']} \d+ (\d+) ",log(name,r),re.M)]
        if len(sizes)!=out['selected']['waves']:raise ValueError('wave count')
        out['selected']['largest_wave']=max(sizes)
    common={}
    for tick in (4,8,10,12,15,20,30):
        k=str(tick)
        matched=[(items[a['index']]['checkpoints'][k],items[z['index']]['checkpoints'][k]) for a,z in pairs if all(
                 k in items[m['index']]['checkpoints'] for m in [a,z])]
        if not matched:continue
        means=lambda i:{col:round(mean(sample[i][col] for sample in matched),4)for col in matched[0][0]}
        common[k]=dict(n=len(matched),before=means(1),after=means(0))
    out['common_minute']=common
    if name==NAME:
        maps={m['id']:m for m in p['maps']}
        out['by_terrain']={}
        for role in ('land','water'):
            g=[(a,z) for a,z in pairs if maps[a['map']]['terrain']==role]
            out['by_terrain'][role]=dict(selected=aggregate([items[a['index']]for a,b in g]),
                                         controls=aggregate([items[b['index']]for a,b in g]))
        out['by_style']={k:compare([(a,z)for a,z in pairs if a['style']==k],end) for k in sorted(set(a['style']for a,_ in pairs))}
        out['v020_mirror_streams']=len(set((v['map'],v['command_sha'])for v in old.values() if v['opp']=='v020'))
        out['distinct_streams']=len(set(v['command_sha']for v in rs))
        out['activity']=arena.read(root/'activity.json')['summary']
    if name.startswith(('town_final_','town_staged_')) or name=='town_ward':
        details=[]
        def detail(r):
            x=items[r['index']]
            return dict(status=r['outcome'],seconds=round(r['ticks']/60,2),peak_army=x['peak_army'],peak_aa=x['peak_aa'],
                        peak_ground=x['peak_ground'],peak_defense=x['peak_post'],wave_count=x.get('waves',0),end=x['end'])
        for a,z in pairs:
            details.append(dict(map=a['map'],side=a['side'],seat=a['seat'],opponent=a['opp'],stage=a.get('stage'),
                               before=detail(z),after=detail(a)))
        out['cases']=details
    return out


def ending():
    path=LOCAL/'lava-final'
    _,rs=load_batch('town_staged_late')
    case=next(r for r in rs if r['index']==7)
    if case['outcome']!='timeout' or sha(path/'replays/match.replay')!=case['replay']:
        raise ValueError('wrong case')
    logtext=(path/'native.log').read_text('utf8',errors='replace')
    if "checksums don't match" in logtext or "RWAI_REPLAY_OK" not in logtext:raise ValueError('replay')
    frames=[v for v in arena.read(path/'replay-trace.json') if 216000<=v['tick']<=432000]
    if [v['tick'] for v in frames]!=list(range(216000,432001,600)):raise ValueError('sample clock')
    sides=[v['teams'] for v in frames]
    target=next(k for k in sides[-1][0]['structures'] if k['type']=='airFactory')
    count=Counter(u['type']for _,b in sides for u in b['army_trace']
                  if math.hypot(u['x']-target['x'],u['y']-target['y'])<225)
    return dict(map=case['map'],side=case['side'],sample_seconds=10,samples=len(frames),
             sample_seconds_from_start=[3600,7200],any_visible=sum(b['visible_enemy_units']>0 for _,b in sides),
             final_units=Counter(u['type']for u in sides[-1][1]['army_trace']),
             remaining=Counter(u['type']for u in sides[-1][0]['structures']),
             unchanged=all(a['structures']==sides[-1][0]['structures']for a,_ in sides),
             within_225_of_air_factory=count)


def summarize():
    record,active,hist,verification=checks()
    report=dict(name='town-04',registration=record,inventory=hist,gate=verification)
    report['results']={n:diagnostics(n,active) for n in [NAME,'town_ward','town_pilot']+
                       [s['name']for s in hist['sets'] if s['name'].startswith('town_final_') and s['kind']!='timing_probe']}
    report['selection']={}
    for n in ['town_zones','town_mix','town_civic','town_tutor','town_neighbors','town_district','town_reserve',
                 'town_late_layout','town_late2','town_ward','town_pilot']:
        s=arena.read(ARENA/n/'metrics.json')
        report['selection'][n]={a:aggregate([r for r in s['rows']if r['role']==a])for a in s['groups']}
    report['fresh']={name:arena.read(ARENA/'weights/town_layout1'/name) for name in ['report.json','checks.json']}
    report['port']=arena.read(LOCAL/'client-compare/report.json')
    fog=arena.read(ARENA/'town_fogprobe/report.json')
    if fog['arm']!=active or not all(v['same'] for v in fog['rows']):raise ValueError('fog')
    report['fog']={k:sum(v[k]for v in fog['rows'])for k in
                  ['snapshots','shadow_sites','shadow_buildings','decisions','enemy_dispatches']}
    report['fog']['pair_count']=len(fog['rows'])
    report['cases_timing']={'old_series':'timing_probe','purpose':'not used for AI comparison'}
    report['orders']=arena.read(ARENA/NAME/'orders.json')
    if any(c.get('accepted',0)!=c.get('native_ok',0) for d in report['orders'].values() for c in d.values()):
        raise ValueError('execution receipt mismatch')
    if not all(q['equal'] for q in report['port']):raise ValueError('mobile parity')
    proof=arena.read(ARENA/'town_observations.json')
    # No timestamps of player input, per-unit coordinates, recordings or account names.
    report['demonstrations']={k:{'audits':s['audits'],'commands':s['commands'],'ticks':s['ticks'],'start':s['initial'],
                         'samples':s['samples'],'sides':[{i:v for i,v in q.items() if i!='by_minute'} for q in s['sides']]}
                             for k,s in proof.items()}
    reader=b.ROOT/'.local/ct021-release/rwx/core/src/main/java/com/corrodinggames/rts/gameFramework/ReplayEngine.java'
    report['legacy_read']={n:arena.read(LOCAL/('reader-'+sha(reader)[:14])/n/'test.json') for n in ['big','shore']}
    if not all(d['complete'] and d['mismatched']==0 and d['cap']==1000 for d in report['legacy_read'].values()):
        raise ValueError('Legacy recording check')
    if (ARENA/'town_follow/follow.json').exists():
        revision=arena.read(ARENA/'town_follow.json')
        corrected=arena.read(ARENA/'town_follow/follow.json')
        if corrected['source']!=sha(ARENA/'town_follow/report.json') or corrected['plan']!=sha(ARENA/'town_follow.json'):
            raise ValueError('follow-up sources differ')
        selected=revision['revised']
        # This is the 0.2.1 historical report. Check its own frozen mobile receipt after upgrades.
        receipt=b.ROOT/'reports/tide-v021.json'
        m=arena.read(receipt)['policy'] if receipt.exists() else arena.read(b.ROOT/'android/models/manifest.json')
        if (m['arm']!=selected or m['engine']!=revision['engine'] or m['models']!=revision['models']):
            raise ValueError('wrong staged policy')
        revised_port=arena.read(LOCAL/'client-staged/report.json')
        if not all(v['equal']for v in revised_port):raise ValueError('revised app drift')
        studies={n:diagnostics(n,selected) for n in
               ['town_follow','town_staged_maps','town_staged_late','town_staged_big',
                'town_staged_shore_clock','town_staged_shore5000']}
        revised_fog=arena.read(ARENA/'town_staged_fogprobe/report.json')
        if revised_fog['arm']!=selected or len(revised_fog['rows'])!=8 or not all(v['same'] for v in revised_fog['rows']):
            raise ValueError('wrong fog probe')
        orders=arena.read(ARENA/'town_follow/orders.json')
        if any(c.get('accepted',0)!=c.get('native_ok',0) for d in orders.values() for c in d.values()):
            raise ValueError('revised execution receipt mismatch')
        report['staged']=dict(plan=revision,comparison=corrected,port=revised_port,results=studies,
                              fog=revised_fog,ending=ending(),orders=orders)
    target=b.ROOT/'reports/ct3-town-04.json'
    arena.write(target,report)
    print('Report',target,sha(target))


if __name__=='__main__':summarize()
