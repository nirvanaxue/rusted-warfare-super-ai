"""Regression tests on prior receipts and synthetic 15-second exchanges."""
import hashlib
import subprocess
import unittest
from .data import parse
from .schedule import ARENA,key,RELEASE21,arena,sha,b
from .gate import inputs
from .worlds import NAMES,FOLDER

class Cases(unittest.TestCase):
    def test_recipes(self):
        self.assertEqual(key('base'),RELEASE21)
        for tag in ('undefined+Column','Judge+Judge','Foo','+Relay','Relay+'):
            with self.assertRaises(ValueError):key(tag)

    def test_loss(self):
        # Unit 10 has 1000/1000 HP; 20 has 500/1000 left. Neither reinforcement nor repairs change the verdict.
        for before,after,out in [('20:1000:50','20:1000:5',[0,450]),
            ('20:1000:50','30:3000:100',[0,500]),('20:1000:50','20:1000:70',None),('20:1000:50','20:1000:43',None)]:
            row='X_DUEL 0 25 '+'0 '*36+'10, 20,'
            obs='\n'.join(['X_LIFE 0 25 10:1000:100','X_LIFE 1 25 '+before,row,
                    'X_LIFE 0 925 10:1000:100 99:2200:100','X_LIFE 1 925 '+after])
            samples=parse(obs,0,True)[-1]
            self.assertEqual(samples[0][2:4]if samples else None,out)
        self.assertFalse(parse(row,0,True)[-1])

    def test_holdout(self):
        records=[]
        for name in NAMES:
            q=arena.read(ARENA/('x_'+name+'.json'))
            for r in q:
                self.assertEqual(sha(FOLDER/r['name']),r['sha'])
                self.assertGreaterEqual(r['base_mines'],2)
            self.assertFalse(set(r['family'] for r in records)&set(r['family']for r in q))
            records+=q
        self.assertEqual(len({d['sha']for d in records}),len(records))
        self.assertFalse(set(d['style']for d in records if d['family']<13000)&
                set(d['style']for d in records if d['family']>=13000))

    def test_confirmation(self):
        q=arena.read(ARENA/'x_protocol_update.json')
        # Reproduce the original schedule from the local release commit. The current
        # runner also supports a separate 1.5x series and cannot stand in for 0.2.2.
        def original(path):
            return subprocess.check_output(['git','show','b6300a2:'+path],cwd=b.ROOT)
        files=inputs()
        files['schedule.py']=hashlib.sha256(original('neural/advance/schedule.py')).hexdigest()
        self.assertEqual(q['files'],files)
        self.assertEqual(q['candidate'],key(q['arm']))
        self.assertEqual(sha(ARENA/'x_update.json'),q['manifest'])
        self.assertEqual(q['matches'],192)
        import json
        package=json.loads(original('android/models/manifest.json'))
        self.assertEqual(package['arm'],q['candidate'])
        self.assertEqual(package['engine'],q['engine'])
        self.assertEqual(package['models'],q['weights'])
        for k,v in q['weights'].items():
            self.assertEqual(hashlib.sha256(original('android/models/'+k+'.bin')).hexdigest(),v)
        self.assertNotIn('seaSpar',package['arm'])

    def test_current(self):
        lock=arena.read(ARENA/'x_rematch_challenge.json')
        package=arena.read(b.ROOT/'android/models/manifest.json')
        if 'moves' in package:
            run='dir25i' if 'seaChannel' in package['arm'] else 'oreNext' if 'seaOreFirst' in package['arm'] else 'confirmNext' if 'seaSteady' in package['arm'] else 'eqNext'
            trial=arena.read(ARENA.parent/'branch'/(run+'.lock.json'))
            self.assertEqual(package['arm'],key(trial['policy']))
            self.assertEqual(package['engine'],trial['engine'])
            self.assertEqual(package['models']['moves'],trial['weights'])
            self.assertEqual(sha(b.ROOT/'android/models/moves.bin'),trial['weights'])
            self.assertEqual(package['moves'],trial['net'])
            self.assertTrue(package['arm'].startswith(key(lock['recipe']+'+ArcStep')+'+'))
            archived=arena.read(ARENA/'build/town_roomX24/build.json')
            self.assertEqual(archived['engine'],arena.read(ARENA/'town_x_clock24/plan.json')['engine'])
        else:
            self.assertEqual(package['arm'],key(lock['recipe']+'+ArcStep'))
            self.assertEqual(package['engine'],arena.read(ARENA/'town_x_clock24/plan.json')['engine'])
        self.assertNotIn('seaSpar',package['arm'])
        self.assertEqual(lock['model'],package['models']['clash'])
        self.assertEqual(lock['engine'],arena.read(ARENA/'town_x_rematch_challenge/plan.json')['engine'])
        compiled=ARENA/'build'/package['build']
        self.assertEqual(b.fingerprint(compiled/'classes'),package['engine'])
        for f in (b.ROOT/'neural/town').glob('*.java'):
            self.assertEqual(sha(f),sha(compiled/'sources'/f.name))
        for k,v in package['models'].items():
            self.assertEqual(sha(b.ROOT/'android/models'/(k+'.bin')),v)
        report=arena.read(ARENA/'weights/clash3/report.json')
        families=report['family']
        fresh={r['family'] for r in arena.read(ARENA/'x_rematch.json')}
        for split,ids in families.items():
            self.assertFalse(set(ids)&fresh)
            self.assertFalse(set(ids)&set(f for k,values in families.items() if k!=split for f in values))
        self.assertEqual(report['model'],lock['model'])
        self.assertEqual(report['model'],arena.read(ARENA/'weights/clash3/parity.json')['weights'])
        self.assertEqual(lock['rules'],sha(ARENA/'x_rematch_rules.json'))

    def test_turret(self):
        from ..fieldstats import load_batch,log
        _,rows=load_batch('town_x_clock24')
        self.assertEqual(len(rows),12)
        for a,b1 in zip(rows[::2],rows[1::2]):
            self.assertTrue(a['verified'] and b1['verified'])
            self.assertEqual(a['stage'],b1['stage'])
            trace=log('town_x_clock24',b1)
            if a['stage']>=660:
                self.assertEqual(a['command_sha'],b1['command_sha'])
                self.assertNotIn('R_DODGE ',trace)
            else:
                self.assertIn('R_PEEK ',trace)
                self.assertIn('R_DODGE ',trace)

    def test_labels(self):
        doc=arena.read(ARENA/'weights/clash2/report.json')
        split=doc['family']
        for k in ['train','valid','test']:
            self.assertTrue(split[k])
            self.assertFalse(set(split[k]).intersection(q for i,s in split.items() if i!=k for q in s))
            self.assertGreater(doc['learned'][k]['accuracy'],doc['simple'][k]['compatible']['accuracy'])
        self.assertEqual(doc['model'],sha(ARENA/'weights/clash2/clash.bin'))
if __name__=='__main__':unittest.main()
