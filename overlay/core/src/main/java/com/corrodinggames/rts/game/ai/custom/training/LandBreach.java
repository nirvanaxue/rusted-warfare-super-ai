package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Forms a small ground party to clear one observed defensive building. */
final class LandBreach {
    private static final int RALLY_LIMIT = 1560;
    private static final int SIGHT_GRACE = 360;
    private static final int PUSH_LIMIT = 1200;
    private static final float RALLY_RADIUS = 92f;

    record Orders(List<OrderableUnit> remaining, int count) {}
    private record Route(long towerId, PointF site, PointF rally, PointF entry, List<OrderableUnit> armor,
                         List<OrderableUnit> escorts, double cost) {}

    private final LandNavigation navigation = new LandNavigation();
    private Route route;
    private int nextTry;
    private int plannedAt;
    private int seenAt;
    private int pushedAt = -1;

    Orders coordinate(AiContext context, PointF home, List<OrderableUnit> army, List<BaseUnit> visible) {
        int tick = context.tick();
        if (route == null) {
            if (tick < nextTry) return new Orders(army, 0);
            nextTry = tick + 200;
            route = chooseRoute(context, home, army, visible);
            if (route == null) return new Orders(army, 0);
            plannedAt = seenAt = tick;
            pushedAt = -1;
            log(context, "FORM", "route");
        }

        BaseUnit tower = visible.stream().filter(enemy -> enemy.objectId == route.towerId).findFirst().orElse(null);
        if (tower != null) seenAt = tick;
        boolean confirmedMissing = tower == null && navigation.visible(context, route.site);
        if (tower == null && (confirmedMissing || tick - seenAt > SIGHT_GRACE)) {
            finish(context, confirmedMissing ? "missing" : "fog");
            return new Orders(army, 0);
        }

        boolean forming = pushedAt < 0;
        List<OrderableUnit> armor = route.armor.stream().filter(army::contains).filter(unit -> !forming || fit(unit)).toList();
        List<OrderableUnit> escorts = route.escorts.stream().filter(army::contains).filter(unit -> !forming || fit(unit)).toList();
        if (armor.size() < (forming ? 2 : 1) || escorts.size() < (forming ? 2 : 1)
                || forming && tick - plannedAt >= RALLY_LIMIT || !forming && tick - pushedAt >= PUSH_LIMIT) {
            finish(context, "breakaway");
            return new Orders(army, 0);
        }

        navigation.observe(context, List.of());
        List<OrderableUnit> team = new ArrayList<>(armor);
        team.addAll(escorts);
        if (forming && tower != null && armor.stream().allMatch(unit -> distance(unit, route.rally) <= RALLY_RADIUS)
                && escorts.stream().filter(unit -> distance(unit, route.rally) <= RALLY_RADIUS).limit(2).count() == 2) {
            pushedAt = tick;
            log(context, "PUSH", "together");
        }
        int count = pushedAt >= 0 ? advance(context, team, armor, tower, visible) : form(context, team);
        return new Orders(army.stream().filter(unit -> !team.contains(unit)).toList(), count);
    }

    private Route chooseRoute(AiContext context, PointF home, List<OrderableUnit> army, List<BaseUnit> visible) {
        List<OrderableUnit> ground = army.stream().filter(unit -> unit.getMovementType() == UnitMovementType.LAND
                && unit.canAttackSurfaceUnits() && fit(unit) && !LaserStandoff.isLaser(unit)).toList();
        List<OrderableUnit> armor = ground.stream().filter(LandBreach::armored).toList();
        if (armor.size() < 2 || ground.size() - armor.size() < 2) return null;

        // A route is selected from visible towers and static path groups.
        List<BaseUnit> towers = visible.stream().filter(LandBreach::defense)
                .filter(tower -> distance(tower, home) > 475f)
                .sorted(Comparator.comparingDouble(tower -> armor.stream().mapToDouble(unit -> distance(unit, point(tower)))
                        .min().orElseThrow()))
                .limit(3).toList();
        Route best = null;
        for (BaseUnit tower : towers) {
            PointF site = point(tower);
            OrderableUnit lead = armor.stream().min(Comparator.comparingDouble(unit -> distance(unit, site))).orElseThrow();
            if (distance(lead, site) > 720f) continue;
            PointF bearing = distance(lead, site) > 120f ? point(lead) : home;
            double inward = Math.atan2(bearing.y - site.y, bearing.x - site.x);
            float firingDistance = lead.getEngagementRange(tower) - 24f;
            float stagingDistance = ((OrderableUnit) tower).getEngagementRange(lead) + 95f;
            for (int sector = 0; sector < 8; sector++) {
                double angle = inward + (sector % 2 == 0 ? 1 : -1) * ((sector + 1) / 2) * Math.PI / 4.0;
                PointF rally = offset(site, angle, stagingDistance);
                PointF entry = offset(site, angle, firingDistance);
                if (!context.canReach(lead, entry.x, entry.y) || !lane(context, lead, rally, entry)) continue;
                List<OrderableUnit> guns = available(context, armor, rally, 2);
                if (guns.size() < 2 || guns.stream().anyMatch(unit -> !CombatMatchup.canFight(unit, tower))) continue;
                List<OrderableUnit> escorts = available(context, ground.stream().filter(unit -> !armored(unit)).toList(),
                        rally, 3);
                if (escorts.size() < 2) continue;
                double exposure = visible.stream().filter(LandBreach::defense).map(OrderableUnit.class::cast)
                        .filter(unit -> distance(unit, rally) < unit.getEngagementRange(lead) + 32f).count();
                double cost = exposure * 260 + distance(guns.getLast(), rally) + distance(escorts.get(1), rally) * 0.6
                        + tower.currentHealth * 0.05;
                if (best == null || cost < best.cost) best = new Route(tower.objectId, site, rally, entry, guns, escorts, cost);
            }
        }
        return best;
    }

    private static List<OrderableUnit> available(AiContext context, List<OrderableUnit> units, PointF rally, int limit) {
        return units.stream().filter(unit -> distance(unit, rally) < 770f && context.canReach(unit, rally.x, rally.y))
                .sorted(Comparator.comparingDouble(unit -> distance(unit, rally) / Math.max(0.4f, unit.getMoveSpeed())))
                .limit(limit).toList();
    }

    private static boolean lane(AiContext context, OrderableUnit lead, PointF rally, PointF entry) {
        for (int part = 0; part < 4; part++) {
            float f = part / 4f;
            if (!context.canReach(lead, rally.x + f * (entry.x - rally.x), rally.y + f * (entry.y - rally.y))) return false;
        }
        return true;
    }

    private int form(AiContext context, List<OrderableUnit> team) {
        List<OrderableUnit> moving = new ArrayList<>();
        List<OrderableUnit> stop = new ArrayList<>();
        for (OrderableUnit unit : team) {
            if (distance(unit, route.rally) > RALLY_RADIUS) {
                moving.add(unit);
                continue;
            }
            var order = unit.getCurrentWaypoint();
            if (order != null && Math.hypot(order.getTargetX() - route.rally.x, order.getTargetY() - route.rally.y)
                    > RALLY_RADIUS) stop.add(unit);
        }
        int count = navigation.march(context, moving, route.rally, false);
        if (stop.isEmpty()) return count;
        context.orders().stop(stop.toArray(OrderableUnit[]::new));
        return count + 1;
    }

    private int advance(AiContext context, List<OrderableUnit> team, List<OrderableUnit> armor,
                        BaseUnit tower, List<BaseUnit> visible) {
        List<OrderableUnit> moving = new ArrayList<>();
        int count = 0;
        for (OrderableUnit unit : team) {
            BaseUnit target = null;
            if (!armored(unit)) {
                target = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit() && enemy.canAttack()
                        && unit.isWithinEngagementRange(enemy) && CombatMatchup.canFight(unit, enemy))
                        .filter(enemy -> armor.stream().anyMatch(tank -> distance(enemy, point(tank)) < 195f))
                        .min(Comparator.comparingDouble(enemy -> distance(enemy, point(unit)))).orElse(null);
            }
            if (target == null && tower != null && (unit.isWithinEngagementRange(tower)
                    || distance(unit, route.entry) <= 90f)) target = tower;
            if (target == null) {
                moving.add(unit);
                continue;
            }
            var order = unit.getCurrentWaypoint();
            if (order != null && order.getCommandType() == UnitCommandType.attack && order.getTargetUnit() == target) continue;
            context.orders().attack(target, unit);
            count++;
        }
        return count + navigation.march(context, moving, route.entry, tower == null);
    }

    private void finish(AiContext context, String reason) {
        log(context, "END", reason);
        route = null;
        nextTry = context.tick() + 480;
    }

    private void log(AiContext context, String event, String reason) {
        System.out.printf("RWAI_BREACH_%s team=%d tick=%d tower=%d reason=%s armor=%s escorts=%s%n",
                event, context.team().teamId, context.tick(), route.towerId, reason,
                route.armor.stream().map(unit -> unit.objectId).toList(),
                route.escorts.stream().map(unit -> unit.objectId).toList());
    }

    private static boolean armored(OrderableUnit unit) {
        return unit.r() == UnitTypeEnum.heavyTank;
    }

    private static boolean defense(BaseUnit unit) {
        return unit instanceof OrderableUnit tower && tower.r().isBuildingUnit()
                && tower.r() != UnitTypeEnum.commandCenter && tower.buildProgress >= 1f
                && tower.canAttack() && tower.canAttackSurfaceUnits();
    }

    private static boolean fit(OrderableUnit unit) { return unit.currentHealth >= unit.maxHealth * 0.54f; }
    private static PointF point(BaseUnit unit) { return new PointF(unit.posX, unit.posY); }
    private static float distance(BaseUnit unit, PointF p) {
        return (float) Math.hypot(unit.posX - p.x, unit.posY - p.y);
    }
    private static PointF offset(PointF center, double angle, float radius) {
        return new PointF(center.x + radius * (float) Math.cos(angle), center.y + radius * (float) Math.sin(angle));
    }
}
