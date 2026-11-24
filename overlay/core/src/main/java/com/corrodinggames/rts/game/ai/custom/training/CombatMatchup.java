package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.custom.CustomUnit;

/** Estimates effective in-game pressure using the engine's target and weapon rules. */
final class CombatMatchup {
    private CombatMatchup() {}

    static boolean canFight(OrderableUnit attacker, BaseUnit target) {
        return attacker.canAttack() && attacker.canAttackUnitType(target)
                && attacker.canEngageTargetWithMovement(target);
    }

    static double damageRate(OrderableUnit attacker, BaseUnit target) {
        if (!attacker.canAttack() || target != null && !canFight(attacker, target)) return 0.0;
        if (!(attacker instanceof CustomUnit custom)) {
            // Some built-ins calculate projectile damage during firing.
            return 15.0 + Math.sqrt(attacker.maxHealth) * 0.6;
        }
        var config = custom.unitConfig;
        if (config.turrets == null || config.projectileTemplatesById == null) return 0.0;
        double rate = 0.0;
        for (int index = 0; index < config.turrets.length; index++) {
            var turret = config.turrets[index];
            if (!turret.canShoot || target != null && !custom.a(index, target, true, false)) continue;
            int projectile = turret.a(custom);
            if (projectile < 0 || projectile >= config.projectileTemplatesById.length) continue;
            var shot = config.projectileTemplatesById[projectile];
            if (shot == null) continue;
            double damage = Math.max(0.0, shot.b + shot.c * 0.65);
            rate += 60.0 * damage / Math.max(7.0, custom.b(index) + turret.warmup * 0.5);
        }
        return rate;
    }

    static double pressure(OrderableUnit attacker, BaseUnit target) {
        double reach = Math.sqrt(Math.max(65.0, attacker.getEngagementRange(target)) / 140.0);
        double durability = Math.sqrt(Math.max(1.0, attacker.currentHealth) / 210.0);
        return damageRate(attacker, target) * reach * durability;
    }

    static double targetPriority(OrderableUnit attacker, BaseUnit enemy, OrderableUnit protect) {
        double output = damageRate(attacker, enemy);
        if (output <= 0.0) return Double.NEGATIVE_INFINITY;
        double exposure = enemy instanceof OrderableUnit hostile
                ? pressure(hostile, protect != null ? protect : attacker) : 0.0;
        double timeToClear = Math.max(1.0, enemy.currentHealth) / Math.max(1.0, output);
        return (25.0 + exposure) / Math.sqrt(timeToClear);
    }
}
