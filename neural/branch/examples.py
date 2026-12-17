"""Two-sided review examples from held-out AI skirmishes. No private battles."""
import json,shutil,sys
from .series import ROOT,A,arena,sha
def write(model):
    weights=A/'weights'/model
    files=arena.read(weights/'parity.json')
    assert files['inputs'][-1]=='jointReserve' and not files['disagreements']
    reserve=arena.read(ROOT/'jointReserve/table.json')['rows']
    choices=(weights/'check/values.txt').read_text('utf8').splitlines()[-len(reserve):]
    pairs=list(zip(reserve,[int(v.split()[0])for v in choices],strict=True))
    out=ROOT/'examples';out.mkdir(exist_ok=True)
    examples=[]
    # Choose contrasts deliberately. These are illustrations, not average treatment effects.
    for i,(name,num,tick) in enumerate([('重拦接应',12,41850),('前排轮换',4,36450),
                                      ('协同集火',9,39900),('轮换失利',5,49050),('短撤失利',13,51300)],1):
        room=f'room{num:03d}'
        q,idx=next((q,k) for q,k in pairs if q['room']==room and q['age']==tick)
        assert idx>0
        batch='microReserve' if idx<=6 else 'cycleReserve'
        raw=idx if idx<=6 else idx-5
        row=next(r for r in arena.read(ROOT/batch/'plan.json')['rooms'] if r['id']==room)
        src=ROOT/batch/room
        assert sha(src/'fork.tsv')==arena.read(src/'complete.json')['sha']
        actions=next(v[1:]for v in row['scenarios']if v[0]==tick)
        job=arena.read(ROOT/'reserve'/room/'job.json')
        matched=[v.split('\t')for v in (src/'fork.tsv').read_text().splitlines()if v.startswith(str(tick)+'\t')]
        assert matched[0]==matched[-1] and len({v[3]for v in matched})==1
        notes=[]
        for j,who in [(0,'A 原指挥'),(raw,'B '+name)]:
            clip=src/'replays'/f'fork-{tick}-{actions.index(j)+1}.replay'
            name1=f'{i:02d} {name} · {who}.replay'
            dst=out/name1
            if not dst.is_file():shutil.copyfile(clip,dst)
            assert sha(clip)==sha(dst)
            n=next(v for v in matched if int(v[1])==j)
            notes.append(dict(file=name1,ticks=int(n[12]),orders=int(n[6]),losses=json.loads(n[10])[:2],sha=sha(clip)))
        examples.append(dict(title=name,map=job['path'].split('/')[-1],team=job['side']+1,age=tick,
                              state=q['key'],selected=idx,gain=q['targets'][idx],variants=notes))
    arena.write(ROOT/'clips.json',examples)
    for q in examples:print(q['title'],q['map'],q['team'],q['selected'],q['gain'])
if __name__=='__main__':write(sys.argv[1])
