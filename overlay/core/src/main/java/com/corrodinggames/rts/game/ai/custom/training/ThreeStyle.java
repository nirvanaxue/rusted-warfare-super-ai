package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;

/** Three optional skirmish doctrines. Orders use only the acting side's fog, own units and static terrain. */
final class ThreeStyle {
    enum Line { AIR, MECH, TANK }
    private final Line line;
    private final PointF home;
    private final List<PointF> pools;
    private final List<PointF> landmarks;
    private final boolean disconnected, revised, homeAirDefense, adaptiveCrossing, specialist, counterEconomy, escortEconomy;
    private final List<PointF> sweep;
    private final Map<Long, AirDanger> aaMemory = new HashMap<>();
    private final Map<Long, PointF> lightGoals = new HashMap<>();
    private final Map<PointF, Integer> lightVisits = new HashMap<>();
    private record AirDanger(PointF at, float reach, int atTick) {}
    private int formationAt;
    private int lastGroundContact, nextAaPurchase;
    private long crossingScout=-1;
    private PointF crossingGoal;
    private int nextCrossingCheck;
    private final Set<PointF> crossingSeen = new HashSet<>();
    private final UnitType heavyHover, helicopter, mammoth;
    private int nextSafetyReport;
    private final UnitType primary, starter, interceptor, striker, laser, heavy, mechanic, hover, siege, tankAA, mechGun, bomber;
    private final Map<PointF, Integer> surveyed = new HashMap<>();
    private final Map<PointF, Integer> mineRetry = new HashMap<>();
    private PointF recon;
    private int reconBy;
    private int nextRecon, reportAt;
    private final Map<Long, PointF> claim = new HashMap<>();

    ThreeStyle(Line line, PointF home, List<PointF> pools, List<PointF> landmarks, boolean disconnected, boolean revised, boolean homeAirDefense, boolean adaptiveCrossing, boolean specialist, boolean counterEconomy, boolean escortEconomy) {
        this.line = line;
        this.home = home;
        this.pools = pools;
        this.landmarks = landmarks;
        this.disconnected = disconnected;
        this.revised = revised;
        this.homeAirDefense = homeAirDefense;
        this.adaptiveCrossing = adaptiveCrossing;
        this.specialist = specialist;
        this.counterEconomy = counterEconomy;
        this.escortEconomy = escortEconomy;
        var map=GameEngine.getInstance().tileMap;
        List<PointF> scan=new ArrayList<>();
        if(specialist && line==Line.TANK){
            for(float x=110;x<map.getWorldWidth();x+=175)
                for(float y=110;y<map.getWorldHeight();y+=175)scan.add(new PointF(x,y));
            scan.addAll(pools);
        }
        sweep=List.copyOf(scan);
        heavyHover=AiUnits.resolve("heavyHoverTank","c_heavyHoverTank");
        helicopter=AiUnits.resolve("c_helicopter","helicopter");
        mammoth=AiUnits.resolve("c_mammothTank","mammothTank");
        primary = switch (line) {
            case AIR -> UnitTypeEnum.airFactory;
            case MECH -> AiUnits.mechFactory();
            case TANK -> UnitTypeEnum.landFactory;
        };
        interceptor = AiUnits.resolve("c_interceptor", "interceptor");
        starter = switch (line) {
            case AIR -> AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
            case MECH -> AiUnits.mechGun();
            case TANK -> AiUnits.resolve("c_tank", "tank");
        };
        striker = AiUnits.resolve("missileAirship");
        bomber = AiUnits.resolve("bomber");
        laser = AiUnits.resolve("c_laserTank", "laserTank");
        heavy = UnitTypeEnum.heavyTank;
        mechanic = AiUnits.mechEngineer();
        hover = AiUnits.resolve("c_hovertank", "hoverTank");
        siege = AiUnits.resolve("heavyArtillery", "c_artillery", "artillery");
        tankAA = AiUnits.resolve("missileTank", "c_missileTank");
        mechGun = AiUnits.mechMinigun();
    }

    void economy(AiContext c, List<OrderableUnit> own, List<BaseUnit> seen) {
        var workers = own.stream().filter(u -> u.r() == UnitTypeEnum.builder).toList();
        var mines = own.stream().filter(ThreeStyle::mine).toList();
        long incomeSites = mines.stream().filter(ThreeStyle::finished).count();
        var army = own.stream().filter(ThreeStyle::fighter).toList();
        var plants = own.stream().filter(u -> u.r() == primary
                || line == Line.MECH && u.r() == AiUnits.mechFactoryT2()).toList();
        long airEnemies = seen.stream().filter(e -> air(e) && ThreeStyle.fighter(e)).count();
        long groundThreats = seen.stream().filter(e -> fighter(e) && !air(e) && distance(point(e), home) < 620f).count();
        long forts = seen.stream().filter(e -> e.r().isBuildingUnit() && e.r() != UnitTypeEnum.commandCenter && surface(e)).count();
        long shieldThreats = seen.stream().filter(e -> e.r() == mechGun || e.r() == AiUnits.plasmaTank()).count();
        long aaBuildings = seen.stream().filter(ThreeStyle::staticAA).count();
        boolean airBudget=counterEconomy && line==Line.AIR;
        boolean tankCounter=counterEconomy && line==Line.TANK;
        long affordableAir=count(army,starter)+count(army,helicopter)+count(army,UnitTypeEnum.gunShip);
        boolean attacked = groundThreats > 0 || seen.stream().anyMatch(e -> e.canAttack() && distance(point(e), home) < 340f);
        if (c.tick() >= reportAt) {
            reportAt = c.tick() + 1800;
            System.out.printf("RWAI_STYLE_STATE team=%d style=%s tick=%d mines=%d factories=%d funds=%.0f units=%s%n",
                c.team().teamId,line,c.tick(),incomeSites,plants.stream().filter(ThreeStyle::finished).count(),
                c.credits(),army.stream().map(u -> u.r().v()).sorted().reduce("",(a,b)->a+","+b));
        }
        boolean mineOrder = workers.stream().anyMatch(u -> pending(u, AiUnits.extractorT1())) || !claim.isEmpty();
        boolean plantOrder = workers.stream().anyMatch(u -> pending(u, primary));
        int needWorkers = incomeSites >= 3 && c.credits() >= 3100 ? 3 : 2;
        if (workers.size() < needWorkers && (!attacked || workers.isEmpty())) {
            if (queue(c, own.stream().filter(u -> u.r() == UnitTypeEnum.commandCenter).toList(),
                    UnitTypeEnum.builder, "WORKER")) return;
        }
        if (plants.isEmpty() && !plantOrder) {
            if (place(c, workers, seen, home, primary, "FACTORY")) return;
        }
        if (incomeSites == 0 && !mineOrder && claim(c, own, workers, seen, army, true)) return;
        if (escortEconomy && incomeSites<2 && !mineOrder && claim(c,own,workers,seen,army,true)) return;
        if (escortEconomy && !attacked && plants.size()==1 && !plantOrder && incomeSites>=2
                && count(army,starter)>=3 && c.credits()>=1700
                && place(c,workers,seen,home,primary,"DUAL_AIR_COLUMNS")) return;
        if (homeAirDefense && groundThreats >= 2 && incomeSites >= 1
                && count(own,AiUnits.turretT1()) < 2
                && workers.stream().noneMatch(w->pending(w,AiUnits.turretT1()))) {
            var nearest = seen.stream().filter(e->fighter(e) && !air(e))
                    .min(Comparator.comparingDouble(e->distance(point(e),home))).orElse(null);
            if (nearest != null) {
                float gap=Math.max(1,distance(point(nearest),home));
                var angle=new PointF(home.x+(nearest.posX-home.x)*160/gap,home.y+(nearest.posY-home.y)*160/gap);
                if(place(c,workers,seen,angle,AiUnits.turretT1(),"PROTECT_AIR_ECONOMY")) return;
            }
        }
        if (specialist && line==Line.TANK && c.tick()-lastGroundContact>15000
                && count(army,heavy)>=6 && c.credits()>=3200
                && count(own,UnitTypeEnum.airFactory)==0
                && workers.stream().noneMatch(w->pending(w,UnitTypeEnum.airFactory))
                && place(c,workers,seen,home,UnitTypeEnum.airFactory,"TANK_SPOTTER_FACTORY")) return;
        if(specialist && line==Line.TANK && count(army,AiUnits.resolve(AiUnits.LIGHT_GUNSHIP))<2
                && c.tick()-lastGroundContact>15000
                && queue(c,own.stream().filter(u->u.r()==UnitTypeEnum.airFactory).toList(),
                         AiUnits.resolve(AiUnits.LIGHT_GUNSHIP),"TANK_SPOTTER"))return;
        if (airEnemies > 0 && count(own, AiUnits.antiAirTurret()) < 1
                && (!adaptiveCrossing || c.tick() >= nextAaPurchase && workers.stream().noneMatch(w->pending(w,AiUnits.antiAirTurret())))
                && place(c, workers, seen, home, AiUnits.antiAirTurret(), "HOME_AA")) {
            if(adaptiveCrossing) nextAaPurchase=c.tick()+600;
            return;
        }

        for (OrderableUnit plant : plants) {
            if (!idle(plant)) continue;
            boolean advanced = line == Line.MECH ? plant.r() == AiUnits.mechFactoryT2() : plant.getUpgradeLevel() >= 2;
            if (line == Line.AIR && airEnemies > 0
                    && count(army,interceptor) + count(army,AiUnits.heavyInterceptor()) < Math.min(7,airEnemies+1)
                    && queue(c, List.of(plant), advanced ? AiUnits.heavyInterceptor() : interceptor, "AIR_COVER")) return;
            if (line == Line.MECH && airEnemies > 0 && count(army, AiUnits.mechMissile()) < Math.min(4, airEnemies + 1)
                    && queue(c, List.of(plant), AiUnits.mechMissile(), "MECH_COVER")) return;
            if (line == Line.TANK && advanced && airEnemies > 0 && count(army, tankAA) < Math.min(4,airEnemies+1)
                    && queue(c, List.of(plant), tankAA, "TANK_COVER")) return;

            long screen = airBudget ? affordableAir : count(army, starter);
            int screenNeed = line == Line.TANK ? 4 : airBudget ? 3 : 2;
            if (airBudget && !advanced && incomeSites>=1 && screen>=2 && count(army,helicopter)<1
                    && c.credits()>=1250 && queue(c,List.of(plant),helicopter,"CHEAP_DUAL_ROLE")) return;
            if (escortEconomy && !advanced && plants.stream().anyMatch(f->f.getUpgradeLevel()>=2)
                    && screen < 5 && queue(c,List.of(plant),starter,"UNUPGRADED_SCREEN")) return;
            if (!advanced && screen < screenNeed && queue(c,List.of(plant),starter,"OPENING_SCREEN")) return;
            if (!advanced && (!attacked || revised && line != Line.AIR && screen >= 3
                    && groundThreats <= screen) && (incomeSites >= 1 || c.credits() >= 3400)
                    && (screen >= screenNeed || c.credits() >= 5900)
                    && (!airBudget || incomeSites>=2 || c.credits()>=2700)
                    && (!escortEconomy || incomeSites>=2 && plants.stream().noneMatch(f->f.getUpgradeLevel()>=2))) {
                if (c.orders().tryUpgrade(plant, line == Line.MECH ? AiUnits.mechFactoryT2() : null)) {
                    note(c,"UPGRADE",plant.r());
                    return;
                }
            }
            if (attacked && line == Line.AIR && !advanced && queue(c,List.of(plant),starter,"HOLD")) return;
            if (attacked && line == Line.MECH && !advanced && queue(c,List.of(plant),starter,"HOLD")) return;
            if (attacked && line == Line.TANK && !advanced && queue(c,List.of(plant),starter,"HOLD")) return;
        }
        int wantMines = attacked ? 2 : 4;
        // Advance a travelling engineer's pending claim before spending on another.
        if (mines.size() < wantMines && (!mineOrder || !claim.isEmpty()) && claim(c, own, workers, seen, army, false)) return;

        if (!attacked && army.size() >= 3 && incomeSites >= 1) {
            long fabs = count(own,AiUnits.fabricatorT1()) + count(own,AiUnits.fabricatorT2()) + count(own,AiUnits.fabricatorT3());
            if (c.credits() >= 4200 && fabs < (disconnected ? 3 : 2)
                    && workers.stream().noneMatch(w->pending(w,AiUnits.fabricatorT1()))
                    && place(c,workers,seen,home,AiUnits.fabricatorT1(),"SAFE_INCOME")) return;
            if (!plantOrder && plants.size() < 2 && c.credits() >= 3500
                    && army.size() >= (line == Line.TANK ? 8 : 5)
                    && place(c,workers,seen,home,primary,"SECOND_FACTORY")) return;
            if (c.credits() >= 3500) for (var m : mines) {
                if (finished(m) && m.r() == AiUnits.extractorT1() && distance(point(m),home) < 620
                        && c.orders().tryUpgrade(m,AiUnits.extractorT2())) {
                    note(c,"MINE_UPGRADE",m.r()); return;
                }
            }
        }
        for (var plant : plants) {
            if (!idle(plant)) continue;
            boolean advanced = line == Line.MECH ? plant.r() == AiUnits.mechFactoryT2() : plant.getUpgradeLevel() >= 2;
            if (!advanced) {
                if (line == Line.TANK && disconnected && queue(c,List.of(plant),hover,"WATER_ACCESS")) return;
                if (count(army,starter) < (attacked ? 9 : 4) && queue(c,List.of(plant),starter,"SCREEN")) return;
                // Preserve the next tech purchase, instead of endlessly spending it on T1.
                continue;
            }
            if (line == Line.AIR) {
                if (airBudget && affordableAir<Math.min(7,3+(int)groundThreats) && count(army,striker)<3
                        && queue(c,List.of(plant),UnitTypeEnum.gunShip,"GUNSHIP_CORE")) return;
                if (airBudget && c.credits()<4600 && incomeSites<3 && count(army,UnitTypeEnum.gunShip)<5
                        && queue(c,List.of(plant),UnitTypeEnum.gunShip,"GUNSHIP_BUDGET")) return;
                if (aaBuildings >= 2 && count(army,striker) >= 2 && count(army,bomber) < 2
                        && queue(c,List.of(plant),bomber,"FORT_WING")) return;
                if (homeAirDefense && groundThreats >= 2 && count(army,UnitTypeEnum.gunShip) < 4
                        && queue(c,List.of(plant),UnitTypeEnum.gunShip,"DEFENSE_GUNSHIP")) return;
                if (revised && attacked && count(army,starter)<3 && count(army,striker)<3
                        && queue(c,List.of(plant),starter,"HOME_STRIKE")) return;
                if (queue(c,List.of(plant),striker,"STRIKE_WING")) return;
                if (count(army,starter) < 4 && (c.credits() < 1000 || attacked)
                        && queue(c,List.of(plant),starter,"STRIKE_SCREEN")) return;
            } else if (line == Line.MECH) {
                if (shieldThreats >= 2 && count(army,AiUnits.resolve("mechLightning")) == 0
                        && queue(c,List.of(plant),AiUnits.resolve("mechLightning"),"SHIELD_COUNTER")) return;
                boolean damagedMechs=army.stream().filter(u->u.r()==mechGun && u.currentHealth<u.maxHealth*.84f)
                        .limit(2).count()>=2;
                if ((!specialist || damagedMechs && count(army,mechGun)>=3)
                        && count(army,mechGun) >= 2 && count(own,mechanic) < (revised && count(army,mechGun)>=7 ? 2 : 1)
                        && queue(c,List.of(plant),mechanic,"REPAIR_SUPPORT")) return;
                if (groundThreats >= 5 && count(army,AiUnits.mechFlame()) < 1
                        && queue(c,List.of(plant),AiUnits.mechFlame(),"ANTI_SWARM")) return;
                if (forts >= 2 && count(army,AiUnits.mechArtillery()) < 2
                        && queue(c,List.of(plant),AiUnits.mechArtillery(),"FORT_BREAK")) return;
                if (queue(c,List.of(plant),mechGun,"MECH_CORE")) return;
            } else {
                if(adaptiveCrossing && (disconnected || c.tick()-lastGroundContact>8100)
                        && count(army,heavy)>=3 && count(army,heavyHover)<5 && c.credits()>=1600
                        && queue(c,List.of(plant),heavyHover,"WATER_RECON_RESERVE")) return;
                if (disconnected && count(army,hover) < 8 && queue(c,List.of(plant),hover,"WATER_ACCESS")) return;
                if (forts >= 2 && count(army,heavy) >= 2 && count(army,siege) < 2
                        && queue(c,List.of(plant),siege,"SIEGE_SUPPORT")) return;
                if (tankCounter && shieldThreats >= 1 && count(army,mammoth)<2 && count(army,heavy)>=2
                        && queue(c,List.of(plant),mammoth,"ANTI_SHIELD_MAMMOTH")) return;
                if (!tankCounter && shieldThreats >= 2 && count(army,laser) < 1 && count(army,heavy) >= 2
                        && queue(c,List.of(plant),laser,"HIGH_VALUE_FIRE")) return;
                if (queue(c,List.of(plant),heavy,"TANK_CORE")) return;
                if (attacked && queue(c,List.of(plant),starter,"HOLD")) return;
            }
        }
    }

    private boolean claim(AiContext c,List<OrderableUnit> own,List<OrderableUnit> workers,List<BaseUnit> seen,
                          List<OrderableUnit> army,boolean first) {
        var type = AiUnits.extractorT1();
        if (type==null || c.credits() < type.c()) return false;
        claim.keySet().removeIf(id -> workers.stream().noneMatch(w->w.objectId==id));
        for (var w:workers) {
            if (w.getCurrentWaypoint()!=null) continue;
            PointF marked = claim.remove(w.objectId);
            var sorted=pools.stream().filter(p->p==marked || !claim.containsValue(p))
                .sorted(Comparator.comparingDouble(p-> p==marked ? -1 : distance(p,home) + distance(p,point(w))*.2f)).toList();
            for(var p:sorted) {
                if (c.tick() < mineRetry.getOrDefault(p,0) || own.stream().anyMatch(u->mine(u)&&distance(p,point(u))<40)
                    || seen.stream().anyMatch(u->distance(p,point(u))<45 || surface(u)&&distance(p,point(u))<230)) continue;
                if (!first && distance(p,home)>600 && army.stream().noneMatch(u->distance(p,point(u))<430)) continue;
                float d=distance(p,point(w));
                if(d<180 && c.orders().tryBuildBuilding(type,p.x,p.y,w)) {
                    mineRetry.put(p,c.tick()+660);
                    note(c,"CLAIM",type); return true;
                }
                PointF q=reachableEdge(c,w,p,105);
                if(d>=140 && q!=null && distance(q,point(w))>22) {
                    claim.put(w.objectId,p);
                    c.orders().move(q.x,q.y,w); return true;
                }
                mineRetry.put(p,c.tick()+450);
            }
        }
        return false;
    }

    void tactics(AiContext c, List<OrderableUnit> own, List<BaseUnit> seen) {
        var army=own.stream().filter(ThreeStyle::fighter).sorted(Comparator.comparingLong(u->u.objectId)).toList();
        var force=army.stream().filter(u->u.canAttackSurfaceUnits()).toList();
        if(army.isEmpty())return;
        var map=GameEngine.getInstance().tileMap;
        if(adaptiveCrossing && seen.stream().anyMatch(e->force.stream().filter(u->u.r()==heavy)
                .limit(6).anyMatch(u->u.isWithinEngagementRange(e) || reachableEdge(c,u,point(e),100)!=null))) {
            lastGroundContact=c.tick();
        }
        if(adaptiveCrossing && c.tick()>=nextCrossingCheck) {
            nextCrossingCheck=c.tick()+240;
            var scout=army.stream().filter(u->u.r()==heavyHover || specialist && air(u))
                    .max(Comparator.comparingDouble(u->u.currentHealth+(air(u)?10000f:0f))).orElse(null);
            if(scout!=null && (disconnected || c.tick()-lastGroundContact>8100)){
                var marks=air(scout) && !sweep.isEmpty()?sweep:landmarks;
                for(var p:marks) if(map.isWorldPointVisibleForTeam(p.x,p.y,c.team()))crossingSeen.add(p);
                if(scout.objectId != crossingScout || crossingGoal==null || crossingSeen.contains(crossingGoal)){
                    crossingScout=scout.objectId;
                    crossingGoal=marks.stream().filter(p->distance(p,home)>500 && !crossingSeen.contains(p)
                                    && (air(scout) || reachableEdge(c,scout,p,115)!=null))
                            .min(Comparator.comparingDouble(p->distance(p,point(scout)))).orElse(null);
                    if(crossingGoal!=null)System.out.printf("RWAI_STYLE_CROSSING team=%d tick=%d scout=%d x=%.0f y=%.0f%n",
                            c.team().teamId,c.tick(),crossingScout,crossingGoal.x,crossingGoal.y);
                }
            } else {crossingScout=-1;crossingGoal=null;}
        }
        if(c.tick()>=nextRecon) {
            nextRecon=c.tick()+200;
            for(var p:landmarks)if(map.isWorldPointVisibleForTeam(p.x,p.y,c.team()))surveyed.put(p,c.tick());
            if(recon==null || c.tick()>reconBy || map.isWorldPointVisibleForTeam(recon.x,recon.y,c.team())){
                var lead=force.isEmpty()?army.getFirst():force.getFirst();
                recon=landmarks.stream().filter(p->distance(p,home)>300
                        && (air(lead) || reachableEdge(c,lead,p,100)!=null))
                    .min(Comparator.comparingDouble(p->surveyed.getOrDefault(p,-2400) + distance(p,point(lead))*.31)).orElse(null);
                reconBy=c.tick()+800;
            }
        }
        if(specialist && line==Line.AIR){
            for(var u:seen) if(staticAA(u) && u instanceof OrderableUnit aa)
                aaMemory.put(u.objectId,new AirDanger(point(u),aa.m(),c.tick()));
            aaMemory.entrySet().removeIf(e->c.tick()-e.getValue().atTick()>5200);
            lightGoals.keySet().removeIf(id->army.stream().noneMatch(u->u.objectId==id));
        }
        for(var eng:own) {
            if(eng.r()!=mechanic || !eng.canExecuteMovementCommands()) continue;
            var wounded=force.stream().filter(u->u.currentHealth < u.maxHealth*.82f && distance(point(u),point(eng))<520)
                    .min(Comparator.comparingDouble(u->u.currentHealth/u.maxHealth)).orElse(null);
            if(wounded!=null && (eng.getCurrentWaypoint()==null || eng.getCurrentWaypoint().getTargetUnit()!=wounded))
                c.orders().repair(wounded,eng);
            else if(wounded==null && !force.isEmpty() && distance(point(eng),point(force.getFirst()))>190)
                go(c,eng,reachableEdge(c,eng,point(force.getFirst()),130),false);
        }
        boolean ready=force.size()>=(line==Line.AIR?2:line==Line.MECH?2:4);
        long strikeCount = revised && line==Line.AIR ? count(army,striker) : 0;
        if (revised && line==Line.AIR && strikeCount>=4 && formationAt==0) formationAt=c.tick();
        if (revised && line==Line.AIR && strikeCount<2) formationAt=0;
        BaseUnit screenTarget=null;
        if(escortEconomy){
            screenTarget=seen.stream().filter(e->fighter(e)&&!air(e))
                .filter(e->distance(point(e),home)<590 || own.stream().anyMatch(m->mine(m)
                        && finished(m) && distance(point(m),point(e))<285))
                .min(Comparator.comparingDouble(e->distance(point(e),home)+e.currentHealth*.8)).orElse(null);
        }
        for(int i=0;i<army.size();i++) {
            var u=army.get(i); var here=point(u);
            boolean airUnit=air(u);
            if(escortEconomy && screenTarget!=null && (u.r()==starter || u.r()==UnitTypeEnum.gunShip)
                    && CombatMatchup.canFight(u,screenTarget)
                    && !airLaneUnsafe(here,point(screenTarget),0)) {
                var w=u.getCurrentWaypoint();
                if(w==null || w.getTargetUnit()!=screenTarget)c.orders().attack(screenTarget,u);
                continue;
            }
            if(specialist && line==Line.AIR && (u.r()==starter || counterEconomy && u.r()==helicopter) && i<2
                    && c.tick()<14400 && sortie(c,u,seen))continue;
            var threats=seen.stream().filter(e->e instanceof OrderableUnit oe && CombatMatchup.canFight(oe,u)).toList();
            var safeMine=own.stream().filter(m->mine(m) && finished(m)
                        && threats.stream().noneMatch(e->distance(point(e),point(m))<240))
                .max(Comparator.comparingDouble(m->distance(home,point(m)))).orElse(null);
            PointF rally=safeMine==null?home:point(safeMine);
            double hp=u.currentHealth/u.maxHealth;
            if ((hp<.38 && distance(home,here)>270) || airUnit && hp<.78
                        && threats.stream().filter(ThreeStyle::staticAA).filter(e->dRange(e,here)<80).limit(2).count()>=2) {
                go(c,u,airUnit?home:reachableEdge(c,u,rally,100),false);continue;
            }
            var target=seen.stream().filter(e->CombatMatchup.canFight(u,e))
                .filter(e-> airUnit || u.isWithinEngagementRange(e) || reachableEdge(c,u,point(e),100)!=null)
                .filter(e-> ready || distance(home,point(e))<650 || air(e) || u.isWithinEngagementRange(e))
                .min(Comparator.comparingDouble(e->score(u,e,threats,here))).orElse(null);
            if (homeAirDefense && (u.r()==UnitTypeEnum.gunShip || u.r()==starter) && target!=null
                    && distance(home,point(target))>880 && force.size()<7) {
                go(c,u,new PointF((rally.x+home.x)/2,(rally.y+home.y)/2),false);
                continue;
            }
            if (revised && line==Line.AIR && airUnit && u.r()==striker && strikeCount<4
                    && (formationAt==0 || c.tick()-formationAt>2200)
                    && (target==null || distance(home,point(target))>860)) {
                PointF muster = new PointF(rally.x+(home.x-rally.x)*.30f, rally.y+(home.y-rally.y)*.30f);
                if (distance(here,muster)>200) go(c,u,muster,false);
                if (c.tick()>=nextSafetyReport) {
                    nextSafetyReport=c.tick()+800;
                    System.out.printf("RWAI_STYLE_MUSTER team=%d tick=%d wing=%d%n",c.team().teamId,c.tick(),strikeCount);
                }
                continue;
            }
            if(target!=null){
                float gap=distance(here,point(target));
                if(revised && line==Line.TANK && u.r()==siege && !u.isWithinEngagementRange(target)
                        && force.stream().noneMatch(h->h.r()==heavy&&distance(point(h),here)<245)) {
                    var guard=force.stream().filter(h->h.r()==heavy)
                        .min(Comparator.comparingDouble(h->distance(point(h),here))).orElse(null);
                    if(guard!=null)go(c,u,reachableEdge(c,u,point(guard),145),true);
                    continue;
                }
                if(line==Line.MECH && u.r()==mechGun && gap<115 && fighter(target)
                        && target instanceof OrderableUnit foe && CombatMatchup.canFight(foe,u) && hp<.70
                        && distance(home,here)>135) {
                    float len=Math.max(1,gap); PointF back=new PointF(here.x+(here.x-target.posX)*115/len,
                        here.y+(here.y-target.posY)*115/len);
                    if(c.canReach(u,back.x,back.y)){go(c,u,back,true);continue;}
                }
                var w=u.getCurrentWaypoint();
                if(w==null || w.getCommandType()!=UnitCommandType.attack || w.getTargetUnit()!=target)
                    c.orders().attack(target,u);
                continue;
            }
            // While assembling, the leading scout gets a route; others cover a productive mine.
            PointF goal=adaptiveCrossing && u.objectId==crossingScout && crossingGoal!=null
                    ? crossingGoal : (ready || i==0) && recon!=null ? recon : rally;
            PointF dest=airUnit?goal:reachableEdge(c,u,goal,95);
            if(dest!=null && distance(here,dest)>50) go(c,u,dest,true);
        }
    }

    // An opening light aircraft uses separate mine waypoints and only known AA circles.
    private boolean sortie(AiContext c,OrderableUnit pilot,List<BaseUnit> seen){
        var here=point(pilot);
        if(pilot.currentHealth<pilot.maxHealth*.55f)return false;
        var prey=seen.stream().filter(u->mine(u)||u.r()==UnitTypeEnum.builder)
                .filter(u->CombatMatchup.canFight(pilot,u) && distance(here,point(u))<500
                        && !airLaneUnsafe(here,point(u),25))
                .min(Comparator.comparingDouble(u->distance(here,point(u))-(mine(u)?95:0))).orElse(null);
        if(prey!=null){
            var w=pilot.getCurrentWaypoint();
            if(w==null || w.getTargetUnit()!=prey){
                c.orders().attack(prey,pilot);
                note(c,"EXPOSED_INCOME_SORTIE",prey.r());
            }
            return true;
        }
        var goal=lightGoals.get(pilot.objectId);
        if(goal!=null && distance(here,goal)<135){
            lightVisits.put(goal,c.tick()); lightGoals.remove(pilot.objectId);goal=null;
        }
        if(goal==null || airLaneUnsafe(here,goal,35)){
            goal=pools.stream().filter(q->distance(home,q)>620 && !lightGoals.containsValue(q)
                    && c.tick()-lightVisits.getOrDefault(q,-2401)>2400 && !airLaneUnsafe(here,q,35))
                    .min(Comparator.comparingDouble(q->distance(here,q))).orElse(null);
            if(goal!=null)lightGoals.put(pilot.objectId,goal);
        }
        if(goal==null)return false;
        go(c,pilot,goal,false);
        return true;
    }
    private boolean airLaneUnsafe(PointF from,PointF to,float buffer){
        float dx=to.x-from.x,dy=to.y-from.y,n=dx*dx+dy*dy;
        for(var a:aaMemory.values()){
            float t=n==0?0:Math.clamp(((a.at().x-from.x)*dx+(a.at().y-from.y)*dy)/n,0,1);
            if(Math.hypot(from.x+t*dx-a.at().x,from.y+t*dy-a.at().y)<a.reach()+buffer)return true;
        }
        return false;
    }

    private double score(OrderableUnit u,BaseUnit e,List<BaseUnit> threats,PointF here){
        double s=distance(here,point(e));
        if(distance(home,point(e))<580 && fighter(e))s-=380;
        if(line==Line.AIR){
            if(mine(e)||e.r()==UnitTypeEnum.builder)s-=330;
            if(homeAirDefense && fighter(e) && !air(e) && distance(home,point(e))<700)s-=500;
            if(homeAirDefense && fighter(e) && e.r()==heavy && distance(home,point(e))<1000)s-=150;
            if(air(e))s-=180;
            if(air(u)&&!air(e))s+=threats.stream().filter(ThreeStyle::staticAA)
                .filter(aa->dRange(aa,point(e))<32 && aa!=e).count()*335;
        }else{
            if(mine(e)||e.r()==UnitTypeEnum.builder)s-=145;
            if(e.r().isBuildingUnit() && surface(e) && u.m()>220)s-=300;
            if(u.r()==heavy&&!e.r().isBuildingUnit()&&surface(e))s-=150;
            if(counterEconomy&&u.r()==mammoth&&(e.r()==mechGun||e.r()==AiUnits.plasmaTank()))s-=325;
        }
        return s + e.currentHealth/(double)Math.max(1,e.maxHealth)*65;
    }

    private boolean place(AiContext c,List<OrderableUnit> workers,List<BaseUnit> seen,PointF anchor,UnitType type,String action){
        if(type==null||c.credits()<type.c())return false;
        for(var w:workers)if(w.getCurrentWaypoint()==null){
            for(int n=0;n<36;n++){
                double a=n*Math.PI/6;
                float r=85+55*(n/12);
                float x=AiMapGraph.tileCenterX(AiMapGraph.worldToTileX(anchor.x+r*(float)Math.cos(a)));
                float y=AiMapGraph.tileCenterY(AiMapGraph.worldToTileY(anchor.y+r*(float)Math.sin(a)));
                if(!c.canReach(w,x,y)||seen.stream().anyMatch(e->surface(e)&&distance(point(e),new PointF(x,y))<180))continue;
                if(c.orders().tryBuildBuilding(type,x,y,w)){note(c,action,type);return true;}
            }
        }return false;
    }
    private boolean queue(AiContext c,List<OrderableUnit> plants,UnitType u,String reason){
        if(u==null||c.credits()<u.c())return false;
        for(var f:plants)if(idle(f) && c.orders().tryProduceUnit(u,f)){
            note(c,reason,u);return true;
        }return false;
    }
    private void note(AiContext c,String reason,UnitType u){
        System.out.printf("RWAI_STYLE_ORDER team=%d style=%s tick=%d action=%s unit=%s%n",c.team().teamId,line,c.tick(),reason,u.v());
    }
    private static PointF reachableEdge(AiContext c,OrderableUnit u,PointF p,float d){
        PointF best=null;float low=Float.MAX_VALUE;
        for(int i=0;i<8;i++){double a=i*Math.PI/4;float x=p.x+d*(float)Math.cos(a),y=p.y+d*(float)Math.sin(a);
            float dist=distance(point(u),new PointF(x,y));
            if(dist<low&&c.canReach(u,x,y)){low=dist;best=new PointF(x,y);}
        }return best;
    }
    private static void go(AiContext c, OrderableUnit u,PointF p,boolean fire){
        if(p==null)return;
        var w=u.getCurrentWaypoint();
        if(w!=null && w.getCommandType()==(fire?UnitCommandType.attackMove:UnitCommandType.move)
                && distance(new PointF(w.getTargetX(),w.getTargetY()),p)<45)return;
        if(fire)c.orders().attackMove(p.x,p.y,u);else c.orders().move(p.x,p.y,u);
    }
    private static float dRange(BaseUnit e,PointF p) {
        return distance(point(e),p)-(e instanceof OrderableUnit o?o.m():0);
    }
    private static boolean pending(OrderableUnit u,UnitType type){
        var w=u.getCurrentWaypoint();return w!=null&&w.getCommandType()==UnitCommandType.build&&w.getBuildUnitType()==type;
    }
    private static long count(List<OrderableUnit> us,UnitType type){return us.stream().filter(u->u.r()==type).count();}
    private static boolean finished(BaseUnit u){return u.buildProgress>=1;}
    private static boolean mine(BaseUnit u){return u.r()==UnitTypeEnum.extractor||u.r().p();}
    private static boolean idle(OrderableUnit u){return finished(u)&&u instanceof FactoryQueueInterface q&&q.dy();}
    private static boolean fighter(BaseUnit u){return AiUnits.isCombatUnit(u);}
    private static boolean air(BaseUnit u){return u.getMovementType()==UnitMovementType.AIR;}
    private static boolean surface(BaseUnit u){return u instanceof OrderableUnit o&&o.canAttack()&&o.canAttackSurfaceUnits();}
    private static boolean staticAA(BaseUnit u){return u.r().isBuildingUnit()&&u instanceof OrderableUnit o&&o.canAttack()&&o.canAttackFlyingUnits();}
    private static PointF point(BaseUnit u){return new PointF(u.posX,u.posY);}
    private static float distance(PointF a,PointF b){return (float)Math.hypot(a.x-b.x,a.y-b.y);}
}
