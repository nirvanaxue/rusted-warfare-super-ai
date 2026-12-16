package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.make;

/** Diagnostic counters do not feed the policy. Temporary orders exclude aircraft from normal dispatch for one callback. */
final class Operations {
    private boolean effective;
    private int hire,help,pick;
    private final Map<Long,Integer> lastOrder=new HashMap<>();
    private final UnitType light=AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    private final Map<Long,UnitType> assists=new HashMap<>();
    void effects(int now,List<OrderableUnit> own,UnitType jet) {
        if(now%150!=25)return;
        for(var u:own) {
            if (!effective && u.getMovementType()==UnitMovementType.WATER && !u.r().isBuildingUnit()
                    && u.r()!=jet && u.canAttack() && u.totalDamageDealt>0) {
                effective=true;
                System.out.println("SEA_NAVAL_EFFECT "+now+" "+u.r().v()+" "+Math.round(u.totalDamageDealt));
            }
            if (!assists.isEmpty() && ready(u) && assists.remove(u.objectId)!=null)
                System.out.println("SEA_HELP_DONE "+now+" "+u.objectId+" "+u.r().v());
        }
    }
    boolean crew(AiContext c,TidePlan p,List<OrderableUnit> own,List<BaseUnit> seen,
                 List<OrderableUnit> available,List<OrderableUnit> hubs,int builders,CrimsonEconomy econ) {
        int t=c.tick();
        if(!p.sea.config.contains("seaCrew") || t<5400 || p.baseThreat())return false;
        List<OrderableUnit> open=own.stream().filter(u->u.r().isBuildingUnit() && !ready(u) && u.buildProgress<.91).toList();
        if(open.isEmpty())return false;
        int free=0;
        OrderableUnit task=null,helper=null;
        double best=0;
        for(var w:available) {
            if(econ.assigned(w) || w.r()!=AiUnits.builder() || !Dispatch.bare(w))continue;
            free++;
            if(t<help || MechPlaybook.dangerous(seen,point(w),60))continue;
            for(var u:open) {
                PointF q=point(u);
                float d=distance(point(w),q);
                if(!w.canRepairTarget(u) || d>Math.min(560,820*(1-u.buildProgress))
                        || MechPlaybook.dangerous(seen,q,35))continue;
                long local=own.stream().filter(x->x.r()==AiUnits.builder() && distance(point(x),q)<145).count();
                if(local>=3 || !LandNavigation.reachesNear(c,w,q,105))continue;
                double benefit=(1.-u.buildProgress)*Math.min(3,u.r().c()/850.)+.55/(1+local)-d/620.;
                if(benefit>best){best=benefit;task=u;helper=w;}
            }
        }
        if(task!=null) {
            c.orders().repair(task,helper);
            help=t+75;
            assists.put(task.objectId,task.r());
            System.out.println("SEA_HELP "+t+" "+helper.objectId+" "+task.objectId+" "+task.r().v());
            return true;
        }
        if(t<hire || free>0 || c.credits()<3200 || p.incomeCount<3 || p.raid() || p.army.size()<4 ||
                p.strikeCount>p.interceptors+1 || builders>=2+p.incomeCount/2+open.size()*2)return false;
        if(!make(c,hubs,AiUnits.builder()))return false;
        hire=t+550;
        System.out.println("SEA_HIRE "+t+" "+builders+" "+open.size());
        return true;
    }
    List<OrderableUnit> engage(AiContext c,TidePlan p,List<OrderableUnit> units,List<BaseUnit> seen) {
        int t=c.tick();
        if(!p.sea.config.contains("seaPick") || p.baseThreat() || units.isEmpty() || seen.isEmpty())return units;
        if(t>=pick){lastOrder.entrySet().removeIf(e->e.getValue()<t);pick=t+950;}
        int assigned=0;
        var left=new ArrayList<OrderableUnit>();
        for(var u:units){
            if(assigned>=2 || !airborne(u) || u.r()!=p.jet && u.r()!=light || u.currentHealth<u.maxHealth*.63){
                left.add(u);continue;
            }
            BaseUnit best=null;
            double high=0;
            for(var e:seen) {
                boolean engineer=worker(e);
                if(!engineer && (p.sea.remote==0 || e.r()!=AiUnits.seaFactory() && e.r()!=AiUnits.airFactory()
                                                  && e.r()!=AiUnits.landFactory())) continue;
                double gap=distance(point(u),point(e));
                if(gap>(engineer?470:310) || !u.canAttackUnitType(e))continue;
                if(!engineer && Maritime.region(point(e))==p.sea.base)continue;
                if(p.noFly(point(e),65) || seen.stream().anyMatch(a->hitsAir(a) && distance(point(a),point(e))<255))continue;
                double score=(engineer?950:510)-gap+(u.isWithinEngagementRange(e)?100:0);
                if(score>high){best=e;high=score;}
            }
            if(best==null){left.add(u);continue;}
            var current=u.getCurrentWaypoint();
            if(current==null || current.getCommandType()!=UnitCommandType.attack || current.getTargetUnit()!=best){
                if(lastOrder.getOrDefault(u.objectId,0)>t){left.add(u);continue;}
                c.orders().attack(best,u);
                lastOrder.put(u.objectId,t+140);
                System.out.println("SEA_PICK "+t+" "+u.objectId+" "+best.objectId+" "+(worker(best)?"worker":"factory"));
            }
            assigned++;
        }
        return left;
    }
}
