"""Regression tests on prior receipts and synthetic 15-second exchanges."""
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
        self.assertEqual(q['files'],inputs())
        self.assertEqual(q['candidate'],key(q['arm']))
        self.assertEqual(sha(ARENA/'x_update.json'),q['manifest'])
        self.assertEqual(q['matches'],192)
        package=arena.read(b.ROOT/'android/models/manifest.json')
        self.assertEqual(package['arm'],q['candidate'])
        self.assertEqual(package['engine'],q['engine'])
        self.assertEqual(package['models'],q['weights'])
        for k,v in q['weights'].items():
            self.assertEqual(sha(b.ROOT/'android/models'/(k+'.bin')),v)
        self.assertNotIn('seaSpar',package['arm'])

    def test_labels(self):
        doc=arena.read(ARENA/'weights/clash2/report.json')
        split=doc['family']
        for k in ['train','valid','test']:
            self.assertTrue(split[k])
            self.assertFalse(set(split[k]).intersection(q for i,s in split.items() if i!=k for q in s))
            self.assertGreater(doc['learned'][k]['accuracy'],doc['simple'][k]['compatible']['accuracy'])
        self.assertEqual(doc['model'],sha(ARENA/'weights/clash2/clash.bin'))
if __name__=='__main__':unittest.main()
