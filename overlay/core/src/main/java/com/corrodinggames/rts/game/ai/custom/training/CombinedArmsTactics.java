package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.game.units.actions.AbstractUnitAction;
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Air escorts, airship ammunition and a native transport mission. */
final class CombinedArmsTactics {
    private PointF landing;
    private int landingExpires;
    private int unloadRequestedAt;
    private boolean unloadOrdered;
    private long carrierId = -1;

    List<OrderableUnit> manage(AiContext context, PointF home, List<OrderableUnit> own,
                               List<OrderableUnit> army, List<BaseUnit> visible) {
        List<OrderableUnit> airships = army.stream().filter(unit -> unit.r().v().equals("missileAirship")).toList();
        List<OrderableUnit> escorts = army.stream().filter(unit -> switch (unit.r().v()) {
            case "heavyInterceptor", "c_interceptor", "interceptor" -> true;
            default -> false;
        }).toList();
        Set<OrderableUnit> controlled = new HashSet<>(airships);
        controlled.addAll(escorts);
        OrderableUnit carrier = own.stream().filter(unit -> unit.buildProgress >= 1f && unit.r().v().equals("experimentalDropship"))
                .findFirst().orElse(null);
        if (carrier != null) {
            controlled.add(carrier);
            flyDrop(context, carrier, home, army, visible, controlled);
        }
        PointF station = !airships.isEmpty() ? point(airships.getFirst()) : carrier != null ? point(carrier) : home;
        for (OrderableUnit interceptor : escorts) {
            BaseUnit threat = visible.stream().filter(enemy -> enemy.getMovementType() == UnitMovementType.AIR
                    && CombatMatchup.canFight(interceptor, enemy) && range(enemy, station) < 650f)
                    .min(Comparator.comparingDouble(enemy -> range(enemy, point(interceptor)))).orElse(null);
            if (threat != null) attack(context, interceptor, threat);
            else if (range(interceptor, station) > 140f) move(context, interceptor, station);
        }
        for (OrderableUnit ship : airships) {
            if (ship.currentEnergy < 1f || ship.currentHealth < ship.maxHealth * 0.42f) {
                move(context, ship, home);
                continue;
            }
            BaseUnit target = visible.stream().filter(enemy -> CombatMatchup.canFight(ship, enemy))
                    .filter(enemy -> airships.size() >= 2 || range(enemy, home) < 480f)
                    .filter(enemy -> visible.stream().noneMatch(defense -> defense instanceof OrderableUnit armed
                            && defense.r().isBuildingUnit() && defense != enemy && CombatMatchup.canFight(armed, ship)
                            && range(defense, point(enemy)) < armed.getEngagementRange(ship) + 60f))
                    .min(Comparator.comparingDouble(enemy -> range(enemy, station)
                            - (enemy.r().isBuildingUnit() && !enemy.canAttack() ? 155f : 0f))).orElse(null);
            if (target != null) attack(context, ship, target);
            else if (range(ship, home) > 310f) move(context, ship, home);
        }
        if (controlled.isEmpty()) return army;
        return army.stream().filter(unit -> !controlled.contains(unit)).toList();
    }

    private void flyDrop(AiContext context, OrderableUnit carrier, PointF home, List<OrderableUnit> army,
                         List<BaseUnit> visible, Set<OrderableUnit> controlled) {
        if (carrier.objectId != carrierId) {
            carrierId = carrier.objectId;
            landing = null;
            unloadOrdered = false;
        }
        int cargo = carrier.getTransportedUnitCount();
        if (unloadOrdered && cargo == 0) {
            System.out.printf("RWAI_FORTRESS_DELIVERED team=%d tick=%d%n", context.team().teamId, context.tick());
            unloadOrdered = false;
            landing = null;
            return;
        }
        if (unloadOrdered && cargo > 0 && !carrier.isTransportUnloadingActive()
                && context.tick() - unloadRequestedAt > 240) unloadOrdered = false;
        if (cargo < 3 && !unloadOrdered && landing == null) {
            List<OrderableUnit> available = army.stream().filter(unit -> unit != carrier
                    && unit.getMovementType() == UnitMovementType.LAND && unit.canAttackSurfaceUnits()
                    && unit.transportContainer == null && range(unit, point(carrier)) < 550f
                    && carrier.d(unit, false)).sorted(Comparator.comparingDouble(unit -> range(unit, point(carrier)))).toList();
            int take = Math.min(3 - cargo, Math.max(0, available.size() - 4));
            if (take == 0) return;
            List<OrderableUnit> passengers = new ArrayList<>(available.subList(0, take));
            controlled.addAll(passengers);
            for (OrderableUnit passenger : passengers) {
                var order = passenger.getCurrentWaypoint();
                if (order == null || order.getCommandType() != UnitCommandType.loadInto || order.getTargetUnit() != carrier) {
                    context.command(passenger).setLoadIntoTarget(carrier);
                }
            }
            return;
        }
        if (unloadOrdered) return;
        if (landing == null || context.tick() >= landingExpires) {
            landing = chooseLanding(carrier, home, visible);
            if (landing == null) return;
            landingExpires = context.tick() + 2400;
            System.out.printf("RWAI_FORTRESS_FLIGHT team=%d tick=%d cargo=%d%n", context.team().teamId, context.tick(), cargo);
        }
        if (range(carrier, landing) > 36f) {
            if (safeAirPath(carrier, landing, visible)) move(context, carrier, landing);
            else {
                move(context, carrier, home);
                landing = null;
            }
            return;
        }
        var action = carrier.getUnloadActionId();
        if (action == null || !AbstractUnitAction.isActionIdSpecified(action)) return;
        context.orders().action(action, carrier);
        unloadOrdered = true;
        unloadRequestedAt = context.tick();
        System.out.printf("RWAI_FORTRESS_UNLOAD team=%d tick=%d cargo=%d x=%.0f y=%.0f%n",
                context.team().teamId, context.tick(), cargo, landing.x, landing.y);
    }

    private static PointF chooseLanding(OrderableUnit carrier, PointF home, List<BaseUnit> visible) {
        for (BaseUnit objective : visible) {
            if (!(objective.r().p() || objective.r() == UnitTypeEnum.extractor || objective.r() == UnitTypeEnum.landFactory)
                    || range(objective, home) < 530f) continue;
            double inward = Math.atan2(home.y - objective.posY, home.x - objective.posX);
            for (int slot = 0; slot < 8; slot++) {
                double bearing = inward + slot * Math.PI / 4;
                PointF spot = new PointF(objective.posX + 118f * (float) Math.cos(bearing),
                        objective.posY + 118f * (float) Math.sin(bearing));
                short region = GameViewUtils.b(spot.x, spot.y, UnitMovementType.LAND);
                if (region <= 0 || GameViewUtils.b(spot.x + 24f, spot.y, UnitMovementType.LAND) != region
                        || GameViewUtils.b(spot.x, spot.y + 24f, UnitMovementType.LAND) != region) continue;
                if (safeAirPath(carrier, spot, visible)) return spot;
            }
        }
        return null;
    }

    private static boolean safeAirPath(OrderableUnit air, PointF destination, List<BaseUnit> visible) {
        for (BaseUnit enemy : visible) {
            if (!(enemy instanceof OrderableUnit threat) || !threat.canAttack() || !threat.canAttackFlyingUnits()) continue;
            for (int step = 1; step <= 4; step++) {
                float fraction = step / 4f;
                float x = air.posX + (destination.x - air.posX) * fraction;
                float y = air.posY + (destination.y - air.posY) * fraction;
                if (Math.hypot(threat.posX - x, threat.posY - y) < threat.getEngagementRange(air) + 55f) return false;
            }
        }
        return true;
    }

    private static void attack(AiContext context, OrderableUnit unit, BaseUnit target) {
        var order = unit.getCurrentWaypoint();
        if (order == null || order.getCommandType() != UnitCommandType.attack || order.getTargetUnit() != target) {
            context.orders().attack(target, unit);
        }
    }

    private static void move(AiContext context, OrderableUnit unit, PointF target) {
        var order = unit.getCurrentWaypoint();
        if (range(unit, target) < 28f || order != null && order.getCommandType() == UnitCommandType.move
                && Math.hypot(target.x - order.getTargetX(), target.y - order.getTargetY()) < 40f) return;
        context.orders().move(target.x, target.y, unit);
    }

    private static PointF point(BaseUnit unit) { return new PointF(unit.posX, unit.posY); }

    private static float range(BaseUnit unit, PointF point) { return (float) Math.hypot(unit.posX - point.x, unit.posY - point.y); }
}
