"""Produce an aggregate report only. No user, timestamped replay data, launch paths, or raw samples."""
from __future__ import annotations
from collections import Counter,defaultdict
import argparse,json,re
from pathlib import Path
from .audit import audit_all
from .metrics import run,summary,label
from .data import parse
from ..fieldstats import load_batch,log,tag
from ..field import ARENA,arena,b,sha,RELEASE21
from ..town.human import LOCAL
from .android_test import DIR

def reduce_record(v):
    out={}
    for k in ['protocol','source','registration','strength','by_style']:out[k]=v[k]
    out['results']={}
    for k,m in v['results'].items():
        out['results'][k]={z:a for z,a in m.items()if z!='checkpoints'}
        out['results'][k]['checkpoints']={z:a for z,a in m['checkpoints'].items() if z in ['10','12','15','20','30']}
    return out

def points(name,expected=None):
    n='town_x_'+name
    p,r=load_batch(n)
    if expected:
        if p['engine']!=expected['engine'] or not all(q['arm'] in [expected['arm'],RELEASE21] for q in r):
            raise ValueError('wrong release '+n)
        if any(p['models'].get(k)!=v for k,v in expected['models'].items()):raise ValueError('model mismatch')
    result=[]
    for v in sorted(r,key=lambda q:q['index']):
        if not v['verified']:raise ValueError(n)
        txt=log(n,v)
        side=v['team']
        offset=v.get('stage',0)
        own,types,_=parse(txt,side)
        opp,_,_=parse(txt,v['seat'] if side==0 else 0)
        down=next((round((tick-25)/60) for tick,row in opp.items()if row['hq']==0),None)
        waves=[int(s.split()[3]) for s in txt.splitlines() if s.startswith(f'X_ARC {side} ')]
        depth=[int(s.split()[4])for s in txt.splitlines()if s.startswith(f'X_DEPTH {side} ')]
        if not own:raise ValueError(n)
        peak=lambda k:max(z[k]for z in own.values())
        result.append(dict(map=v['map'],slot=side+1,stage=offset,arm=label(v['arm']),status=v['outcome'],duration=round(v['ticks']/60,2),
              enemy_hq_missing=down,peak_value=peak('value'),peak_strike=peak('strike'),peak_army=peak('army'),
              peak_armed_missiles=peak('armed_missiles'),peak_engaging=peak('engaging'),peak_production=peak('income'),
              waves=len(waves),max_wave=max(waves or [0]),depth_checks=len(depth),depth_in_range=sum(t>0 for t in depth),
              sweeps=txt.count('X_SWEEP '),end_own=own[max(own)],end_opp=opp[max(opp)]))
    return result

def report():
    sets,count=audit_all(True)
    prior=arena.read(ARENA/'town_x_final/evaluation.json')
    equal=arena.read(ARENA/'town_x_equal/evaluation.json')
    updated=arena.read(ARENA/'town_x_update/evaluation.json')
    pack=arena.read(b.ROOT/'android/models/manifest.json')
    if updated['protocol']['engine']!=pack['engine'] or updated['protocol']['candidate']!=pack['arm']:
        raise ValueError('wrong final policy')
    for q in [prior,equal,updated]:
        name=q['protocol']['name']
        if q['source']!=sha(ARENA/('town_x_'+name)/'report.json') or q['registration']!=sha(ARENA/('x_protocol_'+name+'.json')):
            raise ValueError('unlocked report')
    rows={n:points(n,pack)for n in ['shore','island','late']}
    rows['pre_revision_late']=points('duration')
    rows['extended_pre_revision']=points('extra')
    rows['test_after_50']=points('relief')
    rows['diagnostic_hold']=points('probeHold')
    rows['diagnostic_escort']=points('probeEscort')
    rows['diagnostic_sweep']=points('probeSweep')
    prev=[dict(map=q['map'],seat=q['seat'],side=q['side'],status=q['outcome'],seconds=round(q['ticks']/60,2))
          for q in load_batch('town_x_replay')[1] if q['arm']==RELEASE21]
    rows['original_late']=prev
    ordinary=arena.read(ARENA/'town_x_normal/fieldmetrics.json')
    if ordinary['report']!=sha(ARENA/'town_x_normal/report.json'):raise ValueError('normal')
    rows['room_one']=dict(groups=ordinary['groups'],contrasts=ordinary['contrasts'])
    fog=arena.read(ARENA/'escort_release_probe/report.json')
    if fog['arm']!=pack['arm'] or len(fog['rows'])!=8 or not all(q['same']for q in fog['rows']):
        raise ValueError('hidden opponent probe')
    model=ARENA/'weights/clash2'
    parity=arena.read(model/'parity.json')
    if parity['weights']!=pack['models']['clash']:raise ValueError('bad network')
    docs=dict(release=pack,inventory=dict(sets=sets,counts=count),
        training=arena.read(model/'report.json'),parity=parity,fog=fog,
        initial=reduce_record(prior),income_one_initial=reduce_record(equal),confirmation=reduce_record(updated),reviews=rows)
    path=b.ROOT/'reports/ct3-contact.json'
    arena.write(path,docs)
    mobile=arena.read(DIR/'validated.json')
    if mobile['policy']!=pack or mobile['android_sha256']!=sha(DIR/'RW1.15-CrimsonTide-v0.2.2.apk'):
        raise ValueError('apk')
    if arena.read(LOCAL/'client-escort-single/policy.json')['engine']!=pack['engine']:raise ValueError('motion')
    proof=arena.read(LOCAL/'client-escort-single/report.json')
    if len(proof)!=3 or not all(q['equal']for q in proof):raise ValueError('parity')
    mobile.update(analysis=dict(report=path.name,digest=sha(path),counts=count,gate=updated['strength'],
         overall=updated['results']['all']['times']),desktop_port=proof,
         emulator=dict(api=33,abi='x86_64',prior_version_code=20101,arm_device_tested=False,
                 modes=arena.read(DIR/'modes.json'),renamed=arena.read(DIR/'reader.json'),
                 incomplete_desktop_classpath=arena.read(DIR/'pre-menu/reader.json')))
    if not all(v['identical']for v in mobile['emulator']['renamed'].values()):raise ValueError('mobile playback drift')
    dest=b.ROOT/'reports/tide-v022.json'
    arena.write(dest,mobile)
    for file in (path,dest):
        text=file.read_text('utf8')
        if any(s in text for s in ('private_town','CT_III_','E:/','C:/','D:/','.replay','dpapi')) or re.search(r'20\d{6}_\d{6}|[A-Za-z]:[\\/]+Users[\\/]',text):
            raise ValueError('private content')
    print('Published aggregates ready',sha(path),sha(dest))

if __name__=='__main__':report()
