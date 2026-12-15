package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** Mobile groups keep advancing while each unit handles visible threats within its own reach. */
final class CrimsonForce {
    private record Contact(PointF at, int tick, int priority) {}
    private final PointF home;
    private final PointF center;
    private final List<PointF> search;
    private final List<PointF> pools;
    private final LandNavigation routes = new LandNavigation();
    private final Map<Long, Contact> known = new LinkedHashMap<>();
    private final Map<PointF, Integer> visited = new LinkedHashMap<>();
    private final UnitType laser = AiUnits.resolve("mechLaser");
    private final UnitType light = AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    private PointF diversion;
    private int diversionUntil;
    private long targetId = -1;
    private PointF goal;
    private int deadline;
    private int sweep;
    private int nextAssessment;
    private int nextScout;
    private int scoutDeadline;
    private PointF scoutGoal;
    private long scoutId = -1;
    private boolean crossed;
    private boolean spottedBase;
    private final PointF farSide;
    private PointF airGoal;
    private int airDeadline;
    private int lastContact;
    private final List<PointF> airSearch = new ArrayList<>();
    private boolean launched;

    private final TidePlan plan;
    private final TideFlight flight;
    private final TideColumn column;

    CrimsonForce(PointF home, PointF center, List<PointF> pools, List<PointF> landmarks, TidePlan plan) {
        this.plan = plan;
        this.home = home;
        this.center = center;
        this.pools = pools;
        // These are scouting waypoints only. No occupant is inferred or added to known.
        farSide = new PointF(2 * center.x - home.x, 2 * center.y - home.y);
        flight = plan == null ? null : new TideFlight(plan, airSearch, visited, farSide);
        column = plan == null ? null : new TideColumn(plan, routes);
        search = new ArrayList<>(landmarks);
        search.add(farSide);
        search.add(new PointF(home.x, farSide.y));
        search.add(new PointF(farSide.x, home.y));
        // Ground paths exclude some shoreline and corner tiles. Cover those from the air.
        airSearch.addAll(pools);
        int columns = Math.max(2, (int) Math.ceil(2 * center.x / 335));
        int rows = Math.max(2, (int) Math.ceil(2 * center.y / 335));
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                float x = (2 * col + 1) * center.x / columns;
                float y = (2 * row + 1) * center.y / rows;
                airSearch.add(new PointF(x, y));
            }
        }
    }

    void update(AiContext c, List<OrderableUnit> army, List<BaseUnit> seen) {
        int tick = c.tick();
        if (!seen.isEmpty()) lastContact = tick;
        if (tick >= nextAssessment) {
            nextAssessment = tick + 90;
            routes.observe(c, search);
            for (PointF p : search) if (routes.visible(c, p)) visited.put(p, tick);
            for (PointF p : airSearch) if (routes.visible(c, p)) visited.put(p, tick);
            if (plan != null) {
                for (PointF p : plan.opening.candidates()) if (routes.visible(c, p)) visited.put(p, tick);
            }
            known.entrySet().removeIf(e -> routes.visible(c, e.getValue().at)
                    && seen.stream().noneMatch(v -> v.objectId == e.getKey()));
        }
        for (BaseUnit e : seen) {
            if (!e.r().isBuildingUnit()) continue;
            int value = 80;
            if (e.r() == AiUnits.commandCenter()) {
                value = 1000;
                spottedBase = true;
            } else if (e.r() == AiUnits.mechFactory() || e.r() == AiUnits.mechFactoryT2()
                    || e.r() == AiUnits.airFactory() || e.r() == AiUnits.landFactory()) value = 740;
            else if (e.r().p()) value = 380;
            else if (e.canAttack()) value = 240;
            known.put(e.objectId, new Contact(point(e), tick, value));
        }
        List<OrderableUnit> ground = army.stream().filter(MechPlaybookCombat::surface).toList();
        OrderableUnit lead = ground.stream().max(Comparator.comparingDouble(u ->
                distance(point(u), home) + (u.r() == laser || u.r() == AiUnits.mechMinigun() ? 300 : 0))).orElse(null);
        List<BaseUnit> incursions = seen.stream().filter(e -> e instanceof OrderableUnit u && u.canAttackSurfaceUnits()
                && u.canAttack() && distance(point(e), home) < 470 && (plan==null || !TidePlan.airborne(e)
                || ground.stream().anyMatch(g->g.canAttackFlyingUnits()))).toList();
        PointF station = lead == null ? home : point(lead);
        if (lead != null) {
            PointF push = objective(c, lead);
            if (push == null) push = center;
            int guardCount = incursions.isEmpty() ? 0 : Math.min(ground.size(), Math.max(2, incursions.size() + 1));
            List<OrderableUnit> guards = guardCount == 0 ? List.of() : ground.stream()
                    .sorted(Comparator.comparingDouble(u -> distance(point(u), home))).limit(guardCount).toList();
            if (ground.size() >= 5 && tick >= nextScout) {
                nextScout = tick + 600;
                chooseScout(c, ground, guards, push);
            }
            if (column!=null) column.organize(c,ground,seen,guards,push,lead);
            for (OrderableUnit u : ground) {
                PointF dest = guards.contains(u) ? point(incursions.getFirst())
                        : u.objectId == scoutId && scoutGoal != null && ground.size() >= 4 ? scoutGoal : push;
                if (column!=null && !guards.contains(u)) {
                    if (column.recover(c,u,seen)) continue;
                    dest=column.destination(c,u,dest);
                    if (plan.buildReserve() && u.r()==AiUnits.mechArtillery()) {
                        PointF post=plan.siegePost(c,u);
                        if (post!=null) dest=post;
                    }
                }
                engage(c, u, seen, dest);
            }
        }
        if (flight != null) {
            if (army.stream().anyMatch(u->u.getMovementType()==UnitMovementType.WATER)) {
                navy(c,army,seen);
            }
            flight.control(c,army,seen,station,known.values().stream().map(Contact::at).toList());
            return;
        }
        sortie(c, army, seen);
        for (OrderableUnit u : army) {
            if (u.canAttackSurfaceUnits()) continue;
            BaseUnit raider = seen.stream().filter(e -> e.getMovementType() == UnitMovementType.AIR && u.canAttackUnitType(e))
                    .min(Comparator.comparingDouble(e -> distance(point(e), point(u)) + .3 * distance(point(e), home))).orElse(null);
            if (raider != null && (u.getMovementType() == UnitMovementType.AIR
                    || u.isWithinEngagementRange(raider) || distance(point(u), point(raider)) < 600)) {
                attack(c, u, raider);
            } else {
                PointF rally = raider == null ? station : point(raider);
                if (u.getMovementType() == UnitMovementType.AIR) fly(c, u, rally);
                else move(c, u, rally, false);
            }
        }
    }

    private int nextSea;
    private PointF coast;
    private void navy(AiContext c, List<OrderableUnit> army, List<BaseUnit> seen) {
        for (OrderableUnit u:army) {
            if (u.getMovementType()!=UnitMovementType.WATER) continue;
            PointF here=point(u);
            BaseUnit enemy=seen.stream().filter(e->u.canAttackUnitType(e) && (u.isWithinEngagementRange(e)
                    || LandNavigation.reachesNear(c,u,point(e),u.getEngagementRange(e)*.85f)))
                    .min(Comparator.comparingDouble(e->distance(here,point(e))-(u.isWithinEngagementRange(e)?1000:0)
                            -(e.r()==AiUnits.seaFactory()?300:0) - (e.canAttack()?140:0))).orElse(null);
            if (enemy!=null) {
                attack(c,u,enemy);
                continue;
            }
            if (c.tick()>=nextSea || coast==null || !c.canReach(u,coast.x,coast.y)) {
                nextSea=c.tick()+700;
                List<PointF> locations=new ArrayList<>();
                for (Contact e:known.values()) locations.add(e.at);
                locations.addAll(pools);
                locations.addAll(search);
                PointF next=null;
                double best=Double.POSITIVE_INFINITY;
                for (PointF candidate:locations) {
                    PointF near=MechPlaybook.reachableNear(c,u,candidate,List.of(),175);
                    if (near==null) continue;
                    double score=distance(here,near)-.62*distance(home,near)
                            +(routes.visible(c,candidate)?1150:0) + .23*visited.getOrDefault(candidate,-1200)
                            -(known.values().stream().anyMatch(e -> e.at==candidate)?2400:0);
                    if (score<best) { best=score;next=near; }
                }
                coast=next;
            }
            if (coast!=null) routes.march(c,List.of(u),coast,true);
        }
    }

    private void sortie(AiContext c, List<OrderableUnit> army, List<BaseUnit> seen) {
        List<OrderableUnit> wing = army.stream().filter(u -> u.getMovementType() == UnitMovementType.AIR
                && u.canAttackSurfaceUnits()).toList();
        if (wing.isEmpty()) {
            launched = false;
            return;
        }
        if (wing.size() >= 2 || c.tick() - lastContact > 1800) launched = true;
        int tick = c.tick();
        OrderableUnit lead = wing.getFirst();
        if (tick < 6600 && lead.r() == light && tick >= diversionUntil) {
            BaseUnit screen = seen.stream().filter(e -> e instanceof OrderableUnit u && u.canAttack()
                    && u.canAttackFlyingUnits() && distance(point(u), point(lead)) < u.m() + 165)
                    .findFirst().orElse(null);
            if (screen != null) {
                diversion = pools.stream().filter(p -> !routes.visible(c, p) && distance(p, point(screen)) > 560
                                && distance(home, p) > 550)
                        .min(Comparator.comparingDouble(p -> distance(p, point(lead)) + .3 * distance(p, farSide))).orElse(home);
                diversionUntil = tick + 1200;
            }
        }
        if (airGoal == null || routes.visible(c, airGoal) || tick >= airDeadline) {
            if (airGoal != null) visited.put(airGoal, tick);
            PointF pending = known.values().stream().filter(v -> !routes.visible(c, v.at))
                    .min(Comparator.comparingDouble(v -> distance(point(lead), v.at) - v.priority))
                    .map(Contact::at).orElse(null);
            airGoal = pending != null ? pending : airSearch.stream().filter(p -> !routes.visible(c, p))
                    .min(Comparator.comparingDouble(p -> distance(point(lead), p) - (pools.contains(p) ? 480 : 0)
                            + .85 * visited.getOrDefault(p, -4000)))
                    .orElse(farSide);
            airDeadline = tick + 2400;
        }
        BaseUnit priority = seen.stream().filter(lead::canAttackUnitType)
                .min(Comparator.comparingDouble(e -> {
                    double d = distance(point(lead), point(e));
                    if (e instanceof OrderableUnit u && u.canAttackFlyingUnits() && d < 400) return d - 1800;
                    if (e.r() == AiUnits.builder() || e.r() == AiUnits.airFactory()) return d - 700;
                    return d - (e.r().isBuildingUnit() ? 360 : 0);
                })).orElse(null);
        for (OrderableUnit u : wing) {
            if (u.r() == light && tick < diversionUntil && diversion != null && !routes.visible(c, diversion)) {
                fly(c, u, diversion);
            } else if (!launched || u.r() != light && u.currentEnergy < .9f && distance(point(u), home) > 350) {
                fly(c, u, home);
            } else if (priority != null && distance(point(u), point(priority)) < 720f) {
                attack(c, u, priority);
            } else {
                PointF searchAt = tick < 4200 && !routes.visible(c, center) ? center : airGoal;
                fly(c, u, priority == null ? searchAt : point(priority));
            }
        }
    }

    private static void fly(AiContext c, OrderableUnit u, PointF p) {
        var wp = u.getCurrentWaypoint();
        if (distance(point(u), p) <= 90 || wp != null && wp.getCommandType() == UnitCommandType.move
                && Math.hypot(wp.getTargetX() - p.x, wp.getTargetY() - p.y) < 80) return;
        c.orders().move(p.x, p.y, u);
    }

    private PointF objective(AiContext c, OrderableUnit lead) {
        int now = c.tick();
        if (!crossed && (distance(point(lead), center) < 320f || now > 12500 || spottedBase)) crossed = true;
        if (now < sweep && goal != null && (targetId < 0 || known.containsKey(targetId))) return goal;
        sweep = now + 120;
        var candidate = known.entrySet().stream()
                .filter(e -> LandNavigation.reachesNear(c, lead, e.getValue().at, 155))
                .min(Comparator.comparingDouble(e -> {
                    Contact spot = e.getValue();
                    int bias = e.getKey() == targetId ? 215 : 0;
                    return distance(point(lead), spot.at) - spot.priority - bias + Math.min(450, (now - spot.tick) * .09);
                })).orElse(null);
        if (candidate != null && plan!=null && plan.buildReserve() && plan.covered(candidate.getValue().at,120)
                && plan.front<4 && plan.groundCount==0) {
            PointF line=plan.mines.stream().map(MechPlaybook::point)
                    .filter(q->!plan.covered(q,130) && LandNavigation.reachesNear(c,lead,q,120))
                    .min(Comparator.comparingDouble(q->distance(q,candidate.getValue().at))).orElse(home);
            targetId=-1;
            goal=line;
            deadline=now+140;
            return line;
        }
        if (candidate != null) {
            if (targetId != candidate.getKey()) {
                targetId = candidate.getKey();
                System.out.printf("CRIMSON_TARGET team=%d tick=%d id=%d%n", c.team().teamId, now, targetId);
            }
            goal = candidate.getValue().at;
            return goal;
        }
        if (targetId >= 0) {
            targetId = -1;
            goal = null;
        }
        if (goal != null && now < deadline && !routes.visible(c, goal) && distance(point(lead), goal) > 130)
            return goal;
        if (goal != null) visited.put(goal, now);
        // Only divert an unengaged column when the first pass has failed to locate a base.
        PointF scout = plan == null || spottedBase || now < 12000 || now - lastContact < 1800
                ? null : plan.opening.candidates().stream()
                .filter(q -> !visited.containsKey(q) && !routes.visible(c, q)
                        && LandNavigation.reachesNear(c, lead, q, 160))
                .min(Comparator.comparingDouble(q -> distance(point(lead), q))).orElse(null);
        if (!crossed && !visited.containsKey(center) && LandNavigation.reachesNear(c, lead, center, 160)) {
            goal = center;
        } else if (scout != null) {
            goal = scout;
        } else if (!spottedBase && !visited.containsKey(farSide) && LandNavigation.reachesNear(c, lead, farSide, 160)) {
            goal = farSide;
        } else {
            goal = search.stream().filter(p -> !routes.visible(c, p) && LandNavigation.reachesNear(c, lead, p, 160))
                    .min(Comparator.comparingDouble(p -> distance(point(lead), p) - .4 * distance(home, p)
                            + (pools.contains(p) ? -330 : 0) - .33 * Math.min(10000, now - visited.getOrDefault(p, -10000))))
                    .orElse(farSide);
        }
        deadline = now + 900 + Math.round(2.6f * distance(point(lead), goal));
        return goal;
    }

    private void chooseScout(AiContext c, List<OrderableUnit> force, List<OrderableUnit> guards, PointF push) {
        if (scoutGoal != null && c.tick() < scoutDeadline && !routes.visible(c, scoutGoal)
                && force.stream().anyMatch(u -> u.objectId == scoutId)) return;
        if (scoutGoal != null) visited.put(scoutGoal, c.tick());
        scoutDeadline = c.tick() + 5000;
        scoutId = -1;
        scoutGoal = pools.stream().filter(p -> !routes.visible(c, p) && distance(p, push) > 520)
                .min(Comparator.comparingDouble(p -> visited.getOrDefault(p, -10000) + .45 * distance(p, center))).orElse(null);
        if (scoutGoal == null) return;
        force.stream().filter(u -> !guards.contains(u) && LandNavigation.reachesNear(c, u, scoutGoal, 155))
                .min(Comparator.comparingDouble(u -> distance(point(u), scoutGoal) - .6 * distance(point(u), push)))
                .ifPresent(u -> scoutId = u.objectId);
    }

    private void engage(AiContext c, OrderableUnit u, List<BaseUnit> seen, PointF dest) {
        BaseUnit selected = null;
        double best = Double.NEGATIVE_INFINITY;
        float nearest = Float.MAX_VALUE;
        OrderableUnit advancing = null;
        PointF here = point(u);
        for (BaseUnit e : seen) {
            float gap = distance(point(e), here);
            if (gap > 475 || !u.canAttackUnitType(e)) continue;
            boolean mobile = !e.r().isBuildingUnit();
            boolean danger = e instanceof OrderableUnit a && a.canAttackSurfaceUnits() && a.canAttack();
            if (mobile && danger && e instanceof OrderableUnit a && gap < nearest) {
                nearest = gap;
                advancing = a;
            }
            boolean inRange = u.isWithinEngagementRange(e);
            if (!inRange && plan!=null && plan.buildReserve() && u.r()==AiUnits.mechArtillery()
                    && plan.covered(point(e),0)) continue;
            if (!inRange && (gap > u.getEngagementRange(e) + 105
                    || !LandNavigation.reachesNear(c, u, point(e), 145))) continue;
            double score = (inRange ? 540 : 0) + (danger ? mobile ? 860 : 350 : 0)
                    + (e.r() == AiUnits.commandCenter() ? 180 : e.r().p() ? 130 : 0)
                    + (e.objectId == targetId ? 110 : 0) + (e.r() == AiUnits.builder() ? 190 : 0)
                    + (e.r() == AiUnits.mechMinigun() || e.r() == laser ? 260 : 0)
                    + (u.attackTarget == e ? 65 : 0) - .65 * gap - Math.min(290, (e.currentHealth + e.shield) * .15);
            if (column!=null) score+=column.priority(u,e,inRange);
            if (score > best) {
                best = score;
                selected = e;
            }
        }
        if (advancing != null && nearest < u.getEngagementRange(advancing) - 25
                && u.getEngagementRange(advancing) > advancing.getEngagementRange(u) + 42
                && (u.r() == laser && u.currentEnergy < 1.9f || u.currentHealth < u.maxHealth * .60f)
                && withdraw(c, u, advancing, seen)) return;
        if (selected != null) {
            attack(c, u, selected);
            return;
        }
        move(c, u, dest, true);
    }

    private boolean withdraw(AiContext c, OrderableUnit unit, OrderableUnit threat, List<BaseUnit> seen) {
        double away = Math.atan2(unit.posY - threat.posY, unit.posX - threat.posX);
        for (int side : new int[]{0, 1, -1}) {
            double angle = away + .70 * side;
            PointF p = new PointF(unit.posX + 83f * (float) Math.cos(angle), unit.posY + 83f * (float) Math.sin(angle));
            if (!c.canReach(unit, p.x, p.y) || MechPlaybook.dangerous(seen, p, 0)) continue;
            routes.march(c, List.of(unit), p, false);
            return true;
        }
        return false;
    }

    private void move(AiContext c, OrderableUnit u, PointF dest, boolean assault) {
        PointF reachable = MechPlaybook.reachableNear(c, u, dest, List.of(), 130f);
        if (reachable == null) reachable = MechPlaybook.reachableNear(c, u, dest, List.of(), 205f);
        if (reachable != null) routes.march(c, List.of(u), reachable, assault);
    }

    private static void attack(AiContext c, OrderableUnit u, BaseUnit target) {
        var wp = u.getCurrentWaypoint();
        if (wp == null || wp.getCommandType() != UnitCommandType.attack || wp.getTargetUnit() != target) {
            c.orders().attack(target, u);
        }
    }
}
