package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.Point;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Static terrain routes, own-unit progress and acting-team fog. The engine runs the local paths. */
final class LandNavigation {
    private record Route(PointF origin, AiMapGraph.DistanceField field, int tick) {}
    private record Motion(float x, float y, float goalX, float goalY, int tick) {}

    private final Map<UnitMovementType, Route> routes = new HashMap<>();
    private final Map<Long, Motion> motions = new HashMap<>();
    private final Map<Integer, Integer> surveyedAt = new HashMap<>();
    private long scoutId = -1;
    private PointF scoutGoal;
    private int scoutGoalTick;
    private PointF blockedGoal;
    private int blockedUntil;
    private int lastSurvey;
    private int detours;

    boolean visible(AiContext context, PointF point) {
        return GameEngine.getInstance().tileMap.isWorldPointVisibleForTeam(point.x, point.y, context.team());
    }

    void observe(AiContext context, List<PointF> marks) {
        int tick = context.tick();
        if (tick - lastSurvey < 120) return;
        lastSurvey = tick;
        for (int i = 0; i < marks.size(); i++) {
            if (visible(context, marks.get(i))) surveyedAt.put(i, tick);
        }
        motions.values().removeIf(motion -> tick - motion.tick() > 1800);
    }

    PointF approach(OrderableUnit unit, PointF objective, int tilesFromObjective, int tick) {
        AiMapGraph.DistanceField route = field(unit.getMovementType(), objective, tick);
        if (route == null) return null;
        List<Point> path = route.pathTo(AiMapGraph.worldToTileX(unit.posX), AiMapGraph.worldToTileY(unit.posY));
        if (path.isEmpty()) return null;
        Point step = path.get(Math.min(path.size() - 1, tilesFromObjective));
        return new PointF(AiMapGraph.tileCenterX(step.worldX), AiMapGraph.tileCenterY(step.worldY));
    }

    List<PointF> sampledRoute(OrderableUnit unit, PointF objective, int tick) {
        AiMapGraph.DistanceField route = field(unit.getMovementType(), objective, tick);
        if (route == null) return List.of();
        List<Point> path = route.pathTo(AiMapGraph.worldToTileX(unit.posX), AiMapGraph.worldToTileY(unit.posY));
        List<PointF> samples = new ArrayList<>();
        for (int i = 0; i < path.size(); i += 3) {
            Point tile = path.get(i);
            samples.add(new PointF(AiMapGraph.tileCenterX(tile.worldX), AiMapGraph.tileCenterY(tile.worldY)));
        }
        return samples;
    }

    private AiMapGraph.DistanceField field(UnitMovementType type, PointF origin, int tick) {
        if (type == UnitMovementType.AIR || type == UnitMovementType.NONE) return null;
        AiMapGraph graph = AiMapGraph.of(type);
        if (graph == null) return null;
        Route old = routes.get(type);
        if (old != null && (range(old.origin.x, old.origin.y, origin.x, origin.y) < 21f
                || tick - old.tick < 180 && range(old.origin.x, old.origin.y, origin.x, origin.y) < 95f)) {
            return old.field;
        }
        int x = AiMapGraph.worldToTileX(origin.x);
        int y = AiMapGraph.worldToTileY(origin.y);
        if (!graph.passable(x, y)) return null;
        AiMapGraph.DistanceField result = graph.distanceFieldFrom(x, y);
        routes.put(type, new Route(origin, result, tick));
        return result;
    }

    OrderableUnit scout(AiContext context, List<OrderableUnit> escort, List<PointF> marks, PointF known) {
        OrderableUnit unit = escort.stream().filter(s -> s.objectId == scoutId && s.currentHealth > s.maxHealth * 0.55f)
                .findFirst().orElse(null);
        if (unit == null) {
            unit = escort.stream().filter(s -> s.currentHealth > s.maxHealth * 0.65f)
                    .max(Comparator.comparingDouble(OrderableUnit::getMoveSpeed)).orElse(null);
            if (unit == null) return null;
            scoutId = unit.objectId;
            scoutGoal = null;
        }
        if (scoutGoal != null) {
            if (visible(context, scoutGoal)) {
                scoutGoal = null;
            } else if (context.tick() - scoutGoalTick > 1100 || stuck(unit, scoutGoal, context.tick())) {
                blockedGoal = scoutGoal;
                blockedUntil = context.tick() + 1300;
                scoutGoal = null;
            }
        }
        if (scoutGoal == null) {
            scoutGoal = surveyGoal(context, unit, marks, known);
            scoutGoalTick = context.tick();
        }
        return scoutGoal != null ? unit : null;
    }

    PointF scoutGoal() {
        return scoutGoal;
    }

    private PointF surveyGoal(AiContext context, OrderableUnit unit, List<PointF> marks, PointF known) {
        int tick = context.tick();
        if (known != null && !blocked(known, tick) && !visible(context, known) && context.canReach(unit, known.x, known.y)
                && range(unit.posX, unit.posY, known.x, known.y) > 190f) return known;
        AiMapGraph.DistanceField route = field(unit.getMovementType(), new PointF(unit.posX, unit.posY), tick);
        PointF best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < marks.size(); i++) {
            PointF mark = marks.get(i);
            if (visible(context, mark) || blocked(mark, tick) || !context.canReach(unit, mark.x, mark.y)) continue;
            float direct = range(unit.posX, unit.posY, mark.x, mark.y);
            if (direct < 180f) continue;
            int steps = route == null ? -1 : route.distanceAtWorld(mark.x, mark.y);
            double age = Math.min(3000, tick - surveyedAt.getOrDefault(i, tick - 3000));
            double score = (steps >= 0 ? steps * 19.0 : direct * 1.7) - age * 0.16;
            if (score < bestScore) {
                bestScore = score;
                best = mark;
            }
        }
        return best;
    }

    private boolean blocked(PointF point, int tick) {
        return blockedGoal != null && tick < blockedUntil && range(point.x, point.y, blockedGoal.x, blockedGoal.y) < 80f;
    }

    int march(AiContext context, List<OrderableUnit> units, PointF goal, boolean attackMove) {
        var pending = new LinkedHashMap<UnitMovementType, List<OrderableUnit>>();
        int commands = 0;
        UnitCommandType type = attackMove ? UnitCommandType.attackMove : UnitCommandType.move;
        for (OrderableUnit unit : units) {
            if (!context.canReach(unit, goal.x, goal.y)) continue;
            float distance = range(unit.posX, unit.posY, goal.x, goal.y);
            if (distance < 36f) continue;
            var order = unit.getCurrentWaypoint();
            boolean alreadyMoving = order != null && order.getCommandType() == type
                    && range(order.getTargetX(), order.getTargetY(), goal.x, goal.y) < 50f;
            if (alreadyMoving) {
                if (stuck(unit, goal, context.tick()) && detour(context, unit, goal, attackMove)) commands++;
                continue;
            }
            if (order != null && order.getCommandType() == type
                    && range(order.getTargetX(), order.getTargetY(), unit.posX, unit.posY) < 120f
                    && motions.get(unit.objectId) == null) continue;
            motions.put(unit.objectId, new Motion(unit.posX, unit.posY, goal.x, goal.y, context.tick()));
            pending.computeIfAbsent(unit.getMovementType(), ignored -> new ArrayList<>()).add(unit);
        }
        for (List<OrderableUnit> group : pending.values()) {
            for (int start = 0; start < group.size(); start += 6) {
                var batch = group.subList(start, Math.min(group.size(), start + 6)).toArray(OrderableUnit[]::new);
                if (attackMove) context.orders().attackMove(goal.x, goal.y, batch);
                else context.orders().move(goal.x, goal.y, batch);
                commands++;
            }
        }
        return commands;
    }

    private boolean stuck(OrderableUnit unit, PointF goal, int tick) {
        Motion old = motions.get(unit.objectId);
        if (old == null || range(old.goalX, old.goalY, goal.x, goal.y) > 50f
                || range(old.x, old.y, unit.posX, unit.posY) > 32f) {
            motions.put(unit.objectId, new Motion(unit.posX, unit.posY, goal.x, goal.y, tick));
            return false;
        }
        return tick - old.tick >= 480 && range(unit.posX, unit.posY, goal.x, goal.y) > 120f;
    }

    private boolean detour(AiContext context, OrderableUnit unit, PointF goal, boolean attackMove) {
        if (unit.attackTarget != null && unit.attackTarget.d(context.team()) && !unit.attackTarget.isDead
                && range(unit.posX, unit.posY, unit.attackTarget.posX, unit.attackTarget.posY) < unit.m() + 20f) {
            return false;
        }
        double angle = Math.atan2(goal.y - unit.posY, goal.x - unit.posX);
        for (int slot = 0; slot < 8; slot++) {
            double offset = (slot / 2 + 1) * Math.PI / 4 * (slot % 2 == unit.objectId % 2 ? 1 : -1);
            float x = unit.posX + 82f * (float) Math.cos(angle + offset);
            float y = unit.posY + 82f * (float) Math.sin(angle + offset);
            if (!context.canReach(unit, x, y)) continue;
            if (attackMove) context.orders().attackMove(x, y, unit);
            else context.orders().move(x, y, unit);
            motions.remove(unit.objectId);
            detours++;
            return true;
        }
        return false;
    }

    int detours() {
        return detours;
    }

    static boolean reachesNear(AiContext context, OrderableUnit unit, PointF point, float radius) {
        return context.canReach(unit, point.x, point.y)
                || context.canReach(unit, point.x + radius, point.y)
                || context.canReach(unit, point.x - radius, point.y)
                || context.canReach(unit, point.x, point.y + radius)
                || context.canReach(unit, point.x, point.y - radius);
    }

    private static float range(float x1, float y1, float x2, float y2) {
        return (float) Math.hypot(x1 - x2, y1 - y2);
    }
}
