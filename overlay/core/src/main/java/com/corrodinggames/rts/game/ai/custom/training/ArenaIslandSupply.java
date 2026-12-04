package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitType;
import io.github.rwx.geometry.PointF;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** A cancellable expansion job with an explicit budget, not a standing troop quota. */
final class ArenaIslandSupply {
    private final float homeX,homeY;
    private final List<PointF> pools;
    private final Map<PointF,Integer> retryAfter = new IdentityHashMap<>();
    private record Project(OrderableUnit worker,PointF deposit,PointF approach,int until) {}
    private Project project;
    private int next;

    ArenaIslandSupply(float homeX,float homeY,List<PointF> pools) {
        this.homeX=homeX;
        this.homeY=homeY;
        this.pools=pools;
    }

    private static double distance(float x,float y,PointF p) {
        return Math.hypot(x-p.x,y-p.y);
    }

    private static boolean occupied(PointF p, List<? extends BaseUnit> units) {
        return units.stream().anyMatch(u->u.r().p() && distance(u.posX,u.posY,p)<45);
    }

    private static boolean enemyNear(PointF p,List<BaseUnit> contacts,double radius) {
        return contacts.stream().anyMatch(e->e.canAttack() && distance(e.posX,e.posY,p)<radius);
    }

    private void cancel(int tick) {
        if(project==null) return;
        retryAfter.put(project.deposit,tick+1350);
        project=null;
    }

    void abort(AiContext c) {
        if(project==null) return;
        var worker=project.worker;
        if(!worker.isDead && !worker.canNotBeGivenOrdersByPlayer() && worker.getCurrentWaypoint()!=null)
            c.orders().stop(worker);
        cancel(c.tick());
    }

    /** Return true only while this specific project owns the active spending decision. */
    boolean spend(AiContext c,List<OrderableUnit> own,List<BaseUnit> contacts,UnitType extractor,double multiplier) {
        int tick=c.tick();
        if(tick<4200 || extractor==null) return false;
        if(own.stream().filter(u->u.r().p()).count()>=3) { cancel(tick); return false; }
        var home=new PointF(homeX,homeY);
        if(enemyNear(home,contacts,405)) { abort(c); return false; }
        if(project!=null && (project.worker.isDead || occupied(project.deposit,own))) cancel(tick);
        if(project!=null && (tick>=project.until || occupied(project.deposit,contacts)
                || enemyNear(project.deposit,contacts,285))) abort(c);
        if(tick<next) return project!=null && c.credits()<extractor.c();
        next=tick+110;
        if(project==null) {
            double best=Double.NEGATIVE_INFINITY;
            for(var worker:own) {
                if(!worker.r().l() || worker.buildProgress<1 || worker.canNotBeGivenOrdersByPlayer()
                        || !worker.canExecuteMovementCommands() || worker.getCurrentWaypoint()!=null) continue;
                for(var p:pools) {
                    double span=distance(worker.posX,worker.posY,p);
                    if(span>1900 || retryAfter.getOrDefault(p,0)>tick || occupied(p,own) || occupied(p,contacts)
                            || enemyNear(p,contacts,285)) continue;
                    PointF approach=ArenaAllocator.poolApproach(c,worker,p);
                    if(approach==null) continue;
                    double eta=span/Math.max(.4,worker.getMoveSpeed())/60+18;
                    double vision=ArenaAllocator.mayPlace(c,p.x,p.y)?1:.75;
                    double score=Math.max(0,125-eta)*12*multiplier*vision-extractor.c();
                    if(score>Math.max(90,best)) {
                        best=score;
                        project=new Project(worker,p,approach,tick+Math.max(2200,(int)((eta+26)*60)));
                    }
                }
            }
            if(project==null) return false;
            System.out.printf("RWAI_ISLAND_JOB team=%d tick=%d order=reserve x=%.0f y=%.0f expected=%.0f%n",
                    c.team().teamId,tick,project.deposit.x,project.deposit.y,best);
        }
        var worker=project.worker;
        var site=project.deposit;
        if(worker.getCurrentWaypoint()==null) {
            if(c.credits()>=extractor.c() && ArenaAllocator.mayPlace(c,site.x,site.y)
                    && c.orders().tryBuildBuilding(extractor,site.x,site.y,worker)) {
                System.out.printf("RWAI_ISLAND_JOB team=%d tick=%d order=build x=%.0f y=%.0f%n",
                        c.team().teamId,tick,site.x,site.y);
                cancel(tick);
                return true;
            }
            if(distance(worker.posX,worker.posY,project.approach)>40) {
                c.orders().move(project.approach.x,project.approach.y,worker);
                return true;
            }
        }
        // Let combat spending resume once this mine is funded; the caller
        // preserves the earmarked amount while this worker travels.
        return c.credits()<extractor.c();
    }

    boolean committed(OrderableUnit worker) { return project!=null && project.worker==worker; }
    int reserve(UnitType extractor) { return project==null || extractor==null ? 0 : extractor.c(); }
}
