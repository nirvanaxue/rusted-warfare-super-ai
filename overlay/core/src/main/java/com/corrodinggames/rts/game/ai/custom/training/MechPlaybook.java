package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.Comparator;
import java.util.List;

/** Uses the local duel's assisted opening, mining outposts and distributed mech production. */
final class MechPlaybook {
    private static final float HOME_RADIUS = 420f;

    private static final class Deposit {
        final PointF point;
        int lastSight = -1;
        int reconsiderAt;
        boolean seenOccupied;

        Deposit(PointF point) { this.point = point; }
    }

    private final PointF home;
    private final PointF center;
    private final List<Deposit> deposits;
    private final List<PointF> surveyPoints;
    private final LandNavigation routes = new LandNavigation();
    private final MechPlaybookCombat combat;
    private Deposit claim;
    private PointF claimApproach;
    private int claimSearchAt;
    private int claimUntil;
    private int lastAir;
    private int scoutCheckAt;
    private int defenseCheckAt;
    private int buildDirection;
    private long probeId = -1;
    private Deposit scoutingDeposit;
    private PointF scoutingApproach;
    private int scoutUntil;
    private boolean scoutRevisit;

    MechPlaybook(PointF home, List<PointF> pools, PointF center, MechAdvance advance) {
        this.home = home;
        this.center = center;
        deposits = pools.stream().map(Deposit::new).toList();
        surveyPoints = pools;
        combat = new MechPlaybookCombat(home, routes, advance);
    }

    void economy(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible) {
        observe(context, visible);
        List<OrderableUnit> workers = own.stream().filter(MechPlaybook::worker).toList();
        List<OrderableUnit> mines = own.stream().filter(MechPlaybook::mine).toList();
        List<OrderableUnit> plants = own.stream().filter(MechPlaybook::plant).toList();
        List<OrderableUnit> ground = own.stream().filter(MechPlaybookCombat::surface).toList();
        List<OrderableUnit> free = workers.stream().filter(w -> available(w) && w.objectId != probeId).toList();
        List<OrderableUnit> producingMines = mines.stream().filter(MechPlaybook::finished).toList();
        boolean homeThreat = dangerous(visible, home, 165f);
        double funds = context.credits();

        if (workers.isEmpty() && trainWorker(context, own, plants)) return;
        if (mines.isEmpty() && workers.stream().noneMatch(w -> building(w, AiUnits.extractorT1()))
                && starterMine(context, free, visible)) return;
        int desiredWorkers = Math.min(6, 2 + producingMines.size() / 2 + plants.size() / 2);
        if (workers.size() < desiredWorkers && (workers.size() < 2 || funds >= 1700 || !homeThreat)
                && trainWorker(context, own, plants)) return;
        if (assist(context, free, mines, plants, visible)) return;

        if (homeThreat && defend(context, own, free, List.of(home), visible, true)) return;
        if (plants.isEmpty() && workers.stream().noneMatch(w -> building(w, AiUnits.mechFactory()))) {
            if (!homeThreat && producingMines.size() == 1 && producingMines.getFirst().r() == AiUnits.extractorT1()
                    && funds >= 2000 && upgrade(context, producingMines.getFirst(), AiUnits.extractorT2(), "MINE_T2")) return;
            if (place(context, free, visible, home, AiUnits.mechFactory(), "MECH_FACTORY")) return;
        }
        if (lastAir > 0 && context.tick() - lastAir < 2400
                && armAir(context, own, plants, free, visible, producingMines)) return;
        if (homeThreat) {
            produce(context, plants, AiUnits.mechGun(), "DEFENSE_MECH");
            return;
        }
        if (advanceClaim(context, workers, mines, plants, ground, visible)) return;

        boolean hasT2 = plants.stream().anyMatch(u -> u.r() == AiUnits.mechFactoryT2());
        int miniguns = count(ground, AiUnits.mechMinigun());
        if (!hasT2 || miniguns > 0) {
            for (OrderableUnit plant : plants) {
                if (plant.r() == AiUnits.mechFactory()
                        && upgrade(context, plant, AiUnits.mechFactoryT2(), "MECH_T2")) return;
            }
        }
        if (miniguns == 0 && produce(context, plants, AiUnits.mechMinigun(), "MINIGUN")) return;
        if (!hasT2 || miniguns == 0) return;

        List<PointF> remote = producingMines.stream().map(MechPlaybook::point)
                .filter(p -> distance(p, home) > HOME_RADIUS)
                .sorted(Comparator.comparingDouble(p -> distance(p, center))).toList();
        if (funds >= 2000 && defend(context, own, free, remote, visible, false)) return;
        if (workers.stream().noneMatch(w -> building(w, AiUnits.mechFactory()))
                && scaleMechCapacity(context, plants, producingMines, ground, free, visible)) return;
        if (improveMines(context, producingMines, visible, miniguns)) return;
        if (count(ground, AiUnits.mechFlame()) == 0 && miniguns >= 2 && fortified(visible)
                && produce(context, plants, AiUnits.mechFlame(), "FLAME")) return;
        UnitType lightning = AiUnits.resolve("mechLightning");
        if (miniguns >= 2 && visible.stream().anyMatch(u -> u.r() == AiUnits.mechMinigun())
                && count(ground, lightning) == 0 && produce(context, plants, lightning, "SHIELD_COUNTER")) return;
        produce(context, plants, AiUnits.mechMinigun(), "MINIGUN");
    }

    private boolean starterMine(AiContext context, List<OrderableUnit> free, List<BaseUnit> visible) {
        for (OrderableUnit worker : free) {
            Deposit target = deposits.stream().filter(s -> !dangerous(visible, s.point, 70f)
                            && LandNavigation.reachesNear(context, worker, s.point, 54f) && routes.visible(context, s.point))
                    .min(Comparator.comparingDouble(s -> distance(s.point, home))).orElse(null);
            if (target != null && context.orders().tryBuildBuilding(AiUnits.extractorT1(), target.point.x, target.point.y, worker)) {
                note(context, "HOME_MINE");
                return true;
            }
        }
        return false;
    }

    private boolean advanceClaim(AiContext context, List<OrderableUnit> workers, List<OrderableUnit> mines,
                                 List<OrderableUnit> plants, List<OrderableUnit> ground, List<BaseUnit> visible) {
        if (mines.isEmpty() || plants.isEmpty()) return false;
        int tick = context.tick();
        if (claim != null) {
            PointF where = claim.point;
            if (mines.stream().anyMatch(m -> distance(point(m), where) < 35f)) {
                note(context, "MINE_OCCUPIED");
                claim = null;
            } else if (claim.seenOccupied || dangerous(visible, where, 145f) || tick >= claimUntil) {
                claim.reconsiderAt = tick + 1500;
                claim = null;
            }
        }
        if (claim == null && (tick < claimSearchAt || mines.size() > 1 && ground.isEmpty()
                || context.credits() < AiUnits.extractorT1().c())) return false;
        List<OrderableUnit> candidates = workers.stream().filter(w -> w.objectId != probeId
                && w.currentHealth > w.maxHealth * .63f && (available(w) || matchesClaim(w))).toList();
        if (candidates.isEmpty()) return false;
        if (claim == null) {
            claimSearchAt = tick + 190;
            OrderableUnit lead = candidates.getFirst();
            var graph = AiMapGraph.of(lead.getMovementType());
            var terrain = graph == null ? null : graph.distanceFieldFrom(lead.posX, lead.posY);
            boolean firstOutside = mines.size() == 1;
            claim = deposits.stream().filter(s -> !s.seenOccupied && tick >= s.reconsiderAt
                            && !dangerous(visible, s.point, 170f)
                            && mines.stream().noneMatch(m -> distance(point(m), s.point) < 38f)
                            && LandNavigation.reachesNear(context, lead, s.point, 80f)
                            && (firstOutside || hasCover(ground, s.point) || routes.visible(context, s.point)))
                    .min(Comparator.comparingDouble(s -> {
                        int cells = terrain == null ? -1 : terrain.distanceAtWorld(s.point.x, s.point.y);
                        double travel = cells >= 0 ? cells * 20.0 : distance(s.point, point(lead)) * 1.4;
                        return travel - (firstOutside ? Math.min(1000, distance(center, s.point)) * 1.05 : 0);
                    })).orElse(null);
            if (claim == null) return false;
            claimApproach = reachableNear(context, lead, claim.point, visible, 82f);
            if (claimApproach == null) {
                claim.reconsiderAt = tick + 900;
                claim = null;
                return false;
            }
            claimUntil = tick + 4800 + Math.round(distance(claim.point, point(lead)));
            System.out.printf("RWAI_PLAYER_MECH_CLAIM team=%d tick=%d x=%.0f y=%.0f%n",
                    context.team().teamId, tick, claim.point.x, claim.point.y);
        }
        PointF site = claim.point;
        List<OrderableUnit> crew = candidates.stream().filter(w -> context.canReach(w, claimApproach.x, claimApproach.y))
                .sorted(Comparator.comparingDouble(w -> distance(site, point(w))))
                .limit(mines.size() == 1 ? 2 : 1).toList();
        if (crew.isEmpty() || workers.stream().anyMatch(w -> building(w, AiUnits.extractorT1()))) return false;
        OrderableUnit lead = crew.getFirst();
        if (routes.sampledRoute(lead, claimApproach, tick).stream().anyMatch(p -> dangerous(visible, p, 45f))) {
            claim.reconsiderAt = tick + 1500;
            claim = null;
            return false;
        }
        if (routes.visible(context, site) && distance(point(lead), site) < 155f
                && context.orders().tryBuildBuilding(AiUnits.extractorT1(), site.x, site.y, lead)) {
            note(context, "CLAIM_BUILD");
            return true;
        }
        return routes.march(context, crew, claimApproach, false) > 0;
    }

    static PointF reachableNear(AiContext context, OrderableUnit lead, PointF site, List<BaseUnit> visible, float radius) {
        if (context.canReach(lead, site.x, site.y)) return site;
        double inward = Math.atan2(lead.posY - site.y, lead.posX - site.x);
        for (int slot = 0; slot < 8; slot++) {
            double bearing = inward + slot * Math.PI / 4;
            PointF point = new PointF(site.x + radius * (float) Math.cos(bearing),
                    site.y + radius * (float) Math.sin(bearing));
            if (context.canReach(lead, point.x, point.y) && !dangerous(visible, point, 40f)) return point;
        }
        return null;
    }

    private boolean scaleMechCapacity(AiContext context, List<OrderableUnit> plants, List<OrderableUnit> mines,
                                      List<OrderableUnit> ground, List<OrderableUnit> free, List<BaseUnit> visible) {
        if (plants.size() >= 4 || context.credits() < 6800) return false;
        boolean overflow = context.credits() >= 11000 && plants.stream().allMatch(p -> !idle(p));
        if (plants.size() >= mines.size() && !overflow) return false;
        List<PointF> anchors = mines.stream().map(MechPlaybook::point)
                .filter(p -> hasCover(ground, p) || distance(p, home) < HOME_RADIUS)
                .sorted(Comparator.comparingDouble((PointF p) -> plants.stream().mapToDouble(u -> distance(p, point(u)))
                        .min().orElse(0)).reversed()).toList();
        for (PointF anchor : anchors) {
            if (place(context, free, visible, anchor, AiUnits.mechFactory(), "FORWARD_FACTORY")) return true;
        }
        return overflow && place(context, free, visible, home, AiUnits.mechFactory(), "CAPACITY_RECOVERY");
    }

    private boolean improveMines(AiContext context, List<OrderableUnit> mines, List<BaseUnit> enemy, int miniguns) {
        for (OrderableUnit mine : mines) {
            boolean cheap = mine.r() == AiUnits.extractorT1();
            if (context.credits() < (cheap ? 2800 : 5300 + (miniguns < 2 ? 1600 : 0))
                    || dangerous(enemy, point(mine), 100f)) continue;
            UnitType next = cheap ? AiUnits.extractorT2()
                    : mine.r() == AiUnits.extractorT2() ? AiUnits.extractorT3()
                    : mine.r() == AiUnits.extractorT3() && mines.size() >= 3 ? AiUnits.extractorT3Overclocked() : null;
            if (next != null && upgrade(context, mine, next, "MINE_UPGRADE")) return true;
        }
        return false;
    }

    private boolean armAir(AiContext context, List<OrderableUnit> own, List<OrderableUnit> plants,
                           List<OrderableUnit> free, List<BaseUnit> visible, List<OrderableUnit> mines) {
        long raiders = visible.stream().filter(MechPlaybook::aircraft).count();
        if (count(own, AiUnits.mechMissile()) < Math.max(1, Math.min(3, raiders))
                && produce(context, plants, AiUnits.mechMissile(), "MISSILE_GUARD")) return true;
        if (mines.size() >= 2 && raiders >= 2 && count(own, UnitTypeEnum.airFactory) == 0
                && place(context, free, visible, home, UnitTypeEnum.airFactory, "AIR_FACTORY")) return true;
        for (OrderableUnit unit : own) {
            if (unit.r() != UnitTypeEnum.airFactory || !idle(unit)) continue;
            if (raiders > 1 && unit.getUpgradeLevel() < 2 && upgrade(context, unit, null, "AIR_T2")) return true;
            UnitType interceptor = unit.getUpgradeLevel() >= 2 ? AiUnits.heavyInterceptor() : AiUnits.resolve("c_interceptor");
            if (count(own, interceptor) < Math.max(1, raiders)
                    && produce(context, List.of(unit), interceptor, "INTERCEPTOR")) return true;
        }
        return false;
    }

    void tactics(AiContext context, List<OrderableUnit> own, List<OrderableUnit> army, List<BaseUnit> visible) {
        observe(context, visible);
        if (context.tick() >= scoutCheckAt) {
            scoutCheckAt = context.tick() + 180;
            scout(context, own, army, visible);
        }
        List<OrderableUnit> sites = own.stream().filter(u -> mine(u) && finished(u)).toList();
        List<OrderableUnit> force = army.stream().filter(u -> u.objectId != probeId).toList();
        combat.control(context, force, visible, sites, claim == null ? null : claim.point, surveyPoints, center);
    }

    private void scout(AiContext context, List<OrderableUnit> own, List<OrderableUnit> army, List<BaseUnit> visible) {
        int tick = context.tick();
        if (scoutingDeposit != null) {
            boolean seen = routes.visible(context, scoutingDeposit.point);
            if (seen) note(context, scoutRevisit ? "SCOUT_REVISITED" : "SCOUT_FIRST_SIGHT");
            OrderableUnit assigned = own.stream().filter(u -> u.objectId == probeId).findFirst().orElse(null);
            if (!seen && assigned != null && tick < scoutUntil && assigned.currentHealth >= assigned.maxHealth * .6f
                    && !dangerous(visible, scoutingApproach, 100f) && !dangerous(visible, home, 190f)) {
                routes.march(context, List.of(assigned), scoutingApproach, false);
                return;
            }
            if (assigned != null && worker(assigned) && stillMovingTo(assigned, scoutingApproach)) {
                context.orders().stop(assigned);
            }
            if (!seen) scoutingDeposit.reconsiderAt = tick + 1000;
            scoutingDeposit = null;
            probeId = -1;
        }
        if (dangerous(visible, home, 190f) || army.stream().filter(MechPlaybookCombat::surface).limit(2).count() < 2) return;
        List<OrderableUnit> probes = army.stream().filter(u -> MechPlaybookCombat.surface(u) && u.r().c() < 2500
                && u.currentHealth >= u.maxHealth * .7f).toList();
        if (probes.isEmpty() && own.stream().filter(MechPlaybook::worker).count() > 2) {
            probes = own.stream().filter(u -> worker(u) && available(u)).toList();
        }
        if (probes.isEmpty()) return;

        List<Deposit> stale = deposits.stream().filter(site -> site != claim && tick >= site.reconsiderAt
                        && !routes.visible(context, site.point) && tick - site.lastSight >= 1050
                        && !dangerous(visible, site.point, 160f))
                .sorted(Comparator.comparingDouble(site -> site.lastSight + .35 * distance(center, site.point))).toList();
        for (Deposit site : stale) {
            for (OrderableUnit scout : probes) {
                PointF access = reachableNear(context, scout, site.point, visible, 110f);
                if (access == null || dangerous(visible, access, 110f)) continue;
                if (routes.sampledRoute(scout, access, tick).stream().anyMatch(p -> dangerous(visible, p, 35f))) continue;
                scoutingDeposit = site;
                scoutingApproach = access;
                probeId = scout.objectId;
                scoutRevisit = site.lastSight >= 0;
                scoutUntil = tick + Math.max(1500, Math.round(2.0f * distance(point(scout), access)));
                routes.march(context, List.of(scout), access, false);
                System.out.printf("RWAI_PLAYER_MECH_SCOUT team=%d tick=%d id=%d x=%.0f y=%.0f%n",
                        context.team().teamId, tick, probeId, site.point.x, site.point.y);
                return;
            }
        }
    }

    private static boolean stillMovingTo(OrderableUnit worker, PointF point) {
        var order = worker.getCurrentWaypoint();
        return order != null && order.getCommandType() == UnitCommandType.move
                && Math.hypot(order.getTargetX() - point.x, order.getTargetY() - point.y) < 55f;
    }

    private void observe(AiContext context, List<BaseUnit> visible) {
        if (visible.stream().anyMatch(MechPlaybook::aircraft)) lastAir = context.tick();
        for (Deposit deposit : deposits) {
            if (!routes.visible(context, deposit.point)) continue;
            deposit.lastSight = context.tick();
            deposit.seenOccupied = visible.stream().anyMatch(e -> mine(e) && distance(point(e), deposit.point) < 40f);
        }
    }

    private boolean defend(AiContext context, List<OrderableUnit> own, List<OrderableUnit> builders,
                           List<PointF> anchors, List<BaseUnit> visible, boolean immediate) {
        if (context.tick() < defenseCheckAt) return false;
        for (PointF site : anchors) {
            boolean air = visible.stream().anyMatch(enemy -> aircraft(enemy) && distance(point(enemy), site) < 450f);
            UnitType tower = air ? AiUnits.antiAirTurret() : AiUnits.turretT1();
            if (tower == null) continue;
            List<OrderableUnit> defenses = own.stream().filter(u -> u.r().isBuildingUnit() && u.canAttack()
                    && u.r() != UnitTypeEnum.commandCenter && distance(point(u), site) < 185f
                    && (air ? u.canAttackFlyingUnits() : u.canAttackSurfaceUnits())).toList();
            if (defenses.isEmpty() && place(context, builders, visible, site, tower, "SITE_DEFENSE")) {
                defenseCheckAt = context.tick() + 350;
                return true;
            }
            if (immediate || air || context.credits() < 4700 || !dangerous(visible, site, 255f)) continue;
            for (OrderableUnit defense : defenses) {
                if (defense.r() == AiUnits.turretT1()
                        && upgrade(context, defense, AiUnits.resolve("c_turret_t2_gun"), "SITE_T2")) return true;
            }
        }
        return false;
    }

    private static boolean assist(AiContext context, List<OrderableUnit> free, List<OrderableUnit> mines,
                                  List<OrderableUnit> plants, List<BaseUnit> visible) {
        for (List<OrderableUnit> structures : List.of(mines, plants)) {
            for (OrderableUnit site : structures) {
                if (finished(site) || dangerous(visible, point(site), 85f)) continue;
                OrderableUnit help = free.stream().filter(w -> distance(point(w), point(site)) < 130f)
                        .findFirst().orElse(null);
                if (help == null) continue;
                context.orders().repair(site, help);
                note(context, "ASSIST");
                return true;
            }
        }
        return false;
    }

    private static boolean trainWorker(AiContext context, List<OrderableUnit> own, List<OrderableUnit> plants) {
        for (OrderableUnit unit : own) {
            if (unit.r() == UnitTypeEnum.commandCenter && idle(unit)
                    && context.orders().tryProduceUnit(UnitTypeEnum.builder, unit)) {
                note(context, "WORKER");
                return true;
            }
        }
        return produce(context, plants, UnitTypeEnum.builder, "WORKER");
    }

    private boolean place(AiContext context, List<OrderableUnit> free, List<BaseUnit> enemies,
                                 PointF anchor, UnitType type, String action) {
        if (type == null || context.credits() < type.c()) return false;
        var map = GameEngine.getInstance().tileMap;
        for (OrderableUnit worker : free) {
            if (distance(point(worker), anchor) > 580f) continue;
            for (int slot = 0; slot < 10; slot++) {
                int sector = (buildDirection + slot) % 10;
                double bearing = (sector * Math.PI) / 5;
                float reach = slot % 2 == 0 ? 105f : 150f;
                float tx = anchor.x + reach * (float) Math.cos(bearing);
                float ty = anchor.y + reach * (float) Math.sin(bearing);
                float x = AiMapGraph.tileCenterX(AiMapGraph.worldToTileX(tx));
                float y = AiMapGraph.tileCenterY(AiMapGraph.worldToTileY(ty));
                if (dangerous(enemies, new PointF(x, y), 35f) || !context.canReach(worker, x, y)
                        || !map.isWorldPointVisibleForTeam(x, y, context.team())) continue;
                if (context.orders().tryBuildBuilding(type, x, y, worker)) {
                    buildDirection = (sector + 1) % 10;
                    System.out.printf("RWAI_PLAYER_MECH_%s team=%d tick=%d type=%s x=%.0f y=%.0f%n",
                            action, context.team().teamId, context.tick(), type.v(), x, y);
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean produce(AiContext context, List<OrderableUnit> factories, UnitType type, String action) {
        if (type == null || context.credits() < type.c()) return false;
        for (OrderableUnit plant : factories) {
            if (idle(plant) && context.orders().tryProduceUnit(type, plant)) {
                note(context, action);
                return true;
            }
        }
        return false;
    }

    private static boolean upgrade(AiContext context, OrderableUnit building, UnitType target, String action) {
        if (!idle(building) || !context.orders().tryUpgrade(building, target)) return false;
        note(context, action);
        return true;
    }

    private boolean matchesClaim(OrderableUnit worker) {
        return claim != null && stillMovingTo(worker, claimApproach);
    }

    private static boolean available(OrderableUnit worker) {
        var order = worker.getCurrentWaypoint();
        if (order == null) return true;
        if (order.getCommandType() != UnitCommandType.repair) return false;
        BaseUnit target = order.getTargetUnit();
        return target == null || finished(target) && target.currentHealth >= target.maxHealth * .98f;
    }

    private static boolean hasCover(List<OrderableUnit> ground, PointF site) {
        return ground.stream().anyMatch(u -> distance(point(u), site) < 490f && u.currentHealth >= u.maxHealth * .6f);
    }

    static boolean dangerous(List<BaseUnit> enemies, PointF point, float margin) {
        return enemies.stream().anyMatch(enemy -> enemy instanceof OrderableUnit armed && armed.canAttack()
                && armed.canAttackSurfaceUnits() && distance(point(enemy), point) < armed.m() + margin);
    }

    private static boolean fortified(List<BaseUnit> visible) {
        return visible.stream().filter(u -> u instanceof OrderableUnit armed && u.r().isBuildingUnit()
                && armed.canAttack() && armed.canAttackSurfaceUnits() && u.r() != UnitTypeEnum.commandCenter)
                .limit(2).count() == 2;
    }

    private static boolean aircraft(BaseUnit unit) {
        return unit.getMovementType() == UnitMovementType.AIR && unit.canAttack();
    }

    private static boolean building(OrderableUnit worker, UnitType type) {
        var order = worker.getCurrentWaypoint();
        return order != null && order.getCommandType() == UnitCommandType.build && order.getBuildUnitType() == type;
    }

    private static boolean mine(BaseUnit unit) { return unit.r() == UnitTypeEnum.extractor || unit.r().p(); }
    private static boolean plant(BaseUnit unit) { return unit.r() == AiUnits.mechFactory() || unit.r() == AiUnits.mechFactoryT2(); }
    private static boolean finished(BaseUnit unit) { return unit.buildProgress >= 1f; }
    private static boolean worker(OrderableUnit unit) { return unit.r().l() && unit.canExecuteMovementCommands(); }
    private static boolean idle(OrderableUnit unit) { return finished(unit) && unit instanceof FactoryQueueInterface q && q.dy(); }
    private static int count(List<OrderableUnit> units, UnitType type) { return (int) units.stream().filter(u -> u.r() == type).count(); }
    static PointF point(BaseUnit unit) { return new PointF(unit.posX, unit.posY); }
    static float distance(PointF a, PointF b) { return (float) Math.hypot(a.x - b.x, a.y - b.y); }

    private static void note(AiContext context, String action) {
        System.out.printf("RWAI_PLAYER_MECH_%s team=%d tick=%d%n", action, context.team().teamId, context.tick());
    }
}
