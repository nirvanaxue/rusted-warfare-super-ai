"""Stage only the frozen inference weights. No demonstration data or optimization state."""
from pathlib import Path
import argparse
import json
import shutil
from .gate import PROTOCOL
from ..field import b,sha,arena,ARENA

def stage():
    earlier=arena.read(PROTOCOL)
    follow=arena.read(ARENA/'town_follow.json')
    if follow['earlier']!=sha(PROTOCOL):raise ValueError('Wrong parent')
    q=dict(follow,candidate=follow['revised'])
    root=b.ROOT/'android/models'
    if q['build']!='town_room5' or q['engine']!=b.fingerprint(ARENA/'build/town_room5/classes'):
        raise ValueError('Build changed')
    old=arena.read(ARENA/'sea_local_candidate.json')
    if q['candidate']!=earlier['candidate']+'+seaStaged' or not q['candidate'].startswith(old['arm']):
        raise ValueError('Unknown choice')
    for k,v in q['files'].items():
        path=ARENA/'weights'/v
        target=root/(k+'.bin')
        if sha(path)!=q['models'][k]:raise ValueError('Model mismatch')
        if k!='urban' and not (target.is_file() and sha(target)==sha(path)):
            raise ValueError('Expected the CT3 base networks')
        if k=='urban':
            if target.exists() and sha(target)!=sha(path):raise ValueError('Different layout model present')
            if not target.exists():shutil.copyfile(path,target)
    if set(k.stem for k in root.glob('*.bin'))!=set(q['files']):raise ValueError('Unexpected files')
    record=dict(arm=q['candidate'],models=q['models'],build=q['build'],engine=q['engine'])
    (root/'manifest.json').write_text(json.dumps(record,indent=2)+'\n',encoding='utf8',newline='\n')
    print('Staged inference',record['arm'],list(q['files']))


if __name__=='__main__':stage()
