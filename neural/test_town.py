"""Fast checks for selection data, cohort comparisons and horizon accounting."""
import unittest
from collections import Counter
from .field import RELEASE20,arena,ARENA,sha
from .town.worlds import MANIFEST,FOLDER
from .town.score import compare,summary
from .town.gate import OPTIONS
from .town.human import kind
from .tidework.worlds import MANIFEST as PRIOR


class Planning(unittest.TestCase):
    def test_groups(self):
        self.assertEqual([kind(q) for q in ('airFactory','landFactory','experimentalLandFactory','mechFactoryT2',
              'c_turret_t1_lightning','c_antiAirTurretT3','repairbay','fabricatorT2','heavyTank')],[1,2,3,2,5,4,6,0,-1])

    def test_disjoint(self):
        maps=arena.read(MANIFEST)
        self.assertEqual(Counter(q['split'] for q in maps),Counter(district=64,town_pilot=16))
        self.assertEqual(len(set(q['sha']for q in maps)),80)
        self.assertFalse(set(q['sha']for q in maps)&set(q['sha']for q in arena.read(PRIOR)))
        self.assertFalse(set(q['family']for q in maps if q['split']=='district')&
                         set(q['family']for q in maps if q['split']=='town_pilot'))
        for m in maps:
            self.assertEqual(sha(FOLDER/m['name']),m['sha'])
            self.assertGreater(m['base_mines'],0)
        fresh=[m for m in maps if m['split']=='district']
        self.assertEqual(Counter(r['terrain'] for r in fresh),Counter(water=32,land=32))
        for k in set(m['family']for m in fresh):self.assertEqual(sorted(q['seat']for q in fresh if q['family']==k),[1,3])

    def test_timeline(self):
        def game(x,t=500,z=0):
            return dict(side=z,seat=3,opp='v020',outcome=x,ticks=t*60,map=1234,family=6,seed=13,command_sha=x)
        pair=[(game('win',1875),game('loss',1655))]
        self.assertEqual(compare(pair,1800)['new']['open'],1)
        self.assertEqual(compare(pair,1800)['delta'][0],.5)
        self.assertEqual(compare(pair,3600)['delta'][0],1)
        self.assertEqual(compare([(game('timeout'),game('draw'))],3600)['cases']['same'],1)
        with self.assertRaises(ValueError):compare([(game('loss'),game('loss',z=1))],3600)

    def test_only_real_time_choices(self):
        for arm in OPTIONS:
            self.assertTrue(arm.startswith(RELEASE20))
            self.assertNotIn('seaSpar',arm)
            self.assertNotIn('Student',arm)
            self.assertNotIn('ppo',arm)


if __name__=='__main__':unittest.main()
