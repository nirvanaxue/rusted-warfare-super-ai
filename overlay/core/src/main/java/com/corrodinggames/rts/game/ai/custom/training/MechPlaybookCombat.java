package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import io.github.rwx.geometry.PointF;

import java.util.Comparator;
import java.util.List;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** Local fights, mine defense and regrouping to attack observed infrastructure. */
final class MechPlaybookCombat {
    private final PointF home;
    private final LandNavigation routes;
    private final MechAdvance advance;
    private long lastTarget = -1;
    private long lastGuardedMine = -1;
    private PointF scoutingFront;

    MechPlaybookCombat(PointF home, LandNavigation routes, MechAdvance advance) {
        this.home = home;
        this.routes = routes;
        this.advance = advance;
    }

    void control(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible,
                 List<OrderableUnit> mines, PointF claim, List<PointF> forward, PointF center) {
        List<OrderableUnit> ground = army.stream().filter(MechPlaybookCombat::surface).toList();
        if (advance != null) {
            PointF station = advance.update(context, ground, visible);
            if (station != null) {
                escortAir(context, army, visible, station);
                return;
            }
        }
        List<BaseUnit> nearHome = visible.stream().filter(enemy -> distance(point(enemy), home) < 420f).toList();
        OrderableUnit lead = ground.stream().filter(unit -> unit.currentHealth >= unit.maxHealth * .53f)
                .max(Comparator.comparingDouble(unit -> (unit.r() == AiUnits.mechMinigun() ? 700 : 0)
                        + distance(point(unit), home))).orElse(null);
        if (lead == null) {
            routes.march(context, ground, home, true);
            escortAir(context, army, visible, home);
            return;
        }

        boolean push = nearHome.isEmpty() && (lead.r() == AiUnits.mechMinigun() || ground.size() >= 4);
        BaseUnit objective = selectObjective(context, lead, push ? visible : nearHome);
        PointF rally = claim != null && ground.size() >= 2 ? claim
                : searchPoint(context, lead, visible, forward, center, mines);
        OrderableUnit guard = null;
        if (push && ground.size() >= 2 && objective != null) {
            OrderableUnit contested = mines.stream().filter(site -> distance(point(site), home) > 420f
                    && MechPlaybook.dangerous(visible, point(site), 260f)
                    && distance(point(site), point(objective)) > 215f)
                    .min(Comparator.comparingDouble(mine -> distance(point(mine), home))).orElse(null);
            if (contested != null) {
                PointF site = point(contested);
                guard = ground.stream().filter(unit -> unit != lead && distance(point(unit), site) < 445f
                        && context.canReach(unit, site.x, site.y))
                        .min(Comparator.comparingDouble(unit -> distance(point(unit), site))).orElse(null);
                if (guard != null) {
                    direct(context, guard, visible, null, site);
                    if (lastGuardedMine != contested.objectId) {
                        lastGuardedMine = contested.objectId;
                        event(context, "GUARD", contested.objectId);
                    }
                }
            }
        }
        if (objective != null && lastTarget != objective.objectId) {
            lastTarget = objective.objectId;
            System.out.printf("RWAI_PLAYER_MECH_OBJECTIVE team=%d tick=%d type=%s id=%d ground=%d%n",
                    context.team().teamId, context.tick(), objective.r().v(), objective.objectId, ground.size());
        }
        for (OrderableUnit unit : ground) {
            if (unit != guard) direct(context, unit, visible, objective, push ? rally : home);
        }
        escortAir(context, army, visible, point(lead));
    }

    private PointF searchPoint(AiContext context, OrderableUnit lead, List<BaseUnit> visible,
                               List<PointF> forward, PointF center, List<OrderableUnit> mines) {
        if (scoutingFront != null && distance(point(lead), scoutingFront) > 150f
                && !MechPlaybook.dangerous(visible, scoutingFront, 55f)
                && context.canReach(lead, scoutingFront.x, scoutingFront.y)) return scoutingFront;
        scoutingFront = forward.stream().filter(site -> !routes.visible(context, site) && distance(site, home) > 400f)
                .map(site -> routes.approach(lead, site, 4, context.tick()))
                .filter(site -> site != null && !MechPlaybook.dangerous(visible, site, 80f)
                        && distance(site, point(lead)) > 150f && context.canReach(lead, site.x, site.y))
                .min(Comparator.comparingDouble(site -> distance(site, center) + .26 * distance(site, point(lead))))
                .orElse(null);
        if (scoutingFront != null) return scoutingFront;
        return mines.stream().map(MechPlaybook::point).min(Comparator.comparingDouble(site -> distance(site, center))).orElse(home);
    }

    private void direct(AiContext context, OrderableUnit unit, List<BaseUnit> visible, BaseUnit objective, PointF hold) {
        BaseUnit immediate = visible.stream().filter(enemy -> !enemy.r().isBuildingUnit() && enemy.canAttack()
                && unit.isWithinEngagementRange(enemy) && CombatMatchup.canFight(unit, enemy))
                .max(Comparator.comparingDouble(enemy -> CombatMatchup.targetPriority(unit, enemy, unit))).orElse(null);
        if (immediate instanceof OrderableUnit threat && unit.r() == AiUnits.mechMinigun()
                && threat.canAttackSurfaceUnits() && threat.isWithinEngagementRange(unit)
                && unit.getEngagementRange(threat) >= threat.getEngagementRange(unit) + 20f
                && (unit.currentHealth < unit.maxHealth * .85f || unit.shield < 200f)
                && openDistance(context, unit, threat, visible)) return;
        if (immediate != null) {
            attack(context, unit, immediate);
            return;
        }
        if (objective != null && CombatMatchup.canFight(unit, objective)
                && LandNavigation.reachesNear(context, unit, point(objective), 70f)) {
            if (distance(point(unit), point(objective)) < unit.getEngagementRange(objective) + 130f) {
                attack(context, unit, objective);
            } else {
                PointF entry = routes.approach(unit, point(objective), 6, context.tick());
                if (entry != null) routes.march(context, List.of(unit), entry, true);
                else attack(context, unit, objective);
            }
            return;
        }
        if (distance(point(unit), hold) > 145f && !MechPlaybook.dangerous(visible, hold, 30f)) {
            routes.march(context, List.of(unit), hold, true);
        }
    }

    private BaseUnit selectObjective(AiContext context, OrderableUnit lead, List<BaseUnit> visible) {
        return visible.stream().filter(enemy -> CombatMatchup.canFight(lead, enemy)
                        && LandNavigation.reachesNear(context, lead, point(enemy), 70f))
                .filter(enemy -> enemy.r().isBuildingUnit() || distance(point(lead), point(enemy)) < 410f)
                .min(Comparator.comparingDouble(enemy -> {
                    float travel = distance(point(lead), point(enemy));
                    int strategic = enemy.r().p() || enemy.r() == UnitTypeEnum.landFactory
                            || enemy.r() == AiUnits.mechFactory() || enemy.r() == AiUnits.mechFactoryT2()
                            || enemy.r() == UnitTypeEnum.commandCenter ? 200 : 0;
                    return travel + enemy.currentHealth * .05 - strategic - (enemy.objectId == lastTarget ? 40 : 0);
                })).orElse(null);
    }

    private boolean openDistance(AiContext context, OrderableUnit unit, OrderableUnit threat, List<BaseUnit> visible) {
        double away = Math.atan2(unit.posY - threat.posY, unit.posX - threat.posX);
        for (int slot = -1; slot <= 1; slot++) {
            double bearing = away + slot * .55;
            PointF offset = new PointF(unit.posX + 75f * (float) Math.cos(bearing),
                    unit.posY + 75f * (float) Math.sin(bearing));
            if (!context.canReach(unit, offset.x, offset.y) || MechPlaybook.dangerous(visible, offset, 15f)) continue;
            if (routes.march(context, List.of(unit), offset, false) > 0) event(context, "SPACING", unit.objectId);
            return true;
        }
        return false;
    }

    private void escortAir(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible, PointF station) {
        for (OrderableUnit unit : army) {
            if (surface(unit)) continue;
            BaseUnit threat = visible.stream().filter(e -> e.getMovementType() == UnitMovementType.AIR
                    && CombatMatchup.canFight(unit, e) && distance(point(e), station) < 520f)
                    .min(Comparator.comparingDouble(e -> distance(point(e), point(unit)))).orElse(null);
            if (threat != null && (unit.isWithinEngagementRange(threat)
                    || LandNavigation.reachesNear(context, unit, point(threat), 120f))) {
                attack(context, unit, threat);
            } else if (distance(point(unit), station) > 210f) {
                PointF rendezvous = MechPlaybook.reachableNear(context, unit, station, visible, 165f);
                if (rendezvous != null && routes.march(context, List.of(unit), rendezvous, false) > 0
                        && rendezvous != station) event(context, "ESCORT_ROUTE", unit.objectId);
            }
        }
    }

    static boolean surface(OrderableUnit unit) {
        boolean ground = switch (unit.getMovementType()) {
            case LAND, HOVER, OVER_CLIFF, OVER_CLIFF_WATER -> true;
            default -> false;
        };
        return ground && unit.canExecuteMovementCommands() && unit.canAttack() && unit.canAttackSurfaceUnits();
    }

    private static void attack(AiContext context, OrderableUnit unit, BaseUnit target) {
        var order = unit.getCurrentWaypoint();
        if (order == null || order.getCommandType() != UnitCommandType.attack || order.getTargetUnit() != target) {
            context.orders().attack(target, unit);
        }
    }

    private static void event(AiContext context, String kind, long id) {
        System.out.printf("RWAI_PLAYER_MECH_%s team=%d tick=%d id=%d%n", kind, context.team().teamId, context.tick(), id);
    }
}
