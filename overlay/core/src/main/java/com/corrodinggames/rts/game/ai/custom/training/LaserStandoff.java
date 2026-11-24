package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;

import java.util.List;

/** Uses a laser tank's native range to chip an exposed short-range tower under cover. */
final class LaserStandoff {
    private record FiringPosition(BaseUnit tower, PointF position, double cost) {}

    static boolean isLaser(BaseUnit unit) { return unit.r().v().equals("c_laserTank"); }
    static boolean isShortTower(BaseUnit unit) {
        return unit instanceof OrderableUnit && unit.r().v().equals("c_turret_t1") && unit.buildProgress >= 1f;
    }

    /** Returns -1 when the ordinary squad should control the laser tank. */
    int cover(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, OrderableUnit laser) {
        if (laser.currentHealth < laser.maxHealth * 0.50f) return -1;
        List<OrderableUnit> heavies = army.stream().filter(unit -> unit.r() == UnitTypeEnum.heavyTank
                && unit.currentHealth >= unit.maxHealth * 0.55f).toList();
        if (heavies.isEmpty()) return -1;
        List<OrderableUnit> threats = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(unit -> CombatMatchup.canFight(unit, laser)).toList();
        FiringPosition choice = null;
        for (BaseUnit unit : visible) {
            if (!isShortTower(unit) || !CombatMatchup.canFight(laser, unit)) continue;
            OrderableUnit tower = (OrderableUnit) unit;
            if (distance(tower, laser.posX, laser.posY) > 740f) continue;
            float reach = laser.getEngagementRange(tower);
            float retaliation = tower.getEngagementRange(laser);
            if (reach - retaliation < 18f) continue;

            double angle = Math.atan2(laser.posY - tower.posY, laser.posX - tower.posX);
            for (int step = 0; step < 12; step++) {
                double heading = angle + (step % 2 == 0 ? 1 : -1) * ((step + 1) / 2) * Math.PI / 6.0;
                float x = tower.posX + (reach - 6f) * (float) Math.cos(heading);
                float y = tower.posY + (reach - 6f) * (float) Math.sin(heading);
                if (!context.canReach(laser, x, y) || !safe(threats, laser, x, y)) continue;
                if (heavies.stream().noneMatch(tank -> distance(tank, x, y) <= 285f)) continue;
                double cost = distance(laser, x, y) + tower.currentHealth * 0.13;
                if (choice == null || cost < choice.cost) choice = new FiringPosition(tower, new PointF(x, y), cost);
            }
        }
        if (choice == null) return -1;
        BaseUnit tower = choice.tower;
        var order = laser.getCurrentWaypoint();
        if (laser.isWithinEngagementRange(tower) && safe(threats, laser, laser.posX, laser.posY)) {
            if (order != null && order.getCommandType() == UnitCommandType.attack && order.getTargetUnit() == tower) return 0;
            context.orders().attack(tower, laser);
            log(context, laser, tower, "fire");
            return 1;
        }
        PointF position = choice.position;
        if (order != null && order.getCommandType() == UnitCommandType.move
                && Math.hypot(order.getTargetX() - position.x, order.getTargetY() - position.y) < 12f) return 0;
        context.orders().move(position.x, position.y, laser);
        log(context, laser, tower, "position");
        return 1;
    }

    private static boolean safe(List<OrderableUnit> threats, OrderableUnit laser, float x, float y) {
        return threats.stream().noneMatch(unit -> distance(unit, x, y) <= unit.getEngagementRange(laser)
                + (unit.r().isBuildingUnit() ? 8f : 55f));
    }

    private static void log(AiContext context, OrderableUnit laser, BaseUnit tower, String action) {
        System.out.printf("RWAI_LASER_STANDOFF team=%d tick=%d unit=%d tower=%d action=%s%n",
                context.team().teamId, context.tick(), laser.objectId, tower.objectId, action);
    }

    private static float distance(BaseUnit unit, float x, float y) {
        return (float) Math.hypot(unit.posX - x, unit.posY - y);
    }
}
