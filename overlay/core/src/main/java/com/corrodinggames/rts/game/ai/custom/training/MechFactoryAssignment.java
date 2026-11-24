package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.List;

/** Keeps a recently qualified construction request while an engineer finishes other work. */
final class MechFactoryAssignment {
    private static final int OPENING_END = 24000;
    private static final int REQUEST_LIFETIME = 2100;
    private final boolean mayRequestWorker;
    private int expires;
    private boolean requestedWorker;

    MechFactoryAssignment(boolean mayRequestWorker) {
        this.mayRequestWorker = mayRequestWorker;
    }

    void remember(int tick) {
        expires = Math.min(tick + REQUEST_LIFETIME, OPENING_END);
    }

    boolean waiting(int tick) {
        return tick < expires;
    }

    static boolean hasPending(List<OrderableUnit> own, UnitType factory) {
        return own.stream().anyMatch(worker -> building(worker, factory));
    }

    static boolean hasSafePending(AiContext context, List<OrderableUnit> own,
                                  List<BaseUnit> visible, UnitType factory, boolean checkConstructionCenter) {
        for (OrderableUnit worker : own) {
            if (!building(worker, factory) || worker.currentHealth < 0.65f * worker.maxHealth) continue;
            var order = worker.getCurrentWaypoint();
            float x = order.getTargetX();
            float y = order.getTargetY();
            if (checkConstructionCenter) {
                PointF center = constructionPoint(factory, x, y);
                x = center.x;
                y = center.y;
            }
            if (!context.canReach(worker, x, y) || !context.canPlaceBuilding(factory, x, y)) continue;
            boolean threatened = false;
            for (BaseUnit enemy : visible) {
                if (enemy instanceof OrderableUnit armed && CombatMatchup.canFight(armed, worker)
                        && Math.min(distance(armed.posX, armed.posY, x, y),
                            distance(armed.posX, armed.posY, worker.posX, worker.posY)) < armed.getEngagementRange(worker) + 60f) {
                    threatened = true;
                    break;
                }
            }
            if (!threatened) return true;
        }
        return false;
    }

    static PointF constructionPoint(UnitType factory, float x, float y) {
        var model = BaseUnit.findTurretPosition(factory);
        if (model == null) return new PointF(x, y);
        var map = GameEngine.getInstance().tileMap;
        float offsetX = model.getTileOffsetX();
        float offsetY = model.getTileOffsetY();
        // Match the coordinates that updateBuildCommand passes to the native placement check.
        int tileX = (int) ((x - offsetX + 1f) * map.tileScaleX);
        int tileY = (int) ((y - offsetY + 1f) * map.tileScaleY);
        return new PointF(tileX * map.tileWorldSizeX + offsetX, tileY * map.tileWorldSizeY + offsetY);
    }

    boolean placeFromOutside(AiContext context, PointF home, UnitType factory,
                             List<OrderableUnit> own, List<BaseUnit> visible, MechOpeningAudit audit) {
        for (OrderableUnit worker : own) {
            if (!worker.r().l() || !worker.canExecuteMovementCommands() || worker.getCurrentWaypoint() != null
                    || worker.findActionForUnitType(factory, true) == null) continue;
            float range = distance(worker.posX, worker.posY, home.x, home.y);
            if (range <= 510f || range > 820f) continue;
            double bearing = Math.atan2(worker.posY - home.y, worker.posX - home.x);
            for (float ring : new float[] {250f, 375f}) {
                for (int slot = 0; slot < 8; slot++) {
                    double angle = bearing + slot * Math.PI / 4;
                    float x = home.x + ring * (float) Math.cos(angle);
                    float y = home.y + ring * (float) Math.sin(angle);
                    if (distance(worker.posX, worker.posY, x, y) > 540f || !context.canReach(worker, x, y)) continue;
                    if (visible.stream().anyMatch(enemy -> enemy instanceof OrderableUnit armed
                            && CombatMatchup.canFight(armed, worker)
                            && distance(armed.posX, armed.posY, x, y) < armed.getEngagementRange(worker) + 90f)) continue;
                    boolean placed = context.orders().tryBuildBuilding(factory, x, y, worker);
                    if (audit != null) audit.slot(placed || context.canPlaceBuilding(factory, x, y));
                    if (!placed) continue;
                    System.out.printf("RWAI_MECH_REMOTE_ORDER team=%d tick=%d worker=%d%n",
                            context.team().teamId, context.tick(), worker.objectId);
                    return true;
                }
            }
        }
        return false;
    }

    boolean requestWorker(AiContext context, PointF home, List<OrderableUnit> own) {
        if (!mayRequestWorker || requestedWorker || context.tick() > 21000) return false;
        var workers = own.stream().filter(unit -> unit.r().l() && unit.canExecuteMovementCommands()).limit(2).toList();
        if (workers.size() >= 2 || workers.stream().anyMatch(unit -> unit.getCurrentWaypoint() == null
                && distance(unit.posX, unit.posY, home.x, home.y) <= 510f)) return false;
        for (OrderableUnit command : own) {
            if (command.r() != UnitTypeEnum.commandCenter
                    || !context.orders().tryProduceUnit(UnitTypeEnum.builder, command)) continue;
            requestedWorker = true;
            System.out.printf("RWAI_MECH_EXTRA_WORKER team=%d tick=%d%n", context.team().teamId, context.tick());
            return true;
        }
        return false;
    }

    private static boolean building(OrderableUnit worker, UnitType factory) {
        var order = worker.getCurrentWaypoint();
        return order != null && order.getCommandType() == UnitCommandType.build && order.getBuildUnitType() == factory;
    }

    private static float distance(float x, float y, float otherX, float otherY) {
        return (float) Math.hypot(x - otherX, y - otherY);
    }
}
