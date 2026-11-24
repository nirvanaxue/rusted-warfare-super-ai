package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** A forward scout hands a known position to a finite, route-matched assault wave. */
final class MechAdvance {
    private record Sight(long id, PointF site, String type, boolean tower) {}
    private record Entry(PointF firing, PointF rally, PointF lookout, double cost) {}

    private final PointF home;
    private final PointF center;
    private final List<PointF> marks;
    private final LandNavigation paths = new LandNavigation();
    private final LinkedHashMap<Long, Sight> sightings = new LinkedHashMap<>();
    private final Map<PointF, Integer> surveyed = new LinkedHashMap<>();
    private Sight objective;
    private Entry entry;
    private PointF probeGoal;
    private PointF surveyRally;
    private int probeDeadline;
    private int reconsiderEntryAt;
    private long scoutId = -1;
    private List<Long> wave = List.of();
    private boolean released;
    private boolean reportedFire;
    private int nextSurveyMarkAt;

    MechAdvance(PointF home, PointF center, List<PointF> marks) {
        this.home = home;
        this.center = center;
        this.marks = marks;
    }

    /** Returns the approach point for the escorts, or null when the ordinary squad should act. */
    PointF update(AiContext context, List<OrderableUnit> ground, List<BaseUnit> visible) {
        observe(context, visible);
        List<OrderableUnit> miniguns = ground.stream().filter(MechAdvance::armored).filter(MechAdvance::fit).toList();
        if (miniguns.size() < 3 || MechPlaybook.dangerous(visible, home, 185f)) return null;
        List<OrderableUnit> probes = ground.stream().filter(MechAdvance::fit)
                .filter(u -> u.r() != AiUnits.mechFlame() && u.getMovementType() == miniguns.getFirst().getMovementType())
                .filter(u -> !wave.contains(u.objectId)).toList();
        OrderableUnit scout = chooseScout(probes);
        if (scout == null) {
            wave = List.of();
            scout = chooseScout(ground.stream().filter(MechAdvance::armored).filter(MechAdvance::fit).toList());
            if (scout == null) return null;
        }

        if (objective == null || !sightings.containsKey(objective.id)) {
            objective = chooseObjective(context, scout);
            entry = null;
            wave = List.of();
            released = false;
            reportedFire = false;
            if (objective != null) {
                message(context, "TARGET", "id=" + objective.id + " type=" + objective.type);
            }
        }
        OrderableUnit probe = scout;
        List<OrderableUnit> core = miniguns.stream().filter(u -> u != probe).toList();
        if (objective == null) return seek(context, ground, core, scout, visible);

        BaseUnit target = visible.stream().filter(v -> v.objectId == objective.id).findFirst().orElse(null);
        if (entry == null && context.tick() >= reconsiderEntryAt) {
            OrderableUnit front = core.stream().min(Comparator.comparingDouble(u -> distance(point(u), objective.site))).orElseThrow();
            entry = chooseEntry(context, front, scout, target, visible);
            reconsiderEntryAt = context.tick() + 560;
        }
        if (entry == null) return seek(context, ground, core, scout, visible);
        if (scout.currentHealth < .56f * scout.maxHealth || (armored(scout) && scout.shield < 130f)) {
            paths.march(context, List.of(scout), entry.rally, false);
            scoutId = -1;
        } else {
            paths.march(context, List.of(scout), entry.lookout, true);
        }

        List<OrderableUnit> eligible = core.stream().filter(u -> context.canReach(u, entry.firing.x, entry.firing.y)).toList();
        List<OrderableUnit> active = eligible.stream().filter(u -> wave.contains(u.objectId)).toList();
        if (active.size() < Math.min(2, eligible.size()) || wave.isEmpty()) {
            active = eligible.stream().sorted(Comparator.comparingDouble(u -> distance(point(u), entry.rally)))
                    .limit(6).toList();
            wave = active.stream().map(u -> u.objectId).toList();
            released = false;
        }
        if (active.isEmpty()) return entry.rally;
        int assembled = (int) active.stream().filter(u -> distance(point(u), entry.rally) <= 145f
                || distance(point(u), entry.firing) <= 125f).count();
        if (!released && target != null && assembled >= 2) {
            released = true;
            message(context, "RELEASE", "target=" + objective.id + " ready=" + assembled);
        }
        if (released && target != null) {
            List<OrderableUnit> approaching = new ArrayList<>();
            int firing = 0;
            for (OrderableUnit unit : active) {
                if (unit.canAttackUnitType(target) && unit.isWithinEngagementRange(target)) {
                    attack(context, unit, target);
                    firing++;
                } else if (distance(point(unit), entry.firing) < 50f && context.canReach(unit, entry.firing.x, entry.firing.y)) {
                    attack(context, unit, target);
                } else approaching.add(unit);
            }
            paths.march(context, approaching, entry.firing, true);
            if (firing >= 2 && !reportedFire) {
                reportedFire = true;
                message(context, "FOCUS", "target=" + objective.id + " firing=" + firing);
            }
            ground.stream().filter(u -> u.r() == AiUnits.mechFlame() && fit(u)
                    && distance(point(u), entry.firing) <= 300f
                    && LandNavigation.reachesNear(context, u, objective.site, 110f))
                    .limit(1).forEach(u -> attack(context, u, target));
        } else {
            station(context, active, entry.rally);
        }
        support(context, ground, active, scout, entry.rally, visible, released && target != null);
        return entry.rally;
    }

    private PointF seek(AiContext context, List<OrderableUnit> ground, List<OrderableUnit> core,
                        OrderableUnit scout, List<BaseUnit> visible) {
        if (probeGoal == null || paths.visible(context, probeGoal) || context.tick() >= probeDeadline
                || !context.canReach(scout, probeGoal.x, probeGoal.y)
                || MechPlaybook.dangerous(visible, probeGoal, 95f)) {
            if (probeGoal != null) surveyed.put(probeGoal, context.tick());
            probeGoal = marks.stream().filter(p -> !paths.visible(context, p))
                    .filter(p -> context.tick() - surveyed.getOrDefault(p, -4000) > 2200
                            && distance(p, point(scout)) >= 180f && depth(p) >= depth(center) * .66
                            && context.canReach(scout, p.x, p.y) && !MechPlaybook.dangerous(visible, p, 100f))
                    .min(Comparator.comparingDouble(p -> distance(p, point(scout)) - .64 * depth(p))).orElse(null);
            if (probeGoal == null) return surveyRally;
            probeDeadline = context.tick() + Math.max(2100, Math.round(2.5f * distance(probeGoal, point(scout))));
            OrderableUnit front = core.stream().min(Comparator.comparingDouble(u -> distance(point(u), probeGoal))).orElseThrow();
            PointF planned = paths.approach(front, probeGoal, 11, context.tick());
            if (planned != null) surveyRally = planned;
            message(context, "PROBE", "scout=" + scout.objectId + " x=" + Math.round(probeGoal.x) + " y=" + Math.round(probeGoal.y));
        }
        paths.march(context, List.of(scout), probeGoal, true);
        if (surveyRally == null) return null;
        List<OrderableUnit> leading = core.stream().sorted(Comparator.comparingDouble(u -> distance(point(u), surveyRally)))
                .limit(6).toList();
        station(context, leading, surveyRally);
        support(context, ground, leading, scout, surveyRally, visible, false);
        return surveyRally;
    }

    private Entry chooseEntry(AiContext context, OrderableUnit lead, OrderableUnit scout, BaseUnit target,
                              List<BaseUnit> visible) {
        PointF site = objective.site;
        float reach = target == null ? lead.m() : lead.getEngagementRange(target);
        double from = Math.atan2(lead.posY - site.y, lead.posX - site.x);
        AiMapGraph graph = AiMapGraph.of(lead.getMovementType());
        var terrain = graph == null ? null : graph.distanceFieldFrom(lead.posX, lead.posY);
        Entry best = null;
        for (int slot = 0; slot < 12; slot++) {
            double bearing = from + ((slot + 1) / 2) * (slot % 2 == 0 ? 1 : -1) * Math.PI / 6;
            PointF firing = offset(site, reach - 17f, bearing);
            if (!context.canReach(lead, firing.x, firing.y)) continue;
            PointF rendezvous = paths.approach(lead, firing, 8, context.tick());
            if (rendezvous == null) continue;
            PointF lookout = offset(site, reach + 20f, bearing);
            lookout = MechPlaybook.reachableNear(context, scout, lookout, visible, 55f);
            if (lookout == null) continue;
            int steps = terrain == null ? -1 : terrain.distanceAtWorld(firing.x, firing.y);
            long exposed = visible.stream().filter(enemy -> enemy instanceof OrderableUnit armed && enemy.canAttack()
                    && armed.canAttackSurfaceUnits() && distance(point(enemy), firing) < armed.getEngagementRange(lead) + 12f).count();
            double cost = (steps >= 0 ? steps * 20.0 : distance(point(lead), firing) * 1.4)
                    + 230 * exposed + (MechPlaybook.dangerous(visible, lookout, 20f) ? 200 : 0);
            if (best == null || cost < best.cost) best = new Entry(firing, rendezvous, lookout, cost);
        }
        return best;
    }

    private void support(AiContext context, List<OrderableUnit> ground, List<OrderableUnit> leading,
                         OrderableUnit scout, PointF rally, List<BaseUnit> visible, boolean hasTarget) {
        double away = Math.atan2(home.y - rally.y, home.x - rally.x);
        PointF rear = offset(rally, 155f, away);
        List<OrderableUnit> reserve = ground.stream().filter(u -> u != scout && !leading.contains(u)
                        && (u.r() != AiUnits.mechFlame() || !hasTarget))
                .sorted(Comparator.comparingDouble(u -> distance(point(u), rear))).limit(14).toList();
        Map<UnitMovementType, List<OrderableUnit>> byMovement = reserve.stream()
                .collect(Collectors.groupingBy(OrderableUnit::getMovementType, LinkedHashMap::new, Collectors.toList()));
        for (List<OrderableUnit> group : byMovement.values()) {
            PointF access = MechPlaybook.reachableNear(context, group.getFirst(), rear, visible, 155f);
            if (access != null) paths.march(context, group, access, true);
        }
    }

    private void station(AiContext context, List<OrderableUnit> group, PointF rally) {
        paths.march(context, group, rally, true);
        OrderableUnit[] stale = group.stream().filter(u -> distance(point(u), rally) < 36f && u.attackTarget == null)
                .filter(u -> u.getCurrentWaypoint() != null
                        && distance(new PointF(u.getCurrentWaypoint().getTargetX(), u.getCurrentWaypoint().getTargetY()), rally) > 60f)
                .toArray(OrderableUnit[]::new);
        if (stale.length > 0) context.orders().stop(stale);
    }

    private void observe(AiContext context, List<BaseUnit> visible) {
        Set<Long> known = visible.stream().filter(enemy -> enemy.r().isBuildingUnit()).map(u -> u.objectId)
                .collect(Collectors.toSet());
        sightings.entrySet().removeIf(s -> !known.contains(s.getKey()) && paths.visible(context, s.getValue().site));
        for (BaseUnit enemy : visible) {
            if (!enemy.r().isBuildingUnit()) continue;
            boolean tower = enemy.r() != UnitTypeEnum.commandCenter && enemy instanceof OrderableUnit u
                    && u.canAttack() && u.canAttackSurfaceUnits();
            sightings.putLast(enemy.objectId, new Sight(enemy.objectId, point(enemy), enemy.r().v(), tower));
        }
        while (sightings.size() > 64) sightings.pollFirstEntry();
        if (context.tick() >= nextSurveyMarkAt) {
            nextSurveyMarkAt = context.tick() + 160;
            paths.observe(context, marks);
            for (PointF mark : marks) if (paths.visible(context, mark)) surveyed.put(mark, context.tick());
        }
    }

    private Sight chooseObjective(AiContext context, OrderableUnit scout) {
        return sightings.values().stream()
                .filter(s -> LandNavigation.reachesNear(context, scout, s.site, 160f))
                .min(Comparator.comparingDouble(s -> distance(point(scout), s.site) - (s.tower ? 90 : 0)))
                .orElse(null);
    }

    private OrderableUnit chooseScout(List<OrderableUnit> available) {
        OrderableUnit existing = available.stream().filter(u -> u.objectId == scoutId).findFirst().orElse(null);
        if (existing != null) return existing;
        OrderableUnit scout = available.stream().filter(u -> u.shield >= 180f || !armored(u))
                .max(Comparator.comparingDouble(u -> depth(point(u)) + 120 * u.getMoveSpeed())).orElse(null);
        if (scout != null) {
            scoutId = scout.objectId;
            probeGoal = null;
        }
        return scout;
    }

    private double depth(PointF p) {
        double dx = center.x - home.x;
        double dy = center.y - home.y;
        return ((p.x - home.x) * dx + (p.y - home.y) * dy) / Math.max(1, Math.hypot(dx, dy));
    }

    private static boolean armored(OrderableUnit unit) { return unit.r() == AiUnits.mechMinigun(); }
    private static boolean fit(OrderableUnit unit) { return unit.currentHealth >= .63f * unit.maxHealth; }

    private static PointF offset(PointF p, float r, double bearing) {
        return new PointF(p.x + r * (float) Math.cos(bearing), p.y + r * (float) Math.sin(bearing));
    }

    private static void attack(AiContext context, OrderableUnit unit, BaseUnit target) {
        var order = unit.getCurrentWaypoint();
        if (order == null || order.getCommandType() != UnitCommandType.attack || order.getTargetUnit() != target) {
            context.orders().attack(target, unit);
        }
    }

    private static void message(AiContext context, String kind, String detail) {
        System.out.printf("RWAI_MECH_ADVANCE_%s team=%d tick=%d %s%n", kind, context.team().teamId, context.tick(), detail);
    }
}
