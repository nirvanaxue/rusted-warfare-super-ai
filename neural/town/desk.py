"""Render a private, offline analysis of human recordings and matched AI trials."""
from __future__ import annotations
import json
import argparse
from pathlib import Path
from collections import Counter
import base64,struct,gzip,zlib
from xml.etree import ElementTree as ET
import map_preview_audit as mp
from .human import kind,xy,center,snapshot,ready,LOCAL
from ..field import b,ARENA,arena,sha


def terrain(idx):
    src=mp.ASSETS/'maps/skirmish'/b.MAPS[idx]
    xml=ET.parse(src).getroot()
    w,h=[int(xml.get(k)) for k in ['width','height']]
    water=set()
    rocks=set()
    mines=set()
    for sheet in xml.findall('tileset'):
        z=int(sheet.get('firstgid'))
        ts=mp.tileset(sheet.get('source')) if sheet.get('source')else sheet
        for unit in ts.findall('tile'):
            gid=z+int(unit.get('id'))
            props={k.get('name') for k in unit.findall('properties/property')}
            if 'water'in props:water.add(gid)
            if props & {'cliff','large-cliff','large-rock','small-rock'}:rocks.add(gid)
            if mp.marker(unit)=='mines':mines.add(gid)
    bg=['0']*(w*h)
    spots=[]
    for layer in xml.findall('layer'):
        d=layer.find('data')
        raw=base64.b64decode(d.text)
        raw={'gzip':gzip.decompress,'zlib':zlib.decompress,None:bytes}[d.get('compression')](raw)
        for i,(v,) in enumerate(struct.iter_unpack('<I',raw)):
            v&=0x1fffffff
            if v in water:bg[i]='1'
            if v in rocks:bg[i]='2'
            if v in mines:spots.append([i%w*20+10,i//w*20+10])
    return dict(w=w,h=h,bg=''.join(bg),ores=spots)


def role(unit):
    if unit=='commandCenter':return 0
    if unit.startswith('extractor'):return 1
    k=kind(unit)
    if k in (0,1,2,3):return k+2
    if k in (4,5,6):return k+2
    if unit=='seaFactory':return 9
    return 10


def compress(rows,idx,label,candidate=False):
    frames=[]
    dictionary=[]
    def token(unit):
        if unit not in dictionary:dictionary.append(unit)
        return dictionary.index(unit)
    for r in rows:
        sides=[]
        for q in r['teams']:
            structures=[[round(u['x']),round(u['y']),role(u['type']),token(u['type']),round(u['progress']*100)]
                         for u in q['structures']]
            active=[[round(u['x']),round(u['y']),token(u['type'])]for u in q['army_trace']]
            done=Counter(role(u['type']) for u in ready(q))
            counters=[len(active),int(q['credits']),sum(done[j] for j in (6,7,8)),done[6],done[2],
                      sum(done[j] for j in (3,4,5,9)),done[1],len(q['worker_trace'])]
            sides.append(dict(b=structures,a=active,k=counters,
                         mix=[[token(t),n] for t,n in Counter(u['type'] for u in q['army_trace']).most_common(5)]))
        frames.append(dict(t=round(r['tick']/60),q=sides))
    return dict(terrain=terrain(idx),frames=frames,units=dictionary,home=[center(s)for s in rows[0]['teams']],
                label=label,candidate=candidate)


def main(extra):
    games=[compress(snapshot('shore'),23,'Shore to Shore · 稳守与反攻'),
           compress(snapshot('big'),1,'Big Island · 前压与补兵')]
    shots=[]
    if extra:
        info=arena.read(LOCAL/'trials.json')
        for job in info:
            f=LOCAL/job['file']
            if sha(f)!=job['sha']:raise ValueError('changed example')
            v=arena.read(f)
            if job['side']==0:
                for r in v:r['teams'].reverse()
            entry=compress(v,job['map'],job['caption'],True)
            entry['outcome']=job['result']
            entry['labels']=job.get('labels',['0.2.0','0.2.1'])
            games.append(entry)
        photos=[('replaystat','玩家稳守 · 37 分 00 秒','原始回放。沿海的地面塔、防空与激光防御分层排列，后方是实验工厂。'),
                ('replayred','0.2.0 基地 · 41 分 02 秒','同一场原始回放。机场与制造仪分散到了海边，核心区防御不足。'),
                ('newBaseLate','首轮候选 · 27 分 07 秒','换边复测第 1 出生位。靠海一侧预留防御带，部分制造仪已在后方排成两行。'),
                ('newFactory','首轮候选 · 32 分 41 秒','同一场复测，镜头转到基地下方。空军工厂分组，部分机群正在集结。')]
        for caption,label,note in photos:
            f=b.ROOT/'.local/ct021-release'/(caption+'.png')
            if f.is_file():shots.append((label,note,base64.b64encode(f.read_bytes()).decode('ascii')))
    source=Path(__file__).with_name('desk.html').read_text('utf8')
    bundle=json.dumps(games,separators=(',',':'),ensure_ascii=False).replace('</','<\\/')
    out=LOCAL/'Crimson-III-review.html'
    out.write_text(source.replace('/*ROWS*/',bundle).replace('/*GALLERY*/',json.dumps(shots,ensure_ascii=False)),'utf8',newline='\n')
    print(len(games),out.stat().st_size,sha(out))


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--trials',action='store_true')
    main(p.parse_args().trials)
