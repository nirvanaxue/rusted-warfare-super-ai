"""Collect public numeric evidence from completed local batches, excluding player data."""
from collections import Counter
from .schedule import ARENA,arena,b,sha
from ..fieldstats import load_batch,log,tag
from .data import parse
from ..town.human import LOCAL

def rows(n):
    plan,r=load_batch('town_x_'+n)
    if any(not game['verified']for game in r):raise ValueError(n)
    return plan,r

def report():
    dest=b.ROOT/'.local/ct023-release'
    doc=arena.read(dest/'verified.json')
    assert doc['policy']==arena.read(b.ROOT/'android/models/manifest.json')
    assert sha(dest/'RW1.15-CrimsonTide-v0.2.3.apk')==doc['android_sha256']
    doc['pre_micro']=arena.read(ARENA/'x_rematch_results.json')
    doc['comparison_note']='Independent layouts, income pairing, head-to-head and long continuations precede ArcStep. lastPlus and clock24 use the final build.'
    doc['tests']={}
    for n in ['home','line1','armor','face','level','plus','grid','extendOld','extendNow','clock24','clock25','lastPlus']:
        plan,r=rows(n)
        if n in ('lastPlus','clock24'):assert plan['engine']==doc['policy']['engine']
        doc['tests'][n]=dict(games=len(r),verified=len(r),build=plan['build'],hash=sha(ARENA/('town_x_'+n)/'report.json'))
        if n in ('home','face','level','plus','lastPlus'):
            doc['tests'][n]['outcomes']=Counter(v['outcome']for v in r)
        if n in ('grid','extendOld','extendNow'):
            doc['tests'][n]['continuations']=[dict(start=v['stage'],outcome=v['outcome'],ticks=v['ticks'])for v in r]
    prev=rows('plus')[1];latest=rows('lastPlus')[1]
    assert len(prev)==len(latest)==32
    doc['plus_equal_commands']=sum(tag(u)==tag(v) and u['command_sha']==v['command_sha']for u,v in zip(prev,latest))
    doc['micro']=[]
    for r in rows('clock24')[1]:
        txt=log('town_x_clock24',r)
        lives={}
        for line in txt.splitlines():
            if not line.startswith('X_LIFE '):continue
            _,side,t,*units=line.split()
            for oid in ([201]if side=='0' else [202]):
                lives.setdefault(oid,[]).append(next((int(u.split(':')[2]) for u in units if u.startswith(str(oid)+':')),0))
        tower,mech=lives[201],lives[202]
        doc['micro'].append(dict(pair=r['index']//2,tier=1 if r['stage']<660 else 2,active='seaArcStep' in r['arm'],
            minimum_mech_pct=min(mech),tower_last_pct=tower[-1],first_missing_tower_sec=5*tower.index(0) if 0 in tower else None,
            retreats=txt.count('R_DODGE 1 '),returns=txt.count('R_PEEK 1 '),orders=r['command_sha']))
    doc['contact']=arena.read(ARENA/'x_rematch_accuracy.json')
    doc['fit']=arena.read(ARENA/'weights/clash3/report.json')
    doc['parity']=arena.read(ARENA/'weights/clash3/parity.json')
    doc['phone_java']=arena.read(LOCAL/'client-escort-arc23/report.json')
    doc['reader']=arena.read(dest/'reader.json')
    assert all(x['equal'] for x in doc['phone_java']) and doc['reader']['arc']['identical']
    arena.write(b.ROOT/'reports/tide-v023.json',doc)
    print(doc['android_sha256'],doc['plus_equal_commands'])
    for s in doc['micro']:print(s['tier'],s['active'],s['minimum_mech_pct'],s['tower_last_pct'],s['first_missing_tower_sec'])
if __name__=='__main__':report()
