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
import java.util.List;
import java.util.Map;

/** One team-owned service point and a small rotation of damaged ground units. */
final class FieldService {
    private final Map<Long, Integer> assigned = new HashMap<>();
    private int commissionedAt;

    boolean build(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible, PointF home, int reserve) {
        UnitType bayType = AiUnits.repairBay();
        if (context.tick() < commissionedAt || context.credits() < bayType.c() + reserve) return false;
        if (own.stream().anyMatch(unit -> unit.r() == bayType || building(unit, bayType))) return false;

        List<OrderableUnit> wounded = own.stream().filter(FieldService::fighter)
                .filter(unit -> unit.currentHealth < unit.maxHealth * 0.72f
                        && unit.currentHealth >= unit.maxHealth * 0.25f).toList();
        if (wounded.size() < 2) return false;
        List<OrderableUnit> builders = own.stream().filter(unit -> unit.r().l()
                && unit.canExecuteMovementCommands() && unit.getCurrentWaypoint() == null).toList();
        if (builders.isEmpty()) return false;
        List<OrderableUnit> threats = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(OrderableUnit::canAttack).toList();

        PointF chosen = null;
        OrderableUnit worker = null;
        double best = Double.POSITIVE_INFINITY;
        for (OrderableUnit anchor : own) {
            if (!anchor.r().isBuildingUnit() || anchor.buildProgress < 1f
                    || range(home.x, home.y, anchor.posX, anchor.posY) > 1030f) continue;
            for (int slot = 0; slot < 8; slot++) {
                double angle = slot * Math.PI / 4;
                float x = anchor.posX + 123f * (float) Math.cos(angle);
                float y = anchor.posY + 123f * (float) Math.sin(angle);
                if (threats.stream().anyMatch(enemy -> enemy.canAttackSurfaceUnits()
                        && range(x, y, enemy.posX, enemy.posY) < enemy.m() + 135f)) continue;
                long customers = wounded.stream().filter(unit -> range(x, y, unit.posX, unit.posY) <= 580f
                        && context.canReach(unit, x, y)).count();
                if (customers < 2 || !context.canPlaceBuilding(bayType, x, y)) continue;
                for (OrderableUnit builder : builders) {
                    float travel = range(builder.posX, builder.posY, x, y);
                    if (travel > 470f || !context.canReach(builder, x, y)) continue;
                    double score = travel + 0.25 * range(home.x, home.y, x, y) - 125 * customers;
                    if (score < best) {
                        best = score;
                        worker = builder;
                        chosen = new PointF(x, y);
                    }
                }
            }
        }
        if (worker == null || !context.orders().tryBuildBuilding(bayType, chosen.x, chosen.y, worker)) return false;
        commissionedAt = context.tick() + 2400;
        System.out.printf("RWAI_SERVICE_BUILD team=%d tick=%d%n", context.team().teamId, context.tick());
        return true;
    }

    List<OrderableUnit> rotate(AiContext context, List<OrderableUnit> own, List<OrderableUnit> army,
                               List<BaseUnit> visible, PointF home, LandNavigation navigation) {
        OrderableUnit bay = own.stream().filter(unit -> unit.r() == AiUnits.repairBay() && unit.buildProgress >= 1f)
                .findFirst().orElse(null);
        if (bay == null || visible.stream().anyMatch(enemy -> enemy.canAttack()
                && range(home.x, home.y, enemy.posX, enemy.posY) < 440f
                || enemy instanceof OrderableUnit armed && armed.canAttack() && armed.canAttackSurfaceUnits()
                && range(bay.posX, bay.posY, enemy.posX, enemy.posY) < armed.m() + 65f)) {
            assigned.clear();
            return army;
        }
        int tick = context.tick();
        assigned.entrySet().removeIf(item -> tick >= item.getValue() || army.stream().noneMatch(unit ->
                unit.objectId == item.getKey() && unit.currentHealth < unit.maxHealth * 0.88f));
        if (assigned.size() < 2 && army.size() - assigned.size() > 5) {
            OrderableUnit unit = army.stream().filter(FieldService::fighter)
                    .filter(u -> !assigned.containsKey(u.objectId)
                            && u.currentHealth < u.maxHealth * 0.62f
                            && range(u.posX, u.posY, bay.posX, bay.posY) <= 535f)
                    .min(Comparator.comparingDouble(u -> u.currentHealth / u.maxHealth)).orElse(null);
            if (unit != null && point(context, unit, bay, home) != null) {
                assigned.put(unit.objectId, tick + 2200);
                System.out.printf("RWAI_SERVICE_ROTATE team=%d tick=%d unit=%d%n",
                        context.team().teamId, tick, unit.objectId);
            }
        }
        if (assigned.isEmpty()) return army;
        List<OrderableUnit> frontline = new ArrayList<>();
        for (OrderableUnit unit : army) {
            if (assigned.containsKey(unit.objectId)) {
                PointF destination = point(context, unit, bay, home);
                if (destination != null) {
                    navigation.march(context, List.of(unit), destination, false);
                    continue;
                }
                assigned.remove(unit.objectId);
            }
            frontline.add(unit);
        }
        return frontline;
    }

    private static PointF point(AiContext context, OrderableUnit unit, OrderableUnit bay, PointF home) {
        double towardHome = Math.atan2(home.y - bay.posY, home.x - bay.posX);
        for (int slot = 0; slot < 8; slot++) {
            double angle = towardHome + (slot / 2 + 1) * Math.PI / 8 * (slot % 2 == 0 ? 1 : -1);
            float x = bay.posX + 125f * (float) Math.cos(angle);
            float y = bay.posY + 125f * (float) Math.sin(angle);
            if (context.canReach(unit, x, y)) return new PointF(x, y);
        }
        return null;
    }

    private static boolean building(OrderableUnit unit, UnitType type) {
        var waypoint = unit.getCurrentWaypoint();
        return waypoint != null && waypoint.getCommandType() == UnitCommandType.build
                && waypoint.getBuildUnitType() == type;
    }

    private static boolean fighter(OrderableUnit unit) {
        return unit.getMovementType() == UnitMovementType.LAND && unit.canExecuteMovementCommands()
                && AiUnits.isCombatUnit(unit);
    }

    private static float range(float x1, float y1, float x2, float y2) {
        return (float) Math.hypot(x1 - x2, y1 - y2);
    }
}
