"""Training-only request injection. Exercise the real generator/mine arbiter at a decision point."""
from .series import ROOT,A,b,arena,schedule,sha
from .. import field
from . import ore_cases
from unittest.mock import patch

def launch():
    base=arena.read(ROOT/'confirmNext.lock.json')['policy']
    original=field.prepare_field
    def prepared(root):
        d=original(root)
        for file in (A/'build/town_roomXB8/sources').glob('*.java'):
            if sha(d/file.name)!=sha(file):raise ValueError('policy differs before instrumentation')
        p=d/'CrimsonEconomy.java'
        call='            plan.town.frame(c,own,seen);'
        field.change(p,call,call+'''
            int probe=GameEngine.getInstance().currentTick;
            if(c.team().teamId==1 && probe<=50) {
                if(probe==25){
                    for(var u:own)if(u.r()==AiUnits.fabricatorT1()){
                        boolean accepted=c.orders().tryUpgrade(u,AiUnits.fabricatorT2());
                        System.out.println("ORE_REQUEST "+accepted+" "+c.credits());
                        return;
                    }
                    throw new IllegalStateException("fixture has no generator");
                }
                plan.town.oreFirst.spend(c,seen);
                return;
            }''')
        return d
    with patch.object(field,'prepare_field',prepared),patch.object(ore_cases.course,'arrange',ore_cases.arrange):
        schedule.run('oreGate','B8check',base+','+base+'+OreFirst','1','v021',90,4,
                     course='big',points=(840,),weight='clash3',moves='branchCombined')
if __name__=='__main__':launch()
