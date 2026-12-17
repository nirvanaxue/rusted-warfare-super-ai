"""Ablation on oversized reserve piles from the long Lava Divide stress tests. Not in the APK."""
from unittest.mock import patch
from .. import field
from ..field import ARENA,arena,change
from .schedule import run
INSERT="""
    private int dispatchSweep;
    private int epoch;
    private boolean clearedSector;
    private List<OrderableUnit> sectors(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!hqCleared || z.airStrike<255 || now<91900 || z.p.baseThreat() || localRisk>57000)return null;
        final int count=16;
        if(!clearedSector){
            wing.clear();objective=null;formed=0;target=-1;clearedSector=true;
        }
        var rest=new ArrayList<OrderableUnit>();
        var cells=new ArrayList<List<OrderableUnit>>();
        for(int i=0;i<count;i++)cells.add(new ArrayList<>());
        for(var u:army){
            if(!strike(u) || !readyNow(u)){rest.add(u);continue;}
            cells.get((int)Math.floorMod(u.objectId,count)).add(u);
        }
        if(now<dispatchSweep)return rest;
        dispatchSweep=now+220;
        epoch=now/2950;
        Set<Long> targeted=new HashSet<>();
        int ordered=0;
        for(int k=0;k<count;k++){
            var part=cells.get(k);
            if(part.isEmpty())continue;
            int cell=(k+7*epoch)%count;
            PointF waypoint=new PointF(z.p.center.x*2*(.5f+cell%4)/4,z.p.center.y*2*(.5f+cell/4)/4);
            PointF pos=point(part.get(0));
            Mark pick=null;double best=7200;
            for(Mark m:sites.values())if(!targeted.contains(m.id)){
                double cost=distance(pos,m.at)+.25*distance(m.at,waypoint)-120*m.rank;
                if(cost<best){best=cost;pick=m;}
            }
            BaseUnit lock=null;
            if(pick!=null){
                targeted.add(pick.id);waypoint=pick.at;
                for(var v:seen)if(v.objectId==pick.id){lock=v;break;}
            }else if(z.p.route.visible(c,waypoint)){
                for(int j=0;j<z.p.pools.size();j++){
                    PointF p=z.p.pools.get((cell+j*7)%z.p.pools.size());
                    if(!z.p.route.visible(c,p)){waypoint=p;break;}
                }
            }
            move(c,part,waypoint,lock,false,seen);
            ordered+=part.size();
        }
        System.out.println("X_SWEEP "+z.p.fieldTeam+" "+now+" "+ordered+" "+targeted.size());
        return rest;
    }
"""
def trial():
    record=arena.read(ARENA/'x_protocol_final.json')
    standard=field.prepare_field
    def instrument(root):
        d=standard(root)
        from .revision import restore_initial
        restore_initial(d)
        if d.parent!=root or root.name!='town_roomX15Sweep':raise ValueError('wrong scope')
        change(d/'Strike.java','    private boolean confirmed;',INSERT+'    private boolean confirmed;')
        change(d/'Strike.java','        watch(c,seen);','''        watch(c,seen);
        var sweep=sectors(c,army,seen);
        if(sweep!=null)return sweep;''')
        return d
    with patch.object(field,'prepare_field',instrument):
        run('probeSweep','15Sweep',record['arm'],'43','v111',7200,2,weight='clash2')
if __name__=='__main__':trial()
