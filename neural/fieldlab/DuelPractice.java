package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;

/** Diagnostic sparring opponent. Only protects its developed area between waves; never used for promotion. */
final class DuelPractice {
    /** Diagnostic only: reproduce stalled orders after a buildup. Physical units are never spawned. */
    static boolean reserveTest(AiContext c,List<OrderableUnit> unassigned,PointF home) {
        var key=System.getProperty("field.mode."+c.team().teamId,"off");
        if (!key.contains("reserveTest"))return false;
        int t=c.tick();
        if (t%150==25) {
            int count=0;
            for (var u:unassigned) {
                if (!Counterplay.mobile(u))continue;
                count++;
                if (distance(point(u),home)<=310)continue;
                var dest=reachableNear(c,u,home,List.of(),150);
                if(dest==null) continue;
                var wp=u.getCurrentWaypoint();
                if(wp==null || wp.getCommandType()!=UnitCommandType.move
                    || Math.hypot(wp.getTargetX()-dest.x,wp.getTargetY()-dest.y)>100)
                    c.orders().move(dest.x,dest.y,u);
            }
            System.out.println("RESERVE_TEST "+t+" "+count);
        }
        return true;
    }
    static boolean defending(AiContext c,List<OrderableUnit> own,List<BaseUnit> visible,PointF home) {
        String plan=System.getProperty("spar."+c.team().teamId,"none");
        if(plan.equals("none"))return false;
        int t=c.tick();
        if(plan.equals("waves") && (t<9000 || (t-9000)%14400>=8400))return false;
        if(t%100!=25)return true;
        List<PointF> perimeter=new ArrayList<>();
        perimeter.add(home);
        for(var u:own) if(Dispatch.isMine(u) && distance(point(u),home)<950)perimeter.add(point(u));
        int band=0;
        for(var u:own) {
            if(!Counterplay.mobile(u))continue;
            BaseUnit hostile=visible.stream().filter(u::canAttackUnitType)
              .filter(e->u.isWithinEngagementRange(e) || distance(point(e),point(u))<460 &&
                           perimeter.stream().anyMatch(q->distance(point(e),q)<370))
              .min(Comparator.comparingDouble(e->distance(point(e),point(u)))).orElse(null);
            var order=u.getCurrentWaypoint();
            if(hostile!=null) {
                if (order==null || order.getCommandType()!=UnitCommandType.attack || order.getTargetUnit()!=hostile)
                    c.orders().attack(hostile,u);
            } else {
                var site=perimeter.get((band++)%perimeter.size());
                if(distance(point(u),site)<210 && order==null)continue;
                var goal=reachableNear(c,u,site,List.of(),150);
                if(goal!=null && (order==null || order.getCommandType()!=UnitCommandType.move
                   || Math.hypot(goal.x-order.getTargetX(),goal.y-order.getTargetY())>130))
                    c.orders().move(goal.x,goal.y,u);
            }
        }
        return true;
    }
}
