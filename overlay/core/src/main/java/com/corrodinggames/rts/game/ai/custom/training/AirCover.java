package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;

import java.util.Comparator;
import java.util.List;

/** A bounded response to aircraft that can attack a friendly ground site. */
final class AirCover {
    private static final int OPENING_END = 36000;
    private static final float WATCH_MARGIN = 300f;

    private record Approach(OrderableUnit site, OrderableUnit raider, PointF edge, double angle) {}
    record Screen(OrderableUnit guard, OrderableUnit raider, PointF point) {}

    private int lastContact = -1800;
    private int desiredHovers;
    private int orderedHovers;
    private boolean staticOrdered;
    private long screenedSite = -1;

    boolean produce(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible, int army) {
        int tick = context.tick();
        if (tick > OPENING_END || orderedHovers >= 2 || army < 2) return false;
        long seen = visible.stream().filter(AirCover::isRaider).limit(2).count();
        if (seen > 0) {
            desiredHovers = Math.max(desiredHovers, (int) seen);
            lastContact = tick;
        }
        if (orderedHovers >= desiredHovers || tick - lastContact >= 1800) return false;
        for (OrderableUnit factory : own) {
            if (factory.r() != UnitTypeEnum.landFactory || factory.buildProgress < 1f) continue;
            if (context.orders().tryProduceUnit(UnitTypeEnum.hoverTank, factory)) {
                orderedHovers++;
                System.out.printf("RWAI_HOVER_AA team=%d tick=%d visible_air=%d%n", context.team().teamId, tick, seen);
                return true;
            }
        }
        return false;
    }

    boolean placeTurret(AiContext context, List<OrderableUnit> own, List<BaseUnit> visible) {
        UnitType turret = AiUnits.antiAirTurret();
        if (staticOrdered || context.tick() > OPENING_END || turret == null || context.credits() < turret.c()) return false;
        Approach approach = approach(own, visible);
        if (approach == null || own.stream().anyMatch(unit -> unit.r() == turret
                && distance(unit.posX, unit.posY, approach.edge.x, approach.edge.y) <= 236f)) return false;
        List<OrderableUnit> builders = own.stream().filter(unit -> unit.r().l() && unit.canExecuteMovementCommands()
                && unit.getCurrentWaypoint() == null).toList();
        if (builders.isEmpty()) return false;

        for (int slot = 0; slot < 8; slot++) {
            double angle = approach.angle + Math.PI + slot * Math.PI / 4;
            PointF point = around(approach.site, 94f, angle);
            if (distance(point.x, point.y, approach.edge.x, approach.edge.y) > 227f
                    || !context.canPlaceBuilding(turret, point.x, point.y)
                    || inSurfaceFire(visible, point)) continue;
            for (OrderableUnit worker : builders) {
                float reach = Math.min(54f, worker.f(turret) * 0.8f);
                if (distance(worker.posX, worker.posY, point.x, point.y) > 400f
                        || !LandNavigation.reachesNear(context, worker, point, reach)) continue;
                if (context.orders().tryBuildBuilding(turret, point.x, point.y, worker)) {
                    staticOrdered = true;
                    System.out.printf("RWAI_SITE_AA team=%d tick=%d site=%d x=%.0f y=%.0f%n",
                            context.team().teamId, context.tick(), approach.site.objectId, point.x, point.y);
                    return true;
                }
            }
        }
        return false;
    }

    Screen screen(AiContext context, List<OrderableUnit> own, List<OrderableUnit> force, List<BaseUnit> visible) {
        if (context.tick() > OPENING_END || orderedHovers == 0 || force.size() < 3) return null;
        Approach approach = approach(own, visible);
        if (approach == null) return null;
        OrderableUnit guard = force.stream().filter(unit -> unit.r() == UnitTypeEnum.hoverTank
                        && CombatMatchup.canFight(unit, approach.raider))
                .min(Comparator.comparingDouble(unit -> distance(unit.posX, unit.posY, approach.edge.x, approach.edge.y)))
                .orElse(null);
        if (guard == null || distance(guard.posX, guard.posY, approach.site.posX, approach.site.posY) > 560f) return null;

        for (int slot = 0; slot < 8; slot++) {
            double angle = approach.angle + slot * Math.PI / 4;
            PointF point = around(approach.site, 88f, angle);
            if (distance(point.x, point.y, approach.edge.x, approach.edge.y) > guard.m() - 10f
                    || !context.canReach(guard, point.x, point.y)) continue;
            if (screenedSite != approach.site.objectId) {
                screenedSite = approach.site.objectId;
                System.out.printf("RWAI_HOVER_SCREEN team=%d tick=%d site=%d guard=%d x=%.0f y=%.0f%n",
                        context.team().teamId, context.tick(), screenedSite, guard.objectId, point.x, point.y);
            }
            return new Screen(guard, approach.raider, point);
        }
        return null;
    }

    private static Approach approach(List<OrderableUnit> own, List<BaseUnit> visible) {
        Approach best = null;
        float closest = WATCH_MARGIN;
        for (BaseUnit enemy : visible) {
            if (!isRaider(enemy)) continue;
            OrderableUnit aircraft = (OrderableUnit) enemy;
            for (OrderableUnit site : own) {
                if (site.buildProgress < 1f || !protectedSite(site) || !CombatMatchup.canFight(aircraft, site)) continue;
                float range = aircraft.getEngagementRange(site);
                float separation = distance(site.posX, site.posY, aircraft.posX, aircraft.posY);
                float gap = separation - range;
                if (gap >= closest) continue;
                closest = gap;
                double angle = Math.atan2(aircraft.posY - site.posY, aircraft.posX - site.posX);
                best = new Approach(site, aircraft, around(site, Math.min(range, separation), angle), angle);
            }
        }
        return best;
    }

    private static boolean isRaider(BaseUnit unit) {
        return unit instanceof OrderableUnit aircraft && aircraft.getMovementType() == UnitMovementType.AIR
                && aircraft.canAttack() && aircraft.canAttackSurfaceUnits();
    }

    private static boolean protectedSite(BaseUnit unit) {
        return unit.r() == UnitTypeEnum.commandCenter || unit.r() == UnitTypeEnum.extractor || unit.r().p();
    }

    private static boolean inSurfaceFire(List<BaseUnit> visible, PointF point) {
        return visible.stream().anyMatch(enemy -> enemy instanceof OrderableUnit armed && armed.canAttack()
                && armed.canAttackSurfaceUnits() && distance(point.x, point.y, armed.posX, armed.posY) < armed.m() + 32f);
    }

    private static PointF around(BaseUnit site, float radius, double angle) {
        return new PointF(site.posX + radius * (float) Math.cos(angle), site.posY + radius * (float) Math.sin(angle));
    }

    private static float distance(float x, float y, float otherX, float otherY) {
        return (float) Math.hypot(x - otherX, y - otherY);
    }
}
