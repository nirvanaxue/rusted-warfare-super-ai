package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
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

/** Per-team situation model. Enemy memory consists of immutable observations, never live references. */
final class TidePlan {
    final PointF home;
    final PointF center;
    final List<PointF> pools;
    final MapPreview.Opening opening;
    final LandNavigation route = new LandNavigation();
    final UnitType jet = AiUnits.amphibiousJet();
    final UnitType fighter = AiUnits.resolve("c_interceptor","interceptor");
    final UnitType laser = AiUnits.resolve("mechLaser");
    final UnitType shield = AiUnits.resolve("mechHeavyMissile");
    private final Map<Long, Sight> sightings = new LinkedHashMap<>();
    private final Map<PointF, Integer> lost = new LinkedHashMap<>();
    private List<PointF> lastMines = List.of();
    private int lastRaid = -10000;
    private int lastFighter = -10000;
    private int lastArmor = -10000;
    private int lastTower = -10000;
    private int lastBaseAttack = -10000;
    private int lastObservation;
    private int prevAir;
    private int airPeak;
    private int now;
    int airCount;
    int strikeCount;
    int meleeCount;
    int groundCount;
    int towerCount;
    int jetCount;
    int guns;
    int lasers;
    int front;
    int interceptors;
    int incomeCount;
    boolean rich;
    boolean crisis;
    PointF distress;
    PointF workshop;
    PointF raid;
    int raidTick;
    List<OrderableUnit> mines = List.of();
    List<OrderableUnit> army = List.of();

    record Sight(PointF at, int tick, float reach, boolean aa, boolean tower, boolean building) {}

    final boolean islands;
    final int nearby;
    final int accessible;
    final boolean cluster;
    final boolean maritime;
    final boolean shortList;
    final boolean remoteFields;
    private int fixedSince=-1;
    private int lastMobile=-10000;
    private int lastCluster=-10000;
    private int evidence;
    private final Map<Long,Sight> fortifications=new LinkedHashMap<>();
    // Do not slow down against mobile pressure just because static defenses were sighted.
    boolean standoff() {
        return !islands && now-lastCluster<5800 && now-lastMobile>2850 && !baseThreat();
    }

    boolean buildReserve() {
        return standoff() && now>8100 && (evidence>=4 || incomeCount*3<=accessible
                || now>17000 && now-lastMobile>4200);
    }

    boolean emergencyAir() {
        return !islands && observedAir()>=5 && (raid() || strikeCount>=2);
    }

    boolean patient() {return standoff() && (evidence>=3 || now-lastMobile>3000);}

    private boolean openHub(PointF q) {
        for (Sight s:fortifications.values()) if (s.aa && distance(q,s.at)<s.reach+145) return false;
        return true;
    }
    boolean weakHub(PointF q) {return standoff() && jetCount>=3 && openHub(q) && airPeak<=1;}
    boolean covered(PointF q,float buffer) {
        for (Sight s:fortifications.values()) if (s.tower && distance(q,s.at)<s.reach+buffer) return true;
        return false;
    }

    /** Approach a previously seen position only if the unit can hold outside known coverage. */
    PointF siegePost(AiContext c, OrderableUnit unit) {
        PointF best=null;
        double low=Double.MAX_VALUE;
        for (Sight target:fortifications.values()) {
            float reach=unit.m()-18;
            if (reach<100 || target.tower && target.reach+28>=reach) continue;
            double toward=Math.atan2(home.y-target.at.y,home.x-target.at.x);
            for (int i=-4;i<=4;i++) {
                double angle=toward+i*.34;
                PointF q=new PointF(target.at.x+reach*(float)Math.cos(angle),
                        target.at.y+reach*(float)Math.sin(angle));
                if (covered(q,22) || !c.canReach(unit,q.x,q.y)) continue;
                double cost=distance(point(unit),q)+.23*distance(q,home);
                if (cost<low) {low=cost;best=q;}
            }
        }
        return best;
    }
    private int lastSurface = -10000;
    private int lastAirfield = -10000;
    private int recentAir;
    int observedAir() { return now-lastAirfield<4800 ? Math.max(recentAir,airPeak) : airPeak; }
    boolean navalPressure() { return now-lastSurface<4600; }
    final String style;
    final boolean third;
    final PointF rival;
    PointF crossing;
    private int crossingUntil;
    void protect(PointF q) {
        if (crossing==null || now>crossingUntil || distance(crossing,q)<150) {
            crossing=q;
            crossingUntil=now+540;
        }
    }
    int recentAirLoss;
    private int previousWing;
    private int lastAirLoss=-9000;
    private int dockLosses;
    private int dockCount;
    private int lastDockLoss=-9000;
    boolean dockUnderPressure() {return dockLosses>0 && now-lastDockLoss<3000;}
    int lostCount() { return lost.size(); }
    int groundedAA() {
        int n = 0;
        for (Sight s : sightings.values()) if (s.aa && now-s.tick<2250) n++;
        return n;
    }

    TidePlan(PointF home, PointF center, List<PointF> pools, boolean islands, int team) {
        this.home = home;
        this.center = center;
        this.pools = pools;
        opening = com.corrodinggames.rts.gameFramework.GameEngine.getInstance()
                .tileMap.crimsonPreview.opening(home, pools);
        int adjusted = 0;
        for (float cost : opening.adjustments()) if (cost != 0) adjusted++;
        System.out.printf("TIDE_BRIEF team=%d candidates=%d adjusted=%d%n",
                team, opening.candidates().size(), adjusted);
        this.islands = islands;
        style = System.getProperty("tide.style." + team, "balanced");
        var map=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().tileMap;
        third = OfflineActor.MOBILE || Boolean.getBoolean("ct3.active."+team);
        int publicSeat = Integer.getInteger("ct3.rival."+team,-1);
        if (OfflineActor.MOBILE) {
            var roster=com.corrodinggames.rts.game.PlayerTeam.getTeams();
            if (roster.size()==2) for (var seat:roster)
                if (seat.teamId!=team && !seat.isTeamSpectator) publicSeat=seat.teamId;
        }
        rival = third ? map.crimsonPreview.publicRival(team,publicSeat,home) : null;
        List<PointF> landPools=pools.stream().filter(q->
                (AiMapGraph.sameRegion(home.x,home.y,q.x+map.tileWorldSizeX,q.y,UnitMovementType.LAND)
                || AiMapGraph.sameRegion(home.x,home.y,q.x-map.tileWorldSizeX,q.y,UnitMovementType.LAND)
                || AiMapGraph.sameRegion(home.x,home.y,q.x,q.y+map.tileWorldSizeY,UnitMovementType.LAND)
                || AiMapGraph.sameRegion(home.x,home.y,q.x,q.y-map.tileWorldSizeY,UnitMovementType.LAND))).toList();
        accessible=landPools.size();
        nearby=(int)landPools.stream().filter(q->distance(home,q)<590f).count();
        cluster=nearby>=5;
        remoteFields=!islands && nearby==0 && accessible<=2048 && landPools.stream().anyMatch(a->
                landPools.stream().anyMatch(b->b!=a && distance(a,b)<300));
        maritime=cluster && islands;
        // A short list of potential land starts makes early scouting and harassment affordable.
        shortList=!islands && !cluster && !opening.candidates().isEmpty() && opening.candidates().size()<=3;
        System.out.printf("TIDE_OPENING team=%d scoutFirst=%s%n",team,shortList);
        System.out.printf("TIDE_TERRAIN team=%d local=%d island=%s%n",team,nearby,islands);
    }

    static boolean airborne(BaseUnit e) { return e.getMovementType() == UnitMovementType.AIR; }
    static boolean hitsGround(BaseUnit e) {
        return e instanceof OrderableUnit a && a.canAttack() && a.canAttackSurfaceUnits();
    }
    static boolean hitsAir(BaseUnit e) {
        return e instanceof OrderableUnit a && a.canAttack() && a.canAttackFlyingUnits();
    }
    static boolean ready(BaseUnit e) { return e.buildProgress >= 1f; }
    static boolean worker(BaseUnit e) { return e.r() == AiUnits.builder() || e.r().l() && !e.r().isBuildingUnit(); }

    void observe(AiContext c, List<OrderableUnit> own, List<BaseUnit> seen, List<OrderableUnit> allMines) {
        now = c.tick();
        if (now>crossingUntil) crossing=null;
        rich = c.team().getEconomyMultiplier() * c.team().getSpectatorEnergyFactor() >= 1.0f;
        mines = allMines;
        workshop=own.stream().filter(u->u.r()==AiUnits.repairBay() && ready(u))
                .findFirst().map(MechPlaybook::point).orElse(null);
        army = own.stream().filter(u -> !u.r().isBuildingUnit() && ready(u) && u.canAttack()
                && u.canExecuteMovementCommands()).toList();
        guns = AiUnits.count(own,AiUnits.mechMinigun());
        lasers = AiUnits.count(own,laser);
        front = guns + lasers + AiUnits.count(own,AiUnits.mechFlame());
        jetCount = AiUnits.count(own,jet);
        interceptors = AiUnits.countBoth(own,fighter,AiUnits.heavyInterceptor());
        if (islands) {
            int wing=(int)army.stream().filter(TidePlan::airborne).count();
            if (now-lastAirLoss>1900) recentAirLoss=0;
            if (wing<previousWing) {
                lastAirLoss=now;
                recentAirLoss=Math.min(15,recentAirLoss+previousWing-wing);
            }
            previousWing=wing;
            int yards=AiUnits.count(own,AiUnits.seaFactory());
            if (now-lastDockLoss>4500) dockLosses=0;
            if (yards<dockCount) {
                lastDockLoss=now;
                dockLosses++;
            }
            dockCount=yards;
        }
        incomeCount = (int) mines.stream().filter(TidePlan::ready).count();
        for (PointF site : lastMines) {
            if (mines.stream().noneMatch(u -> distance(point(u),site) < 36)) {
                lost.put(site,now);
            }
        }
        lastMines = mines.stream().map(MechPlaybook::point).toList();
        lost.entrySet().removeIf(e -> now-e.getValue()>6500 || lastMines.stream().anyMatch(p -> distance(e.getKey(),p)<36));
        if (now - lastObservation >= 100) {
            lastObservation = now;
            fortifications.entrySet().removeIf(entry -> {
                Sight q=entry.getValue();
                return now-q.tick>7800 || route.visible(c,q.at)
                        && seen.stream().noneMatch(e->e.objectId==entry.getKey());
            });
            sightings.entrySet().removeIf(entry -> {
                Sight s = entry.getValue();
                return now - s.tick > (s.building ? 6600 : 950) || route.visible(c,s.at)
                        && seen.stream().noneMatch(e -> e.objectId==entry.getKey());
            });
        }
        airCount = strikeCount = groundCount = meleeCount = towerCount = 0;
        for (BaseUnit e : seen) {
            boolean air = airborne(e);
            if (e.getMovementType()==UnitMovementType.WATER || e.r()==AiUnits.seaFactory()) lastSurface=now;
            boolean anti = hitsAir(e);
            boolean structure = e.r().isBuildingUnit();
            boolean attack = hitsGround(e);
            if (!structure && attack && distance(point(e),home)<distance(center,home)+300) lastMobile=now;
            if (structure && e.r()!=AiUnits.commandCenter() && (anti || attack)) {
                float range=e instanceof OrderableUnit a ? a.m() : 0;
                fortifications.put(e.objectId,new Sight(point(e),now,range,anti,attack,true));
            }
            if (air && e.canAttack()) {
                airCount++;
                if (attack) strikeCount++;
                if (anti) lastFighter = now;
            }
            if (!air && attack && !structure) {
                groundCount++;
                if (e.r().c() < 1800) meleeCount++;
                if (e.r().c() >= 3000) lastArmor = now;
            }
            if (structure && attack && e.r() != AiUnits.commandCenter()) {
                towerCount++;
                lastTower = now;
            }
            if (structure || attack || anti) {
                float range = e instanceof OrderableUnit armed ? armed.m() : 0;
                sightings.put(e.objectId, new Sight(point(e), now, range, anti && !air, structure && attack, structure));
            }
            if (attack && distance(point(e),home)<500) lastBaseAttack = now;
        }
        evidence=fortifications.size();
        if (!islands && evidence>=2 && fortifications.values().stream().anyMatch(q->q.tower)) {
            if (fixedSince<0) fixedSince=now;
            if (evidence>=3 || now-fixedSince>500) {
                if (now-lastCluster>=5800)
                    System.out.printf("TIDE_FORT team=%d tick=%d seen=%d%n",c.team().teamId,now,evidence);
                lastCluster=now;
            }
        } else fixedSince=-1;
        if (strikeCount>0) lastRaid = now;
        if (airCount>0) prevAir = now;
        if (now - prevAir > 2100) airPeak = 0;
        airPeak = Math.max(airPeak,airCount);
        if (now-lastAirfield>4800) recentAir=0;
        if (airCount>0 || seen.stream().anyMatch(u->u.r()==AiUnits.airFactory())) {
            lastAirfield=now;
            recentAir=Math.max(recentAir,airCount);
        }
        distress = mines.stream().filter(m -> m.currentHealth < .90f*m.maxHealth && ready(m)
                        || seen.stream().anyMatch(e -> distance(point(m),point(e)) < 365
                            && (worker(e) || hitsGround(e))))
                .min(Comparator.comparingDouble(m -> distance(point(m),home) + m.currentHealth*.15))
                .map(MechPlaybook::point).orElse(null);
        if (distress!=null) {
            raid=distress;
            raidTick=now;
        }
        if (now-raidTick>420) raid=null;
        crisis = now-lastBaseAttack<570 || incomeCount<2 && now>8800;
    }

    boolean aircraft() { return now - lastFighter < 2350 || now-lastRaid < 2700; }
    boolean raid() { return now - lastRaid < 2000; }
    boolean armor() { return now - lastArmor < 1800; }
    boolean siege() { return now - lastTower < 2600; }
    boolean baseThreat() { return now - lastBaseAttack < 470; }
    int airPeak() { return airPeak; }
    java.util.Collection<Sight> contacts() { return sightings.values(); }
    boolean recentlyLost(PointF p) { return lost.keySet().stream().anyMatch(q -> distance(p,q)<40); }
    boolean contested(PointF p) {
        return sightings.values().stream().anyMatch(s -> s.tower && distance(p,s.at)<s.reach+55);
    }
    boolean noFly(PointF p, float margin) {
        for (Sight s:sightings.values()) {
            if (!s.aa) continue;
            float dx=p.x-s.at.x,dy=p.y-s.at.y,r=s.reach+margin;
            if (r>0 && dx*dx+dy*dy<r*r) return true;
        }
        return false;
    }
}
