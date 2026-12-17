"""Render the standalone Chinese review from checked numeric records."""
from .series import ROOT,arena,b
from pathlib import Path
import json
def render(data,out):
    tables={
        'confirmNext':('修正后复测','修正版','另选 24 张布局，两个对手，各换边一次。陆图开局约 5 分半不让局部模型打断原指挥。'),
        'eqNext':('第一轮主测','初版','32 张布局，两个对手，换边对照。陆图有退步，这一候选未被采用。'),
        'extraNext':('第一轮补测','初版','20 张独立布局，一个对手，换边对照。同一初版在此处表现较好，不能抵消主测的失利。')}
    view=dict(sets={},micro=data['action_test']['report']['policy'],end=[])
    for name,(title,label,note) in tables.items():
        record=next(iter(data['field'][name]['scores'].values()))
        view['sets'][name]=dict(name=title,new=label,note=note,data={
            k:dict(times=record[k]['times'],force=record[k]['force'])for k in ('all','land','water')})
    previous={r['start']:r for r in data['regressions']['shorePrior']['rows']}
    for t in data['regressions']['revShore']['rows']:
        old=previous[t['start']]
        if t['outcome']!='win' or old['outcome']!='win':raise ValueError('check undecided positions')
        view['end'].append((t['start']//60,old['tick']/60,t['tick']/60,t['till_end']))
    html=Path(__file__).with_name('board.html').read_text('utf8')
    payload=json.dumps(view,ensure_ascii=False,separators=(',',':')).replace('</','<\\/')
    out.write_text(html.replace('__DATA__',payload),'utf8',newline='\n')
if __name__=='__main__':
    render(arena.read(b.ROOT/'reports/tide-v024.json'),b.ROOT/'reports/ct3-branch.html')
