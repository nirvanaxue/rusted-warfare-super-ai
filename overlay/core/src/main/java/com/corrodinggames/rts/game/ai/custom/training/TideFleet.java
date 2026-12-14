package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.units.UnitMovementType.*;

/** Pick shores by static connectivity, then check construction only under friendly vision. */
final class TideFleet {
    private record Coast(PointF berth, PointF land, short sea, double cost) {}
    private final TidePlan p;
    private final List<Coast> coast = new ArrayList<>();
    private final Map<Coast,Integer> avoid = new HashMap<>();
    private final UnitType dock = AiUnits.seaFactory();
    private final UnitType capital = AiUnits.resolve("heavyBattleship");
    private final UnitType antiAir = AiUnits.resolve("heavyAAShip");
    private final UnitType sub = AiUnits.resolve("heavySub");
    private final UnitType missile = UnitTypeEnum.missileShip;
    private Coast work;
    private long worker=-1;
    private int started, nextMove, nextTry, lastLaunch, saveUntil, nextSaving;
    private int lastDockCount;
    private boolean surveyed;
    private int seaSize;
    private boolean openWater;

    TideFleet(TidePlan plan) { p=plan; }

    private void survey(AiContext c) {
        surveyed=true;
        AiMapGraph graph=AiMapGraph.of(WATER);
        AiMapGraph earth=AiMapGraph.of(LAND);
        if (graph==null || earth==null || dock==null) return;
        int hx=AiMapGraph.worldToTileX(p.home.x), hy=AiMapGraph.worldToTileY(p.home.y);
        Map<Short,Integer> sites=new HashMap<>();
        // Bound work on very large custom maps. Never consult the unit or building cost layers here.
        for (int x=Math.max(2,hx-75);x<=Math.min(graph.width()-3,hx+75);x+=2) {
            for (int y=Math.max(2,hy-75);y<=Math.min(graph.height()-3,hy+75);y+=2) {
                if (!graph.passable(x,y) || !graph.passable(x+1,y) || !graph.passable(x-1,y)
                        || !graph.passable(x,y-1) || !graph.passable(x,y+1)) continue;
                float wx=AiMapGraph.tileCenterX(x), wy=AiMapGraph.tileCenterY(y);
                int area=AiMapGraph.regionSize(wx,wy,WATER);
                if (area<420) continue;
                short sea=AiMapGraph.regionId(wx,wy,WATER);
                PointF land=null;
                for (int r=2;r<=5 && land==null;r++) {
                    for (int k=0;k<8;k++) {
                        double a=k*Math.PI/4;
                        int i=x+(int)Math.round(r*Math.cos(a)), j=y+(int)Math.round(r*Math.sin(a));
                        if (!earth.passable(i,j)) continue;
                        float lx=AiMapGraph.tileCenterX(i), ly=AiMapGraph.tileCenterY(j);
                        if (AiMapGraph.sameRegion(p.home.x,p.home.y,lx,ly,LAND)) {
                            land=new PointF(lx,ly);
                            break;
                        }
                    }
                }
                if (land==null) continue;
                PointF berth=MechFactoryAssignment.constructionPoint(dock,wx,wy);
                int access=sites.computeIfAbsent(sea,z->access(z));
                if (access==0 && area<1500) continue;
                if (access>=2 && area>=.24*graph.width()*graph.height()) openWater=true;
                double cost=.74*distance(p.home,land)+.69*distance(berth,p.center)
                        -Math.min(10,access)*115-Math.min(8500,area)*.035;
                coast.add(new Coast(berth,land,sea,cost));
                seaSize=Math.max(seaSize,area);
            }
        }
        coast.sort(Comparator.comparingDouble(Coast::cost));
        if (coast.size()>240) coast.subList(240,coast.size()).clear();
        System.out.printf("TIDE_COAST team=%d area=%d sites=%d%n",c.team().teamId,seaSize,coast.size());
    }

    private int access(short sea) {
        int n=0;
        for (PointF q:p.pools) {
            if (distance(q,p.home)<500) continue;
            for (int k=0;k<12;k++) {
                double a=k*Math.PI/6;
                if (AiMapGraph.regionId(q.x+245*(float)Math.cos(a),q.y+245*(float)Math.sin(a),WATER)==sea) {
                    n++;
                    break;
                }
            }
            if (n>=10) break;
        }
        return n;
    }

    boolean assigned(OrderableUnit w) {return work!=null && w.objectId==worker;}

    private void releaseSite(int now, boolean built) {
        if (work!=null) {
            for (Coast other:coast) if (distance(other.berth,work.berth)<100) avoid.put(other,now+2700);
        }
        work=null;
        worker=-1;
        nextTry=now+(built?480:120);
    }

    private boolean construct(AiContext c,List<OrderableUnit> docks,List<OrderableUnit> workers,
                              List<OrderableUnit> free,List<BaseUnit> seen) {
        int now=c.tick();
        if (building(workers,dock)) return false;
        if (work==null && now>=nextTry && !free.isEmpty()) {
            nextTry=now+200;
            double best=Double.MAX_VALUE;
            for (Coast s:coast) {
                if (avoid.getOrDefault(s,0)>now || MechPlaybook.dangerous(seen,s.land,90)
                        || MechPlaybook.dangerous(seen,s.berth,50)
                        || docks.stream().anyMatch(h->distance(point(h),s.berth)<145)) continue;
                for (OrderableUnit w:free) {
                    if (w.r()!=AiUnits.builder() || !c.canReach(w,s.land.x,s.land.y)) continue;
                    double score=s.cost+distance(point(w),s.land)*.65;
                    if (score<best) {best=score;work=s;worker=w.objectId;}
                }
            }
            if (work!=null) {started=now;nextMove=0;}
        }
        if (work==null) return false;
        OrderableUnit w=workers.stream().filter(this::assigned).findFirst().orElse(null);
        if (w==null || now-started>2650 || MechPlaybook.dangerous(seen,work.land,50)) {
            releaseSite(now,false);
            return false;
        }
        if (distance(point(w),work.land)>72) {
            if (now>=nextMove) {
                nextMove=now+300;
                c.orders().move(work.land.x,work.land.y,w);
            }
            return false;
        }
        if (c.credits()<dock.c()) return !p.baseThreat() && now-started<1900;
        // Probe the visible shoreline at tile resolution. The construction anchor is on water.
        for (Coast s:coast) {
            if (s.sea!=work.sea || distance(s.berth,point(w))>215 || avoid.getOrDefault(s,0)>now) continue;
            for (int i=0;i<5;i++) {
                float x=s.berth.x+(i==1?20:i==2?-20:0);
                float y=s.berth.y+(i==3?20:i==4?-20:0);
                PointF tile=MechFactoryAssignment.constructionPoint(dock,x,y);
                if (!p.route.visible(c,tile) || !LandNavigation.reachesNear(c,w,tile,90)
                        || MechPlaybook.dangerous(seen,tile,50)) continue;
                if (c.orders().tryBuildBuilding(dock,tile.x,tile.y,w)) {
                    System.out.printf("TIDE_DOCK team=%d tick=%d pos=%.0f,%.0f%n",c.team().teamId,now,tile.x,tile.y);
                    releaseSite(now,true);
                    return true;
                }
            }
        }
        releaseSite(now,false);
        return false;
    }

    boolean update(AiContext c,List<OrderableUnit> own,List<OrderableUnit> workers,List<OrderableUnit> free,
                   List<BaseUnit> seen) {
        int now=c.tick();
        if (now<1950 || !p.islands && !p.navalPressure() && work==null && lastDockCount==0 && now<6800) return false;
        if (!surveyed) survey(c);
        if (coast.isEmpty() || (!openWater && !p.islands && !p.navalPressure() && work==null
                && lastDockCount==0)) return false;
        var docks=own.stream().filter(u->u.r()==dock).toList();
        if (lastDockCount>docks.size()) nextTry=now+200;
        lastDockCount=docks.size();
        int made=p.incomeCount;
        boolean pressured=p.navalPressure();
        boolean foothold=AiUnits.count(own,AiUnits.combatEngineer())>0;
        boolean reinforce=p.islands && (p.raid() && p.strikeCount>p.interceptors
                || p.observedAir()>=4 && p.recentAirLoss>=2 && p.interceptors<3);
        boolean shortOnWorkers=p.islands && !foothold && made<p.pools.size()
                && now>6400 && made<4 && p.jetCount>0 && !pressured;
        // Protect early island expansion when home income is scarce or many deposits still need workers.
        if (work==null && !pressured && now<13500 &&
                (p.maritime && !foothold || p.accessible<=1 && made<2 && !foothold)) return false;
        boolean start=made>=2 && now>=(p.maritime?6250:2450)
                || made>0 && (pressured || now>5500 && (foothold || now>13500));
        if (!p.islands && !pressured && (made<3 || p.front<2 || c.credits()<4500)) start=false;
        if (p.islands && (p.dockUnderPressure() || reinforce || shortOnWorkers)) start=false;
        int limit=made>=6 && c.credits()>7000 || pressured && made>=4 && c.credits()>4300 ? 2 : 1;
        if (work!=null || (start && docks.size()<limit && (!p.baseThreat() || pressured)
                && c.credits()>=(docks.isEmpty()?600:2500))) {
            if (construct(c,docks,workers,free,seen)) return true;
        }
        if (docks.isEmpty() || now<lastLaunch+55) return false;
        if (shortOnWorkers || reinforce && c.credits()<4800) return false;
        if (p.islands && made==1 && !foothold && !pressured && now<14500) return false;
        int ships=(int)p.army.stream().filter(u->u.getMovementType()==WATER).count();
        int need=Math.min(18,Math.max(2,made+(pressured?4:0)));
        if (p.islands && !pressured && c.credits()<8500)
            need=Math.min(need,made<5 ? 1 : 3);
        if (ships>=need) return false;
        boolean subSeen=seen.stream().anyMatch(u->u.getMovementType()==WATER
                && (u.r()==sub || u.r().v().toLowerCase(Locale.ROOT).contains("submarine")));
        for (OrderableUnit factory:docks) {
            if (!idle(factory)) continue;
            List<OrderableUnit> yard=List.of(factory);
            boolean novice=factory.getUpgradeLevel()==1;
            if (novice && ships==0 && !subSeen && make(c,yard,AiUnits.battleShip())) {
                lastLaunch=now;return true;
            }
            if (novice && (made>1 || pressured) && c.orders().tryUpgrade(factory,null)) {
                lastLaunch=now;
                return true;
            }
            if (novice) continue;
            if (p.raid() && p.interceptors==0 && c.credits()<3300) return false;
            if (now<lastLaunch+900 && !pressured && ships>=2 && c.credits()<7200) continue;
            UnitType choice;
            if (subSeen || (pressured && AiUnits.count(own,missile)<1)) choice=missile;
            else if (p.observedAir()>=3 && AiUnits.count(own,antiAir)<1+ships/5) choice=antiAir;
            else if (pressured && ships>=2 && AiUnits.count(own,sub)<1) choice=sub;
            else choice=capital;
            if (choice!=null && make(c,yard,choice)) {lastLaunch=now;saveUntil=0;return true;}
            if (!p.baseThreat() && !p.raid() && made>=2 && (!p.islands || foothold || pressured)
                    && ships<Math.min(4,need)
                    && now>nextSaving && (p.jetCount>=1 || pressured || now>9300)) {
                saveUntil=now+770;
                nextSaving=now+1900;
            }
            if (now<saveUntil && !p.baseThreat() && !p.raid()) return true;
            if (ships==0 && make(c,yard,AiUnits.battleShip())) {lastLaunch=now;return true;}
        }
        return false;
    }
}
