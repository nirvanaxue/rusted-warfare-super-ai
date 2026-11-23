package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.ai.strategy.AiDefinition;
import com.corrodinggames.rts.game.ai.strategy.AiStrategy;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import com.corrodinggames.rts.gameFramework.GameEngine;
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/** All enemy contacts originate from the acting team's line of sight. */
public final class TrainingStrategy implements AiStrategy {
    public static final int CODE = 90;
    private static final String ID = "rwai.training.v1";
    private static final String DEFAULT = "adaptive:3:5:650:900";
    private static final float POOL_RADIUS = 36f;
    private static final float EXPLORED_RADIUS = 200f;
    private static final int EXPLORE_INTERVAL = 840;

    private enum Mode { ADAPTIVE, COHESIVE, SIEGE, SCREENED, RUSH, BOOM }

    private record Profile(Mode mode, int attackSize, int expansion, int reserve, int siege) {
        static Profile parse(String text) {
            if (text.equals("rush")) return new Profile(Mode.RUSH, 2, 2, 100, 1600);
            if (text.equals("boom")) return new Profile(Mode.BOOM, 13, 9, 500, 1600);
            String[] parts = text.split(":", -1);
            if (parts.length != 5) {
                throw new IllegalArgumentException("Unknown training policy: " + text);
            }
            int[] values = new int[4];
            for (int index = 0; index < values.length; index++) {
                values[index] = Integer.parseInt(parts[index + 1]);
                if (values[index] < 1 || values[index] > 20000) {
                    throw new IllegalArgumentException("Training policy parameter out of range: " + text);
                }
            }
            Mode mode = switch (parts[0]) {
                case "adaptive" -> Mode.ADAPTIVE;
                case "cohesive" -> Mode.COHESIVE;
                case "siege" -> Mode.SIEGE;
                case "screened" -> Mode.SCREENED;
                default -> throw new IllegalArgumentException("Unknown training policy: " + text);
            };
            return new Profile(mode, values[0], values[1], values[2], values[3]);
        }
    }

    private record Contact(float x, float y, int tick, boolean structure) {}

    private Profile profile;
    private PointF home;
    private List<PointF> pools = List.of();
    private List<PointF> landmarks = List.of();
    private final Map<Integer, Integer> explored = new HashMap<>();
    private final Map<Long, Contact> contacts = new HashMap<>();
    private SplittableRandom random;
    private int economyOrders;
    private int combatOrders;
    private int peakArmy;
    private int nextAirGroup;
    private int peaceTicks;
    private int sightings;
    private int reportAt = 3600;
    private PointF assembly;
    private int assemblyExpires;
    private boolean islandOpening;
    private short homeLandGroup;
    private PointF airRally;
    private int airRallyExpires;
    private int lastEnemySight;
    private int lastEnemyAir;

    public static AiDefinition definition() {
        return AiDefinition.custom(CODE, ID, "Super AI (training)", "超级 AI（训练）", TrainingStrategy::new);
    }

    public static int policyCode(String policy) {
        if (policy.equals("impossible")) return 13;
        Profile.parse(policy);
        return CODE;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void onStart(AiContext context, boolean restored) {
        int team = context.team().teamId;
        profile = Profile.parse(System.getProperty("rwai.policy." + team, DEFAULT));
        random = new SplittableRandom(Long.getLong("rwai.seed", 1L) ^ (31L * team));
        peaceTicks = Integer.getInteger("rwai.peaceTicks", 0);
        var map = GameEngine.getInstance().tileMap;
        // Upstream AiContext anchors are one tile south of the resource tile
        // for connectivity probing. Building placement needs the tile centre.
        List<PointF> deposits = new ArrayList<>();
        for (var tile : map.unitObjects) {
            PointF origin = map.tileToWorldPoint(tile);
            deposits.add(new PointF(origin.x + map.halfTileWorldSizeX, origin.y + map.halfTileWorldSizeY));
        }
        pools = List.copyOf(deposits);
        List<PointF> survey = new ArrayList<>(pools);
        for (int row = 1; row <= 5; row++) {
            for (int column = 1; column <= 5; column++) {
                survey.add(new PointF(map.getWorldWidth() * column / 6f, map.getWorldHeight() * row / 6f));
            }
        }
        landmarks = List.copyOf(survey);
        List<OrderableUnit> units = context.ownUnits();
        // A map may list a builder first, so prefer the anchored command centre.
        OrderableUnit anchor = units.stream().filter(unit -> unit.r().isBuildingUnit())
                .findFirst().orElse(units.isEmpty() ? null : units.getFirst());
        home = anchor == null ? new PointF(0f, 0f) : new PointF(anchor.posX, anchor.posY);
        if (usesSiege()) {
            homeLandGroup = GameViewUtils.b(home.x, home.y, UnitMovementType.LAND);
            long connectedPools = pools.stream().filter(point ->
                    reachableDeposit(point, map.tileWorldSizeX, map.tileWorldSizeY)).count();
            long inland = landmarks.stream().filter(point ->
                    GameViewUtils.b(point.x, point.y, UnitMovementType.LAND) > 0).count();
            long connected = landmarks.stream().filter(point ->
                    GameViewUtils.b(point.x, point.y, UnitMovementType.LAND) == homeLandGroup).count();
            islandOpening = homeLandGroup > 0 && pools.size() >= 2 && connectedPools * 2 <= pools.size()
                    && connected * 3 < inland * 2;
            System.out.printf("RWAI_SIEGE team=%d island_opening=%s connected_pools=%d/%d land_marks=%d/%d%n",
                    team, islandOpening, connectedPools, pools.size(), connected, inland);
        }
        System.out.printf("RWAI_START team=%d pools=%d home=%.0f,%.0f closest_pool=%.0f%n",
                team, pools.size(), home.x, home.y, pools.stream()
                        .mapToDouble(pool -> distance(pool.x, pool.y, home.x, home.y)).min().orElse(-1));
    }

    private boolean reachableDeposit(PointF point, float stepX, float stepY) {
        return GameViewUtils.b(point.x + stepX, point.y, UnitMovementType.LAND) == homeLandGroup
                || GameViewUtils.b(point.x - stepX, point.y, UnitMovementType.LAND) == homeLandGroup
                || GameViewUtils.b(point.x, point.y + stepY, UnitMovementType.LAND) == homeLandGroup
                || GameViewUtils.b(point.x, point.y - stepY, UnitMovementType.LAND) == homeLandGroup;
    }

    @Override
    public void onEconomy(AiContext context, float elapsedFrames) {
        List<OrderableUnit> own = context.ownUnits();
        int factories = count(own, UnitTypeEnum.landFactory);
        int airFactories = count(own, UnitTypeEnum.airFactory);
        int extractors = countExtractors(own);
        int builders = count(own, UnitTypeEnum.builder);
        int army = (int) own.stream().filter(TrainingStrategy::combat).count();
        peakArmy = Math.max(peakArmy, army);
        List<BaseUnit> visible = context.visibleEnemies();
        boolean fortified = visible.stream().filter(unit -> unit.r().isBuildingUnit() && unit.canAttack()).count() >= 2;
        boolean airThreat = visible.stream().anyMatch(unit -> unit.r().o() == UnitMovementType.AIR);
        if (usesSiege()) {
            if (islandOpening) {
                islandEconomy(context, own, visible, extractors);
                return;
            }
            if (profile.mode == Mode.SIEGE && context.tick() >= 6000
                    && siegeSupply(context, own, visible, army, fortified)) return;
        }

        for (OrderableUnit unit : own) {
            if (!unit.r().l() || !unit.canExecuteMovementCommands() || unit.getCurrentWaypoint() != null) continue;
            if (factories == 0 && buildNear(context, unit, UnitTypeEnum.landFactory, 78f)) return;
            if (usesSquads() && context.tick() > 2400
                    && count(own, AiUnits.turretT1()) < 1
                    && distance(unit.posX, unit.posY, home.x, home.y) < 180f
                    && buildNear(context, unit, AiUnits.turretT1(), 100f)) return;
            if (extractors < profile.expansion && capturePool(context, unit, own, visible, army >= 2)) return;
            if (profile.mode == Mode.BOOM && context.tick() > 2000
                    && count(own, AiUnits.turretT1()) < Math.min(8, 2 + context.tick() / 3000)
                    && buildNear(context, unit, AiUnits.turretT1(), 130f)) return;
            if (airThreat && count(own, AiUnits.antiAirTurret()) < 2
                    && buildNear(context, unit, AiUnits.antiAirTurret(), 118f)) return;
            int desiredFactories = 1 + extractors / 2;
            if (factories < desiredFactories && context.credits() > 850 + profile.reserve
                    && buildNear(context, unit, UnitTypeEnum.landFactory, 140f)) return;
            if (airFactories == 0 && context.tick() > 3600 && context.credits() > 1900 + profile.reserve
                    && (fortified || extractors >= 3 || context.tick() > 10000)
                    && buildNear(context, unit, UnitTypeEnum.airFactory, 165f)) return;
            if (usesSquads() && airFactories == 0 && context.tick() > 5000
                    && (fortified || !hasLandAccess(context, unit)) && context.credits() > 1050
                    && buildNear(context, unit, UnitTypeEnum.airFactory, 140f)) return;
            if (usesSquads() && extractors >= 2 && army >= 8
                    && count(own, AiUnits.fabricatorT1()) < 2 && context.credits() > 2600 + profile.reserve
                    && buildNear(context, unit, AiUnits.fabricatorT1(), 118f)) return;
        }

        // Limit one economic order per economy callback so costs reserved by
        // the command queue can't be spent a second time in this frame.
        for (OrderableUnit unit : own) {
            if (builders < Math.min(5, 1 + extractors / 2) && (army > 1 || builders == 0)
                    && queue(context, UnitTypeEnum.builder, unit)) return;
            if (unit.r() == UnitTypeEnum.landFactory) {
                if (fortified && army >= profile.attackSize && context.credits() >= profile.siege
                        && queue(context, AiUnits.resolve("c_artillery", "artillery"), unit)) return;
                if (army >= 7 && context.credits() > 2400 + profile.reserve
                        && context.orders().tryUpgrade(unit, null)) {
                    economyOrders++;
                    return;
                }
                if (army >= 3 && context.credits() > 1000 + profile.reserve
                        && queue(context, UnitTypeEnum.heavyTank, unit)) return;
                if (queue(context, AiUnits.resolve("c_tank", "tank"), unit)) return;
            }
            if (unit.r() == UnitTypeEnum.airFactory) {
                if (airThreat && queue(context, AiUnits.heavyInterceptor(), unit)) return;
                if (queue(context, UnitTypeEnum.gunShip, unit)) return;
            }
        }
        if (profile.mode != Mode.RUSH && context.credits() > 1400 + profile.reserve && army >= 2) {
            for (OrderableUnit unit : own) {
                if (isExtractor(unit) && context.orders().tryUpgrade(unit, null)) {
                    economyOrders++;
                    return;
                }
            }
        }
    }

    private boolean usesSquads() {
        return profile.mode == Mode.COHESIVE || usesSiege();
    }

    private boolean usesSiege() {
        return profile.mode == Mode.SIEGE || profile.mode == Mode.SCREENED;
    }

    private void islandEconomy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible, int mines) {
        int factories = count(own, UnitTypeEnum.airFactory);
        int air = (int) own.stream().filter(unit -> combat(unit) && unit.getMovementType() == UnitMovementType.AIR).count();
        int builders = count(own, UnitTypeEnum.builder);
        if (builders == 0) {
            for (OrderableUnit unit : own) if (queue(context, UnitTypeEnum.builder, unit)) return;
        }
        for (OrderableUnit builder : own) {
            if (!builder.r().l() || !builder.canExecuteMovementCommands() || builder.getCurrentWaypoint() != null) {
                continue;
            }
            if (factories == 0 && buildNear(context, builder, UnitTypeEnum.airFactory, 88f)) return;
            if (mines < 2 && capturePool(context, builder, own, visible, true)) return;
            int secondFactoryArmy = profile.mode == Mode.SCREENED ? 10 : 6;
            if (factories < 2 && air >= secondFactoryArmy && mines >= 1 && context.credits() >= 1350
                    && buildNear(context, builder, UnitTypeEnum.airFactory, 110f)) return;
        }
        boolean rivalAir = visible.stream().anyMatch(unit -> unit.getMovementType() == UnitMovementType.AIR);
        if (profile.mode == Mode.SCREENED && factories > 0
                && airDefenseEconomy(context, own, visible, rivalAir, air)) return;
        boolean defended = visible.stream().anyMatch(TrainingStrategy::canHitAir);
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.airFactory || !idleFactory(factory)) continue;
            boolean upgrade = defended || profile.mode == Mode.SIEGE && hasScoutedStructure();
            if (air >= 5 && context.tick() >= 7200 && upgrade
                    && factory.getUpgradeLevel() == 1) {
                if (context.orders().tryUpgrade(factory, null)) {
                    economyOrders++;
                    return;
                }
                if (context.credits() < 1500) return;
            }
            if (rivalAir && queue(context, AiUnits.heavyInterceptor(), factory)) return;
            if ((rivalAir || (profile.mode == Mode.SIEGE && air > 0 && air % 4 == 0))
                    && queue(context, AiUnits.helicopter(), factory)) return;
            if (queue(context, UnitTypeEnum.gunShip, factory)) return;
            if (queue(context, AiUnits.resolve(AiUnits.LIGHT_GUNSHIP), factory)) return;
        }
    }

    private boolean airDefenseEconomy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                      boolean rivalAir, int air) {
        int tick = context.tick();
        if (rivalAir) lastEnemyAir = tick;
        boolean hostileAir = remembersAirThreat(tick);
        boolean homeThreat = visible.stream().anyMatch(enemy ->
                enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 650f);
        UnitType antiAir = AiUnits.antiAirTurret();
        if (hostileAir && antiAir != null && count(own, antiAir) < (homeThreat ? 2 : 1)) {
            for (OrderableUnit builder : own) {
                if (!builder.r().l() || !builder.canExecuteMovementCommands() || builder.getCurrentWaypoint() != null
                        || distance(builder.posX, builder.posY, home.x, home.y) > 210f) continue;
                if (buildNear(context, builder, antiAir, 76f)) return true;
                if (homeThreat && context.credits() < antiAir.c()) return true;
            }
        }
        UnitType turret = AiUnits.turretT1();
        if (homeThreat && turret != null && count(own, turret) < 1
                && visible.stream().anyMatch(enemy -> enemy.canAttack() && enemy.getMovementType() != UnitMovementType.AIR
                        && distance(enemy.posX, enemy.posY, home.x, home.y) < 430f)) {
            for (OrderableUnit builder : own) {
                if (builder.r().l() && builder.canExecuteMovementCommands() && builder.getCurrentWaypoint() == null
                        && distance(builder.posX, builder.posY, home.x, home.y) < 210f
                        && buildNear(context, builder, turret, 88f)) return true;
            }
        }

        UnitType interceptor = AiUnits.resolve("c_interceptor", "interceptor");
        int guards = count(own, interceptor) + count(own, AiUnits.heavyInterceptor()) + count(own, AiUnits.helicopter());
        int needed = hostileAir ? (homeThreat ? 5 : 3) : (tick >= 3600 && air >= 2 ? 1 : 0);
        if (interceptor != null && guards < needed) {
            for (OrderableUnit factory : own) {
                if (factory.r() != UnitTypeEnum.airFactory || !idleFactory(factory)) continue;
                if (queue(context, interceptor, factory)) return true;
                // Do not spend the same income on a cheaper ground-only craft.
                if (context.credits() < interceptor.c()) return true;
            }
        }
        if (!homeThreat && (air >= 5 || hostileAir && guards >= 2) && tick > 7200) {
            UnitType basic = AiUnits.extractorT1();
            UnitType upgraded = AiUnits.extractorT2();
            for (OrderableUnit extractor : own) {
                if (extractor.r() != basic || !idleFactory(extractor) || upgraded == null) continue;
                if (context.orders().tryUpgrade(extractor, upgraded)) {
                    economyOrders++;
                    return true;
                }
                if (context.credits() < 1200 && guards >= needed) return true;
            }
        }
        return false;
    }

    private boolean remembersAirThreat(int tick) {
        return lastEnemyAir > 0 && tick - lastEnemyAir < 14400;
    }

    private boolean hasScoutedStructure() {
        return contacts.values().stream().anyMatch(Contact::structure);
    }

    private boolean siegeSupply(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible,
                                int army, boolean fortified) {
        boolean threatened = visible.stream().anyMatch(enemy ->
                enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 290);
        if (threatened && army < 3) return false;
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        int shells = count(own, artillery);
        boolean ready = army >= 3 || context.tick() >= peaceTicks && context.tick() > 12000;
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.landFactory || !idleFactory(factory) || artillery == null || !ready) {
                continue;
            }
            int required = (fortified ? 3 : 1) + army / 7;
            if (shells < Math.min(7, required) && (!threatened || army >= 5)) {
                if (queue(context, artillery, factory)) return true;
                if (context.credits() < Math.max(profile.siege, artillery.c())) return true;
            }
        }
        if (army >= 4 && !threatened && context.tick() > 10000) {
            UnitType fabricator = AiUnits.fabricatorT1();
            if (fabricator != null && count(own, fabricator) < 1) {
                for (OrderableUnit builder : own) {
                    if (!builder.r().l() || !builder.canExecuteMovementCommands()
                            || builder.getCurrentWaypoint() != null) continue;
                    if (buildNear(context, builder, fabricator, 106f)) return true;
                    if (context.credits() < fabricator.c() && army >= 6) return true;
                }
            }
        }
        if (!fortified) return false;
        for (OrderableUnit factory : own) {
            if (factory.r() == UnitTypeEnum.airFactory && idleFactory(factory)
                    && queue(context, AiUnits.resolve(AiUnits.LIGHT_GUNSHIP), factory)) return true;
        }
        return false;
    }

    private static boolean idleFactory(OrderableUnit unit) {
        return unit instanceof FactoryQueueInterface queue && queue.dy() && unit.buildProgress >= 1f;
    }

    @Override
    public void onTactics(AiContext context, float elapsedFrames) {
        List<OrderableUnit> own = context.ownUnits();
        List<OrderableUnit> army = own.stream().filter(TrainingStrategy::combat).toList();
        List<BaseUnit> visible = context.visibleEnemies();
        int tick = context.tick();
        if (!visible.isEmpty()) {
            sightings++;
            lastEnemySight = tick;
            if (profile.mode == Mode.SCREENED
                    && visible.stream().anyMatch(unit -> unit.getMovementType() == UnitMovementType.AIR
                            && unit instanceof OrderableUnit aircraft && aircraft.canAttackFlyingUnits())) {
                lastEnemyAir = tick;
            }
        }
        if (tick >= reportAt) {
            reportAt += 3600;
            System.out.printf("RWAI_TEAM tick=%d team=%d units=%d fighters=%d mines=%d visible=%d observed=%d orders=%d%n",
                    tick, context.team().teamId, own.size(), army.size(), countExtractors(own),
                    visible.size(), sightings, combatOrders);
        }
        if (army.isEmpty()) return;
        for (BaseUnit enemy : visible) {
            contacts.put(enemy.objectId, new Contact(enemy.posX, enemy.posY, tick, enemy.r().isBuildingUnit()));
        }
        contacts.values().removeIf(contact -> tick - contact.tick() > (contact.structure() ? 3600 : 720));
        for (int index = 0; index < landmarks.size(); index++) {
            PointF pool = landmarks.get(index);
            if (army.stream().anyMatch(unit -> distance(unit.posX, unit.posY, pool.x, pool.y) < EXPLORED_RADIUS)) {
                explored.put(index, tick);
            }
        }
        if (usesSiege() && tick >= peaceTicks
                && (islandOpening || profile.mode == Mode.SIEGE && tick >= 6000)) {
            directSiege(context, army, visible, tick);
            return;
        }
        if (usesSquads() && tick >= peaceTicks) {
            directSquad(context, army, visible, tick);
            return;
        }
        boolean boomDefense = profile.mode == Mode.BOOM && tick < 18000 && army.size() < profile.attackSize;
        for (OrderableUnit unit : army) {
            BaseUnit defense = target(context, unit, visible, true);
            if (defense != null) {
                attack(context, unit, defense);
            } else if (tick >= peaceTicks && !boomDefense
                    && (army.size() >= profile.attackSize || army.getFirst() == unit)) {
                directAttack(context, unit, visible, tick);
            } else if (unit.getCurrentWaypoint() == null
                    && distance(unit.posX, unit.posY, home.x, home.y) > 210f) {
                context.orders().attackMove(home.x, home.y, unit);
                combatOrders++;
            }
        }
    }

    private void directSiege(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick) {
        List<OrderableUnit> air = army.stream().filter(unit -> unit.getMovementType() == UnitMovementType.AIR).toList();
        List<OrderableUnit> land = army.stream().filter(unit -> unit.getMovementType() != UnitMovementType.AIR).toList();
        if (!air.isEmpty()) directAir(context, air, visible, tick);
        if (land.isEmpty()) return;
        if (islandOpening) {
            List<BaseUnit> intruders = visible.stream().filter(enemy ->
                    distance(enemy.posX, enemy.posY, home.x, home.y) < 380f).toList();
            for (OrderableUnit unit : land) {
                BaseUnit intruder = target(context, unit, intruders, false);
                if (intruder != null) attack(context, unit, intruder);
            }
            return;
        }
        UnitType artillery = AiUnits.resolve("c_artillery", "artillery");
        List<OrderableUnit> battery = land.stream().filter(unit -> unit.r() == artillery).toList();
        List<BaseUnit> staticDefense = visible.stream()
                .filter(enemy -> enemy.r().isBuildingUnit() && enemy.canAttack()).toList();
        if (battery.isEmpty() || staticDefense.isEmpty()) {
            directSquad(context, land, visible, tick);
            return;
        }
        OrderableUnit lead = battery.getFirst();
        BaseUnit objective = staticDefense.stream().filter(lead::canAttackUnitType)
                .filter(unit -> context.canReach(lead, unit.posX, unit.posY)
                        || distance(lead.posX, lead.posY, unit.posX, unit.posY) <= lead.m())
                .min(Comparator.comparingDouble(unit -> distance(lead.posX, lead.posY, unit.posX, unit.posY)))
                .orElse(null);
        if (objective == null) {
            directSquad(context, land, visible, tick);
            return;
        }
        for (OrderableUnit gun : battery) {
            if (context.canReach(gun, objective.posX, objective.posY)
                    || distance(gun.posX, gun.posY, objective.posX, objective.posY) <= gun.m()) {
                attack(context, gun, objective);
            }
        }
        List<BaseUnit> threats = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit() &&
                distance(enemy.posX, enemy.posY, lead.posX, lead.posY) < 215f).toList();
        for (OrderableUnit escort : land) {
            if (escort.r() == artillery) continue;
            BaseUnit threat = target(context, escort, threats, false);
            if (threat != null) {
                attack(context, escort, threat);
            } else if (distance(escort.posX, escort.posY, lead.posX, lead.posY) > 100f) {
                march(context, escort, new PointF(lead.posX, lead.posY));
            }
        }
    }

    private void directAir(AiContext context, List<OrderableUnit> wing, List<BaseUnit> visible, int tick) {
        if (profile.mode == Mode.SCREENED) {
            List<BaseUnit> airThreats = visible.stream().filter(enemy -> enemy.getMovementType() == UnitMovementType.AIR)
                    .filter(enemy -> distance(enemy.posX, enemy.posY, home.x, home.y) <= 850f).toList();
            int guards = 0;
            for (OrderableUnit unit : wing) {
                if (unit.canAttackFlyingUnits()) guards++;
                if (unit.canAttackSurfaceUnits()) continue;
                BaseUnit threat = target(context, unit, airThreats, false);
                if (threat != null) attack(context, unit, threat);
                else if (distance(unit.posX, unit.posY, home.x, home.y) > 165f) march(context, unit, home);
            }
            wing = wing.stream().filter(OrderableUnit::canAttackSurfaceUnits).toList();
            if (wing.isEmpty()) return;
            List<BaseUnit> intruders = visible.stream().filter(enemy ->
                    enemy.canAttack() && distance(enemy.posX, enemy.posY, home.x, home.y) < 540f).toList();
            if (!intruders.isEmpty()) {
                for (OrderableUnit unit : wing) {
                    BaseUnit enemy = target(context, unit, intruders, false);
                    if (enemy != null) attack(context, unit, enemy);
                }
                return;
            }
            if (islandOpening && remembersAirThreat(tick) && (guards < 5 || !airThreats.isEmpty())) {
                airRally = null;
                for (OrderableUnit unit : wing) {
                    var waypoint = unit.getCurrentWaypoint();
                    boolean returning = waypoint != null && waypoint.getCommandType() == UnitCommandType.move
                            && distance(waypoint.getTargetX(), waypoint.getTargetY(), home.x, home.y) < 32f;
                    if (!returning && distance(unit.posX, unit.posY, home.x, home.y) > 190f) {
                        context.orders().move(home.x, home.y, unit);
                        combatOrders++;
                    }
                }
                return;
            }
        }
        OrderableUnit scout = wing.stream()
                .max(Comparator.comparingDouble(unit -> distance(unit.posX, unit.posY, home.x, home.y)))
                .orElseThrow();
        int attackSize = profile.mode == Mode.SCREENED && islandOpening ? 3 : profile.attackSize;
        if (wing.size() < attackSize && tick < 14400 && visible.stream().noneMatch(TrainingStrategy::canHitAir)) {
            if (scout.getCurrentWaypoint() == null) {
                PointF goal = airDestination(context, scout, tick);
                if (goal != null) {
                    context.orders().move(goal.x, goal.y, scout);
                    combatOrders++;
                }
            }
            return;
        }

        List<OrderableUnit> raiders = wing;
        BaseUnit aim = visible.stream().filter(enemy -> raiders.stream().anyMatch(unit -> unit.canAttackUnitType(enemy)))
                .min(Comparator.comparingDouble(enemy -> {
                    double score = distance(scout.posX, scout.posY, enemy.posX, enemy.posY) * 0.32;
                    if (canHitAir(enemy)) score -= 450;
                    if (enemy.r().isBuildingUnit()) score -= 380;
                    if (isExtractor(enemy)) score -= 140;
                    if (enemy.r() == UnitTypeEnum.commandCenter) score -= 300;
                    return score;
                })).orElse(null);
        if (aim != null) {
            airRally = null;
            for (OrderableUnit unit : wing) {
                if (unit.canAttackUnitType(aim)) attack(context, unit, aim);
                else {
                    BaseUnit other = target(context, unit, visible, false);
                    if (other != null) attack(context, unit, other);
                }
            }
            return;
        }
        if (airRally == null || tick >= airRallyExpires
                || distance(scout.posX, scout.posY, airRally.x, airRally.y) < 140) {
            Contact known = contacts.values().stream().filter(Contact::structure)
                    .max(Comparator.comparingInt(Contact::tick)).orElse(null);
            airRally = known != null && distance(scout.posX, scout.posY, known.x(), known.y()) > 160
                    ? new PointF(known.x(), known.y()) : airDestination(context, scout, tick);
            if (airRally != null) {
                float length = distance(scout.posX, scout.posY, airRally.x, airRally.y);
                airRallyExpires = tick + Math.max(1800, (int) (length / 0.7f) + 600);
            }
        }
        if (airRally != null) for (OrderableUnit unit : wing) march(context, unit, airRally);
    }

    private PointF airDestination(AiContext context, OrderableUnit scout, int tick) {
        // After contact is lost, include open water in the sweep. A surviving
        // transport can stay outside the vision circles of the islands.
        if (!islandOpening || lastEnemySight > 0 && tick - lastEnemySight >= 2000) {
            return scoutGoal(context, scout, tick);
        }
        PointF chosen = null;
        float best = Float.POSITIVE_INFINITY;
        for (int index = 0; index < landmarks.size(); index++) {
            PointF point = landmarks.get(index);
            short group = GameViewUtils.b(point.x, point.y, UnitMovementType.LAND);
            if (group <= 0 || group == homeLandGroup || tick - explored.getOrDefault(index, -99999) < 2700) {
                continue;
            }
            float range = distance(scout.posX, scout.posY, point.x, point.y);
            if (range < 200) continue;
            float weight = explored.containsKey(index) ? 500 : 0;
            if (range + weight < best) {
                best = range + weight;
                chosen = point;
            }
        }
        return chosen == null ? scoutGoal(context, scout, tick) : chosen;
    }

    private static boolean canHitAir(BaseUnit unit) {
        return unit instanceof OrderableUnit weapon && weapon.canAttack() && weapon.canAttackFlyingUnits();
    }

    private void directSquad(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, int tick) {
        List<BaseUnit> intruders = visible.stream()
                .filter(enemy -> distance(enemy.posX, enemy.posY, home.x, home.y) < 440f).toList();
        if (!intruders.isEmpty()) {
            for (OrderableUnit unit : army) {
                BaseUnit defense = target(context, unit, intruders, false);
                if (defense != null) attack(context, unit, defense);
            }
            return;
        }

        OrderableUnit scout = army.stream().min(Comparator.comparingDouble(
                unit -> distance(unit.posX, unit.posY, home.x, home.y) * -1.0)).orElseThrow();
        if (army.size() < profile.attackSize) {
            if (!visible.isEmpty() && scout.currentHealth < scout.maxHealth * 0.72f) {
                march(context, scout, home);
            } else if (scout.getCurrentWaypoint() == null && visible.isEmpty()) {
                PointF next = scoutGoal(context, scout, tick);
                if (next != null) {
                    context.orders().move(next.x, next.y, scout);
                    combatOrders++;
                }
            }
            for (OrderableUnit unit : army) {
                if (unit != scout && distance(unit.posX, unit.posY, home.x, home.y) > 215f) {
                    march(context, unit, home);
                }
            }
            return;
        }

        BaseUnit front = target(context, scout, visible, false);
        if (front == null && (assembly == null || tick >= assemblyExpires
                || distance(scout.posX, scout.posY, assembly.x, assembly.y) < 145f)) {
            assembly = scoutGoal(context, scout, tick);
            assemblyExpires = tick + 950;
        }
        if (front == null) {
            if (assembly != null) for (OrderableUnit unit : army) march(context, unit, assembly);
            return;
        }

        PointF objective = new PointF(front.posX, front.posY);
        double defenders = visible.stream().filter(BaseUnit::canAttack)
                .filter(enemy -> distance(enemy.posX, enemy.posY, objective.x, objective.y) < 370f)
                .mapToDouble(enemy -> enemy.r().isBuildingUnit() ? 2.4 : 1.0).sum();
        double ready = army.stream().filter(unit -> unit.currentHealth > unit.maxHealth * 0.42f)
                .mapToDouble(unit -> unit.r().c() >= 750 ? 1.65 : 1.0).sum();
        boolean engage = ready > defenders * 1.2 || (tick > 27000 && ready > defenders * 0.9);
        double frontDistance = Math.max(1.0, distance(home.x, home.y, objective.x, objective.y));
        float margin = (float) Math.min(0.55, 360.0 / frontDistance);
        PointF staging = new PointF(objective.x + (home.x - objective.x) * margin,
                objective.y + (home.y - objective.y) * margin);

        for (OrderableUnit unit : army) {
            boolean air = unit.r().o() == UnitMovementType.AIR;
            boolean artillery = AiUnits.isAnyOf(unit.r(), AiUnits.resolve("c_artillery", "artillery"));
            if ((engage || air || artillery) && unit.canAttackUnitType(front)) {
                attack(context, unit, front);
            } else {
                march(context, unit, staging);
            }
        }
    }

    private void march(AiContext context, OrderableUnit unit, PointF destination) {
        var waypoint = unit.getCurrentWaypoint();
        if (waypoint != null && waypoint.getCommandType() == UnitCommandType.attackMove
                && distance(waypoint.getTargetX(), waypoint.getTargetY(), destination.x, destination.y) < 35f) return;
        if (!context.canReach(unit, destination.x, destination.y)) return;
        context.orders().attackMove(destination.x, destination.y, unit);
        combatOrders++;
    }

    private boolean hasLandAccess(AiContext context, OrderableUnit builder) {
        int reachable = 0;
        for (PointF pool : pools) if (context.canReach(builder, pool.x, pool.y)) reachable++;
        return reachable * 3 >= pools.size() * 2;
    }

    private void directAttack(AiContext context, OrderableUnit unit, List<BaseUnit> visible, int tick) {
        BaseUnit target = target(context, unit, visible, false);
        if (target != null) {
            attack(context, unit, target);
        } else if (unit.getCurrentWaypoint() == null || tick % EXPLORE_INTERVAL < 82) {
            Contact known = contacts.values().stream()
                    .filter(contact -> context.canReach(unit, contact.x(), contact.y()))
                    .min(Comparator.comparingDouble(contact -> distance(unit.posX, unit.posY, contact.x(), contact.y())))
                    .orElse(null);
            if (known != null && distance(unit.posX, unit.posY, known.x(), known.y()) > 180f) {
                context.orders().attackMove(known.x(), known.y(), unit);
                combatOrders++;
                return;
            }
            PointF goal = scoutGoal(context, unit, tick);
            if (goal != null) {
                context.orders().attackMove(goal.x, goal.y, unit);
                combatOrders++;
            }
        }
    }

    private void attack(AiContext context, OrderableUnit unit, BaseUnit target) {
        var waypoint = unit.getCurrentWaypoint();
        if (waypoint != null && waypoint.getCommandType() == UnitCommandType.attack
                && waypoint.getTargetUnit() == target) return;
        context.orders().attack(target, unit);
        combatOrders++;
    }

    private BaseUnit target(AiContext context, OrderableUnit unit, List<BaseUnit> visible, boolean defend) {
        boolean flying = unit.r().o() == UnitMovementType.AIR;
        return visible.stream().filter(unit::canAttackUnitType)
                .filter(enemy -> !defend || distance(enemy.posX, enemy.posY, home.x, home.y) < 250f)
                .filter(enemy -> distance(unit.posX, unit.posY, enemy.posX, enemy.posY) < 360f
                        || context.canReach(unit, enemy.posX, enemy.posY))
                .min(Comparator.comparingDouble(enemy -> {
                    float d = distance(unit.posX, unit.posY, enemy.posX, enemy.posY);
                    if (defend || profile.mode == Mode.RUSH) return d;
                    if (isExtractor(enemy)) return d - 220;
                    if (enemy.r().isBuildingUnit() && enemy.canAttack()) return d + (flying ? 320 : 160);
                    return d;
                })).orElse(null);
    }

    private PointF scoutGoal(AiContext context, OrderableUnit unit, int tick) {
        PointF selected = null;
        double best = Double.POSITIVE_INFINITY;
        boolean useFlank = unit.r().o() == UnitMovementType.AIR && (nextAirGroup++ & 1) == 0;
        for (int index = 0; index < landmarks.size(); index++) {
            PointF pool = landmarks.get(index);
            int last = explored.getOrDefault(index, -99999);
            if (tick - last < EXPLORE_INTERVAL || !context.canReach(unit, pool.x, pool.y)) continue;
            float range = distance(unit.posX, unit.posY, pool.x, pool.y);
            if (range < EXPLORED_RADIUS) continue;
            float fromHome = distance(pool.x, pool.y, home.x, home.y);
            double prior = fromHome > 630 ? -220 : 140;
            double score = (useFlank ? -0.28 : 0.43) * range + prior + random.nextDouble(47f);
            if (score < best) {
                best = score;
                selected = pool;
            }
        }
        return selected;
    }

    private boolean capturePool(AiContext context, OrderableUnit builder,
                                List<OrderableUnit> own, List<BaseUnit> enemy, boolean canExpand) {
        UnitType extractor = AiUnits.extractorT1();
        if (extractor == null || context.credits() < extractor.c()) return false;
        List<PointF> targets = new ArrayList<>(pools);
        targets.sort(Comparator.comparingDouble(pool -> distance(pool.x, pool.y, builder.posX, builder.posY)));
        for (PointF pool : targets) {
            if (own.stream().anyMatch(unit -> isExtractor(unit) && atPool(unit, pool))
                    || enemy.stream().anyMatch(unit -> distance(unit.posX, unit.posY, pool.x, pool.y) < 125f)) continue;
            float range = distance(builder.posX, builder.posY, pool.x, pool.y);
            if (range < 290f
                    && context.orders().tryBuildBuilding(extractor, pool.x, pool.y, builder)) {
                economyOrders++;
                return true;
            }
            if (canExpand && range >= 290f && range < 670f && context.canReach(builder, pool.x, pool.y)) {
                context.orders().move(pool.x, pool.y, builder);
                economyOrders++;
                return true;
            }
        }
        return false;
    }

    private boolean buildNear(AiContext context, OrderableUnit builder, UnitType type, float radius) {
        if (type == null || context.credits() < type.c()) return false;
        float direction = (float) random.nextDouble(2.0 * Math.PI);
        for (int index = 0; index < 12; index++) {
            double angle = direction + index * Math.PI / 6.0;
            float x = builder.posX + radius * (float) Math.cos(angle);
            float y = builder.posY + radius * (float) Math.sin(angle);
            if (context.canReach(builder, x, y) && context.orders().tryBuildBuilding(type, x, y, builder)) {
                economyOrders++;
                return true;
            }
        }
        return false;
    }

    private boolean queue(AiContext context, UnitType type, OrderableUnit factory) {
        if (type == null || !context.orders().tryProduceUnit(type, factory)) return false;
        economyOrders++;
        return true;
    }

    private static boolean combat(OrderableUnit unit) {
        return unit.canExecuteMovementCommands() && AiUnits.isCombatUnit(unit);
    }

    private static boolean atPool(BaseUnit unit, PointF pool) {
        return distance(unit.posX, unit.posY, pool.x, pool.y) < POOL_RADIUS;
    }

    private static boolean isExtractor(BaseUnit unit) {
        return unit.r() == UnitTypeEnum.extractor || unit.r().p();
    }

    private static int countExtractors(List<OrderableUnit> units) {
        return (int) units.stream().filter(TrainingStrategy::isExtractor).count();
    }

    private static int count(List<OrderableUnit> units, UnitType type) {
        return (int) units.stream().filter(unit -> unit.r() == type).count();
    }

    private static float distance(float x, float y, float a, float b) {
        return (float) Math.hypot(x - a, y - b);
    }

    @Override
    public void onStop(AiContext context) {
        System.out.printf("RWAI_POLICY team=%d economy_orders=%d combat_orders=%d peak_army=%d%n",
                context.team().teamId, economyOrders, combatOrders, peakArmy);
    }
}
