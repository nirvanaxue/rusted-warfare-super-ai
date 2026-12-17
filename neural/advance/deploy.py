"""Stage a known policy recipe from the training workbench. The package never includes replay or fitting data."""
from __future__ import annotations
import argparse,shutil,json
from pathlib import Path
from ..field import b,arena,ARENA,sha,RELEASE21
from .schedule import SOURCE,key

def stage(version,recipe,network,moves=None):
    m=arena.read(SOURCE)
    arm=key(recipe)
    if not arm.startswith(RELEASE21+'+seaRelay') or 'seaJudge' not in arm:raise ValueError('bad recipe')
    build='town_roomX'+version
    folder=ARENA/'build'/build
    compiled=arena.read(folder/'build.json')
    if compiled['engine']!=b.fingerprint(folder/'classes'):raise ValueError('changed build')
    for f in (b.ROOT/'neural/town').glob('*.java'):
        if sha(f)!=sha(folder/'sources'/f.name):raise ValueError('source mismatch '+f.name)
    weights=ARENA/'weights'
    checkpoint=weights/network
    cert=arena.read(checkpoint/'parity.json')
    weight=checkpoint/'clash.bin'
    if sha(weight)!=cert['weights'] or max(cert['java_error'],cert['onnx_error'])>1e-5:raise ValueError('unverified model')
    models={**m['models'],'clash':sha(weight)}
    paths={**m['files'],'clash':network+'/clash.bin'}
    if bool(set(arm.split('+')) & {'seaManeuver','seaFrontline','seaMeasured','seaTeamplay'})!=bool(moves):
        raise ValueError('need the matching tactical network')
    if moves:
        test=arena.read(weights/moves/'parity.json')
        digest=sha(weights/moves/'moves.bin')
        if test['weights']!=digest or test['disagreements'] or max(test['java'],test['onnx'])>1e-5:
            raise ValueError('invalid tactical predictions')
        for cls in ('MoveNet','Engagement'):
            if sha(folder/'sources'/(cls+'.java'))!=sha(ARENA/'build'/('town_roomX'+test['build'])/'sources'/(cls+'.java')):
                raise ValueError('model implementation differs from parity test')
        models['moves']=digest
        paths['moves']=moves+'/moves.bin'
    dst=b.ROOT/'android/models'
    previous=arena.read(dst/'manifest.json')['models']
    for k,d in models.items():
        src=weights/paths[k]
        if sha(src)!=d:raise ValueError('changed model')
        target=dst/(k+'.bin')
        if k in ('clash','moves') and (not target.exists() or sha(target)!=d):
            if target.exists() and sha(target)!=previous.get(k):raise ValueError('unregistered local model')
            temp=target.with_suffix('.bin.new')
            shutil.copyfile(src,temp)
            if sha(temp)!=d:raise ValueError('copy mismatch')
            temp.replace(target)
        if sha(target)!=d:raise ValueError('different model '+k)
    if set(v.stem for v in dst.glob('*.bin'))!=set(models):raise ValueError('unexpected models')
    result=dict(arm=arm,models=models,build=build,engine=compiled['engine'])
    if moves:result['moves']=moves
    (dst/'manifest.json').write_text(json.dumps(result,indent=2)+'\n','utf8',newline='\n')
    print('Candidate packaged for local checks',build,recipe,network)
    return result

if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('version');a.add_argument('recipe');a.add_argument('--network',default='clash2')
    a.add_argument('--moves')
    args=a.parse_args();stage(args.version,args.recipe,args.network,args.moves)
