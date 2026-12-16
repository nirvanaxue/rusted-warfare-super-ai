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

/** Intercept raids near an asset, and rotate strike groups through unobserved resource corridors. */
final class TideFlight {
    private final TidePlan p;
    private final TideAirLanes lanes;
    private final List<PointF> marks;
    private final Map<PointF,Integer> survey;
    private final Map<Long,Integer> nextOrder=new HashMap<>();
    private final Map<Long,PointF> previous=new HashMap<>();
    private final Map<Long,Integer> recovery=new HashMap<>();
    private final PointF far;
    private PointF waypoint;
    private PointF patrol;
    private int expires,patrolEnds,checkAt;
    private long focus=-1;
    private int contact;
    private int lastSeek;
    private int targetExpiry;
    private PointF targetMemo;
    private int commitUntil;
    private PointF rally;
    private PointF raidGoal;
    private int regroupUntil;
    private int raidUntil;
    private int lastMarch;
    private final Map<Long,PointF> searches=new LinkedHashMap<>();
    private final Map<Long,Integer> searchEnds=new HashMap<>();
    private int lastIndustry;
    private int wingReport;
    private final java.util.Set<Long> recharging=new java.util.HashSet<>();
    private final UnitType light=AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    private final UnitType ship=AiUnits.resolve("missileAirship");

    TideFlight(TidePlan plan,List<PointF> marks,Map<PointF,Integer> surveyed,PointF far) {
        p=plan;
        lanes=new TideAirLanes(plan);
        this.marks=marks;
        survey=surveyed;
        this.far=far;
    }

    private static float gap(BaseUnit x, BaseUnit y) {
        return (float)Math.hypot(x.posX-y.posX,x.posY-y.posY);
    }

    private static boolean bank(BaseUnit e) {return e.r().p() || e.r()==AiUnits.extractorT1();}
    private static boolean factory(BaseUnit e) {
        return e.r()==AiUnits.airFactory() || e.r()==AiUnits.mechFactory() || e.r()==AiUnits.mechFactoryT2()
                || e.r()==AiUnits.landFactory() || e.r()==AiUnits.seaFactory();
    }

    private double assetDistance(BaseUnit e) {
        double near=distance(point(e),p.home);
        for (OrderableUnit m:p.mines) near=Math.min(near,gap(e,m));
        return near;
    }

    void control(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen,PointF spear,
                 List<PointF> known) {
        int tick=c.tick();
        if (tick>=checkAt) {
            checkAt=tick+500;
            nextOrder.entrySet().removeIf(e->e.getValue()<tick-1200);
            previous.keySet().retainAll(nextOrder.keySet());
            recovery.entrySet().removeIf(e -> e.getValue()<tick);
        }
        // Preserve column support on open land. Naval contacts or an actual fleet also qualify
        // mixed maps where most resource sites are connected by land.
        boolean routed=(p.standoff() || p.islands && !p.maritime && p.accessible>=2
                || p.navalPressure() && p.groundedAA()>=2
                || p.islands && p.groundedAA()>=3 && p.jetCount>=3)
                && lanes.direct(this,c,army,seen);
        List<OrderableUnit> wing=army.stream().filter(u -> airborne(u) && u.canAttackSurfaceUnits()).toList();
        List<BaseUnit> planes=seen.stream().filter(e -> airborne(e) && !e.isDead).toList();
        if (!planes.isEmpty()) contact=tick;
        PointF station=station(c,seen,spear);
        for (OrderableUnit u:army) {
            if (u.canAttackSurfaceUnits()) continue;
            boolean flying=airborne(u);
            if (flying && routed || u.getMovementType()==UnitMovementType.WATER) continue;
            if (p.third && flying && u.r()==AiUnits.heavyInterceptor()) {
                if (u.shield<165 && !p.baseThreat()) recharging.add(u.objectId);
                if (u.shield>345 || p.baseThreat()) recharging.remove(u.objectId);
                if (recharging.contains(u.objectId)) {
                    move(c,u,p.home,95);
                    continue;
                }
            }
            BaseUnit target=planes.stream().filter(u::canAttackUnitType)
                    .filter(e -> u.isWithinEngagementRange(e) || (flying || gap(u,e)<350)
                            && (assetDistance(e)<540 || gap(u,e)<470 || distance(point(e),spear)<410)
                            && (!flying || !p.noFly(point(e),-20) || assetDistance(e)<320))
                    .min(Comparator.comparingDouble(e->gap(u,e)+.45*assetDistance(e)
                            - (hitsGround(e)?130:0) - (u.isWithinEngagementRange(e)?200:0)
                            + .07*(e.currentHealth+e.shield))).orElse(null);
            if (p.third && flying && target!=null && !u.isWithinEngagementRange(target)
                    && (p.noFly(point(target),45) || planes.size()>p.interceptors+wing.size()+1)
                    && assetDistance(target)>280) {
                move(c,u,p.home,90);
                continue;
            }
            if (target!=null) {
                fire(c,u,target);
            } else if (flying) {
                PointF escort=station;
                if (tick<6000 && tick-contact>220 && !p.noFly(p.center,100)) escort=p.center;
                if (p.third && p.distress==null && !wing.isEmpty() && !p.noFly(point(wing.getFirst()),50))
                    escort=point(wing.getFirst());
                else if (p.third && tick<5800 && p.distress==null && p.rival!=null)
                    escort=new PointF(.45f*p.home.x+.55f*p.rival.x,.45f*p.home.y+.55f*p.rival.y);
                if (!wing.isEmpty() && p.aircraft() && p.distress==null && !p.noFly(point(wing.getFirst()),60))
                    escort=point(wing.getFirst());
                if (tick>6500 && tick-contact>1200 && (wing.isEmpty() || p.front<2)) {
                    if (patrol==null || tick>patrolEnds || p.route.visible(c,patrol) || p.noFly(patrol,100)) {
                        patrol=p.pools.stream().filter(q->!p.route.visible(c,q) && !p.noFly(q,105))
                                .min(Comparator.comparingDouble(q->.8*survey.getOrDefault(q,-4000)+distance(q,point(u)))).orElse(null);
                        patrolEnds=tick+1500;
                    }
                    if (patrol!=null) escort=patrol;
                }
                move(c,u,escort,90);
            } else {
                // A ground AA unit cannot follow a fast aircraft. Protect a reachable point instead.
                PointF guard=p.distress!=null ? p.distress : station;
                if (p.front==0 && p.distress==null && !p.mines.isEmpty()) {
                    guard=point(p.mines.get((int)(u.objectId%p.mines.size())));
                }
                PointF site=MechPlaybook.reachableNear(c,u,guard,List.of(),115);
                if (site!=null) move(c,u,site,120);
            }
        }
        if (routed) return;
        if (seen.stream().anyMatch(e->factory(e) || worker(e) || bank(e) || e.r()==AiUnits.commandCenter())) lastIndustry=tick;
        if (!wing.isEmpty()) {
            List<OrderableUnit> core=wing;
            if (wing.size()>=9 && !p.baseThreat() && (p.islands || tick-lastIndustry>850 || wing.size()>=14))
                core=detach(c,wing,seen);
            else if (!searches.isEmpty()) { searches.clear(); searchEnds.clear(); }
            strike(c,core,seen,station,known);
        }
    }

    /** Disperse spare planes to different stale cells. Visible workers take priority over the route. */
    private List<OrderableUnit> detach(AiContext c,List<OrderableUnit> wing,List<BaseUnit> seen) {
        int tick=c.tick();
        int cap=Math.min(tick-lastIndustry>1400 ? 15 : 8,wing.size()/(tick-lastIndustry>1400?3:5));
        List<OrderableUnit> scouts=wing.stream().filter(u->u.r()==light || u.r()==p.jet)
                .sorted(Comparator.comparingDouble(u->(searches.containsKey(u.objectId)?-1e8:0)
                        + (u.r()==light?-1e6:0) + u.objectId)).limit(cap).toList();
        searches.keySet().removeIf(id->scouts.stream().noneMatch(u->u.objectId==id));
        searchEnds.keySet().retainAll(searches.keySet());
        for (OrderableUnit u:scouts) {
            PointF here=point(u);
            BaseUnit target=seen.stream().filter(e->u.canAttackUnitType(e) && gap(u,e)<480 && (worker(e) || bank(e)
                            || factory(e) || hitsAir(e) && u.isWithinEngagementRange(e)))
                    .min(Comparator.comparingDouble(e -> gap(u,e)-(worker(e)?340:0))).orElse(null);
            if (target!=null) {
                fire(c,u,target);
                continue;
            }
            PointF next=searches.get(u.objectId);
            if (next==null || p.route.visible(c,next) || tick>=searchEnds.getOrDefault(u.objectId,0)
                    || distance(here,next)<110 || p.noFly(next,0)) {
                if (next!=null) survey.put(next,tick);
                searches.remove(u.objectId);
                double low=Double.POSITIVE_INFINITY;
                next=null;
                for (PointF m:marks) {
                    if (p.route.visible(c,m) || distance(here,m)<160 || p.noFly(m,50)) continue;
                    if (searches.values().stream().anyMatch(q->distance(m,q)<450)) continue;
                    double age=tick-survey.getOrDefault(m,-6500);
                    double score=distance(m,here) - .38*age - (p.pools.contains(m)?290:0);
                    if (score<low) {low=score;next=m;}
                }
                if (next==null) next=far;
                searches.put(u.objectId,next);
                searchEnds.put(u.objectId,tick+950+Math.round(distance(here,next)*1.3f));
            }
            move(c,u,next,75);
        }
        if (tick>wingReport && !scouts.isEmpty()) {
            wingReport=tick+3600;
            System.out.printf("TIDE_SWEEP team=%d tick=%d detached=%d army=%d%n",c.team().teamId,tick,scouts.size(),wing.size());
        }
        return wing.stream().filter(u->!scouts.contains(u)).toList();
    }

    private PointF station(AiContext c,List<BaseUnit> seen,PointF spear) {
        if (p.baseThreat()) return p.home;
        if (p.distress!=null) return p.distress;
        if (p.front>0 && !p.noFly(spear,10)) return spear;
        return p.mines.stream().map(MechPlaybook::point).min(Comparator.comparingDouble(q -> distance(q,p.center))).orElse(p.home);
    }

    private PointF observedHub;
    private int hubSeen;
    private void strike(AiContext c,List<OrderableUnit> wing,List<BaseUnit> seen,PointF station,List<PointF> known) {
        int tick=c.tick();
        if (p.islands) {
            if (observedHub!=null && (p.route.visible(c,observedHub) || tick-hubSeen>7800)) observedHub=null;
            for (BaseUnit e:seen) {
                if (e.r()==AiUnits.commandCenter()) {
                    observedHub=point(e);
                    hubSeen=tick;
                    break;
                }
            }
        }
        List<OrderableUnit> core=wing.stream().filter(u->u.r()!=light && u.currentHealth>.25*u.maxHealth).toList();
        OrderableUnit lead=(core.isEmpty()?wing:core).stream()
                .max(Comparator.comparingDouble(u->distance(point(u),p.home)+(u.r()==p.jet?420:0))).orElse(wing.getFirst());
        PointF head=point(lead);
        int close=(int)wing.stream().filter(u->gap(u,lead)<430 && u.r()!=light).count();
        if (close>=4 || core.size()>=8 && close>=3) commitUntil=tick+1120;
        boolean canDive=core.size()>=3 && tick<commitUntil;
        boolean finish=observedHub!=null && canDive && core.size()>=12 && !p.baseThreat();
        if (finish) {
            raidGoal=observedHub;
            raidUntil=tick+950;
        }
        if (core.size()>=4 && !canDive && tick>regroupUntil+420 && !p.baseThreat()) {
            rally=point(core.stream().min(Comparator.comparingDouble(u->Math.abs(distance(point(u),head)-285))).orElse(lead));
            regroupUntil=tick+620;
        }
        boolean forming=!canDive && core.size()>=4 && tick<regroupUntil && !p.baseThreat();
        if (raidGoal!=null && (tick>raidUntil || p.route.visible(c,raidGoal)
                && seen.stream().noneMatch(e->e.r().isBuildingUnit() && distance(point(e),raidGoal)<200))) raidGoal=null;
        BaseUnit choice=null;
        double best=Double.NEGATIVE_INFINITY;
        for (BaseUnit e:seen) {
            if (wing.stream().noneMatch(u->u.canAttackUnitType(e))) continue;
            boolean air=airborne(e), aa=hitsAir(e), building=e.r().isBuildingUnit();
            float d=gap(e,lead);
            double danger=assetDistance(e);
            boolean urgent=danger<400 && (hitsGround(e)||worker(e));
            if (!canDive && p.noFly(point(e),55) && !urgent && d>185) continue;
            int role=worker(e)?860:air && aa?790:bank(e)?490:aa?610:air?575:factory(e)?510:
                    e.r()==AiUnits.commandCenter()?235:building?120:420;
            if (p.third && !urgent && !canDive && d>650 && !air && !worker(e)
                    && !bank(e) && !factory(e) && !aa && e.r()!=AiUnits.commandCenter()) continue;
            if (p.third && worker(e) && d<600) role+=440;
            if (p.third && factory(e) && !aa) role+=210;
            double score=role+(urgent?560:0)+(d<200?460:0)+(e.objectId==focus?160:0)
                    -(d*.59) - Math.min(300,(e.currentHealth+e.shield)*.12);
            if (canDive && building) score+=e.r()==AiUnits.commandCenter()?1380:aa?1020:factory(e)?950:330;
            if (canDive && raidGoal!=null && distance(point(e),raidGoal)<220) score+=530;
            if (finish && e.r()==AiUnits.commandCenter()) score+=3800;
            if (canDive && !building && !aa && !worker(e)) score-=420;
            if (score>best) {best=score;choice=e;}
        }
        if (choice!=null) {
            focus=choice.objectId;
            targetMemo=point(choice);
            targetExpiry=tick+(choice.r().isBuildingUnit()?2200:245);
            if (!finish && choice.r().isBuildingUnit() && (raidGoal==null || hitsAir(choice) || choice.r()==AiUnits.commandCenter())) {
                raidGoal=targetMemo;
                raidUntil=tick+2450;
            }
        }
        boolean screening=choice==null && targetMemo!=null && tick<targetExpiry
                && !p.route.visible(c,targetMemo) && !p.noFly(targetMemo,60);
        PointF fallback=screening ? targetMemo : seek(c,head,known,canDive);
        if (canDive && (choice==null || !choice.r().isBuildingUnit()) && raidGoal!=null) fallback=raidGoal;
        if (forming) fallback=rally;
        if (tick<=3610 && !p.noFly(p.center,120) && !p.islands) fallback=p.center;
        if (p.third && !forming && !screening && p.rival!=null && !p.baseThreat()
                && !p.route.visible(c,p.rival) && (canDive || tick<12500 && !p.noFly(p.rival,70))) {
            fallback=canDive ? p.rival : p.pools.stream()
                    .filter(q->!p.route.visible(c,q) && !p.noFly(q,65) && distance(q,p.rival)>200)
                    .min(Comparator.comparingDouble(q->distance(q,p.rival)+.8*distance(q,head)))
                    .orElse(p.rival);
        }

        for (OrderableUnit u:wing) {
            boolean lightPlane=u.r()==light;
            if (u.r()==ship && u.currentEnergy<1f) recovery.put(u.objectId,tick+780);
            if (u.currentHealth<.23*u.maxHealth && !lightPlane && !recovery.containsKey(u.objectId)
                    && distance(point(u),p.home)>500) recovery.put(u.objectId,tick+410);
            BaseUnit threat=null;
            double closest=1e10;
            for (BaseUnit e:seen) {
                if (!(e instanceof OrderableUnit a) || airborne(e) || !hitsAir(e) || !ready(e)) continue;
                double risk=gap(u,e)-a.m();
                if (risk<closest) {closest=risk;threat=e;}
            }
            if (recovery.containsKey(u.objectId) && !(canDive && u.r()==p.jet)) {move(c,u,p.home,75);continue;}
            if (finish && !lightPlane && distance(point(u),observedHub)>450) {
                move(c,u,observedHub,85);
                continue;
            }
            if (forming && !lightPlane && distance(point(u),rally)>170 && closest>55) {
                move(c,u,rally,70);
                continue;
            }
            if (threat!=null && closest<(lightPlane?95:40) && (lightPlane || !canDive) && !p.baseThreat()) {
                double angle=Math.atan2(u.posY-threat.posY,u.posX-threat.posX);
                PointF safe=new PointF((float)(u.posX+215*Math.cos(angle)),(float)(u.posY+215*Math.sin(angle)));
                if (safe.x<40 || safe.y<40 || safe.x>p.center.x*2-40 || safe.y>p.center.y*2-40) safe=p.home;
                move(c,u,safe,70);
                continue;
            }
            BaseUnit nearby=seen.stream().filter(e->u.canAttackUnitType(e) && u.isWithinEngagementRange(e))
                    .max(Comparator.comparingDouble(e->(hitsAir(e)?500:worker(e)?320:0)
                            + (e.objectId==focus?280:0) - .14*(e.currentHealth+e.shield))).orElse(null);
            if (canDive && choice!=null && choice.r().isBuildingUnit() && u.canAttackUnitType(choice)
                    && gap(u,choice)<600 && !lightPlane) {
                fire(c,u,choice);continue;
            }
            if (canDive && raidGoal!=null && !lightPlane && !p.baseThreat() && distance(point(u),raidGoal)>380
                    && (nearby==null || !hitsAir(nearby))) {
                move(c,u,raidGoal,65);continue;
            }
            if (nearby!=null) {fire(c,u,nearby);continue;}
            if (canDive && raidGoal!=null && !lightPlane && !p.baseThreat()) {
                move(c,u,raidGoal,70);continue;
            }
            if (choice!=null && u.canAttackUnitType(choice) && (canDive || !p.noFly(point(choice),30)
                    || assetDistance(choice)<320)) {
                if (gap(u,choice)<550 || airborne(choice)) fire(c,u,choice);
                else move(c,u,point(choice),65);
                continue;
            }
            PointF target=fallback;
            if (target==null || !canDive && !lightPlane && p.raid() && p.distress!=null) target=station;
            if (!forming && tick>4200 && !lightPlane && wing.size()>1 && gap(u,lead)>650 && !p.noFly(head,10)) target=head;
            move(c,u,target,75);
        }
    }

    private PointF seek(AiContext c, PointF head,List<PointF> known,boolean canDive) {
        int tick=c.tick();
        if (waypoint!=null && tick<expires && !p.route.visible(c,waypoint)
                && (canDive || !p.noFly(waypoint,65))) return waypoint;
        if (waypoint!=null) survey.put(waypoint,tick);
        if (tick<lastSeek+110) return null;
        lastSeek=tick;
        PointF best=null;
        double low=Double.MAX_VALUE;
        for (PointF q:marks) {
            if (p.route.visible(c,q) || distance(q,head)<130 || !canDive && p.noFly(q,85)) continue;
            boolean mine=p.pools.contains(q);
            double age=Math.min(9800,tick-survey.getOrDefault(q,-6000));
            double score=.72*distance(head,q) + (tick<8500?.18*distance(p.center,q):0)
                    - (mine?620:0) - .36*age;
            if (score<low) { low=score;best=q; }
        }
        // Finish the initial mineral sweep before committing a wing to empty possible spawns.
        if (tick >= 12000 && known.isEmpty() && !p.baseThreat()) {
            for (PointF q : p.opening.candidates()) {
                if (survey.containsKey(q) || p.route.visible(c,q) || distance(q,head)<130
                        || !canDive && p.noFly(q,85)) continue;
                double score=.72*distance(head,q)-4350;
                if (score<low) { low=score;best=q; }
            }
        }
        for (PointF q:known) {
            if (!p.route.visible(c,q) && (canDive || !p.noFly(q,55))) {
                double score=.68*distance(head,q)-(canDive ? 6500 : 2550);
                if (score<low) {low=score;best=q;}
            }
        }
        if (best==null && canDive) best=far;
        waypoint=best;
        if (canDive && best!=null && known.contains(best) && raidGoal==null) {
            raidGoal=best;
            raidUntil=tick+3000;
            if (tick-lastMarch>=800) {
                lastMarch=tick;
                System.out.printf("TIDE_WING team=%d tick=%d x=%.0f y=%.0f%n",c.team().teamId,tick,best.x,best.y);
            }
        }
        expires=tick+2600;
        return best;
    }

    void move(AiContext c, OrderableUnit u,PointF dest,int tolerance) {
        if (dest==null) return;
        int now=c.tick();
        var wp=u.getCurrentWaypoint();
        int until=nextOrder.getOrDefault(u.objectId,0);
        if (wp!=null && wp.getCommandType()==UnitCommandType.move
                && Math.hypot(wp.getTargetX()-dest.x,wp.getTargetY()-dest.y)<tolerance) return;
        if (distance(point(u),dest)<tolerance) {
            if (wp!=null && now>=until && (wp.getCommandType()==UnitCommandType.attack ||
                    wp.getCommandType()==UnitCommandType.move
                    && Math.hypot(wp.getTargetX()-dest.x,wp.getTargetY()-dest.y)>230)) {
                c.orders().stop(u);
                nextOrder.put(u.objectId,now+100);
            }
            return;
        }
        if (now<until) return;
        if (!airborne(u) && !c.canReach(u,dest.x,dest.y)) return;
        if (!airborne(u) && previous.containsKey(u.objectId) && distance(dest,previous.get(u.objectId))<95
                && now<until+150) return;
        c.orders().move(dest.x,dest.y,u);
        previous.put(u.objectId,dest);
        nextOrder.put(u.objectId,now+(airborne(u)?48:150));
    }

    void fire(AiContext c, OrderableUnit u,BaseUnit e) {
        var wp=u.getCurrentWaypoint();
        if (wp!=null && wp.getCommandType()==UnitCommandType.attack && wp.getTargetUnit()==e) return;
        c.orders().attack(e,u);
        nextOrder.put(u.objectId,c.tick()+30);
    }
}
