package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.*;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.*;

/** Separate candidate: allocate credits by opportunity cost; direct squads using local contact. */
public final class ArenaAllocator implements AiStrategy {
    public static final int CODE = 91;
    private static final String ID = "rwai.arena.allocator.v1";
    private static final List<UnitTypeEnum> GROUND = List.of(UnitTypeEnum.tank, UnitTypeEnum.artillery,
            UnitTypeEnum.hoverTank, UnitTypeEnum.heavyTank);
    private static final List<UnitTypeEnum> AIR = List.of(UnitTypeEnum.helicopter, UnitTypeEnum.airShip,
            UnitTypeEnum.gunShip);
    private static final double[] ANGLES = {0, 1, 2, 3, 4, 5, 6, 7};
    private record Bid(double utility, int credits, OrderableUnit executor, RunnableOrder command) {}
    private record Role(UnitType type, double demand) {}
    @FunctionalInterface private interface RunnableOrder { boolean issue(); }

    private float hx, hy;
    private List<PointF> deposits = List.of();
    private ArenaCohort cohort;
    private ArenaRecon recon;
    private ArenaTempo tempo;
    private ArenaAirEscort escort;
    private ArenaIslandSupply islandSupply;
    private ArenaIslandBridge islandBridge;
    private ArenaIslandFerry islandFerry;
    private boolean focus, economy, drill, investor, recovery, maintenance, hadFactory, beam, mix, resolved, supply, hoverAccess;
    private boolean antiAirBuilding, antiAirFlight, antiAirScout, openingPortfolio;
    private int airThreatUntil;
    private int airPressure;
    private int moveAfter, scoutIndex, nextSpend;
    private int builds, production, upgrades, moves;
    private OrderableUnit supplyWorker;
    private PointF supplySite;
    private int supplyExpires;
    private int supplyCheck;
    private final Map<PointF,Integer> supplyCooldown = new IdentityHashMap<>();

    static boolean accepts(String name) {
        return Set.of("arena-allocator", "arena-no-focus", "arena-fixed-economy", "arena-cohort", "arena-allocator-drill", "arena-cohort-drill", "arena-investor", "arena-rebuild", "arena-maintain", "arena-beam", "arena-mix", "arena-resolved", "arena-supply", "arena-recon", "arena-tempo", "arena-amphibious", "arena-intercept", "arena-flak", "arena-scout-screen", "arena-escort", "arena-intercept-drill", "arena-escort-drill", "arena-portfolio", "arena-portfolio-escort", "arena-portfolio-island", "arena-portfolio-island-bridge", "arena-portfolio-island-bridge-cash", "arena-portfolio-island-ferry", "arena-portfolio-island-ferry-first").contains(name);
    }

    public static AiDefinition definition() {
        return AiDefinition.custom(CODE, ID, "Arena Allocator", "竞技场·机会分配", ArenaAllocator::new);
    }

    @Override public String id() { return ID; }

    @Override public void onStart(AiContext c, boolean restored) {
        String mode = System.getProperty("rwai.policy." + c.team().teamId, "arena-allocator");
        drill = mode.endsWith("-drill");
        investor = mode.equals("arena-investor");
        mix = mode.equals("arena-mix");
        supply = mode.equals("arena-supply");
        antiAirBuilding = mode.equals("arena-flak");
        openingPortfolio = mode.startsWith("arena-portfolio");
        antiAirFlight = mode.startsWith("arena-intercept") || mode.startsWith("arena-escort") || openingPortfolio;
        antiAirScout = mode.equals("arena-scout-screen");
        resolved = mode.equals("arena-resolved") || mix || supply || mode.equals("arena-recon") || mode.equals("arena-tempo") || mode.equals("arena-amphibious") || antiAirFlight || antiAirBuilding || antiAirScout;
        beam = mode.equals("arena-beam") || resolved;
        maintenance = mode.equals("arena-maintain");
        recovery = mode.equals("arena-rebuild") || maintenance;
        focus = !mode.equals("arena-no-focus");
        economy = !mode.equals("arena-fixed-economy");
        // AiContext.resourcePools returns approach anchors, not construction
        // centers. Read public resource geometry and copy the mutable points.
        var map = GameEngine.getInstance().tileMap;
        var centers = new ArrayList<PointF>();
        for (var tile : map.unitObjects) {
            var origin = map.tileToWorldPoint(tile);
            centers.add(new PointF(origin.x + map.halfTileWorldSizeX, origin.y + map.halfTileWorldSizeY));
        }
        deposits = List.copyOf(centers);
        var own = c.ownUnits();
        var home = own.stream().filter(u -> u.r() == UnitTypeEnum.commandCenter).findFirst()
                .orElse(own.isEmpty() ? null : own.get(0));
        if (home != null) { hx = home.posX; hy = home.posY; }
        if (mode.startsWith("arena-escort") || mode.equals("arena-portfolio-escort")) escort = new ArenaAirEscort(hx, hy);
        if (mode.startsWith("arena-cohort") || investor || recovery || beam) cohort = new ArenaCohort(hx, hy);
        if (mode.equals("arena-recon") || mode.equals("arena-tempo")) recon=new ArenaRecon(hx,hy);
        if (mode.equals("arena-tempo")) tempo=new ArenaTempo(hx,hy);
        if (mode.equals("arena-amphibious") || antiAirFlight || antiAirBuilding || antiAirScout) {
            var at = own.stream().filter(u->u.r().l()).findFirst().orElse(home);
            if(at!=null)hoverAccess=ArenaMobility.preferHover(at.posX,at.posY,deposits,c.team().teamId);
        }
        if (hoverAccess && mode.startsWith("arena-portfolio-island"))
            islandSupply=new ArenaIslandSupply(hx,hy,deposits);
        if (hoverAccess && mode.startsWith("arena-portfolio-island-bridge")
                && ArenaMobility.landApproaches(hx,hy,deposits)<=1)
            islandBridge=new ArenaIslandBridge(hx,hy,mode.endsWith("-cash"));
        if (hoverAccess && mode.startsWith("arena-portfolio-island-ferry")
                && ArenaMobility.landApproaches(hx,hy,deposits)<=1)
            islandFerry=new ArenaIslandFerry(hx,hy,deposits,mode.endsWith("-first"));
    }

    private static double dist(float x, float y, float a, float b) {
        return Math.hypot(x - a, y - b);
    }
    private static double dist(BaseUnit a, BaseUnit b) { return dist(a.posX, a.posY, b.posX, b.posY); }
    private static boolean fighter(OrderableUnit u) {
        return u.canExecuteMovementCommands() && u.canAttack() && !u.r().isBuildingUnit();
    }
    private static long friendlyGuard(List<OrderableUnit> own) {
        return own.stream().filter(ArenaAllocator::fighter).count();
    }
    private static long count(List<OrderableUnit> own, UnitType type) {
        return own.stream().filter(u -> u.r() == type).count();
    }

    // Use the same acting-team threshold as BaseUnit visibility. Never query
    // building placement in fog: the engine's collision check can reveal occupants.
    static boolean mayPlace(AiContext c, float x, float y) {
        var map = GameEngine.getInstance().tileMap;
        byte[][] fog = c.team().fogOfWarData;
        if (!map.fogEnabled || fog == null) return false;
        // Require a visible margin around the footprint, not just the center.
        for (int dx = -45; dx <= 45; dx += 15) for (int dy = -45; dy <= 45; dy += 15) {
            map.setCursorTileIndexFromWorldPoint(x + dx, y + dy);
            int i = map.cursorTileX, j = map.cursorTileY;
            if (i < 0 || i >= fog.length || j < 0 || j >= fog[i].length || fog[i][j] >= 5) return false;
        }
        return true;
    }

    private boolean near(AiContext c, OrderableUnit u, UnitType t) {
        for (float radius : new float[]{85, 125, 165}) for (double k : ANGLES) {
            double a = k * Math.PI / 4;
            float x = u.posX + (float)(radius * Math.cos(a));
            float y = u.posY + (float)(radius * Math.sin(a));
            if (mayPlace(c, x, y) && c.orders().tryBuildBuilding(t, x, y, u)) return true;
        }
        return false;
    }

    static PointF poolApproach(AiContext c, OrderableUnit u, PointF p) {
        PointF best = null;
        double shortest = Double.POSITIVE_INFINITY;
        for (double a : ANGLES) {
            double radians = a * Math.PI / 4;
            float x = p.x + (float)(60 * Math.cos(radians)), y = p.y + (float)(60 * Math.sin(radians));
            double d = dist(u.posX, u.posY, x, y);
            if (d > 40 && d < shortest && c.canReach(u, x, y)) {
                shortest = d;
                best = new PointF(x, y);
            }
        }
        return best;
    }

    private boolean openingOrder(AiContext c, List<OrderableUnit> own, List<BaseUnit> visible,
                                 UnitType extractor, double multiplier, boolean threat) {
        var builder = own.stream().filter(u -> u.r().l() && u.buildProgress >= 1 &&
                !u.canNotBeGivenOrdersByPlayer() && u.getCurrentWaypoint() == null).findFirst().orElse(null);
        var factories = own.stream().filter(u -> u.r() == UnitTypeEnum.landFactory && u.buildProgress >= 1).toList();
        var factory = factories.stream().filter(u -> u instanceof com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface q
                && q.dy()).findFirst().orElse(null);
        if (builder == null && factory == null && !openingPortfolio) return false; // keep native work going
        PointF point = null;
        double route = 0;
        if (builder != null) for (var p : deposits) {
            double d = dist(builder.posX,builder.posY,p.x,p.y);
            if (d > 290 || (point != null && d >= route) || !mayPlace(c,p.x,p.y)
                    || own.stream().anyMatch(u -> u.r().p() && dist(u.posX,u.posY,p.x,p.y)<42)
                    || visible.stream().anyMatch(e -> e.canAttack() && dist(e.posX,e.posY,p.x,p.y)<200)) continue;
            point=p; route=d;
        }
        int mines=(int)own.stream().filter(u->u.r().p() && u.buildProgress>=1).count();
        int army=(int)friendlyGuard(own);
        double baseIncome=own.stream().filter(u->u.r()==UnitTypeEnum.commandCenter && u.buildProgress>=1)
                .mapToDouble(u->u.getCreditIncomeRate()*60/com.corrodinggames.rts.game.PlayerTeam.resourceIncomeRatePeriod).sum();
        boolean hasBuilder=own.stream().anyMatch(u->u.r().l() && u.buildProgress>=1);
        int mineSeconds=17+(int)Math.ceil(route/Math.max(.35,builder==null ? 1 : builder.getMoveSpeed())/60);
        UnitType openingTank=hoverAccess ? UnitTypeEnum.hoverTank : resolved ? AiUnits.resolve("c_tank","tank") : UnitTypeEnum.tank;
        if(openingTank==null) openingTank=UnitTypeEnum.tank;
        if(openingPortfolio) {
            var airFactories=own.stream().filter(u->u.r()==UnitTypeEnum.airFactory && u.buildProgress>=1).toList();
            var airFactory=airFactories.stream().filter(u->u instanceof com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface q
                    && q.dy()).findFirst().orElse(null);
            var flight=AiUnits.resolve("c_interceptor","interceptor");
            if(flight!=null && (builder!=null || factory!=null || airFactory!=null)) {
                int armor=(int)own.stream().filter(ArenaAllocator::fighter)
                        .filter(u->u.getMovementType()!=UnitMovementType.AIR).count();
                int activeScreen=(int)own.stream().filter(u->u.r()==flight && u.buildProgress>=1).count();
                boolean construction=count(own,UnitTypeEnum.landFactory)>factories.size()
                        || count(own,UnitTypeEnum.airFactory)>airFactories.size();
                var d=ArenaOpeningPortfolio.solve(new ArenaOpeningPortfolio.View(c.credits(),mines,factories.size(),
                        airFactories.size(),armor,activeScreen,extractor.c(),UnitTypeEnum.landFactory.c(),
                        UnitTypeEnum.airFactory.c(),openingTank.c(),flight.c(),mineSeconds,multiplier,
                        baseIncome,point!=null,hasBuilder,builder!=null&&!construction,factory!=null,
                        airFactory!=null,threat));
                boolean accepted=switch(d.first()) {
                    case MINE -> builder!=null && point!=null && c.orders().tryBuildBuilding(extractor,point.x,point.y,builder);
                    case LAND -> builder!=null && near(c,builder,UnitTypeEnum.landFactory);
                    case AIR -> builder!=null && near(c,builder,UnitTypeEnum.airFactory);
                    case ARMOR -> factory!=null && c.orders().tryProduceUnit(openingTank,factory);
                    case INTERCEPTOR -> airFactory!=null && c.orders().tryProduceUnit(flight,airFactory);
                    case WAIT -> !factories.isEmpty() && airFactories.isEmpty()
                            && c.credits()<UnitTypeEnum.airFactory.c();
                };
                if(accepted) {
                    nextSpend=c.tick()+45;
                    System.out.printf("RWAI_PORTFOLIO team=%d tick=%d first=%s forecast_land=%d forecast_air=%d armor=%d screen=%d%n",
                            c.team().teamId,c.tick(),d.first(),d.land(),d.air(),d.armor(),d.interceptors());
                    return true;
                }
            }
        }
        var input = new ArenaOpeningSearch.View(c.credits(), mines, factories.size(), army, multiplier,
                baseIncome, threat, extractor.c(), UnitTypeEnum.landFactory.c(), openingTank.c(),
                mineSeconds, point!=null, hasBuilder, builder!=null && count(own,UnitTypeEnum.landFactory)==factories.size(),
                factory!=null);
        var decision=ArenaOpeningSearch.solve(input);
        var action=decision.first();
        boolean ok=switch(action) {
            case MINE -> builder!=null && point!=null && c.orders().tryBuildBuilding(extractor,point.x,point.y,builder);
            case FACTORY -> builder!=null && near(c,builder,UnitTypeEnum.landFactory);
            case TANK -> factory!=null && c.orders().tryProduceUnit(openingTank,factory);
            // WAIT is meaningful with less cash than these executable actions.
            // Don't idle with cash and no reachable observed mine.
            case WAIT -> point!=null && factories.size()>0 && c.credits()<extractor.c();
        };
        if(ok) {
            nextSpend = c.tick() + (action == ArenaOpeningSearch.Action.WAIT ? 110 : 45);
            if (action != ArenaOpeningSearch.Action.WAIT)
                System.out.printf("RWAI_BEAM team=%d tick=%d first=%s horizon=%d mines=%d factories=%d army=%d cash=%d%n",
                        c.team().teamId,c.tick(),action,decision.horizon(),decision.mines(),decision.factories(),
                        decision.tanks(),decision.cash());
        }
        return ok;
    }

    /** Choose requested roles by unmet resource value, using the engine's actual action set. */
    private static void mixedProduction(AiContext c, List<OrderableUnit> own, List<BaseUnit> enemies,
                                        OrderableUnit factory, List<Bid> bids, double pressure) {
        double armor=0, flying=0, staticThreat=0;
        for(var u:enemies) if(u.canAttack()) {
            if(u.r().o()==UnitMovementType.AIR) flying+=u.r().c();
            else if(u.r().isBuildingUnit()) staticThreat+=u.r().c();
            else armor+=Math.max(0,u.r().c()-600);
        }
        var options=List.of(
                new Role(AiUnits.resolve("c_tank","tank"), 1.04 + Math.min(.7,pressure/80)),
                new Role(AiUnits.resolve("c_artillery","artillery"), .88 + Math.min(1.8,(armor+staticThreat)/4600)),
                new Role(UnitTypeEnum.hoverTank, .76),
                new Role(AiUnits.resolve("c_heavyTank","heavyTank"), .8 + Math.min(.8,armor/4300)),
                new Role(AiUnits.resolve("c_laserTank","laserTank"), .36 + Math.min(.9,armor/5500)),
                new Role(AiUnits.resolve("c_heavyHoverTank","heavyHoverTank"), .43 + Math.min(.8,flying/4200))
        );
        for(var role:options) {
            var t=role.type();
            if(t==null || factory.getUnitAction(t)==null) continue;
            // Count both current and in-production units so two factories
            // needn't independently overbuy the same missing role.
            double invested=AiUnits.count(own,t)*Math.max(200,t.c());
            double utility=76+pressure+38*role.demand()/(1+invested/950) - Math.log1p(t.c()/450.)*5;
            bids.add(new Bid(utility,t.c(),factory,()-> {
                if(!c.orders().tryProduceUnit(t,factory)) return false;
                System.out.printf("RWAI_MIX team=%d tick=%d factory=%d requested=%s cost=%d%n",
                        c.team().teamId,c.tick(),factory.objectId,t.v(),t.c());
                return true;
            }));
        }
        if(c.credits()>2250+5*pressure && !enemies.isEmpty()) {
            bids.add(new Bid(94+Math.min(18,armor/420),2000,factory,
                    () -> c.orders().tryUpgrade(factory,null)));
        }
    }

    /** Allocate a single bounded expansion job from public terrain and current contacts. */
    private boolean forwardSupply(AiContext c, List<OrderableUnit> own, List<BaseUnit> visible, UnitType extractor) {
        int tick=c.tick();
        if(tick<supplyCheck) return false;
        supplyCheck=tick+130;
        if(supplyWorker!=null && (supplyWorker.isDead || tick>=supplyExpires || visible.stream()
                .anyMatch(e->e.canAttack() && dist(e.posX,e.posY,supplySite.x,supplySite.y)<245))) {
            supplyCooldown.put(supplySite,tick+1800);
            supplyWorker=null; supplySite=null;
        }
        if (extractor==null || c.credits()<extractor.c()
                || own.stream().filter(u->u.r().p()).count()>=6
                || friendlyGuard(own)<4) return false;
        if(supplyWorker==null && visible.stream().anyMatch(e->e.canAttack() && dist(hx,hy,e.posX,e.posY)<470)) return false;
        if(supplyWorker==null) {
            double top=Double.NEGATIVE_INFINITY;
            for(var worker:own) {
                if(!worker.r().l()||!worker.canExecuteMovementCommands()||worker.getCurrentWaypoint()!=null)continue;
                for(var p:deposits) {
                    double d=dist(worker.posX,worker.posY,p.x,p.y);
                    if(d<200 || d>1040 || tick<supplyCooldown.getOrDefault(p,0)
                            || own.stream().anyMatch(u->u.r().p() && dist(u.posX,u.posY,p.x,p.y)<43)
                            || visible.stream().anyMatch(e->(e.canAttack() && dist(e.posX,e.posY,p.x,p.y)<300)
                                    || (e.r().p() && dist(e.posX,e.posY,p.x,p.y)<43))) continue;
                    var approach=poolApproach(c,worker,p);
                    if(approach==null)continue;
                    double nearestGuard=own.stream().filter(ArenaAllocator::fighter)
                            .mapToDouble(u->dist(u.posX,u.posY,p.x,p.y)).min().orElse(1200);
                    double score=300-d*.25-Math.min(950,nearestGuard)*.15;
                    if(score>top) {top=score;supplyWorker=worker;supplySite=p;}
                }
            }
            if(supplyWorker==null)return false;
            supplyExpires=tick+3200;
        }
        var worker=supplyWorker; var p=supplySite;
        if(own.stream().anyMatch(u->u.r().p() && dist(u.posX,u.posY,p.x,p.y)<43)) {
            supplyWorker=null;supplySite=null;return false;
        }
        if(mayPlace(c,p.x,p.y) && c.orders().tryBuildBuilding(extractor,p.x,p.y,worker)) {
            System.out.printf("RWAI_SUPPLY team=%d tick=%d order=build x=%.0f y=%.0f%n",c.team().teamId,tick,p.x,p.y);
            supplyCooldown.put(p,tick+3200);supplyWorker=null;supplySite=null;nextSpend=tick+40;return true;
        }
        if(worker.getCurrentWaypoint()==null) {
            var approach=poolApproach(c,worker,p);
            if(approach!=null && dist(worker.posX,worker.posY,p.x,p.y)>110) {
                c.orders().move(approach.x,approach.y,worker);
                System.out.printf("RWAI_SUPPLY team=%d tick=%d order=approach x=%.0f y=%.0f%n",c.team().teamId,tick,p.x,p.y);
                return true;
            }
        }
        return false;
    }

    @Override public void onEconomy(AiContext c, float frames) {
        if (drill || c.tick() < nextSpend) return;
        var all = c.ownUnits();
        var own = islandFerry==null?all:all.stream().filter(u->!islandFerry.leases(u)).toList();
        var visible = c.visibleEnemies();
        var bids = new ArrayList<Bid>();
        long land = count(own, UnitTypeEnum.landFactory), air = count(own, UnitTypeEnum.airFactory);
        long mines = own.stream().filter(u -> u.r().p()).count();
        long builders = own.stream().filter(u -> u.r().l()).count();
        long hostileAir = visible.stream().filter(e -> e.canAttack() && e.r().o() == UnitMovementType.AIR).count();
        if (antiAirBuilding || antiAirFlight || antiAirScout) {
            int groundAttackers = (int) visible.stream().filter(e -> e.r().o()==UnitMovementType.AIR
                    && e instanceof OrderableUnit u && u.canAttackSurfaceUnits() && u.canAttack()).count();
            if(groundAttackers>0) {
                airThreatUntil=c.tick()+4500;
                airPressure=Math.max(groundAttackers, airPressure);
            } else if(c.tick()>=airThreatUntil) {
                airPressure=0;
            }
        }
        boolean airAlert = (antiAirFlight || antiAirBuilding || antiAirScout) && c.tick()<airThreatUntil && airPressure>0;
        UnitType interceptor = antiAirFlight ? AiUnits.resolve("c_interceptor","interceptor") : null;
        UnitType battery = antiAirBuilding ? AiUnits.antiAirTurret() : null;
        UnitType screeningScout = antiAirScout ? AiUnits.resolve("scout") : null;
        // Queue-aware cap: buy a small dual-role screen from the existing line;
        // do not spend on another factory or interrupt the planned opening.
        boolean needScreen = airAlert && screeningScout != null && builders >= 1
                && AiUnits.count(own,screeningScout) < Math.min(5, 1 + airPressure);

        long hostileStatic = visible.stream().filter(e -> e.canAttack() && e.r().isBuildingUnit()).count();
        long homePressure = visible.stream().filter(e -> e.canAttack()
                && dist(e.posX, e.posY, hx, hy) < 520).count();
        double pressure = Math.min(4, homePressure) * 15.0;
        boolean noFactory = land + air == 0;
        List<OrderableUnit> shells = List.of();
        boolean factoryCrisis = false;
        if (maintenance) {
            var ownFactories = own.stream().filter(x -> x.r() == UnitTypeEnum.landFactory
                    || x.r() == UnitTypeEnum.airFactory).toList();
            boolean online = ownFactories.stream().anyMatch(x -> x.buildProgress >= 1);
            hadFactory |= online;
            factoryCrisis = hadFactory && !online;
            if (factoryCrisis) shells = ownFactories;
        }
        var pools = deposits;
        UnitType extractor = AiUnits.extractorT1();
        // Read the published room setting, not the opponent's economy.
        double incomeMultiplier = GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier;
        if (islandFerry!=null && islandFerry.advance(c,all,visible,airAlert,extractor)) {
            nextSpend=c.tick()+45;
            return;
        }
        if (islandBridge!=null && islandBridge.budget(c,own,visible,airAlert)) {
            nextSpend=c.tick()+45;
            return;
        }
        if (islandSupply!=null) {
            if (airAlert) islandSupply.abort(c);
            else if (islandSupply.spend(c,own,visible,extractor,incomeMultiplier)) {
                nextSpend=c.tick()+35;
                return;
            }
        }
        int heldMineBudget = islandSupply==null ? 0 : islandSupply.reserve(extractor);
        if (beam && heldMineBudget==0 && (!airAlert || antiAirScout) && c.tick() < 9000 && extractor != null &&
                openingOrder(c, own, visible, extractor, incomeMultiplier, pressure > 0)) return;
        if (supply && c.tick()>=9000 && forwardSupply(c,own,visible,extractor)) return;
        double earmark = 0;
        long fighters = investor ? friendlyGuard(own) : 0;
        for (var u : own) {
            if (u.buildProgress < 1f || u.canNotBeGivenOrdersByPlayer()) continue;
            if (recovery && (noFactory || factoryCrisis) && builders == 0 && u.r() == UnitTypeEnum.commandCenter) {
                bids.add(new Bid(360, UnitTypeEnum.builder.c(), u,
                        () -> c.orders().tryProduceUnit(UnitTypeEnum.builder, u)));
            }
            var waypoint = u.getCurrentWaypoint();
            boolean freeBuilder = waypoint == null;
            if (recovery && (noFactory || factoryCrisis) && waypoint != null && waypoint.getCommandType() == UnitCommandType.repair) {
                var target = waypoint.getTargetUnit();
                // Native auto-assist may retain a repair waypoint after the
                // target finishes. Do not interrupt a real heal or busy build.
                freeBuilder = target == null || target.isDead || (target.buildProgress >= 1
                        && target.currentHealth >= target.maxHealth - 1);
            }
            if (u.r().l() && freeBuilder && u != supplyWorker && (islandSupply==null || !islandSupply.committed(u))) {
                if(airAlert && dist(u.posX,u.posY,hx,hy)<460) {
                    if(antiAirFlight && air==0) {
                        bids.add(new Bid(220,UnitTypeEnum.airFactory.c(),u,()->{
                            if(!near(c,u,UnitTypeEnum.airFactory)) return false;
                            System.out.printf("RWAI_AIRGUARD team=%d tick=%d order=factory threat=%d%n",
                                    c.team().teamId,c.tick(),airPressure);
                            return true;
                        }));
                    }
                    if(battery!=null && AiUnits.countBoth(own,battery,AiUnits.antiAirTurretT2()) < Math.min(3,1+airPressure/2)) {
                        bids.add(new Bid(248,battery.c(),u,()->{
                            if(!near(c,u,battery)) return false;
                            System.out.printf("RWAI_AIRGUARD team=%d tick=%d order=flak threat=%d%n",
                                    c.team().teamId,c.tick(),airPressure);
                            return true;
                        }));
                    }
                }
                for (var shell : shells) {
                    double d = dist(u, shell);
                    if (u.canRepairTarget(shell) && (d < 130 || c.canReach(u, shell.posX, shell.posY))) {
                        double score = 320 + 100 * shell.buildProgress - d / 12;
                        bids.add(new Bid(score, 0, u, () -> { c.orders().repair(shell, u); return true; }));
                    }
                }
                if (land == 0 || (land < 5 && c.credits() > 1900 + land * 560)) {
                    bids.add(new Bid(recovery && noFactory ? 340 : land == 0 ? 150 : 47 + pressure / 3, UnitTypeEnum.landFactory.c(), u,
                            () -> near(c, u, UnitTypeEnum.landFactory)));
                }
                if (air < 3 && land > 0 && ((c.credits() > 2850 && air == 0) ||
                        (c.credits() > 4300 + 900 * air))) {
                    bids.add(new Bid(air == 0 ? 64 + hostileStatic * 3 : 48, UnitTypeEnum.airFactory.c(), u,
                            () -> near(c, u, UnitTypeEnum.airFactory)));
                }
                for (PointF p : pools) {
                    double d = dist(u.posX, u.posY, p.x, p.y);
                    if (d > 525 || own.stream().anyMatch(m -> m.r().p() && dist(m.posX, m.posY, p.x, p.y) < 42)
                            || visible.stream().anyMatch(e -> e.canAttack() && dist(e.posX, e.posY, p.x, p.y) < 235)) continue;
                    double value = economy ? 105 - d / 10 - Math.min(mines, 6) * 6 - pressure : mines < 4 ? 75 : 26;
                    if (extractor == null) continue;
                    if (investor) {
                        double risk = visible.stream().filter(e -> e.canAttack()).mapToDouble(e ->
                                Math.max(0, 1 - dist(e.posX, e.posY, p.x, p.y) / 520)).sum();
                        double travel = d / Math.max(0.4, u.getMoveSpeed()) / 60.0;
                        // The estimate uses the INI's $8 per 40 frames, a rough
                        // observed build allowance, and a defensive liquidity reserve.
                        // It is a planning model, not a simulated engine trajectory.
                        double net = Math.max(0, 115 - 19 - travel) * 12 * incomeMultiplier
                                * Math.exp(-0.44 * risk) - extractor.c();
                        value = 59 + Math.max(-45, Math.min(48, net / 26)) - 6 * Math.min(mines, 7) - pressure;
                        if (homePressure == 0 && net > 260 && mines < 4 && mayPlace(c, p.x, p.y)
                                && c.credits() >= extractor.c() * .55 && c.credits() < extractor.c()
                                && land > 0 && fighters >= 3) earmark = extractor.c();
                    }
                    if (mayPlace(c, p.x, p.y)) {
                        bids.add(new Bid(value, extractor.c(), u,
                                () -> c.orders().tryBuildBuilding(extractor, p.x, p.y, u)));
                    } else if (d > 110) {
                        // Resource centers can report a blocked pathing tile. Walk to
                        // a nearby reachable point, then place only after revealing it.
                        PointF approach = poolApproach(c, u, p);
                        if (approach != null) bids.add(new Bid(value - 16, 0, u,
                                () -> { c.orders().move(approach.x, approach.y, u); return true; }));
                    }
                }
            }
            if (u.r() == UnitTypeEnum.landFactory || u.r() == UnitTypeEnum.airFactory) {
                boolean flying = u.r() == UnitTypeEnum.airFactory;
                if(flying && airAlert && interceptor!=null && AiUnits.count(own,interceptor)<Math.min(10,2+2*airPressure)) {
                    bids.add(new Bid(200,interceptor.c(),u,()->{
                        if(!c.orders().tryProduceUnit(interceptor,u)) return false;
                        System.out.printf("RWAI_AIRGUARD team=%d tick=%d order=interceptor threat=%d%n",
                                c.team().teamId,c.tick(),airPressure);
                        return true;
                    }));
                }
                if (!flying && needScreen && c.credits() >= screeningScout.c() + 350) {
                    bids.add(new Bid(177,screeningScout.c(),u,()->{
                        if(!c.orders().tryProduceUnit(screeningScout,u)) return false;
                        System.out.printf("RWAI_AIRGUARD team=%d tick=%d order=scout threat=%d%n",
                                c.team().teamId,c.tick(),airPressure);
                        return true;
                    }));
                }
                if (!flying && builders < 2) {
                    bids.add(new Bid(builders == 0 ? 200 : 90 - pressure / 2, UnitTypeEnum.builder.c(), u,
                            () -> c.orders().tryProduceUnit(UnitTypeEnum.builder, u)));
                }
                if (mix && !flying) {
                    mixedProduction(c, own, visible, u, bids, pressure);
                    continue;
                }
                for (var t : flying ? AIR : GROUND) {
                    double v = 57 + pressure + switch (t) {
                        case tank, helicopter -> 15;
                        case artillery -> Math.min(50, hostileStatic * 18) - count(own, t) * 4;
                        case airShip -> Math.min(43, hostileAir * 13) - count(own, t) * 5;
                        case heavyTank -> c.credits() > 2500 ? 20 : 0;
                        case gunShip -> hostileAir == 0 ? 19 : -6;
                        default -> 0;
                    };
                    UnitType requested = resolved ? switch(t) {
                        case tank -> hoverAccess ? UnitTypeEnum.hoverTank : AiUnits.resolve("c_tank","tank");
                        case artillery -> AiUnits.resolve("c_artillery","artillery");
                        case heavyTank -> AiUnits.resolve("c_heavyTank","heavyTank");
                        default -> t;
                    } : t;
                    if(requested != null)
                        bids.add(new Bid(v, requested.c(), u, () -> c.orders().tryProduceUnit(requested, u)));
                }
            }
            if (u.r().p() && c.credits() > 1800 + pressure * 14) {
                bids.add(new Bid(economy ? 83 - pressure : 52, 1200, u,
                        () -> c.orders().tryUpgrade(u, null)));
            }
        }
        bids.sort(Comparator.comparingDouble(Bid::utility).reversed());
        // Native commands are enqueued rather than applied immediately. Issue
        // one spending order per cadence to avoid double-spending observed credits.
        for (Bid b : bids) if (b.credits <= c.credits() - (airAlert ? 0 : heldMineBudget)
                && !(earmark > 0 && b.credits > 0 && !b.executor.r().l() && !b.executor.r().p())
                && b.command.issue()) {
            if (b.executor.r().l()) builds++;
            else if (b.executor.r().p()) upgrades++;
            else production++;
            nextSpend = c.tick() + 20;
            break;
        }
    }

    @Override public void onTactics(AiContext c, float frames) {
        if (c.tick() < moveAfter) return;
        moveAfter = c.tick() + 90;
        var army = c.ownUnits().stream().filter(ArenaAllocator::fighter)
                .filter(u -> !u.canNotBeGivenOrdersByPlayer() && (islandBridge==null || !islandBridge.isBridgeWorker(u))).toList();
        if (army.isEmpty()) return;
        var foes = c.visibleEnemies();
        if (escort != null) army = escort.assign(c, army, foes);
        if (cohort != null) {
            var cohortArmy=recon==null ? army : recon.assign(c,army,foes);
            if(tempo==null || !tempo.delayApproach(c,cohortArmy,foes)) cohort.act(c,cohortArmy,foes);
            return;
        }
        var assigned = new IdentityHashMap<BaseUnit, Integer>();
        var pools = deposits.stream().filter(p -> dist(hx, hy, p.x, p.y) > 300)
                .sorted(Comparator.comparingDouble(p -> dist(hx, hy, p.x, p.y))).toList();
        if (c.tick() % 540 < 100 && !pools.isEmpty()) scoutIndex++;
        for (var u : army) {
            BaseUnit picked = null;
            double best = Double.NEGATIVE_INFINITY;
            for (var e : foes) {
                double d = dist(u, e);
                if (d > 1000 || !u.canAttackUnitType(e)) continue;
                if (e.r().o() == UnitMovementType.AIR && !u.canAttackFlyingUnits()) continue;
                boolean local = d <= u.getEngagementRange(e) + 120;
                if (!local && u.getMovementType() != UnitMovementType.AIR && !c.canReach(u, e.posX, e.posY)) continue;
                boolean urgent = e.canAttack() && dist(e.posX, e.posY, hx, hy) < 490;
                if (army.size() < 4 && !urgent && !local) continue;
                double value = -d / 9 + (urgent ? 54 : 0);
                if (focus) {
                    value += (e.canAttack() ? 15 : 0) + (local ? 26 : 0)
                            + 25 * (1 - e.currentHealth / Math.max(1, e.maxHealth))
                            - Math.max(0, assigned.getOrDefault(e, 0) - Math.max(1, (int)(e.currentHealth / 90))) * 25;
                }
                if (value > best) { best = value; picked = e; }
            }
            if (picked != null) {
                c.orders().attack(picked, u);
                assigned.merge(picked, 1, Integer::sum);
                moves++;
            } else if (!pools.isEmpty() && (army.size() >= 4 || u.getMovementType() == UnitMovementType.AIR)) {
                for (int j = 0; j < pools.size(); j++) {
                    var p = pools.get(Math.floorMod(scoutIndex + j, pools.size()));
                    if (dist(u.posX, u.posY, p.x, p.y) < 65
                            || (u.getMovementType() != UnitMovementType.AIR && !c.canReach(u, p.x, p.y))) continue;
                    c.orders().attackMove(p.x, p.y, u);
                    moves++;
                    break;
                }
            }
        }
    }

    @Override public void onStop(AiContext c) {
        System.out.printf("RWAI_ALLOCATOR team=%d build_or_scout=%d production=%d upgrades=%d tactics=%d%n",
                c.team().teamId, builds, production, upgrades, moves);
    }
}
