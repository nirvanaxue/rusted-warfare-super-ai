"""Pure contract tests plus optional checks of the archived local rounds. Does not start games."""
import unittest
from pathlib import Path
from .activity import diagnose,dry_spells,missed
from .field import ARENA,sha,arena
from .field_gate import at,LOCK,MANIFEST
from .fieldstats import load_batch,log,frames,orders,events


def stats(**updates):
    d=dict(dealt=0,taken=0,combat_samples=0,outward_samples=0,moving=0,construction=0,assets=0)
    d.update(updates)
    return d


class Boundaries(unittest.TestCase):
    def test_extended_game(self):
        r=dict(outcome='win',ticks=60*1899)
        self.assertEqual(at(r,900),'open')
        self.assertEqual(at(r,1800),'open')
        self.assertEqual(at(r,3600),'win')
        self.assertEqual(at(dict(outcome='timeout',ticks=60*3600),3600),'open')
        self.assertEqual(at(dict(outcome='loss',ticks=60*1800),1800),'loss')

    def test_progress_vs_stalemate(self):
        self.assertEqual(diagnose(stats(),stats()),'quiet')
        self.assertEqual(diagnose(stats(),stats(dealt=300)),'fighting')
        self.assertEqual(diagnose(stats(combat_samples=1),stats()),'sporadic')
        self.assertEqual(diagnose(stats(outward_samples=3),stats()),'advancing')
        self.assertEqual(diagnose(stats(),stats(moving=.2)),'maneuver')
        self.assertEqual(diagnose(stats(construction=5),stats()),'developing')
        self.assertEqual(diagnose({},stats()),'unobserved')

    def test_mobile_reserve(self):
        q=dict(strike=5,towers=3,dealt=0,damage=0,outward=0,remote=1,army=8)
        series=[dict(q,tick=25+300*i) for i in range(20)]
        self.assertEqual(len(missed(series)),1)
        self.assertEqual(missed([dict(r,outward=3) for r in series]),[])
        self.assertEqual(missed([dict(r,strike=0) for r in series]),[])

    def test_no_battle_is_not_no_movement(self):
        f=dict(army=4,moving=3,damage=0,dealt=0,hits=0,outward=0,building=0)
        moving=[f]*24
        self.assertEqual(dry_spells([moving,moving]),(120,0))
        still=[dict(f,moving=0)]*24
        self.assertEqual(dry_spells([still,still]),(120,120))

    def test_original_layout_split(self):
        layouts=arena.read(MANIFEST)
        pilot={x['family'] for x in layouts if x['split']=='pilot'}
        final={x['family'] for x in layouts if x['split']=='external'}
        self.assertEqual(len(final),24)
        self.assertFalse(pilot & final)
        self.assertEqual(len(set(x['sha'] for x in layouts)),60)
        for family in final:
            self.assertEqual(sorted(x['seat'] for x in layouts if x['family']==family),[1,3])


@unittest.skipUnless((ARENA/'long_base/report.json').exists(),'Local evidence unavailable')
class LocalEvidence(unittest.TestCase):
    def test_native_order_coverage(self):
        a=arena.read(ARENA/'foundation/alignment.json')
        self.assertEqual(a['raw'],a['opening']+a['post_open'])
        self.assertEqual(sum(a['by_time'].values()),a['post_open'])
        self.assertEqual(sum(int(k)*v for k,v in a['orders_per_window'].items()),a['post_open'])
        self.assertEqual(sum(q[1] for q in a['by_type'].values()),a['post_open'])

    def test_commit_timing(self):
        name='long_base'
        j,rows=load_batch(name)
        total=0
        for row in rows:
            text=log(name,row)
            o=frames(text)
            self.assertTrue(all(frame==25+i*150 for i,(frame,*_) in enumerate(o)))
            for tick,k,actor,accepted in events(text):
                self.assertEqual((tick-50)%150,0)
                self.assertLess(tick,row['ticks']+1)
                total+=int(accepted)
        self.assertGreater(total,0)
        receipts=arena.read(ARENA/name/'orders.json')
        self.assertEqual(sum(k.get('native_ok',0) for v in receipts.values() for k in v.values()),total)

    def test_recovered_prefix(self):
        prior=arena.read(ARENA/'long_base/activity.json')['rows']
        self.assertEqual(len(prior),48)
        self.assertTrue(all(z['prefix'] for z in prior))

    def test_frozen_weights(self):
        spec=arena.read(LOCK)
        self.assertEqual(sha(MANIFEST),spec['manifest'])
        self.assertEqual(sha(ARENA/'weights/projects0/actor.bin'),spec['models']['net0'])
        self.assertEqual(sha(ARENA/'weights/look0/forecast.bin'),spec['models']['look0'])
        self.assertEqual(spec['primary'],1800)
        self.assertEqual(spec['deadline'],3600)

    def test_two_repetitions_stop(self):
        cases=arena.read(ARENA/'long_cases.json')
        self.assertTrue(all(e['blocked']==1 and e['completed']==2 and e['prefix'] for e in cases['guarded_late']))

    def test_replay_cap_recovery(self):
        from .recheck import accepted
        recovered=[]
        for name in ('idle_watch','idle_fix'):
            for row in load_batch(name)[1]:
                if not row['verified']:
                    self.assertTrue(accepted(name,row))
                    recovered.append(row['replay'])
        self.assertEqual(len(recovered),14)
        ref=load_batch('idle_watch')[1]
        for i,row in enumerate(load_batch('cap_guard')[1]):
            self.assertTrue(row['verified'])
            self.assertEqual(ref[2*i]['command_sha'],row['command_sha'])

    def test_forced_trigger_after_common_prefix(self):
        r=arena.read(ARENA/'reserve_review.json')
        for name,rows in r['records'].items():
            self.assertEqual(len(rows),8)
            self.assertTrue(all(g['verified_prefix'] for g in rows))
            if name.endswith(('watchdog','mobilize')):
                self.assertTrue(all(g['contact']>0 and g['sorties']>=g['contact'] for g in rows))

    def test_seal_and_independent_controls(self):
        p,rows=load_batch('external_eval')
        self.assertEqual(len(rows),384)
        self.assertEqual(len({r['family'] for r in rows}),24)
        self.assertEqual({r['seat'] for r in rows},{1,3})
        self.assertEqual({r['split'] for r in rows},{'external'})
        self.assertTrue(all(r['verified'] for r in rows))
        self.assertEqual(arena.read(LOCK)['engine'],p['engine'])
        gate=arena.read(ARENA/'external_eval/decision.json')
        self.assertEqual(gate['locked'],sha(LOCK))
        self.assertEqual(gate['report'],sha(ARENA/'external_eval/report.json'))

    def test_recheck_does_not_turn_an_open_game_into_a_win(self):
        cases=arena.read(ARENA/'overtime/activity.json')['rows']
        self.assertEqual(len(cases),2)
        for r in cases:
            self.assertEqual(r['end'],'timeout')
            self.assertEqual(r['checkpoints']['7200']['state'],'fighting')


if __name__=='__main__':
    unittest.main()
