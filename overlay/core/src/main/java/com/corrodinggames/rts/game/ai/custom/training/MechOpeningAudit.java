package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitType;
import io.github.rwx.geometry.PointF;

import java.util.List;
import java.util.Locale;

/** Records the opening economy callbacks of explicitly audited training matches. */
final class MechOpeningAudit {
    private int reachable;
    private int legal;

    void slot(boolean legal) {
        reachable++;
        if (legal) this.legal++;
    }

    void order(AiContext context, OrderableUnit worker, UnitType factory, float x, float y) {
        PointF center = MechFactoryAssignment.constructionPoint(factory, x, y);
        System.out.printf(Locale.ROOT, "RWAI_MECH_FACTORY_SITE team=%d tick=%d worker=%d x=%.2f y=%.2f"
                        + " actual_x=%.2f actual_y=%.2f actual_legal=%b%n",
                context.team().teamId, context.tick(), worker.objectId, x, y, center.x, center.y,
                context.canPlaceBuilding(factory, center.x, center.y));
    }

    void record(AiContext context, PointF home, List<OrderableUnit> own, List<BaseUnit> visible,
                UnitType factory, int landFactories, int mines, int army, int firstContact,
                boolean homeThreat, boolean naturalReady, boolean pendingHold, boolean ready, boolean ordered) {
        int workers = 0;
        int nearby = 0;
        int idle = 0;
        int idleOutside = 0;
        int pending = 0;
        int started = 0;
        int complete = 0;
        UnitType advanced = AiUnits.mechFactoryT2();
        for (OrderableUnit unit : own) {
            if (unit.r() == factory || unit.r() == advanced) {
                started++;
                if (unit.buildProgress >= 1f) complete++;
            }
            if (!unit.r().l() || !unit.canExecuteMovementCommands()) continue;
            workers++;
            var waypoint = unit.getCurrentWaypoint();
            if (waypoint != null && waypoint.getCommandType() == UnitCommandType.build
                    && waypoint.getBuildUnitType() == factory) pending++;
            if (Math.hypot(unit.posX - home.x, unit.posY - home.y) <= 510f) {
                nearby++;
                if (waypoint == null) idle++;
            } else if (waypoint == null) {
                idleOutside++;
            }
        }
        long contacts = visible.stream().filter(unit -> unit.canAttack() && !unit.r().isBuildingUnit()).count();
        System.out.printf(Locale.ROOT, "RWAI_MECH_WINDOW team=%d tick=%d credits=%.3f contacts=%d first=%d home=%b"
                        + " land=%d army=%d mines=%d workers=%d nearby=%d idle=%d idle_outside=%d pending=%d started=%d complete=%d"
                        + " natural=%b pending_hold=%b ready=%b reachable=%d legal=%d ordered=%b%n",
                context.team().teamId, context.tick(), context.credits(), contacts, firstContact, homeThreat,
                landFactories, army, mines, workers, nearby, idle, idleOutside, pending, started, complete,
                naturalReady, pendingHold, ready, reachable, legal, ordered);
    }
}
