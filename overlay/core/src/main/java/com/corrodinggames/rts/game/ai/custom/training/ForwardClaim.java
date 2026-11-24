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

/** A single early claim on a reachable resource already covered by the ground force. */
final class ForwardClaim {
    private final boolean escortApproach;
    private PointF site;
    private int expires;
    private boolean invested;
    private boolean defended;
    private int reserveUntil;
    private boolean reserved;

    ForwardClaim(boolean escortApproach) {
        this.escortApproach = escortApproach;
    }

    boolean economy(AiContext context, PointF home, List<PointF> deposits, List<OrderableUnit> own,
                    List<BaseUnit> visible, int armies, int mines) {
        int tick = context.tick();
        if (site != null && (tick >= expires || endangered(visible, site, 135f))) site = null;
        if (site != null) return buildSupport(context, home, own, visible);
        if (invested || armies < 4 || mines == 0 || tick < 4800
                || tick > (escortApproach ? 19800 : 15600)) return false;
        UnitType extractor = AiUnits.extractorT1();
        if (extractor == null || context.credits() < (escortApproach ? extractor.c() * 0.52 : extractor.c() + 240)) {
            return false;
        }
        List<OrderableUnit> builders = idleBuilders(own);
        List<OrderableUnit> allies = own.stream().filter(ForwardClaim::groundFighter).toList();
        if (builders.isEmpty() || allies.size() < 4) return false;

        PointF candidate = null;
        OrderableUnit builder = null;
        float best = Float.POSITIVE_INFINITY;
        for (PointF deposit : deposits) {
            float fromHome = range(home, deposit.x, deposit.y);
            if (fromHome < 420f || fromHome > 920f
                    || own.stream().anyMatch(unit -> extractor(unit)
                    && range(deposit, unit.posX, unit.posY) < 36f)
                    || visible.stream().anyMatch(enemy -> range(deposit, enemy.posX, enemy.posY) < 275f)
                    || !context.canPlaceBuilding(extractor, deposit.x, deposit.y)) continue;
            float coveringRadius = escortApproach ? 530f : 375f;
            long local = allies.stream().filter(unit -> range(deposit, unit.posX, unit.posY) < coveringRadius
                    && LandNavigation.reachesNear(context, unit, deposit, 60f)).limit(2).count();
            if (local < (escortApproach ? 1 : 2)) continue;
            for (OrderableUnit worker : builders) {
                float travel = range(deposit, worker.posX, worker.posY);
                if (travel > 690f || !LandNavigation.reachesNear(context, worker, deposit,
                        Math.min(54f, worker.f(extractor) * 0.8f))) continue;
                float score = travel - Math.min(200f, (fromHome - 420f) * 0.35f);
                if (score < best) {
                    best = score;
                    builder = worker;
                    candidate = deposit;
                }
            }
        }
        if (builder == null) return false;
        if (escortApproach && context.credits() < extractor.c() + 100) {
            if (armies < 5 || endangered(visible, candidate, 220f)) return false;
            if (!reserved) {
                reserved = true;
                reserveUntil = tick + 1500;
            }
            return tick < reserveUntil;
        }
        if (!context.orders().tryBuildBuilding(extractor, candidate.x, candidate.y, builder)) return false;
        site = candidate;
        invested = true;
        expires = tick + 7800;
        System.out.printf("RWAI_CLAIM team=%d tick=%d x=%.0f y=%.0f%n",
                context.team().teamId, tick, site.x, site.y);
        return true;
    }

    private boolean buildSupport(AiContext context, PointF home, List<OrderableUnit> own, List<BaseUnit> visible) {
        if (defended || own.stream().noneMatch(unit -> extractor(unit)
                && unit.buildProgress >= 1f && range(site, unit.posX, unit.posY) < 45f)) return false;
        boolean air = visible.stream().anyMatch(enemy -> enemy.canAttack()
                && enemy.getMovementType() == UnitMovementType.AIR && range(site, enemy.posX, enemy.posY) < 490f);
        boolean ground = visible.stream().filter(enemy -> enemy.canAttack()
                && enemy.getMovementType() != UnitMovementType.AIR && range(site, enemy.posX, enemy.posY) < 570f)
                .limit(2).count() == 2;
        UnitType defender = air ? AiUnits.antiAirTurret() : ground ? AiUnits.turretT1() : null;
        if (defender == null || context.credits() < defender.c() + 240
                || own.stream().anyMatch(u -> u.r() == defender && range(site, u.posX, u.posY) < 210f)) {
            return false;
        }
        double inward = Math.atan2(home.y - site.y, home.x - site.x);
        for (int slot = 0; slot < 5; slot++) {
            double angle = inward + (slot - 2) * Math.PI / 6;
            PointF place = new PointF(site.x + 112f * (float) Math.cos(angle),
                    site.y + 112f * (float) Math.sin(angle));
            if (endangered(visible, place, 45f)) continue;
            for (OrderableUnit worker : idleBuilders(own)) {
                if (range(place, worker.posX, worker.posY) > 370f || !context.canReach(worker, place.x, place.y)) continue;
                if (context.orders().tryBuildBuilding(defender, place.x, place.y, worker)) {
                    defended = true;
                    System.out.printf("RWAI_CLAIM_DEFEND team=%d tick=%d unit=%s%n",
                            context.team().teamId, context.tick(), defender.v());
                    return true;
                }
            }
        }
        return false;
    }

    List<OrderableUnit> cover(AiContext context, List<OrderableUnit> army, List<BaseUnit> visible,
                              PointF home, LandNavigation navigation) {
        if (site == null || context.tick() >= expires || army.size() < 7
                || visible.stream().anyMatch(enemy -> enemy.canAttack() && range(home, enemy.posX, enemy.posY) < 440f)
                || endangered(visible, site, 100f)) return army;
        List<OrderableUnit> guards = army.stream().filter(ForwardClaim::groundFighter)
                .filter(unit -> range(site, unit.posX, unit.posY) < 370f
                        && LandNavigation.reachesNear(context, unit, site, 60f))
                .sorted(Comparator.comparingDouble(unit -> range(site, unit.posX, unit.posY)))
                .limit(army.size() >= 9 ? 2 : 1).toList();
        if (guards.isEmpty()) return army;
        OrderableUnit lead = guards.getFirst();
        PointF staging = site;
        if (!context.canReach(lead, site.x, site.y)) {
            staging = null;
            double inward = Math.atan2(home.y - site.y, home.x - site.x);
            for (int slot = 0; slot < 8; slot++) {
                double angle = inward + slot * Math.PI / 4;
                float x = site.x + 60f * (float) Math.cos(angle);
                float y = site.y + 60f * (float) Math.sin(angle);
                if (context.canReach(lead, x, y)) {
                    staging = new PointF(x, y);
                    break;
                }
            }
        }
        if (staging == null) return army;
        var point = navigation.approach(lead, staging, 5, context.tick());
        if (point == null) return army;
        navigation.march(context, guards, point, true);
        return army.stream().filter(unit -> !guards.contains(unit)).toList();
    }

    private static boolean endangered(List<BaseUnit> visible, PointF point, float safety) {
        return visible.stream().anyMatch(enemy -> enemy instanceof OrderableUnit armed && armed.canAttack()
                && armed.canAttackSurfaceUnits() && range(point, enemy.posX, enemy.posY) < armed.m() + safety);
    }

    private static List<OrderableUnit> idleBuilders(List<OrderableUnit> own) {
        return own.stream().filter(worker -> worker.r().l() && worker.canExecuteMovementCommands()
                && worker.getCurrentWaypoint() == null).toList();
    }

    private static boolean groundFighter(OrderableUnit unit) {
        return unit.getMovementType() == UnitMovementType.LAND && unit.canExecuteMovementCommands()
                && AiUnits.isCombatUnit(unit) && unit.currentHealth >= unit.maxHealth * 0.55f;
    }

    private static boolean extractor(BaseUnit unit) {
        return unit.r() == UnitTypeEnum.extractor || unit.r().p();
    }

    private static float range(PointF point, float x, float y) {
        return (float) Math.hypot(point.x - x, point.y - y);
    }
}
