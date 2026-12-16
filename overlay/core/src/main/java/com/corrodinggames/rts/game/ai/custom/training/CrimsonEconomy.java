package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** Per-team worker assignments, construction and production for the local duel. */
final class CrimsonEconomy {
    private static final class Site {
        final PointF at;
        long worker = -1;
        int expires;
        int retry;
        boolean occupied;

        Site(PointF at) { this.at = at; }
    }

    private final LandNavigation paths = new LandNavigation();
    private final PointF home;
    private final PointF center;
    private final List<Site> sites;
    private final UnitType laser = AiUnits.resolve("mechLaser");
    private final boolean rich = GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier >= 1.7f;
    private int airUntil;
    private int airRaidUntil;
    private final UnitType airship = AiUnits.resolve("missileAirship");
    private int nextPlacement;
    private int nextDispatch;
    private int nextRepair;
    private int nextTech;
    private int nextWorker;
    private int nextReport;
    private int placementOffset;
    private int earlyAircraft;
    private boolean earlyScreen;
    private final UnitType scoutShip = AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);

    private final TidePlan plan;
    private final TideIndustry industry;

    private final ExpansionPolicy<Site> expansion;

    CrimsonEconomy(PointF home, PointF center, List<PointF> deposits, TidePlan plan, int team) {
        this.plan = plan;
        expansion = plan == null ? null : ExpansionPolicy.open(team, plan);
        industry = plan == null ? null : new TideIndustry(plan, this);
        this.home = home;
        this.center = center;
        sites = deposits.stream().map(Site::new).toList();
    }

    private static boolean mine(BaseUnit u) { return u.r().p() || u.r() == AiUnits.extractorT1(); }
    private static boolean plant(BaseUnit u) { return u.r() == AiUnits.mechFactory() || u.r() == AiUnits.mechFactoryT2(); }
    private static boolean ready(BaseUnit u) { return u.buildProgress >= 1f; }
    static boolean idle(OrderableUnit u) {
        return ready(u) && u instanceof FactoryQueueInterface queue && queue.dy();
    }
    private static boolean free(OrderableUnit u) {
        var wp = u.getCurrentWaypoint();
        if (wp == null) return true;
        if (wp.getCommandType() != UnitCommandType.repair) return false;
        var target = wp.getTargetUnit();
        return target == null || ready(target) && target.currentHealth >= target.maxHealth * .99f;
    }
    static boolean building(List<OrderableUnit> crew, UnitType type) {
        return crew.stream().anyMatch(w -> {
            var wp = w.getCurrentWaypoint();
            return wp != null && wp.getCommandType() == UnitCommandType.build && wp.getBuildUnitType() == type;
        });
    }
    private static boolean danger(List<BaseUnit> seen, PointF at, float margin) {
        return MechPlaybook.dangerous(seen, at, margin);
    }
    private static void log(AiContext c, String event, UnitType type) {
        System.out.printf("CRIMSON_%s team=%d tick=%d type=%s credits=%.0f%n",
                event, c.team().teamId, c.tick(), type.v(), c.credits());
    }

    void update(AiContext c, List<OrderableUnit> own, List<BaseUnit> seen) {
        int now = c.tick();
        List<OrderableUnit> workers = own.stream().filter(u -> (u.r() == AiUnits.builder()
                || plan != null && u.r() == AiUnits.combatEngineer()) && ready(u)).toList();
        List<OrderableUnit> plants = own.stream().filter(CrimsonEconomy::plant).toList();
        List<OrderableUnit> mines = own.stream().filter(CrimsonEconomy::mine).toList();
        List<OrderableUnit> income = mines.stream().filter(CrimsonEconomy::ready).toList();
        List<OrderableUnit> hubs = own.stream().filter(u -> u.r() == AiUnits.commandCenter()).toList();
        if (plan != null) {
            plan.observe(c, own, seen, mines);
            boolean runway=plan.maritime && income.size()>=2 && now<2900
                    && !building(workers,AiUnits.airFactory()) && AiUnits.count(own,AiUnits.airFactory())==0
                    && workers.stream().anyMatch(CrimsonEconomy::free);
            if (!runway && expand(c, workers, mines, seen, plan.front + plan.jetCount, plan.baseThreat())) return;
            List<OrderableUnit> idle = workers.stream().filter(CrimsonEconomy::free)
                    .filter(w -> sites.stream().noneMatch(s -> s.worker == w.objectId)).toList();
            industry.update(c, own, seen, workers, idle, plants, income, hubs);
            return;
        }
        int guns = AiUnits.count(own, AiUnits.mechMinigun());
        int lasers = AiUnits.count(own, laser);
        int army = guns + lasers;
        int flying = (int) seen.stream().filter(e -> e.getMovementType() == UnitMovementType.AIR && e.canAttack()).count();
        if (flying > 0) airUntil = now + 3300;
        if (flying >= 3) airRaidUntil = now + 4800;
        boolean air = now < airUntil;
        boolean alarm = danger(seen, home, 240f);
        boolean contest = alarm || income.stream().anyMatch(m -> danger(seen, point(m), 195f));
        if (now >= nextReport) {
            nextReport = now + 1800;
            System.out.printf("CRIMSON_STATUS team=%d tick=%d mines=%d workers=%d plants=%d guns=%d lasers=%d money=%.0f%n",
                    c.team().teamId, now, income.size(), workers.size(), plants.size(), guns, lasers, c.credits());
        }

        // Travel and repairs can run in parallel. Only one new paid order per economy callback.
        if (expand(c, workers, mines, seen, army, alarm)) return;
        List<OrderableUnit> available = workers.stream().filter(CrimsonEconomy::free)
                .filter(w -> sites.stream().noneMatch(s -> s.worker == w.objectId)).toList();
        if (now >= nextRepair && !available.isEmpty()) {
            nextRepair = now + 65;
            if (assist(c, available, own, seen)) return;
        }
        int desired = Math.min(7, 2 + Math.min(2, income.size()) + army / 3);
        if (now >= nextWorker && workers.size() < desired && AiUnits.count(own, AiUnits.builder()) < desired
                && (workers.size() < 2 || (!alarm && (rich || army > 0) && c.credits() >= 1150))) {
            if (make(c, hubs, AiUnits.builder()) || hubs.isEmpty() && make(c, plants, AiUnits.builder())) {
                nextWorker = now + 300;
                return;
            }
        }
        if (now < 5400 && seen.stream().anyMatch(e -> e instanceof OrderableUnit u
                && u.canAttackFlyingUnits() && u.canAttack() && u.r() != AiUnits.commandCenter()
                && u.getMovementType() != UnitMovementType.AIR)) earlyScreen = true;
        boolean opening = rich && now < 4800 && !alarm && !air && !earlyScreen;
        if (opening && !mines.isEmpty() && now < 1550 && AiUnits.count(own, AiUnits.airFactory()) == 0
                && !building(workers, AiUnits.airFactory()) && place(c, available, seen, home, AiUnits.airFactory(), 510)) return;
        if (plants.isEmpty() && !building(workers, AiUnits.mechFactory()) && !available.isEmpty()
                && (!mines.isEmpty() || now > 1200)) {
            if (place(c, available, seen, home, AiUnits.mechFactory(), 560)) return;
            if (now > 2400 && place(c, available, seen, point(available.getFirst()), AiUnits.mechFactory(), 300)) return;
        }

        if (alarm && defend(c, own, workers, available, seen, home, false)) return;
        int guards = AiUnits.count(own, AiUnits.mechMissile());
        if (opening && earlyAircraft < 6 && make(c, own.stream().filter(u -> u.r() == AiUnits.airFactory()).toList(), scoutShip)) {
            earlyAircraft++;
            return;
        }
        if ((now < airRaidUntil || army >= 4 && c.credits() >= 1900 || army >= 2 && AiUnits.count(own, AiUnits.airFactory()) > 0)
                && airForce(c, own, workers, available, army, seen, flying)) return;
        if (air && lasers + guards < Math.min(3, Math.max(1, flying))
                && make(c, plants, AiUnits.mechMissile())) return;
        if (air && defendAir(c, own, workers, available, seen, income)) return;

        boolean advanced = plants.stream().anyMatch(p -> p.r() == AiUnits.mechFactoryT2() && ready(p));
        if (!advanced) {
            if ((alarm || !rich && now < 5100) && AiUnits.count(own, AiUnits.mechGun()) < (alarm ? 5 : 2)
                    && make(c, plants, AiUnits.mechGun())) return;
            if (upgrade(c, plants, AiUnits.mechFactory(), AiUnits.mechFactoryT2())) return;
        }
        if (army == 0 && advanced && make(c, plants, air && laser != null ? laser : AiUnits.mechMinigun())) return;
        if (c.credits() >= 950 && (army > 0 || advanced || contest || income.size() >= 3)) {
            for (OrderableUnit mine : income) {
                PointF at = point(mine);
                if (distance(at, home) < 430 || distance(at, center) > distance(home, center) * .80f && !danger(seen, at, 310f)) continue;
                if (defend(c, own, workers, available, seen, at, false)) return;
            }
        }
        if (army == 0) return;
        if (!alarm && c.credits() >= (contest ? 3600 : 1750) && improveMines(c, income, seen, true)) return;
        if (!advanced) return;

        int capacity = (int) plants.stream().filter(p -> p.r() == AiUnits.mechFactoryT2()).count();
        boolean saturated = plants.stream().noneMatch(CrimsonEconomy::idle);
        if (!alarm && army >= 2 && c.credits() >= 4500 && now >= nextTech) {
            if (upgrade(c, plants, AiUnits.mechFactory(), AiUnits.mechFactoryT2())) return;
            if (plants.size() < Math.min(6, 1 + income.size()) && !building(workers, AiUnits.mechFactory())
                    && (saturated || c.credits() >= 8300) && !available.isEmpty()) {
                PointF site = income.stream().map(MechPlaybook::point)
                        .filter(p -> !danger(seen, p, 260f) && available.stream().anyMatch(w -> distance(point(w), p) <= 390))
                        .min(Comparator.comparingDouble(p -> distance(p, center))).orElse(home);
                if (place(c, available, seen, site, AiUnits.mechFactory(), 490)
                        || place(c, available, seen, home, AiUnits.mechFactory(), 600)) return;
            }
            if ((saturated || army >= 3 || income.size() < 3) && improveMines(c, income, seen, false)) return;
        }
        if (c.credits() > 11500 && capacity >= 2 && !alarm && army >= 4
                && !building(workers, AiUnits.fabricatorT1()) && now >= nextTech) {
            if (upgrade(c, own, AiUnits.fabricatorT1(), AiUnits.fabricatorT2())
                    || upgrade(c, own, AiUnits.fabricatorT2(), AiUnits.fabricatorT3())) return;
            if (place(c, available, seen, home, AiUnits.fabricatorT1(), 550)) return;
        }

        boolean wantLaser = laser != null && (lasers < guns || air && lasers < guns + 2);
        if (wantLaser && make(c, plants, laser)) return;
        if (!wantLaser || alarm && !air) make(c, plants, AiUnits.mechMinigun());
    }

    private boolean airForce(AiContext c, List<OrderableUnit> own, List<OrderableUnit> workers,
                             List<OrderableUnit> available, int army, List<BaseUnit> seen, int flying) {
        List<OrderableUnit> hangars = own.stream().filter(u -> u.r() == AiUnits.airFactory()).toList();
        boolean raid = c.tick() < airRaidUntil;
        int desired = (raid && flying >= 6 || army >= 8) ? 2 : 1;
        if (hangars.size() < desired && !building(workers, AiUnits.airFactory())
                && (hangars.isEmpty() || c.credits() >= 3000)) {
            if (place(c, available, seen, home, AiUnits.airFactory(), 510)) return true;
            if (!available.isEmpty() && place(c, available, seen, point(available.getFirst()), AiUnits.airFactory(), 300))
                return true;
        }
        int guards = AiUnits.count(own, AiUnits.heavyInterceptor());
        for (OrderableUnit h : hangars) {
            if (!idle(h)) continue;
            if (h.getUpgradeLevel() == 1) {
                if (c.orders().tryUpgrade(h, null)) {
                    log(c, "UPGRADE", AiUnits.airFactory());
                    return true;
                }
                continue;
            }
            if (raid && guards < Math.clamp(flying, 4, 12) && make(c, List.of(h), AiUnits.heavyInterceptor())) return true;
            if (army >= 4 && AiUnits.count(own, airship) < Math.min(14, army + 2) && make(c, List.of(h), airship)) return true;
        }
        return false;
    }

    private boolean improveMines(AiContext c, List<OrderableUnit> income, List<BaseUnit> seen, boolean cheap) {
        for (OrderableUnit mine : income) {
            if (!idle(mine) || danger(seen, point(mine), 140f)) continue;
            UnitType next = cheap ? (mine.r() == AiUnits.extractorT1() ? AiUnits.extractorT2() : null)
                    : mine.r() == AiUnits.extractorT2() ? AiUnits.extractorT3()
                    : mine.r() == AiUnits.extractorT3() && c.credits() >= 9500 ? AiUnits.extractorT3Overclocked() : null;
            if (next != null && upgrade(c, List.of(mine), mine.r(), next)) return true;
        }
        return false;
    }

    private boolean expand(AiContext c, List<OrderableUnit> workers, List<OrderableUnit> mines,
                           List<BaseUnit> seen, int army, boolean alarm) {
        int now = c.tick();
        for (Site s : sites) {
            if (paths.visible(c, s.at)) {
                s.occupied = seen.stream().anyMatch(e -> mine(e) && distance(point(e), s.at) < 38);
            }
            if (s.worker < 0) continue;
            OrderableUnit w = workers.stream().filter(u -> u.objectId == s.worker).findFirst().orElse(null);
            if (mines.stream().anyMatch(m -> distance(point(m), s.at) < 38)) {
                s.worker = -1;
                continue;
            }
            boolean ambush = danger(seen, s.at, 95f) || w != null && danger(seen, point(w), 50f);
            if (w == null || s.occupied || ambush || now > s.expires) {
                s.retry = now + (w == null || ambush ? 2300 : 1000);
                s.worker = -1;
                if (w != null && distance(point(w), home) > 240f) {
                    PointF retreat = MechPlaybook.reachableNear(c, w, home, seen, 110);
                    if (retreat != null) c.orders().move(retreat.x, retreat.y, w);
                }
                continue;
            }
            var order = w.getCurrentWaypoint();
            if (plan!=null && plan.islands && !plan.maritime && w.r()==AiUnits.combatEngineer()
                    && distance(s.at,home)<distance(home,center)*1.32 && distance(point(w),s.at)<890)
                plan.protect(s.at);
            if (order != null && order.getCommandType() == UnitCommandType.build) continue;
            if (paths.visible(c, s.at) && distance(point(w), s.at) < 164f
                    && c.orders().tryBuildBuilding(AiUnits.extractorT1(), s.at.x, s.at.y, w)) {
                log(c, "BUILD", AiUnits.extractorT1());
                return true;
            }
            PointF approach = MechPlaybook.reachableNear(c, w, s.at, seen, 75f);
            if (approach != null) paths.march(c, List.of(w), approach, false);
        }

        boolean cluster=plan!=null && plan.cluster;
        if (now < nextDispatch || alarm && !mines.isEmpty() && !cluster) return false;
        nextDispatch = now + (cluster ? 25 : 50);
        int claims = (int) sites.stream().filter(s -> s.worker >= 0).count();
        int limit = plan != null ? (now < 1450 ? 1 : army == 0 ? plan.rich ? 4 : 3 : 14)
                : now < 1450 ? 1 : army == 0 ? (rich ? 4 : 2) : 10;
        if (plan!=null && !plan.islands && !plan.shortList && !alarm) {
            limit=now<1500 ? (plan.nearby>=2 ? Math.min(3,plan.nearby) : 2) : now<3000 ? 4 : 14;
        }
        if (cluster) limit=plan.maritime ? sites.size() : Math.max(limit,plan.nearby);
        if (plan!=null && plan.remoteFields && !alarm && now<3000) limit=workers.size()<3 && now<1500?1:4;
        if (plan!=null && plan.islands && mines.size()>=3 && now>6000) limit=sites.size();
        if (claims >= (cluster ? 7 : 3) || claims + mines.size() >= limit) return false;
        Site best = null;
        OrderableUnit lead = null;
        double score = Double.MAX_VALUE;
        int teacher = -1;
        int unsafe = 0;
        if (expansion != null) expansion.reset();
        for (OrderableUnit w : workers) {
            if (!free(w) || industry!=null && industry.fleet.assigned(w)
                    || sites.stream().anyMatch(s -> s.worker == w.objectId)) continue;
            for (Site s : sites) {
                if (s.worker >= 0 || s.retry > now || s.occupied || plan != null && plan.contested(s.at)
                        || mines.stream().anyMatch(m -> distance(point(m), s.at) < 38f)
                        || danger(seen, s.at, 145f) || !LandNavigation.reachesNear(c, w, s.at, 75f)
                        && !(cluster && LandNavigation.reachesNear(c,w,s.at,20))) continue;
                float d = distance(point(w), s.at);
                float depth = distance(home, s.at);
                if (plan!=null && !plan.islands && !plan.shortList && now<1450 && depth>925) continue;
                boolean secured = paths.visible(c, s.at);
                boolean explorer=plan!=null && plan.islands && w.r()==AiUnits.combatEngineer();
                if (alarm && depth>540 && !explorer) continue;
                if (!explorer && depth > distance(home, center) * 1.49f && !secured && army < 2) continue;
                // Development ablation. Keep speculative pathfinding out of the live route cache.
                if (expansion != null && expansion.checkRoute() && !seen.isEmpty()) {
                    PointF approach = MechPlaybook.reachableNear(c,w,s.at,seen,75f);
                    if (approach==null && cluster) approach=MechPlaybook.reachableNear(c,w,s.at,seen,20f);
                    if (approach==null || new LandNavigation().sampledRoute(w,approach,now).stream()
                            .anyMatch(q -> danger(seen,q,70))) {
                        unsafe++;
                        continue;
                    }
                }
                double cost = d + .26 * depth + (secured ? -160 : 0);
                if (plan!=null && plan.remoteFields && now<3600 && depth<distance(home,center)*1.18f
                        && sites.stream().anyMatch(q->q!=s && distance(s.at,q.at)<300))
                    cost-=claims+mines.size()==1 ? 920:760;
                if (explorer && depth<580 && distance(home,point(w))<600) cost+=1500;
                if (explorer && depth>580 && distance(point(w),home)<700
                        && plan.pools.size()>14) {
                    // Send the next engineer to another unclaimed shore, unless a local mine needs replacing.
                    boolean crossing=sites.stream().anyMatch(a->a.worker>=0 && a.worker!=w.objectId
                            && distance(a.at,s.at)<500);
                    if (crossing && !plan.recentlyLost(s.at)) cost+=880;
                }
                if (cluster && depth<590 && !explorer) cost-=360;
                // Secure local production first, then break close expansion decisions by travel time.
                if (plan != null && now < 9000 && mines.size() >= 2) cost += .45 * plan.opening.mineCost(s.at);
                if (!cluster && claims + mines.size() == 2 && !secured) cost -= Math.min(1000f, distance(s.at, center)) * .80;
                if (plan != null && plan.recentlyLost(s.at)) cost -= secured ? 440 : 140;
                if (expansion != null) {
                    int neighbors = 0;
                    boolean claimedNearby = false;
                    for (Site other : sites) if (other != s) {
                        float gap = distance(other.at,s.at);
                        if (gap < 300) neighbors++;
                        if (gap < 500 && other.worker >= 0) claimedNearby = true;
                    }
                    int index = expansion.add(w, s, s.at, now, (float)c.credits(), workers.size(),
                            mines.size(), claims, army, alarm, secured, explorer, neighbors, claimedNearby, seen);
                    if (cost < score) teacher = index;
                }
                if (cost < score) {
                    lead = w;
                    best = s;
                    score = cost;
                }
            }
        }
        if (unsafe>0) System.out.println("CT3_MASK "+now+" "+unsafe+" "+(best==null));
        if (best == null) return false;
        if (expansion != null) {
            var choice = expansion.choose(teacher);
            best = choice.site();
            lead = choice.worker();
        }
        PointF target = MechPlaybook.reachableNear(c, lead, best.at, seen, 75f);
        if (target==null && cluster) target=MechPlaybook.reachableNear(c,lead,best.at,seen,20f);
        if (target == null || !seen.isEmpty() && paths.sampledRoute(lead, target, now).stream()
                .anyMatch(p -> danger(seen, p, 70))) {
            best.retry = now + 1100;
            if (expansion != null) expansion.trace(now, false);
            return false;
        }
        if (expansion != null) expansion.trace(now, true);
        best.worker = lead.objectId;
        best.expires = now + 1500 + Math.round(distance(point(lead), target) * 2.3f);
        System.out.printf("CRIMSON_DISPATCH team=%d tick=%d id=%d x=%.0f y=%.0f%n",
                c.team().teamId, now, lead.objectId, best.at.x, best.at.y);
        if (paths.visible(c, best.at) && distance(point(lead), best.at) < 320f
                && c.orders().tryBuildBuilding(AiUnits.extractorT1(), best.at.x, best.at.y, lead)) {
            log(c, "BUILD", AiUnits.extractorT1());
            return true;
        }
        paths.march(c, List.of(lead), target, false);
        return false;
    }

    boolean assist(AiContext c, List<OrderableUnit> available, List<OrderableUnit> own, List<BaseUnit> seen) {
        for (OrderableUnit w : available) {
            OrderableUnit target = own.stream().filter(u -> u != w && (!ready(u) || u.currentHealth < .93f * u.maxHealth)
                            && distance(point(w), point(u)) < (ready(u) ? 190 : plan!=null && plan.third && c.tick()>2500 ? 440 : 160)
                            && w.canRepairTarget(u)
                            && (plan==null || !plan.third || distance(point(w),point(u))<160
                                || LandNavigation.reachesNear(c,w,point(u),100))
                            && (!danger(seen, point(u), 35f) || distance(point(w), point(u)) < 100f))
                    .min(Comparator.comparingDouble(u -> distance(point(w), point(u)) - (ready(u) ? 0 : 120))).orElse(null);
            if (target != null) {
                c.orders().repair(target, w);
                return true;
            }
        }
        return false;
    }

    private boolean defendAir(AiContext c, List<OrderableUnit> own, List<OrderableUnit> workers,
                              List<OrderableUnit> available, List<BaseUnit> seen, List<OrderableUnit> mines) {
        for (BaseUnit e : seen) {
            if (e.getMovementType() != UnitMovementType.AIR || !e.canAttack()) continue;
            if (distance(point(e), home) < 550 && defend(c, own, workers, available, seen, home, true)) return true;
            for (OrderableUnit m : mines) {
                if (distance(point(e), point(m)) < 470 && defend(c, own, workers, available, seen, point(m), true)) return true;
            }
        }
        return false;
    }

    boolean defend(AiContext c, List<OrderableUnit> own, List<OrderableUnit> workers,
                           List<OrderableUnit> available, List<BaseUnit> seen, PointF site, boolean air) {
        UnitType tower = air ? AiUnits.antiAirTurret() : AiUnits.turretT1();
        if (tower == null || building(workers, tower)) return false;
        for (OrderableUnit u : own) {
            if (!u.r().isBuildingUnit() || u.r() == AiUnits.commandCenter() || distance(site, point(u)) > 190f
                    || !u.canAttack() || !(air ? u.canAttackFlyingUnits() : u.canAttackSurfaceUnits())) continue;
            return (c.credits() > 2600 || danger(seen, site, 220f))
                    && upgrade(c, List.of(u), tower, air ? AiUnits.antiAirTurretT2() : AiUnits.turretT2Gun());
        }
        return place(c, available, seen, site, tower, 330f);
    }

    boolean place(AiContext c, List<OrderableUnit> available, List<BaseUnit> seen,
                          PointF at, UnitType type, float radius) {
        if (type == null || c.tick() < nextPlacement || c.credits() < type.c()) return false;
        List<OrderableUnit> local = new ArrayList<>(available);
        local.sort(Comparator.comparingDouble(w -> distance(point(w), at)));
        double forward = Math.atan2(center.y - home.y, center.x - home.x);
        for (OrderableUnit w : local) {
            if (distance(point(w), at) > radius) break;
            for (int slot = 0; slot < 28; slot++) {
                double angle = forward + (placementOffset + (slot % 2 == 0 ? 1 : -1) * ((slot + 1) / 2)) * Math.PI / 7;
                float reach = slot < 14 ? 104 : 158;
                float x = AiMapGraph.tileCenterX(AiMapGraph.worldToTileX(at.x + reach * (float) Math.cos(angle)));
                float y = AiMapGraph.tileCenterY(AiMapGraph.worldToTileY(at.y + reach * (float) Math.sin(angle)));
                PointF tile = MechFactoryAssignment.constructionPoint(type, x, y);
                if (!paths.visible(c, tile) || !c.canReach(w, x, y) || danger(seen, tile, 0f)
                        || sites.stream().anyMatch(s -> distance(s.at, tile) < 81)) continue;
                if (c.orders().tryBuildBuilding(type, tile.x, tile.y, w)) {
                    log(c, "BUILD", type);
                    nextPlacement = c.tick() + 95;
                    placementOffset = (placementOffset + 3) % 14;
                    return true;
                }
            }
        }
        return false;
    }

    boolean upgrade(AiContext c, List<OrderableUnit> own, UnitType from, UnitType to) {
        if (to == null) return false;
        for (OrderableUnit u : own) {
            if (u.r() == from && idle(u) && c.orders().tryUpgrade(u, to)) {
                log(c, "UPGRADE", to);
                nextTech = c.tick() + 225;
                return true;
            }
        }
        return false;
    }

    static boolean make(AiContext c, List<OrderableUnit> plants, UnitType type) {
        if (type == null || c.credits() < type.c()) return false;
        for (OrderableUnit p : plants) {
            if (idle(p) && c.orders().tryProduceUnit(type, p)) {
                log(c, "TRAIN", type);
                return true;
            }
        }
        return false;
    }
}
