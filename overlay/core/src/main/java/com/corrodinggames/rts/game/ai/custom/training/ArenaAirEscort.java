package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitMovementType;

import java.util.ArrayList;
import java.util.List;

/** Give dedicated interceptors a role distinct from the surface-strike cohort. */
final class ArenaAirEscort {
    private final float homeX, homeY;
    private int next;

    ArenaAirEscort(float homeX, float homeY) {
        this.homeX = homeX;
        this.homeY = homeY;
    }

    private static double distance(float a, float b, float c, float d) {
        return Math.hypot(a-c,b-d);
    }

    List<OrderableUnit> assign(AiContext c, List<OrderableUnit> army, List<BaseUnit> contacts) {
        var type = AiUnits.resolve("c_interceptor","interceptor");
        if (type == null) return army;
        List<OrderableUnit> escort = new ArrayList<>(), combined = new ArrayList<>();
        double sx = 0, sy = 0;
        int surface = 0;
        for (var u : army) {
            if (u.r() == type && u.canAttackFlyingUnits() && !u.canAttackSurfaceUnits()) {
                escort.add(u);
            } else {
                combined.add(u);
                if (u.getMovementType() != UnitMovementType.AIR) {
                    sx += u.posX;
                    sy += u.posY;
                    surface++;
                }
            }
        }
        if (escort.isEmpty()) return army;
        if (c.tick() < next) return combined;
        next = c.tick() + 180;
        float gx = surface == 0 ? homeX : (float)(sx/surface);
        float gy = surface == 0 ? homeY : (float)(sy/surface);
        int ordered = 0, covering = 0;
        for (var u : escort) {
            BaseUnit best = null;
            double high = Double.NEGATIVE_INFINITY;
            for (var e : contacts) {
                if (!(e instanceof OrderableUnit plane) || plane.getMovementType() != UnitMovementType.AIR
                        || !plane.canAttack() || !plane.canAttackSurfaceUnits() || !u.canAttackUnitType(plane)) continue;
                double cover = Math.min(distance(plane.posX,plane.posY,gx,gy),
                        distance(plane.posX,plane.posY,homeX,homeY));
                double travel = distance(plane.posX,plane.posY,u.posX,u.posY);
                if (cover > 385 || travel > 680) continue;
                double utility = -cover - travel*.55;
                if (utility > high) { best = plane; high = utility; }
            }
            if (best != null) {
                c.orders().attack(best,u);
                ordered++;
            } else if (distance(u.posX,u.posY,gx,gy)>150 && c.canReach(u,gx,gy)) {
                c.orders().attackMove(gx,gy,u);
                covering++;
            }
        }
        if (ordered+covering>0) {
            System.out.printf("RWAI_ESCORT team=%d tick=%d ready=%d attack=%d cover=%d%n",
                    c.team().teamId,c.tick(),escort.size(),ordered,covering);
        }
        return combined;
    }
}
