"""Join two maneuver libraries only when observed state, unmodified playthrough
and all the original units in the local trade match exactly."""
from collections import Counter
from .series import ROOT,arena,sha,put
from .table import table,make
import sys

def controls(batch,room):
    groups={}
    for line in (ROOT/batch/room/'fork.tsv').read_text().splitlines():
        row=line.split('\t')
        if len(row)==13 and row[1]=='0':groups[int(row[0])]=row
    return groups
def join(task):
    left,right='micro'+task,'cycle'+task
    out=ROOT/('joint'+task)
    if not (ROOT/right/'table.json').exists():make(right)
    if not (ROOT/left/'table.json').exists():make(left)
    one={q['key']:q for q in table(left)[0]}
    merged=[];reasons=Counter();record={}
    for q in table(right)[0]:
        p=one.get(q['key'])
        if p is None:reasons['not_paired']+=1;continue
        if any(p[k]!=q[k] for k in ['room','age','family','split','x','mask','scale']):raise ValueError('state conflict')
        room=q['room']
        if room not in record:record[room]=(controls(left,room),controls(right,room))
        u,v=record[room]
        if u[q['age']]!=v[q['age']]:reasons['repeat']+=1;continue
        if p['targets'][1]!=q['targets'][1]:reasons['focus']+=1;continue
        # Shared focus plus five more options, with different durations and per-unit routes.
        y=p['targets']+q['targets'][2:]
        if len(y)!=12:raise ValueError('actions')
        mask=q['mask']|((q['mask']&124)<<5)
        merged.append(dict(q,targets=y,mask=mask))
    out.mkdir(exist_ok=True)
    source={n:sha(ROOT/n/'done.json')for n in (left,right)}
    put(out/'done.json',dict(inputs=source,retained=len(merged),rejected=dict(reasons)))
    item=dict(rows=merged,source=sha(out/'done.json'))
    arena.write(out/'table.json',item)
    print(task,len(merged),reasons,flush=True)
if __name__=='__main__':
    for name in sys.argv[1:]:join(name)
