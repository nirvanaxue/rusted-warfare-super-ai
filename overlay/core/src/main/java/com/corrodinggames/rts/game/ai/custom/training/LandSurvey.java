package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;

/** Re-establishes sight without sending the whole land army to the search point. */
final class LandSurvey {
    private static final int MAX_REMEMBERED_SITES = 128;
    private static final int COHORT_SIZE = 6;

    private final LandNavigation navigation = new LandNavigation();
    private final LinkedHashMap<Long, PointF> remembered = new LinkedHashMap<>();
    private final Set<Long> headquarters = new HashSet<>();
    private final boolean revisitSites;
    private final boolean cleanupOnly;
    private boolean hasSeenBuilding;
    private boolean headquartersCleared;
    private PointF lastSearch;

    LandSurvey(boolean revisitSites, boolean cleanupOnly) {
        this.revisitSites = revisitSites;
        this.cleanupOnly = cleanupOnly;
    }

    void observe(AiContext context, List<BaseUnit> visible) {
        if (!revisitSites) {
            hasSeenBuilding |= visible.stream().anyMatch(enemy -> enemy.r().isBuildingUnit());
            return;
        }
        Set<Long> seen = new HashSet<>();
        for (BaseUnit enemy : visible) {
            if (!enemy.r().isBuildingUnit()) continue;
            hasSeenBuilding = true;
            seen.add(enemy.objectId);
            remembered.putLast(enemy.objectId, new PointF(enemy.posX, enemy.posY));
            if (cleanupOnly && enemy.r() == UnitTypeEnum.commandCenter) headquarters.add(enemy.objectId);
        }
        remembered.entrySet().removeIf(site -> {
            if (seen.contains(site.getKey()) || !navigation.visible(context, site.getValue())) return false;
            if (headquarters.remove(site.getKey()) && !headquartersCleared) {
                headquartersCleared = true;
                System.out.printf("RWAI_SURVEY_CLEANUP team=%d tick=%d%n", context.team().teamId, context.tick());
            }
            return true;
        });
        while (remembered.size() > MAX_REMEMBERED_SITES) headquarters.remove(remembered.pollFirstEntry().getKey());
    }

    /** Returns -1 when the regular squad policy should select the orders. */
    int search(AiContext context, PointF home, List<PointF> marks, List<OrderableUnit> army, int attackSize) {
        if (!hasSeenBuilding || cleanupOnly && !headquartersCleared) return -1;
        List<OrderableUnit> ground = army.stream().filter(LandSurvey::isGround).toList();
        if (ground.size() < attackSize) return -1;
        List<OrderableUnit> healthy = ground.stream().filter(unit -> unit.currentHealth >= unit.maxHealth * 0.60f).toList();
        if (healthy.size() < 3) return -1;

        OrderableUnit lead = healthy.stream().max(Comparator.comparingDouble(unit -> range(unit, home))).orElseThrow();
        PointF front = new PointF(lead.posX, lead.posY);
        PointF known = remembered.values().stream().filter(point -> !navigation.visible(context, point))
                .filter(point -> context.canReach(lead, point.x, point.y))
                .min(Comparator.comparingDouble(point -> range(lead, point))).orElse(null);
        List<OrderableUnit> scouts = healthy.stream().filter(unit -> range(unit, front) <= 315f)
                .filter(unit -> known == null || context.canReach(unit, known.x, known.y)).toList();
        navigation.observe(context, marks);
        OrderableUnit scout = navigation.scout(context, scouts, marks, known);
        if (scout == null) return -1;
        PointF goal = navigation.scoutGoal();
        int orders = navigation.march(context, List.of(scout), goal, false);

        Map<UnitMovementType, List<OrderableUnit>> groups = new EnumMap<>(UnitMovementType.class);
        ground.stream().filter(unit -> unit != scout).sorted(Comparator.comparingDouble(unit -> range(unit, goal)))
                .forEach(unit -> groups.computeIfAbsent(unit.getMovementType(), type -> new ArrayList<>()).add(unit));
        for (List<OrderableUnit> group : groups.values()) {
            for (int start = 0; start < group.size(); start += COHORT_SIZE) {
                List<OrderableUnit> cohort = group.subList(start, Math.min(group.size(), start + COHORT_SIZE));
                int depth = Math.min(30, 10 + 3 * (start / COHORT_SIZE));
                orders += stage(context, cohort, goal, depth);
            }
        }
        if (lastSearch == null || Math.hypot(lastSearch.x - goal.x, lastSearch.y - goal.y) > 60f) {
            System.out.printf("RWAI_SURVEY team=%d tick=%d probe=%d kind=%s x=%.0f y=%.0f ground=%d%n",
                    context.team().teamId, context.tick(), scout.objectId, goal == known ? "site" : "sector",
                    goal.x, goal.y, ground.size());
            lastSearch = goal;
        }
        return orders;
    }

    private int stage(AiContext context, List<OrderableUnit> cohort, PointF goal, int depth) {
        PointF rendezvous = navigation.approach(cohort.getFirst(), goal, depth, context.tick());
        if (rendezvous == null) return 0;
        int orders = navigation.march(context, cohort, rendezvous, true);
        OrderableUnit[] outdated = cohort.stream().filter(unit -> range(unit, rendezvous) < 36f && unit.attackTarget == null)
                .filter(unit -> {
                    var order = unit.getCurrentWaypoint();
                    return order != null && (order.getCommandType() == UnitCommandType.move
                            || order.getCommandType() == UnitCommandType.attackMove)
                            && Math.hypot(order.getTargetX() - rendezvous.x, order.getTargetY() - rendezvous.y) > 55f;
                }).toArray(OrderableUnit[]::new);
        if (outdated.length == 0) return orders;
        context.orders().stop(outdated);
        return orders + 1;
    }

    private static boolean isGround(OrderableUnit unit) {
        UnitMovementType type = unit.getMovementType();
        return unit.canAttackSurfaceUnits() && type != UnitMovementType.AIR && type != UnitMovementType.WATER
                && type != UnitMovementType.NONE;
    }

    private static float range(OrderableUnit unit, PointF point) {
        return (float) Math.hypot(unit.posX - point.x, unit.posY - point.y);
    }
}
