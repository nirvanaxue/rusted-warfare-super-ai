package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.make;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.building;

/** Keep the next wave inside the perimeter, without recalling units already fighting there. */
final class FleetReserve {
    final Town z;
    int last,lastSent,first,releasedUntil,goalAt,stage;
    int dispatched;
    final Set<Long> out=new HashSet<>();
    PointF task,corner;
    int starting;
    PointF lastBuilding;
    int observed=-1,issued=-1;
    FleetReserve(Town town){z=town;}
    boolean use(OrderableUnit u) {
        return airborne(u) && u.canAttackSurfaceUnits() && (u.r()==z.missile || u.r()==z.p.jet ||
            u.r()==z.strike || u.r()==AiUnits.resolve("bomber"));
    }
    PointF edge(int n,float d){
        float span=(float)(145*Math.sin(n*2.4));
        return new PointF(Math.max(45,Math.min(z.p.center.x*2-45,z.home.x+z.fx*d-z.fy*span)),
                          Math.max(45,Math.min(z.p.center.y*2-45,z.home.y+z.fy*d+z.fx*span)));
    }
    List<OrderableUnit> run(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        // Remember only a position observed by our own scouts.
        if(z.has("seaRelay") && z.now>=120000 && z.army>=115 && !z.p.baseThreat()){
            BaseUnit next=null;
            for(var v:seen) if(v.r().isBuildingUnit() && distance(point(v),z.home)>1050 &&
                (next==null || distance(point(v),z.enemy)<distance(point(next),z.enemy)))next=v;
            if(next!=null){
                lastBuilding=new PointF(next.posX,next.posY);observed=z.now;
            }else if(lastBuilding!=null && z.p.route.visible(c,lastBuilding) && z.now-observed>150)lastBuilding=null;
            if(lastBuilding!=null && z.now-observed<7500){
                List<OrderableUnit> free=new ArrayList<>(),part=new ArrayList<>();
                for(var u:army){
                    if(use(u) && part.size()<124 && u.currentHealth>.5*u.maxHealth && c.canReach(u,lastBuilding.x,lastBuilding.y))part.add(u);
                    else free.add(u);
                }
                if(part.size()>=15){
                    if(z.now>=issued){
                        var moving=new ArrayList<OrderableUnit>();
                        for(var u:part) {
                            if(u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))continue;
                            var wp=u.getCurrentWaypoint();
                            if(wp==null || wp.getCommandType()!=UnitCommandType.attackMove ||
                               Math.hypot(wp.getTargetX()-lastBuilding.x,wp.getTargetY()-lastBuilding.y)>70)moving.add(u);
                        }
                        for(int k=0;k<moving.size();k+=40)c.orders().attackMove(lastBuilding.x,lastBuilding.y,
                            moving.subList(k,Math.min(k+40,moving.size())).toArray(new OrderableUnit[0]));
                        issued=z.now+125;
                        System.out.println("LATE_CONTACT "+z.now+" "+observed+" "+moving.size()+" "+part.size());
                    }
                    return free;
                }
            }
        }
        if(!z.cycle.stock || z.now<27900 || z.now<releasedUntil || z.airfields<3 && z.fabs<2 && out.isEmpty())return army;
        if(z.ward && out.isEmpty() && z.now<52500 && z.topFabs<6)return army;
        int t=z.now;
        var reserve=new ArrayList<OrderableUnit>();
        var others=new ArrayList<OrderableUnit>();
        var wave=new ArrayList<OrderableUnit>();
        int ready=0,join=0;
        for(var u:army) {
            if(out.contains(u.objectId)){
                wave.add(u);
                if(stage==1 && distance(point(u),corner)<480)join++;
            }else if(use(u) && (!z.ward || u.r()==z.missile || z.p.jetCount>10 || z.p.groundedAA()>3)){
                if(!z.p.baseThreat() && distance(point(u),z.home)>1600 && u.attackTarget!=null &&
                        seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget)) {
                    others.add(u);continue;
                }
                reserve.add(u);
                if(u.currentHealth>=u.maxHealth*.65 && distance(point(u),z.home)<860)ready++;
            }else others.add(u);
        }
        if(!out.isEmpty() && (wave.size()*2<starting || t>=goalAt || z.p.baseThreat() && z.response.localAir>8)){
            System.out.println("TOWN_RESOLVE "+z.p.fieldTeam+" "+t+" "+starting+" "+wave.size());
            out.clear();stage=0;others.addAll(wave);wave.clear();lastSent=t;
        }
        if(!reserve.isEmpty() && first==0)first=t;
        int goal=Math.max(14,Math.min(240,10+z.topFabs*3+Math.min(64,z.p.groundedAA()*4)));
        if(z.ward)goal=Math.max(14,Math.min(170,8+z.topFabs*2+Math.min(54,z.p.groundedAA()*3)));
        if(z.now-z.p.actualContact>5200 && z.now>first+5900)goal=Math.max(13,goal*2/3);
        boolean waited=first>0 && t-first>12500;
        if(out.isEmpty() && !z.p.baseThreat() && z.response.localAir<4 && t>lastSent+1275 &&
             (ready>=goal || waited && ready>=Math.max(10,goal/2))){
            task=z.enemy;
            if(z.p.route.visible(c,task) && seen.stream().noneMatch(v->v.r().isBuildingUnit() && distance(point(v),task)<430)){
                PointF alternative=z.p.pools.stream().filter(q->!z.p.route.visible(c,q))
                    .min(Comparator.comparingDouble(q->distance(q,z.enemy))).orElse(null);
                if(alternative!=null)task=alternative;
            }
            for(var u:reserve)if(u.currentHealth>=.65*u.maxHealth && distance(point(u),z.home)<890 && out.size()<ready*.92){
                out.add(u.objectId);wave.add(u);
            }
            reserve.removeIf(u->out.contains(u.objectId));
            dispatched++;starting=out.size();lastSent=t;first=0;
            goalAt=t+7600+(int)(2*z.span);stage=2;
            if(dispatched%3!=0 && z.span>1800){
                float sign=dispatched%2==0?1:-1;
                float across=sign*Math.min(1050,.31f*z.span);
                corner=new PointF(Math.max(85,Math.min(z.p.center.x*2-85,(task.x+z.home.x)*.5f-z.fy*across)),
                                 Math.max(85,Math.min(z.p.center.y*2-85,(task.y+z.home.y)*.5f+z.fx*across)));
                if(!z.p.noFly(corner,130))stage=1;
            }
            last=0;
            System.out.println("TOWN_RESERVE "+z.p.fieldTeam+" "+t+" "+starting+" "+goal+" "+stage);
        }
        if(stage==1 && (join*3>=wave.size()*2 || t-lastSent>4950)){stage=2;last=0;}
        if(t>=last){
            last=t+125;
            var move=new ArrayList<OrderableUnit>();
            PointF dest=stage==1?corner:task;
            if(dest!=null)for(var u:wave){
                if(u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))continue;
                var way=u.getCurrentWaypoint();
                if(distance(point(u),dest)<100 || !c.canReach(u,dest.x,dest.y))continue;
                if(way==null || way.getCommandType()!=UnitCommandType.attackMove ||
                    Math.hypot(way.getTargetX()-dest.x,way.getTargetY()-dest.y)>210)move.add(u);
            }
            for(int i=0;i<move.size();i+=50)c.orders().attackMove(dest.x,dest.y,
                   move.subList(i,Math.min(i+50,move.size())).toArray(new OrderableUnit[0]));
            for(var u:reserve){
                if(u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))continue;
                BaseUnit threat=null;
                double score=Double.POSITIVE_INFINITY;
                for(var enemy:seen)if(distance(point(enemy),z.home)<990 && u.canAttackUnitType(enemy)){
                    double v=distance(point(enemy),point(u))+(hitsAir(enemy)?-100:0);
                    if(v<score){threat=enemy;score=v;}
                }
                var wp=u.getCurrentWaypoint();
                if(threat!=null){
                    if(wp==null || wp.getTargetUnit()!=threat)c.orders().attack(threat,u);
                    continue;
                }
                PointF q=edge((int)(u.objectId%31),130+u.objectId%175);
                if(distance(point(u),q)>185 && c.canReach(u,q.x,q.y) &&
                        (wp==null || wp.getCommandType()!=UnitCommandType.attackMove ||
                         Math.hypot(wp.getTargetX()-q.x,wp.getTargetY()-q.y)>135))c.orders().attackMove(q.x,q.y,u);
            }
        }
        // Small forces must eventually return to ordinary command when there is no income for reinforcements.
        if(out.isEmpty() && waited && ready<Math.max(10,goal/2) && t-first>=16800){
            others.addAll(reserve);
            releasedUntil=t+4000;first=0;
        }
        return others;
    }
}
