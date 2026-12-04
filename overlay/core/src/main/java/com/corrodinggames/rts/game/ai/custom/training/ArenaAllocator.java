package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.*;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.*;

/** Separate candidate: allocate credits by opportunity cost; direct squads using local contact. */
public final class ArenaAllocator implements AiStrategy {
    public static final int CODE = 91;
    private static final String ID = "rwai.arena.allocator.v1";
    private static final List<UnitTypeEnum> GROUND = List.of(UnitTypeEnum.tank, UnitTypeEnum.artillery,
            UnitTypeEnum.hoverTank, UnitTypeEnum.heavyTank);
    private static final List<UnitTypeEnum> AIR = List.of(UnitTypeEnum.helicopter, UnitTypeEnum.airShip,
            UnitTypeEnum.gunShip);
    private static final double[] ANGLES = {0, 1, 2, 3, 4, 5, 6, 7};
    private record Bid(double utility, int credits, OrderableUnit executor, RunnableOrder command) {}
    @FunctionalInterface private interface RunnableOrder { boolean issue(); }

    private float hx, hy;
    private List<PointF> deposits = List.of();
    private ArenaCohort cohort;
    private boolean focus, economy, drill;
    private int moveAfter, scoutIndex, nextSpend;
    private int builds, production, upgrades, moves;

    static boolean accepts(String name) {
        return Set.of("arena-allocator", "arena-no-focus", "arena-fixed-economy", "arena-cohort", "arena-allocator-drill", "arena-cohort-drill").contains(name);
    }

    public static AiDefinition definition() {
        return AiDefinition.custom(CODE, ID, "Arena Allocator", "竞技场·机会分配", ArenaAllocator::new);
    }

    @Override public String id() { return ID; }

    @Override public void onStart(AiContext c, boolean restored) {
        String mode = System.getProperty("rwai.policy." + c.team().teamId, "arena-allocator");
        drill = mode.endsWith("-drill");
        focus = !mode.equals("arena-no-focus");
        economy = !mode.equals("arena-fixed-economy");
        // AiContext.resourcePools returns approach anchors, not construction
        // centers. Read public resource geometry and copy the mutable points.
        var map = GameEngine.getInstance().tileMap;
        var centers = new ArrayList<PointF>();
        for (var tile : map.unitObjects) {
            var origin = map.tileToWorldPoint(tile);
            centers.add(new PointF(origin.x + map.halfTileWorldSizeX, origin.y + map.halfTileWorldSizeY));
        }
        deposits = List.copyOf(centers);
        var own = c.ownUnits();
        var home = own.stream().filter(u -> u.r() == UnitTypeEnum.commandCenter).findFirst()
                .orElse(own.isEmpty() ? null : own.get(0));
        if (home != null) { hx = home.posX; hy = home.posY; }
        if (mode.startsWith("arena-cohort")) cohort = new ArenaCohort(hx, hy);
    }

    private static double dist(float x, float y, float a, float b) {
        return Math.hypot(x - a, y - b);
    }
    private static double dist(BaseUnit a, BaseUnit b) { return dist(a.posX, a.posY, b.posX, b.posY); }
    private static boolean fighter(OrderableUnit u) {
        return u.canExecuteMovementCommands() && u.canAttack() && !u.r().isBuildingUnit();
    }
    private static long count(List<OrderableUnit> own, UnitType type) {
        return own.stream().filter(u -> u.r() == type).count();
    }

    // Use the same acting-team threshold as BaseUnit visibility. Never query
    // building placement in fog: the engine's collision check can reveal occupants.
    private static boolean mayPlace(AiContext c, float x, float y) {
        var map = GameEngine.getInstance().tileMap;
        byte[][] fog = c.team().fogOfWarData;
        if (!map.fogEnabled || fog == null) return false;
        // Require a visible margin around the footprint, not just the center.
        for (int dx = -45; dx <= 45; dx += 15) for (int dy = -45; dy <= 45; dy += 15) {
            map.setCursorTileIndexFromWorldPoint(x + dx, y + dy);
            int i = map.cursorTileX, j = map.cursorTileY;
            if (i < 0 || i >= fog.length || j < 0 || j >= fog[i].length || fog[i][j] >= 5) return false;
        }
        return true;
    }

    private boolean near(AiContext c, OrderableUnit u, UnitType t) {
        for (float radius : new float[]{85, 125, 165}) for (double k : ANGLES) {
            double a = k * Math.PI / 4;
            float x = u.posX + (float)(radius * Math.cos(a));
            float y = u.posY + (float)(radius * Math.sin(a));
            if (mayPlace(c, x, y) && c.orders().tryBuildBuilding(t, x, y, u)) return true;
        }
        return false;
    }

    private static PointF poolApproach(AiContext c, OrderableUnit u, PointF p) {
        PointF best = null;
        double shortest = Double.POSITIVE_INFINITY;
        for (double a : ANGLES) {
            double radians = a * Math.PI / 4;
            float x = p.x + (float)(60 * Math.cos(radians)), y = p.y + (float)(60 * Math.sin(radians));
            double d = dist(u.posX, u.posY, x, y);
            if (d > 40 && d < shortest && c.canReach(u, x, y)) {
                shortest = d;
                best = new PointF(x, y);
            }
        }
        return best;
    }

    @Override public void onEconomy(AiContext c, float frames) {
        if (drill || c.tick() < nextSpend) return;
        var own = c.ownUnits();
        var visible = c.visibleEnemies();
        var bids = new ArrayList<Bid>();
        long land = count(own, UnitTypeEnum.landFactory), air = count(own, UnitTypeEnum.airFactory);
        long mines = own.stream().filter(u -> u.r().p()).count();
        long builders = own.stream().filter(u -> u.r().l()).count();
        long hostileAir = visible.stream().filter(e -> e.canAttack() && e.r().o() == UnitMovementType.AIR).count();
        long hostileStatic = visible.stream().filter(e -> e.canAttack() && e.r().isBuildingUnit()).count();
        long homePressure = visible.stream().filter(e -> e.canAttack()
                && dist(e.posX, e.posY, hx, hy) < 520).count();
        double pressure = Math.min(4, homePressure) * 15.0;
        var pools = deposits;
        UnitType extractor = AiUnits.extractorT1();
        for (var u : own) {
            if (u.buildProgress < 1f || u.canNotBeGivenOrdersByPlayer()) continue;
            if (u.r().l() && u.getCurrentWaypoint() == null) {
                if (land == 0 || (land < 5 && c.credits() > 1900 + land * 560)) {
                    bids.add(new Bid(land == 0 ? 150 : 47 + pressure / 3, UnitTypeEnum.landFactory.c(), u,
                            () -> near(c, u, UnitTypeEnum.landFactory)));
                }
                if (air < 3 && land > 0 && ((c.credits() > 2850 && air == 0) ||
                        (c.credits() > 4300 + 900 * air))) {
                    bids.add(new Bid(air == 0 ? 64 + hostileStatic * 3 : 48, UnitTypeEnum.airFactory.c(), u,
                            () -> near(c, u, UnitTypeEnum.airFactory)));
                }
                for (PointF p : pools) {
                    double d = dist(u.posX, u.posY, p.x, p.y);
                    if (d > 525 || own.stream().anyMatch(m -> m.r().p() && dist(m.posX, m.posY, p.x, p.y) < 42)
                            || visible.stream().anyMatch(e -> e.canAttack() && dist(e.posX, e.posY, p.x, p.y) < 235)) continue;
                    double value = economy ? 105 - d / 10 - Math.min(mines, 6) * 6 - pressure : mines < 4 ? 75 : 26;
                    if (extractor == null) continue;
                    if (mayPlace(c, p.x, p.y)) {
                        bids.add(new Bid(value, extractor.c(), u,
                                () -> c.orders().tryBuildBuilding(extractor, p.x, p.y, u)));
                    } else if (d > 110) {
                        // Resource centers can report a blocked pathing tile. Walk to
                        // a nearby reachable point, then place only after revealing it.
                        PointF approach = poolApproach(c, u, p);
                        if (approach != null) bids.add(new Bid(value - 16, 0, u,
                                () -> { c.orders().move(approach.x, approach.y, u); return true; }));
                    }
                }
            }
            if (u.r() == UnitTypeEnum.landFactory || u.r() == UnitTypeEnum.airFactory) {
                boolean flying = u.r() == UnitTypeEnum.airFactory;
                if (!flying && builders < 2) {
                    bids.add(new Bid(builders == 0 ? 200 : 90 - pressure / 2, UnitTypeEnum.builder.c(), u,
                            () -> c.orders().tryProduceUnit(UnitTypeEnum.builder, u)));
                }
                for (var t : flying ? AIR : GROUND) {
                    double v = 57 + pressure + switch (t) {
                        case tank, helicopter -> 15;
                        case artillery -> Math.min(50, hostileStatic * 18) - count(own, t) * 4;
                        case airShip -> Math.min(43, hostileAir * 13) - count(own, t) * 5;
                        case heavyTank -> c.credits() > 2500 ? 20 : 0;
                        case gunShip -> hostileAir == 0 ? 19 : -6;
                        default -> 0;
                    };
                    bids.add(new Bid(v, t.c(), u, () -> c.orders().tryProduceUnit(t, u)));
                }
            }
            if (u.r().p() && c.credits() > 1800 + pressure * 14) {
                bids.add(new Bid(economy ? 83 - pressure : 52, 1200, u,
                        () -> c.orders().tryUpgrade(u, null)));
            }
        }
        bids.sort(Comparator.comparingDouble(Bid::utility).reversed());
        // Native commands are enqueued rather than applied immediately. Issue
        // one spending order per cadence to avoid double-spending observed credits.
        for (Bid b : bids) if (b.credits <= c.credits() && b.command.issue()) {
            if (b.executor.r().l()) builds++;
            else if (b.executor.r().p()) upgrades++;
            else production++;
            nextSpend = c.tick() + 20;
            break;
        }
    }

    @Override public void onTactics(AiContext c, float frames) {
        if (c.tick() < moveAfter) return;
        moveAfter = c.tick() + 90;
        var army = c.ownUnits().stream().filter(ArenaAllocator::fighter)
                .filter(u -> !u.canNotBeGivenOrdersByPlayer()).toList();
        if (army.isEmpty()) return;
        var foes = c.visibleEnemies();
        if (cohort != null) { cohort.act(c, army, foes); return; }
        var assigned = new IdentityHashMap<BaseUnit, Integer>();
        var pools = deposits.stream().filter(p -> dist(hx, hy, p.x, p.y) > 300)
                .sorted(Comparator.comparingDouble(p -> dist(hx, hy, p.x, p.y))).toList();
        if (c.tick() % 540 < 100 && !pools.isEmpty()) scoutIndex++;
        for (var u : army) {
            BaseUnit picked = null;
            double best = Double.NEGATIVE_INFINITY;
            for (var e : foes) {
                double d = dist(u, e);
                if (d > 1000 || !u.canAttackUnitType(e)) continue;
                if (e.r().o() == UnitMovementType.AIR && !u.canAttackFlyingUnits()) continue;
                boolean local = d <= u.getEngagementRange(e) + 120;
                if (!local && u.getMovementType() != UnitMovementType.AIR && !c.canReach(u, e.posX, e.posY)) continue;
                boolean urgent = e.canAttack() && dist(e.posX, e.posY, hx, hy) < 490;
                if (army.size() < 4 && !urgent && !local) continue;
                double value = -d / 9 + (urgent ? 54 : 0);
                if (focus) {
                    value += (e.canAttack() ? 15 : 0) + (local ? 26 : 0)
                            + 25 * (1 - e.currentHealth / Math.max(1, e.maxHealth))
                            - Math.max(0, assigned.getOrDefault(e, 0) - Math.max(1, (int)(e.currentHealth / 90))) * 25;
                }
                if (value > best) { best = value; picked = e; }
            }
            if (picked != null) {
                c.orders().attack(picked, u);
                assigned.merge(picked, 1, Integer::sum);
                moves++;
            } else if (!pools.isEmpty() && (army.size() >= 4 || u.getMovementType() == UnitMovementType.AIR)) {
                for (int j = 0; j < pools.size(); j++) {
                    var p = pools.get(Math.floorMod(scoutIndex + j, pools.size()));
                    if (dist(u.posX, u.posY, p.x, p.y) < 65
                            || (u.getMovementType() != UnitMovementType.AIR && !c.canReach(u, p.x, p.y))) continue;
                    c.orders().attackMove(p.x, p.y, u);
                    moves++;
                    break;
                }
            }
        }
    }

    @Override public void onStop(AiContext c) {
        System.out.printf("RWAI_ALLOCATOR team=%d build_or_scout=%d production=%d upgrades=%d tactics=%d%n",
                c.team().teamId, builds, production, upgrades, moves);
    }
}
