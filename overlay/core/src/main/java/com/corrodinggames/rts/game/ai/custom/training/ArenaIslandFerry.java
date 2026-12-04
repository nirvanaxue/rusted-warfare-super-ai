package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import com.corrodinggames.rts.gameFramework.utility.GameViewUtils;
import io.github.rwx.geometry.PointF;

import java.util.List;

/** Experimental one-off logistics on disconnected land, no fixture or enemy-state access. */
final class ArenaIslandFerry {
    private final PointF home;
    private final List<PointF> deposits;
    private final boolean earlyWindow;
    private record Landing(PointF mine, PointF drop, short region) {}
    private Landing landing;
    private PointF pickup;
    private OrderableUnit plant, craft, worker;
    private int opened=-1,next;
    private boolean closed, orderedShip, orderedWorker, reached, returning;
    ArenaIslandFerry(float x,float y,List<PointF> deposits,boolean earlyWindow) {
        this.earlyWindow=earlyWindow;
        home=new PointF(x,y);
        this.deposits=deposits;
    }
    boolean leases(OrderableUnit u) {return !closed && u==worker;}
    private static double d(float x,float y,PointF to) {return Math.hypot(x-to.x,y-to.y);}
    private static short region(float x,float y,UnitMovementType mode) {return GameViewUtils.b(x,y,mode);}
    private static boolean danger(PointF at,List<BaseUnit> foes,int radius) {
        return foes.stream().anyMatch(u->u.canAttack() && d(u.posX,u.posY,at)<radius);
    }
    private static boolean armedGuard(OrderableUnit u) {
        return u.buildProgress>=1 && !u.r().isBuildingUnit() && u.canAttack()
                && u.getMovementType()!=UnitMovementType.AIR;
    }
    private void log(AiContext c,String action) {
        System.out.printf("RWAI_ISLAND_FERRY team=%d tick=%d order=%s%n",c.team().teamId,c.tick(),action);
    }
    private Landing choose(PointF from, List<BaseUnit> seen) {
        short land=region(from.x,from.y,UnitMovementType.LAND);
        short water=region(from.x,from.y,UnitMovementType.HOVER);
        if(land<=0 || water<=0) return null;
        Landing best=null;
        double distance=1800;
        for(var mine:deposits) {
            double span=d(home.x,home.y,mine);
            if(span<260 || span>=distance || danger(mine,seen,400)
                    || seen.stream().anyMatch(e->e.r().p() && d(e.posX,e.posY,mine)<55)) continue;
            for(int i=0;i<8;i++) {
                double a=i*Math.PI/4;
                var p=new PointF(mine.x+95*(float)Math.cos(a),mine.y+95*(float)Math.sin(a));
                short dst=region(p.x,p.y,UnitMovementType.LAND);
                if(dst<=0 || dst==land || region(p.x,p.y,UnitMovementType.HOVER)!=water) continue;
                boolean roomy=true;
                for(int dx=-32;dx<=32;dx+=32) for(int dy=-32;dy<=32;dy+=32)
                    roomy &= region(p.x+dx,p.y+dy,UnitMovementType.LAND)==dst;
                if(!roomy) continue;
                best=new Landing(mine,p,dst);distance=span;break;
            }
        }
        return best;
    }
    /** Yield to ordinary spending unless an actual new order was submitted. */
    boolean advance(AiContext c,List<OrderableUnit> own,List<BaseUnit> visible,boolean airAlert,UnitType extractor) {
        if(closed || c.tick()<next || extractor==null) return false;
        int tick=c.tick();
        next=tick+90;
        if(opened<0) {
            if(tick<(earlyWindow?550:1700) || tick>6600 || airAlert || danger(home,visible,540)) return false;
            if(!earlyWindow && own.stream().noneMatch(u->u.r().p() && u.buildProgress>=1)) return false;
            plant=own.stream().filter(u->u.r()==UnitTypeEnum.landFactory && u.buildProgress>=1
                    && u instanceof FactoryQueueInterface q && q.dy())
                    .filter(u->d(u.posX,u.posY,home)<420).findFirst().orElse(null);
            if(plant==null) return false;
            pickup=own.stream().filter(u->u.r().l() && u.buildProgress>=1 && d(u.posX,u.posY,home)<380)
                    .map(u->new PointF(u.posX,u.posY)).findFirst().orElse(home);
            landing=choose(pickup,visible);
            if(landing==null) return false;
            var upgrade=plant.validateActionId(plant.cm());
            if(plant.getUpgradeLevel()<2) {
                if(upgrade==null || !AiUpgrades.isUpgradeAction(plant,upgrade)
                        || c.credits()<upgrade.getPrice().a()+300
                        || !c.orders().tryUpgradeAction(plant,upgrade)) return false;
                opened=tick;log(c,"upgrade");return true;
            }
            opened=tick;
        }
        if(plant.isDead || tick>opened+10500 || airAlert || danger(home,visible,540)
                || danger(landing.drop,visible,420) || danger(landing.mine,visible,375)) returning=true;
        if(craft!=null && craft.isDead) {closed=true;return false;}
        if(returning) {
            if(craft==null || worker==null || worker.isDead || worker.transportContainer!=craft) {
                if(worker!=null && !worker.isDead && worker.getCurrentWaypoint()!=null) c.orders().stop(worker);
                closed=true;log(c,"abort");return false;
            }
            return moveOrUnload(c,pickup);
        }
        if(craft==null) {
            craft=own.stream().filter(u->u.r()==UnitTypeEnum.hovercraft && u.buildProgress>=1
                    && d(u.posX,u.posY,home)<460).findFirst().orElse(null);
            if(craft==null) {
                if(orderedShip || plant.getUpgradeLevel()<2 || c.credits()<UnitTypeEnum.hovercraft.c()+300) return false;
                if(!c.orders().tryProduceUnit(UnitTypeEnum.hovercraft,plant)) return false;
                orderedShip=true;log(c,"purchase");return true;
            }
            if(!c.canReach(craft,landing.drop.x,landing.drop.y)) {closed=true;log(c,"route_invalid");return false;}
        }
        if(worker==null) {
            var builders=own.stream().filter(u->u.r().l() && u.buildProgress>=1
                    && !u.canNotBeGivenOrdersByPlayer() && d(u.posX,u.posY,home)<440).toList();
            if(builders.size()<2) {
                if(!orderedWorker && c.credits()>=UnitTypeEnum.builder.c()+300
                        && c.orders().tryProduceUnit(UnitTypeEnum.builder,plant)) {
                    orderedWorker=true;log(c,"extra_builder");return true;
                }
                return false;
            }
            if(own.stream().filter(ArenaIslandFerry::armedGuard).count()<4) return false;
            worker=builders.stream().filter(u->u.getCurrentWaypoint()==null && craft.d(u,false))
                    .filter(u->d(u.posX,u.posY,new PointF(craft.posX,craft.posY))<360)
                    .findFirst().orElse(null);
            if(worker==null) return false;
            pickup=new PointF(worker.posX,worker.posY);log(c,"load");
            c.command(worker).setLoadIntoTarget(craft);return true;
        }
        if(worker.isDead) {closed=true;return false;}
        if(worker.transportContainer==craft) return moveOrUnload(c,landing.drop);
        if(region(worker.posX,worker.posY,UnitMovementType.LAND)==landing.region) {
            if(!reached) {reached=true;log(c,"arrived");}
            if(own.stream().anyMatch(u->u.r().p() && d(u.posX,u.posY,landing.mine)<46)) {
                if(own.stream().anyMatch(u->u.r().p() && u.buildProgress>=1 && d(u.posX,u.posY,landing.mine)<46)) {
                    closed=true;log(c,"mine_ready");
                }
                return false;
            }
            if(ArenaAllocator.mayPlace(c,landing.mine.x,landing.mine.y)
                    && c.orders().tryBuildBuilding(extractor,landing.mine.x,landing.mine.y,worker)) {
                log(c,"build");next=tick+360;return true;
            }
            return false;
        }
        if(!reached && worker.getCurrentWaypoint()==null && craft.d(worker,false)) {
            c.command(worker).setLoadIntoTarget(craft);return true;
        }
        return false;
    }
    private boolean moveOrUnload(AiContext c,PointF target) {
        if(d(craft.posX,craft.posY,target)>25) {
            c.orders().move(target.x,target.y,craft);return true;
        }
        if(!craft.isTransportUnloadingActive() && craft.getUnloadActionId()!=null) {
            c.orders().stop(craft);
            c.orders().action(craft.getUnloadActionId(),craft);
            log(c,returning?"return_unload":"unload");return true;
        }
        return false;
    }
}
