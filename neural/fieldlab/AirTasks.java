package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.air.AmphibiousJet;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Isolate game units under a temporary task so that the normal flight and fleet logic cannot overwrite it. */
final class AirTasks {
    private final TidePlan plan;
    private final LatePressure endgame;
    private final boolean hunt,dive;
    private final PointF rival;
    private final UnitType light=AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    private final Map<Long,Integer> down=new HashMap<>(), cooldown=new HashMap<>(), next=new HashMap<>();
    private final Set<Long> confirmed=new HashSet<>();
    private int tick;
    AirTasks(TidePlan p,int team) {
        plan=p;
        endgame=new LatePressure(p);
        var modes=Arrays.asList(System.getProperty("field.mode."+team,"off").split("\\+"));
        hunt=modes.contains("hunt");
        dive=modes.contains("dive");
        rival=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().tileMap.crimsonPreview
              .publicRival(team,Integer.getInteger("ct3.rival."+team,-1),p.home);
    }
    private void steer(AiContext c,OrderableUnit u,PointF q) {
        if (tick<next.getOrDefault(u.objectId,0) || distance(point(u),q)<60)return;
        c.orders().move(q.x,q.y,u);next.put(u.objectId,tick+115);
    }
    private void select(AiContext c,OrderableUnit u,BaseUnit e) {
        var wp=u.getCurrentWaypoint();
        if (wp==null || wp.getCommandType()!=UnitCommandType.attack || wp.getTargetUnit()!=e) {
            c.orders().attack(e,u);next.put(u.objectId,tick+25);
        }
    }
    private boolean water(AiContext c,AmphibiousJet jet,List<BaseUnit> seen) {
        long id=jet.objectId;
        PointF here=point(jet);
        if(!down.containsKey(id) && (!jet.isOverWater() || cooldown.getOrDefault(id,0)>tick))return false;
        boolean cold=false;
        int chasers=0;
        BaseUnit objective=null;
        double score=Double.MAX_VALUE;
        for(BaseUnit enemy:seen) {
            double d=distance(here,point(enemy));
            if (d>440) continue;
            if(enemy instanceof OrderableUnit a && enemy.canAttack() && a.canAttackSubmergedUnits() && d<305) cold=true;
            if (hitsAir(enemy) && d<270) chasers++;
            if (airborne(enemy)) continue;
            boolean ship=enemy.getMovementType()==UnitMovementType.WATER;
            if(!ship && enemy.r()!=AiUnits.seaFactory() && !(enemy.r().isBuildingUnit() && d<165))continue;
            double rank=d-(enemy.r()==AiUnits.seaFactory()?50:0)-(enemy.Q()?145:0);
            if(rank<score) {score=rank;objective=enemy;}
        }
        if(!down.containsKey(id)) {
            if(cold || !AmphibiousJet.z.canAfford(jet,false))return false;
            boolean evasion=chasers>=2 || chasers>0 && jet.currentHealth<jet.maxHealth*.63f;
            if(!evasion && (objective==null || score>=210 || chasers==0 && !objective.Q()))return false;
            c.orders().action(AmphibiousJet.z.getActionId(),jet);
            down.put(id,tick);
            System.out.println("F_DIVE "+tick+" "+id+" "+(evasion?"evade":"contact"));
            return true;
        }
        int age=tick-down.get(id);
        if (jet.Q() && confirmed.add(id))System.out.println("F_UNDER "+tick+" "+id);
        if(age>=1120 || cold || age>=285 && objective==null && chasers==0 || age>225 && !jet.Q()) {
            if(AmphibiousJet.y.canAfford(jet,false))c.orders().action(AmphibiousJet.y.getActionId(),jet);
            down.remove(id);confirmed.remove(id);cooldown.put(id,tick+1050);
            System.out.println("F_SURFACE "+tick+" "+id);
            return true;
        }
        if (!jet.Q())return true;
        if(objective!=null && jet.canAttackUnitType(objective) &&
                (jet.isWithinEngagementRange(objective) || c.canReach(jet,objective.posX,objective.posY))) {
            select(c,jet,objective);
        } else {
            double a=Math.atan2(plan.home.y-here.y,plan.home.x-here.x);
            for(int k:new int[]{0,1,-1,2,-2}) {
                PointF q=new PointF(here.x+210*(float)Math.cos(a+k*.62),here.y+210*(float)Math.sin(a+k*.62));
                if(c.canReach(jet,q.x,q.y)) {steer(c,jet,q); break;}
            }
        }
        return true;
    }
    private boolean harass(AiContext c,OrderableUnit unit,List<BaseUnit> seen) {
        PointF here=point(unit);
        if (tick>9000 || plan.baseThreat())return false;
        BaseUnit worker=null;
        double nearest=680;
        boolean attacked=false;
        for (var enemy:seen) {
            float d=distance(point(enemy),here);
            if(hitsAir(enemy) && d<210) attacked=true;
            if (d<nearest && TidePlan.worker(enemy) && unit.canAttackUnitType(enemy)
                && (!plan.noFly(point(enemy),40) || d<100)) {worker=enemy;nearest=d;}
        }
        if (worker!=null && (!attacked || unit.isWithinEngagementRange(worker))) {
            select(c,unit,worker);
            return true;
        }
        if (unit.r()!=light || rival==null || attacked || tick>5000)return false;
        PointF branch=null;
        double score=Double.POSITIVE_INFINITY;
        for (PointF site:plan.pools) {
            if(plan.route.visible(c,site) || plan.noFly(site,85) || distance(site,rival)<245)continue;
            double d=distance(site,rival),k=distance(site,plan.home);
            double v=.5*distance(here,site)+.45*d+Math.max(0,d-k)*1.2;
            if (v<score) {score=v;branch=site;}
        }
        if(branch==null)return false;
        steer(c,unit,branch);
        return true;
    }
    List<OrderableUnit> filter(AiContext c,List<OrderableUnit> units,List<BaseUnit> seen) {
        units=endgame.filter(c,units,seen);
        if (!hunt && !dive) return units;
        tick=c.tick();
        if (tick%750==0) {
            var alive=new HashSet<Long>();for(var u:units) alive.add(u.objectId);
            down.keySet().retainAll(alive);confirmed.retainAll(alive);
            next.keySet().retainAll(alive);cooldown.keySet().retainAll(alive);
        }
        var left=new ArrayList<OrderableUnit>(units.size());
        for (OrderableUnit u:units) {
            if(dive && u instanceof AmphibiousJet jet && water(c,jet,seen))continue;
            if(hunt && (u.r()==light || u.r()==plan.jet && plan.jetCount<3)
                    && airborne(u) && harass(c,u,seen))continue;
            left.add(u);
        }
        return left;
    }
}
