package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitType;
import com.corrodinggames.rts.game.units.UnitTypeEnum;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;

import java.util.List;

/** One bounded real engine purchase for a worker whose movement can reach offshore mines. */
final class ArenaIslandBridge {
    private final float homeX,homeY;
    private final UnitType worker;
    private final boolean cashOnly;
    private static final int CASH_PROTECTION_FLOOR = 1200;
    private int started=-1,next;
    private boolean completed,abandoned;

    ArenaIslandBridge(float homeX,float homeY,boolean cashOnly) {
        this.cashOnly=cashOnly;
        this.homeX=homeX;
        this.homeY=homeY;
        worker=AiUnits.resolve("combatEngineer");
    }

    boolean isBridgeWorker(OrderableUnit u) {return worker!=null && u.r()==worker;}

    boolean budget(AiContext c,List<OrderableUnit> own,List<BaseUnit> visible,boolean airAlert) {
        int tick=c.tick();
        if(worker==null || completed || abandoned || tick<7200) return false;
        if(AiUnits.count(own,worker)>0) {completed=true;return false;}
        boolean danger=airAlert || visible.stream().anyMatch(u->u.canAttack() &&
                Math.hypot(u.posX-homeX,u.posY-homeY)<570);
        if(danger) {
            if(started>=0) abandoned=true;
            return false;
        }
        if(started<0) {
            if(tick>(cashOnly?36000:18000) || own.stream().filter(u->u.r().p()).count()!=1 ||
                    own.stream().filter(u->u.canAttack() && u.canExecuteMovementCommands()
                            && !u.r().isBuildingUnit() && u.buildProgress>=1).count()<6) return false;
            if(own.stream().noneMatch(u->u.r()==UnitTypeEnum.landFactory && u.buildProgress>=1)) return false;
            if(!cashOnly) {
                started=tick;
                System.out.printf("RWAI_ISLAND_BRIDGE team=%d tick=%d order=save%n",c.team().teamId,tick);
            }
        }
        if(!cashOnly && tick>started+21000) {abandoned=true;return false;}
        if(tick<next) return !cashOnly;
        next=tick+150;
        var factories=own.stream().filter(u->u.r()==UnitTypeEnum.landFactory && u.buildProgress>=1
                && !u.canNotBeGivenOrdersByPlayer()).toList();
        if(factories.isEmpty()) {abandoned=true;return false;}
        final int floor=cashOnly?CASH_PROTECTION_FLOOR:350;
        for(var factory:factories) {
            var selected=factory.getUnitAction(worker);
            if(selected==null || selected.isAiDisabled(factory) || selected.isNotAvailable(factory)) continue;
            if(factory instanceof FactoryQueueInterface f && !f.dy()) return !cashOnly;
            if(c.credits()<selected.getPrice().a()+floor) return !cashOnly;
            if(c.orders().tryProduceUnit(worker,factory)) {
                completed=true;
                System.out.printf("RWAI_ISLAND_BRIDGE team=%d tick=%d order=worker price=%d%n",
                        c.team().teamId,tick,selected.getPrice().a());
                return true;
            }
        }
        var factory=factories.get(0);
        if(factory instanceof FactoryQueueInterface f && !f.dy()) return !cashOnly;
        var upgrade=factory.validateActionId(factory.cm());
        if(upgrade==null || !AiUpgrades.isUpgradeAction(factory,upgrade)) {abandoned=true;return false;}
        if(c.credits()<upgrade.getPrice().a()+floor) return !cashOnly;
        if(c.orders().tryUpgradeAction(factory,upgrade)) {
            System.out.printf("RWAI_ISLAND_BRIDGE team=%d tick=%d order=tier-up price=%d%n",
                    c.team().teamId,tick,upgrade.getPrice().a());
            return true;
        }
        return !cashOnly;
    }
}
