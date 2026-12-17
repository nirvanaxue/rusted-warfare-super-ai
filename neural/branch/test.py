"""Self-consistency of saved state branching, independent maps, and exported scores."""
from __future__ import annotations
from .series import A,ROOT,BASE,sha,arena,b,schedule
from .table import gain
import unittest,json

class Tests(unittest.TestCase):
    def test_repeated_baseline(self):
        for label in ['microStocks','microDistricts','microReserve','microDrill','cycleStocks','cycleDistricts','cycleReserve','cycleDrill','macro']:
            r=ROOT/label
            plan=arena.read(r/'plan.json')
            status=arena.read(r/'status.json')
            self.assertEqual(status['done'],status['total'])
            count=trials=lost=0
            for j in plan.get('jobs',plan.get('rooms')):
                if not j.get('scenarios',j.get('cases')):continue
                folder=r/((j['source']+j['room']) if 'cases' in j else j['id'])
                self.assertEqual(sha(folder/'fork.tsv'),arena.read(folder/'complete.json')['sha'])
                episodes={}
                for line in (folder/'fork.tsv').read_text().splitlines():
                    t=line.split('\t')
                    episodes.setdefault(int(t[0]),[]).append(t)
                for t,rows in episodes.items():
                    if any(u[1]=='SKIP' for u in rows):
                        lost+=1
                        continue
                    self.assertEqual(rows[0],rows[-1])
                    self.assertEqual(rows[0][1],'0')
                    self.assertEqual(int(rows[0][4]),t+25)
                    self.assertEqual(len({(v[2],v[3],v[5],v[7],v[8]) for v in rows}),1)
                    count+=1;trials+=len(rows)-1
            self.assertEqual(count,status['good'])
            self.assertEqual(trials,status['branches'])
            self.assertEqual(lost,status.get('skip',0))
    def test_outcome_direction(self):
        def step(ours,theirs,shots=0):
            x=json.dumps([ours,theirs,0,0,shots,9100,9300,700,100])
            return ['0']*9+[x,x]
        base=step(500,500)
        self.assertEqual(gain(base,base,1000)[0],0)
        self.assertGreater(gain(base,step(200,500),1000)[0],0)
        self.assertLess(gain(base,step(1100,400,12000000),1000)[0],0)
    def test_unused_layouts(self):
        appeared={v['family']for label in ['jointStocks','jointDistricts','jointReserve','jointDrill']
                   for v in arena.read(ROOT/label/'table.json')['rows']}
        maps=set();families=set()
        for split in ('dev','field','extra','confirm'):
            f=A/('x_branch_'+split+'.json')
            q=arena.read(ROOT/('branch_'+split+'.json'))
            self.assertEqual(sha(f),q['manifest'])
            data=arena.read(f)
            fam={d['family']for d in data}
            self.assertFalse(fam&(appeared|families))
            families.update(fam)
            for d in data:
                self.assertNotIn(d['sha'],maps);maps.add(d['sha'])
    def test_policy(self):
        pack=arena.read(b.ROOT/'android/models/manifest.json')
        self.assertEqual(pack['moves'],'branchCombined')
        self.assertTrue(pack['arm'].startswith(schedule.key(BASE)))
        self.assertNotIn('Spar',pack['arm'])
        weight=A/'weights'/pack['moves']
        data=arena.read(weight/'fit.json')
        val=arena.read(weight/'parity.json')
        self.assertEqual(sha(weight/'moves.bin'),pack['models']['moves'])
        self.assertEqual(val['weights'],data['sha'])
        self.assertEqual(val['disagreements'],0)
        self.assertLess(max(val['java'],val['onnx']),1e-5)
        self.assertEqual(len(data['moves']),12)
        self.assertFalse(set(data['families']['train'])&set(data['families']['valid']))
        self.assertNotIn('jointReserve',data['inputs'])
        for name,digest in data['inputs'].items():self.assertEqual(digest,sha(ROOT/name/'table.json'))
        self.assertTrue(set(data['inputs'])=={'jointStocks','jointDistricts','jointDrill'})
    def test_public_information(self):
        # Mechanical guard against accidentally linking the scoring ledger into deployed sources.
        for n in ('Engagement','MoveNet','Maneuver','Workshop','Channel','Coast'):
            src=(b.ROOT/'neural/town'/(n+'.java')).read_text('utf8')
            for token in ('getGlobalUnitList','BaseUnit.bE','PlayerTeam.k(','ForkDriver.','GameSaver','unitSpatialIndex'):
                self.assertNotIn(token,src)
    def test_control_action(self):
        for name in ('jointStocks','jointDistricts','jointReserve','jointDrill'):
            q=arena.read(ROOT/name/'table.json')
            self.assertEqual(q['source'],sha(ROOT/name/'done.json'))
            for r in q['rows']:
                self.assertTrue(r['mask']&1)
                self.assertIsNone(r['targets'][0])
                for i,v in enumerate(r['targets'][1:],start=1):
                    self.assertEqual(v!=None, bool(r['mask']&(1<<i)))
if __name__=='__main__':unittest.main()
