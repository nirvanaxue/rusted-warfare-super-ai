"""Small adversarial tests for credit assignment, censored matches and grace periods."""
import unittest
from .maritime import trips
from .sea_gate import points,bounds
from .activity import diagnose,dry_spells
from .field_gate import at


class Labels(unittest.TestCase):
    def test_short_observation_is_unknown(self):
        text='SEA_TRIP 25 1 2 570 3\nSEA_NEAR 40 1 2\nSEA_STOP 80 1 2 started\nSEA_GAIN 175 2'
        self.assertIsNone(trips(text,5400)[0][0]['kept'])
        self.assertTrue(trips(text,5725)[0][0]['kept'])
        self.assertFalse(trips(text+'\nSEA_LOST 500 2 325',560)[0][0]['kept'])

    def test_retask_does_not_get_credit(self):
        text=('SEA_TRIP 25 9 2 700 0\nSEA_STOP 300 9 2 retask\n'
              'SEA_TRIP 300 9 3 530 2\nSEA_NEAR 500 9 3\nSEA_STOP 550 9 3 started\nSEA_GAIN 1000 2\nSEA_GAIN 1200 3')
        start,final=trips(text,9000)[0]
        self.assertIsNone(start['complete'])
        self.assertEqual(final['complete'],1200)

    def test_rebuild(self):
        text=('SEA_TRIP 25 8 2 800 2\nSEA_STOP 200 8 2 started\nSEA_GAIN 550 2\nSEA_LOST 950 2 400\n'
              'SEA_TRIP 1000 12 2 800 2\nSEA_STOP 1500 12 2 started\nSEA_GAIN 2650 2')
        rows,_=trips(text,10000)
        self.assertEqual([r['kept'] for r in rows],[False,True])

    def test_late_credit_and_double_dispatch(self):
        text='SEA_TRIP 25 18 3 100 0\nSEA_STOP 50 18 3 started\nSEA_GAIN 8000 3'
        self.assertIsNone(trips(text,16000)[0][0]['complete'])
        with self.assertRaises(ValueError):trips('SEA_TRIP 25 5 3 110 0\nSEA_TRIP 75 5 4 100 1',125)

    def test_cutoff_keeps_clock_and_result_separate(self):
        game=dict(outcome='win',ticks=108001)
        self.assertEqual(at(game,1800),'open')
        self.assertEqual(points(game,1800),.5)
        self.assertEqual(points(game,3600),1)
        game['ticks']=108000
        self.assertEqual(at(game,1800),'win')
        for result,name in [('timeout','open'),('draw','draw')]:
            game['outcome']=result
            self.assertEqual(at(game,1800),name)

    def test_tied_families(self):
        self.assertEqual(bounds([0]*8),[0,0,0])

    def test_consumption_is_not_inactivity(self):
        row=dict(dealt=0,damage=0,hits=0,army=20,moving=0,outward=0,building=0)
        r=[row.copy() for _ in range(24)]
        self.assertEqual(dry_spells((r,r)),(120,120))
        r[11]['moving']=20
        self.assertEqual(dry_spells((r,r)),(120,60))
        r[11]['dealt']=500
        self.assertEqual(dry_spells((r,r)),(60,60))
        self.assertEqual(diagnose({'dealt':500},{'dealt':200}),'fighting')


if __name__=='__main__':unittest.main()
