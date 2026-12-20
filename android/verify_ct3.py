"""Check the signed release against deployment weights and the previous signing certificate."""
from pathlib import Path
import argparse
import hashlib
import json
import re
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
CERT = 'f20610f1ff99ce1f703d5658931ba815598b16adfe6fa3eb4a00a706203639c3'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(*args):
    proc = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=True)
    return proc.stdout.decode('utf8', 'replace')


def inspect(apk, tools, resources=None):
    models = json.loads((HERE/'models/manifest.json').read_text('utf8'))
    with zipfile.ZipFile(apk) as archive:
        entries = archive.namelist()
        if len(set(entries)) != len(entries) or archive.testzip():
            raise ValueError('Duplicate or corrupt archive entries')
        if any(k.lower().endswith(('.replay','.replay.part','.dpapi','.p12','.jks','.pt','.rwsave','.keystore')) for k in entries):
            raise ValueError('Unexpected private artefact')
        wanted={'look0','net0','seaM0'}
        if 'seaTutor' in models['arm']:wanted.add('urban')
        if 'seaJudge' in models['arm']:wanted.add('clash')
        if set(models['arm'].split('+')) & {'seaManeuver','seaFrontline','seaMeasured','seaTeamplay'}:wanted.add('moves')
        wanted.update(('intent','roles','micro','adapt','budget','step','duel','push'))
        if models.get('choice')!=739:raise ValueError('Wrong mobile strategy')
        if set(models['models']) != wanted:
            raise ValueError('Missing neural components')
        if {k for k in entries if k.startswith('ct3/')} != {f'ct3/{key}.bin' for key in models['models']}:
            raise ValueError('Model set mismatch')
        for key, digest in models['models'].items():
            expected = (HERE/'models'/(key+'.bin')).read_bytes()
            if sha(expected) != digest or archive.read('ct3/'+key+'.bin') != expected:
                raise ValueError('Wrong model '+key)
        dex = [archive.read(n) for n in entries if re.fullmatch(r'classes\d*\.dex', n)]
        if 'moves' in wanted and not any(b'CT3_MOVES_READY' in item for item in dex):
            raise ValueError('missing tactical inference')
        for tag in ('CT3_ROLE_READY','CT_III_100_027_','CT_III_150_027_','CT3_CONTACT','CT3_CROSS_READY','CT3_DECISION','CT_III_100_','CT_III_150_',models['arm'],*models['models'].values()):
            if not any(tag.encode() in data for data in dex):
                raise ValueError('Missing executable marker '+tag)
        count = None
        if resources is not None:
            assets = json.loads(resources.read_bytes())
            if not assets or not all(sha(archive.read(k))==v['sha256'] for k,v in assets.items()):
                raise ValueError('Source assets changed')
            count = len(assets)
    run(tools/'zipalign.exe','-c','-P','16','4',apk)
    check = run('java','-jar',tools/'lib/apksigner.jar','verify','--verbose','--print-certs',apk)
    if ('Verified using v3 scheme (APK Signature Scheme v3): true' not in check or
        re.findall(r'Signer #\d+ certificate SHA-256 digest: (\w+)',check) != [CERT]):
        raise ValueError('Signer or v3 signature mismatch')
    badging = run(tools/'aapt2.exe','dump','badging',apk)
    if "package: name='io.github.rwx.crimson' versionCode='20701' versionName='1.15-CT-0.2.7'" not in badging:
        raise ValueError('Wrong package or version')
    if "minSdkVersion:'28'" not in badging:
        raise ValueError('Wrong minimum API')
    abis = re.findall(r"'([^']+)'",next(x for x in badging.splitlines() if x.startswith('native-code:')))
    if set(abis) != {'arm64-v8a','armeabi-v7a','x86_64'}:raise ValueError('Unexpected ABI set')
    return dict(version='0.2.7',package='io.github.rwx.crimson',version_code=20701,android_sha256=sha(apk.read_bytes()),
                size=apk.stat().st_size, min_api=28, abi=abis, certificate_sha256=CERT, signature_v3=True,
                zipalign_16k=True, source_assets=count, policy=models)


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('apk',type=Path)
    parser.add_argument('tools',type=Path)
    parser.add_argument('--resources',type=Path)
    parser.add_argument('--write',type=Path)
    args=parser.parse_args()
    result=inspect(args.apk,args.tools,args.resources)
    payload=json.dumps(result,indent=2,ensure_ascii=False)+'\n'
    if args.write:args.write.write_text(payload,'utf8',newline='\n')
    print(payload)
