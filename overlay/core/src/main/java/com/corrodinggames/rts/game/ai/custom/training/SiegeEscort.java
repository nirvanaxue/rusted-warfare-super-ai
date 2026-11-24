package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import io.github.rwx.geometry.PointF;

import java.util.List;

/** Keeps unsupported artillery from advancing into visible weapons. */
final class SiegeEscort {
    private static final float GUARD_RADIUS = 180f;

    private SiegeEscort() {}

    static boolean holdOrWithdraw(AiContext context, OrderableUnit gun, PointF next,
                                    boolean canStayAndFire, List<OrderableUnit> army,
                                    List<OrderableUnit> battery, List<BaseUnit> visible) {
        List<OrderableUnit> threats = visible.stream().filter(OrderableUnit.class::isInstance)
                .map(OrderableUnit.class::cast).filter(enemy -> CombatMatchup.canFight(enemy, gun))
                .filter(enemy -> distance(enemy.posX, enemy.posY, gun.posX, gun.posY) <= enemy.getEngagementRange(gun) + 190f
                        || next != null && distance(enemy.posX, enemy.posY, next.x, next.y) <= enemy.getEngagementRange(gun) + 75f)
                .toList();
        if (threats.isEmpty()) return false;
        List<OrderableUnit> escorts = army.stream().filter(unit -> !battery.contains(unit)
                && unit.getMovementType() != UnitMovementType.AIR && unit.canAttackSurfaceUnits()
                && unit.currentHealth >= unit.maxHealth * 0.55f).toList();
        long nearby = escorts.stream().filter(unit -> distance(unit.posX, unit.posY, gun.posX, gun.posY) <= GUARD_RADIUS)
                .limit(2).count();
        if (nearby >= 2) return false;

        int danger = exposure(threats, gun, gun.posX, gun.posY, 23f);
        if (danger > 0) {
            OrderableUnit nearest = threats.stream().min(java.util.Comparator.comparingDouble(enemy ->
                    distance(enemy.posX, enemy.posY, gun.posX, gun.posY) - enemy.getEngagementRange(gun))).orElseThrow();
            double away = Math.atan2(gun.posY - nearest.posY, gun.posX - nearest.posX);
            PointF retreat = null;
            double best = Double.POSITIVE_INFINITY;
            for (int slot = 0; slot < 8; slot++) {
                double angle = away + slot * Math.PI / 4;
                float x = gun.posX + 105f * (float) Math.cos(angle);
                float y = gun.posY + 105f * (float) Math.sin(angle);
                int risk = exposure(threats, gun, x, y, 23f);
                if (risk >= danger || !context.canReach(gun, x, y)) continue;
                double separation = escorts.stream().mapToDouble(unit -> distance(unit.posX, unit.posY, x, y))
                        .min().orElse(0.0);
                double score = risk * 800.0 + separation;
                if (score < best) {
                    best = score;
                    retreat = new PointF(x, y);
                }
            }
            if (retreat != null) {
                var order = gun.getCurrentWaypoint();
                if (order == null || order.getCommandType() != UnitCommandType.move
                        || distance(order.getTargetX(), order.getTargetY(), retreat.x, retreat.y) > 50f) {
                    context.orders().move(retreat.x, retreat.y, gun);
                    System.out.printf("RWAI_SIEGE_GUN_WITHDRAW team=%d tick=%d gun=%d%n",
                            context.team().teamId, context.tick(), gun.objectId);
                }
                return true;
            }
        }

        if (next == null || canStayAndFire || escorts.size() < 2
                || distance(gun.posX, gun.posY, next.x, next.y) < 85f
                || exposure(threats, gun, next.x, next.y, 45f) == 0) return false;
        long arriving = escorts.stream().filter(unit -> distance(unit.posX, unit.posY, next.x, next.y) <= GUARD_RADIUS)
                .limit(2).count();
        if (arriving >= 2) return false;
        var order = gun.getCurrentWaypoint();
        if (order != null && order.getCommandType() != UnitCommandType.move) {
            context.orders().stop(gun);
            System.out.printf("RWAI_SIEGE_GUN_WAIT team=%d tick=%d gun=%d%n",
                    context.team().teamId, context.tick(), gun.objectId);
        }
        return true;
    }

    private static int exposure(List<OrderableUnit> threats, OrderableUnit gun, float x, float y, float margin) {
        int count = 0;
        for (OrderableUnit enemy : threats) {
            if (distance(enemy.posX, enemy.posY, x, y) <= enemy.getEngagementRange(gun) + margin) count++;
        }
        return count;
    }

    private static float distance(float x, float y, float otherX, float otherY) {
        return (float) Math.hypot(x - otherX, y - otherY);
    }
}
