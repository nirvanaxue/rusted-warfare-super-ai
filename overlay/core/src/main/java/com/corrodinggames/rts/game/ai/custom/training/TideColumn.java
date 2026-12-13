package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** One mobile reserve for a contested deposit. Rally only when a defended objective is out of range. */
final class TideColumn {
    private final TidePlan p;
    private final LandNavigation paths;
    private long reserve=-1;
    private int reserveEnds;
    private PointF relief;
    private int lastRally=-5000;
    private int depart;
    private PointF rally;
    private PointF objective;
    private final Map<Long,Integer> regroup = new HashMap<>();
    private int rotationCheck;
    private long priority=-1;
    private int focusEnds;
    private int num;
    private int now;

    TideColumn(TidePlan plan,LandNavigation routes) {
        p=plan;
        paths=routes;
    }

    void organize(AiContext c, List<OrderableUnit> ground, List<BaseUnit> visible,
                  List<OrderableUnit> guards, PointF push, OrderableUnit lead) {
        now=c.tick();
        num=ground.size();
        if (now>=rotationCheck) {
            regroup.entrySet().removeIf(entry->entry.getValue()<now);
            rotationCheck=now+900;
        }
        if (num<2 || p.islands || !guards.isEmpty()) reserve=-1;
        else if (p.raid!=null && distance(p.raid,p.home)>340 && distance(p.raid,push)>350
                && (reserve<0 || now>=reserveEnds || ground.stream().noneMatch(u->u.objectId==reserve))) {
            OrderableUnit sentry=ground.stream().filter(u->u.currentHealth>.55*u.maxHealth && !guards.contains(u)
                    && distance(point(u),p.raid)<(num>=5 ? 950 : 610)
                    && LandNavigation.reachesNear(c,u,p.raid,110))
                    .min(Comparator.comparingDouble(u->distance(point(u),p.raid)
                            +(u==lead?210:0)-(u.canAttackFlyingUnits() && p.raid()?250:0))).orElse(null);
            if (sentry!=null) {
                reserve=sentry.objectId;
                relief=p.raid;
                reserveEnds=now+690;
            }
        }
        if (now>=reserveEnds) reserve=-1;
        if (rally!=null && (now>=depart || !guards.isEmpty() || distance(push,objective)>400
                || MechPlaybook.dangerous(visible,rally,45) ||
                ground.stream().filter(g->distance(point(g),rally)<175).limit(3).count()>=3)) rally=null;
        if (!p.islands && !p.crisis && rally==null && now-lastRally>2600 && num>=3 && num<=10
                && (p.siege() || p.groundCount>num) && distance(point(lead),push)>400
                && distance(point(lead),push)<1120 && distance(push,p.home)>750) {
            PointF node=paths.approach(lead,push,17,now);
            if (node!=null && !MechPlaybook.dangerous(visible,node,50)) {
                rally=node;
                objective=push;
                depart=now+600;
                lastRally=now;
            }
        }
        if (now>=focusEnds || visible.stream().noneMatch(e->e.objectId==priority)) {
            BaseUnit selected=null;
            double best=0;
            for (BaseUnit e:visible) {
                if (!hitsGround(e) && !worker(e) && !hitsAir(e)) continue;
                int count=0;
                for (OrderableUnit u:ground) if (u.canAttackUnitType(e) &&
                        distance(point(u),point(e))<u.getEngagementRange(e)+40) count++;
                if (count<2) continue;
                double value=count*130+(hitsGround(e)?220:0)+(e.r()==p.laser||e.r()==AiUnits.mechMinigun()?195:0)
                        +(e.r()==AiUnits.commandCenter()?140:0)-Math.min(290,.12*(e.currentHealth+e.shield));
                if (value>best) {selected=e;best=value;}
            }
            priority=selected==null?-1:selected.objectId;
            focusEnds=now+135;
        }
    }

    boolean recover(AiContext c,OrderableUnit u,List<BaseUnit> seen) {
        if (p.workshop==null || num<3 || p.baseThreat() || reserve==u.objectId || p.islands) return false;
        float distance=distance(point(u),p.workshop);
        if (u.currentHealth<.38f*u.maxHealth && distance<750 && distance>125 && !regroup.containsKey(u.objectId)
                && !MechPlaybook.dangerous(seen,p.workshop,80) && regroup.size()<Math.max(1,num/4)) {
            regroup.put(u.objectId,now+1320);
        }
        if (u.currentHealth>.82f*u.maxHealth || now>=regroup.getOrDefault(u.objectId,0)) {
            regroup.remove(u.objectId);
            return false;
        }
        PointF site=MechPlaybook.reachableNear(c,u,p.workshop,List.of(),95f);
        if (site==null) return false;
        if (distance>112) paths.march(c,List.of(u),site,false);
        return true;
    }

    PointF destination(AiContext c,OrderableUnit u,PointF march) {
        if (u.objectId==reserve && relief!=null && now<reserveEnds) return relief;
        if (rally!=null && distance(point(u),objective)>340 && c.canReach(u,rally.x,rally.y)) return rally;
        return march;
    }

    double priority(OrderableUnit u,BaseUnit e,boolean inRange) {
        double score=inRange && priority==e.objectId?390:0;
        if (worker(e) && (distance(point(e),p.home)<560 ||
                p.mines.stream().anyMatch(m->distance(point(m),point(e))<280))) score+=370;
        if (e.r().isBuildingUnit() && !ready(e) && (hitsGround(e)||hitsAir(e))) score+=210;
        if (e.r()==AiUnits.commandCenter() && inRange && num>=5) score+=280;
        if (p.jetCount>=3 && hitsAir(e) && !hitsGround(e)) score+=280;
        return score;
    }
}
