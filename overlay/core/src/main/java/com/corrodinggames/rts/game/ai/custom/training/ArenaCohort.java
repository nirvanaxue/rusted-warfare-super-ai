package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Experimental group planner. Unlike per-unit pursue, it has one shared
 * strategic objective per movement class and remembers visited search sectors.
 * Every contact used here came through AiContext.visibleEnemies in this frame.
 */
final class ArenaCohort {
    private static final int GRID = 6;
    private static final int HOLD_TICKS = 320;
    private final float homeX, homeY;
    private final PointF[] sectors = new PointF[GRID * GRID];
    private final int[] lastSeen = new int[sectors.length];
    private final Goal ground = new Goal();
    private final Goal air = new Goal();

    private static final class Goal {
        PointF point;
        int next;
        int rallyUntil;
    }

    ArenaCohort(float homeX, float homeY) {
        this.homeX = homeX;
        this.homeY = homeY;
        var map = GameEngine.getInstance().tileMap;
        for (int i = 0; i < sectors.length; i++) {
            sectors[i] = new PointF(map.getWorldWidth() * (i % GRID + .5f) / GRID,
                                    map.getWorldHeight() * (i / GRID + .5f) / GRID);
            lastSeen[i] = -12000;
        }
    }

    private static double d(float x, float y, float a, float b) { return Math.hypot(x-a, y-b); }

    void act(AiContext c, List<OrderableUnit> army, List<BaseUnit> foes) {
        for (var own : c.ownUnits()) for (int i = 0; i < sectors.length; i++) {
            var s = sectors[i];
            if (d(own.posX, own.posY, s.x, s.y) < 145) lastSeen[i] = c.tick();
        }
        List<OrderableUnit> landGroup = new ArrayList<>(), airGroup = new ArrayList<>();
        for (var u : army) (u.getMovementType() == UnitMovementType.AIR ? airGroup : landGroup).add(u);
        direct(c, landGroup, foes, ground, false);
        direct(c, airGroup, foes, air, true);
    }

    private void direct(AiContext c, List<OrderableUnit> units, List<BaseUnit> foes, Goal goal, boolean flying) {
        if (units.isEmpty()) return;
        int tick = c.tick();
        if (tick < goal.next) return;
        goal.next = tick + HOLD_TICKS;
        float cx = 0, cy = 0;
        double totalPower = 0;
        for (var u : units) {
            cx += u.posX; cy += u.posY;
            totalPower += Math.max(100, u.r().c()) * (.35 + .65 * (u.currentHealth / Math.max(1,u.maxHealth)));
        }
        cx /= units.size(); cy /= units.size();
        final float centerX = cx, centerY = cy;
        var lead = units.stream().min(Comparator.comparingDouble(u -> d(u.posX,u.posY,centerX,centerY))).orElseThrow();
        double theirPower = 0;
        boolean homeDanger = false;
        for (var e : foes) {
            if (!(e instanceof OrderableUnit foe) || !foe.canAttack() || !foe.canAttackUnitType(lead)) continue;
            if (d(e.posX,e.posY,cx,cy) < 500)
                theirPower += Math.max(120,e.r().c()) * Math.max(.2,e.currentHealth/Math.max(1,e.maxHealth));
            if (d(e.posX,e.posY,homeX,homeY) < 420) homeDanger = true;
        }
        if (!homeDanger && theirPower > totalPower * 1.35) goal.rallyUntil = tick + 900;
        if (tick < goal.rallyUntil) {
            goal.point = new PointF(homeX,homeY);
            for (var u : units) if (c.canReach(u, homeX, homeY) && d(u.posX,u.posY,homeX,homeY) > 125)
                c.orders().move(homeX, homeY,u);
            return;
        }

        PointF selected = null;
        double high = -Double.MAX_VALUE;
        for (var e : foes) {
            if (!lead.canAttackUnitType(e) || !c.canReach(lead,e.posX,e.posY)) continue;
            double homeD = d(e.posX,e.posY,homeX,homeY);
            double dist = d(e.posX,e.posY,cx,cy);
            double score = 95 - dist / 14 + (homeD < 430 && e.canAttack() ? 85 : 0)
                    + (e.r().p() ? 31 : 0) + (e.r().isBuildingUnit() && e.canAttack() ? -15 : 0);
            if (goal.point != null && d(goal.point.x,goal.point.y,e.posX,e.posY) < 260) score += 20;
            if (score > high) { high = score; selected = new PointF(e.posX,e.posY); }
        }
        if (selected == null && (units.size() >= 4 || flying)) {
            for (int i = 0; i < sectors.length; i++) {
                var p = sectors[i];
                double travel = d(lead.posX,lead.posY,p.x,p.y);
                if (travel <= 135 || d(homeX,homeY,p.x,p.y) < 330 || !c.canReach(lead,p.x,p.y)) continue;
                double score = Math.min(15000,tick-lastSeen[i])/100.0 - travel/17
                        + (goal.point != null && d(goal.point.x,goal.point.y,p.x,p.y) < 12 ? 14 : 0);
                if (score > high) { high = score; selected = p; }
            }
        }
        if (selected == null) return;
        goal.point = selected;
        for (var u : units) if (c.canReach(u,selected.x,selected.y)
                && d(u.posX,u.posY,selected.x,selected.y) > 55) {
            // Discourage drip-feeding units into a front the main group has
            // already crossed. A lagging cohort member rejoins the centroid.
            if (!homeDanger && !flying && d(u.posX,u.posY,cx,cy) > 400 && c.canReach(u,cx,cy))
                c.orders().attackMove(cx, cy, u);
            else c.orders().attackMove(selected.x,selected.y,u);
        }
    }
}
