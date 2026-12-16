package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.make;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.building;

/** Long-game spending. Reassess the economy before ordering replacements into attrition. */
final class ProductionCycle {
    final Town z;
    final boolean active,stock;
    final UnitType over=AiUnits.extractorT3Overclocked();
    int until,retry,invest,hire,deploy,train,built,planned,sample;
    int income,tier2,well,capacity,weight,skyLimit,shipCount;
    int demandAt,demand,shortfall;
    boolean shelter;
    ProductionCycle(Town t){
        z=t;active=t.has("seaVault");stock=t.has("seaHoldback");
    }
    boolean late(){
        if(z.ward && z.now<44500 && z.topFabs<5)return false;
        return z.now>=30000 && (z.fabs>=3 || z.p.incomeCount>=3 || z.topFabs>=1);
    }
    boolean guard(){
        return z.response.bigAir() || z.response.bigLand() && z.response.localGround>=3 || z.p.baseThreat();
    }
    void record(){
        if(!active && !stock)return;
        if(z.now<sample)return;
        sample=z.now+150;
        int amount=0;
        tier2=well=capacity=0;
        for(var u:z.sites)if(ready(u)){
            var r=u.r();
            if(Dispatch.isMine(u)){
                amount+=r==over?30:r==AiUnits.extractorT3()?20:r==AiUnits.extractorT2()?12:8;
                if(r==AiUnits.extractorT2())tier2++;
                if(r==AiUnits.extractorT3())well++;
            }
            if(z.generator(r))amount+=r==z.fab3?14:r==z.fab2?7:2;
            if(r==z.hangar && u.getUpgradeLevel()>=2)capacity++;
        }
        income=amount;
        shelter=guard();
        skyLimit=Math.max(Math.max(6,z.flyers+2),Math.max(z.p.observedAir(),z.airStrike/4));
        if(shelter || z.now>=until)planned=0;
    }
    boolean allow(UnitType type){
        if(!active || !late())return true;
        if(type==AiUnits.builder() || type==AiUnits.combatEngineer())return true;
        if(!shelter && planned>0 && z.bank<planned+type.c()+300)return false;
        if(type==z.fighter || type==z.p.fighter){
            if(z.response.bigAir())return true;
            if(z.response.bigLand() && z.airCover>=Math.max(4,z.flyers))return false;
            return z.airCover<skyLimit;
        }
        if(!shelter && z.fabs>=6 && z.airfields>=5 && z.attack>=6 && z.bank<13000){
            if(type==z.p.jet && z.p.jetCount>=5)return false;
            if((type==AiUnits.battleShip() || type==AiUnits.heavyBattleship()) &&
                   z.p.sea.ships>=4 && !z.p.navalPressure())return false;
        }
        return true;
    }
    private boolean save(int sum) {
        if(z.now<retry || z.attack<5 && z.army<13 || z.p.baseThreat() || shelter)return false;
        if(z.bank<sum*.20 && income<75)return false;
        planned=sum;until=z.now+Math.min(1050,300+sum*16/Math.max(1,income));
        retry=until+540;
        return true;
    }
    boolean step(AiContext c,CrimsonEconomy e,List<OrderableUnit> own,List<OrderableUnit> crew,
                 List<OrderableUnit> free,List<OrderableUnit> hubs,List<BaseUnit> seen){
        if(!active || !late() || shelter)return false;
        int t=z.now,money=z.bank;
        if(t>=invest){
            invest=t+150;
            if(expand(c,seen)){planned=0;return true;}
        }
        if(t>=hire && money>3000 && z.workers<Math.min(26,4+z.topFabs/3+z.p.incomeCount/2) &&
             free.stream().noneMatch(u->distance(point(u),z.home)<780 && !e.assigned(u))) {
            hire=t+570;
            if(make(c,hubs,AiUnits.builder()))return true;
        }
        int quota=Math.min(66,6+Math.max(0,t-30000)/1500);
        if(t>=built && z.fabs<quota && z.fabs-z.topFabs<9 &&
                !building(crew,z.fab) && (z.attack>=4 || z.fabs>=3 || money>12500)){
            built=t+325;
            if(money>=2750){
                if(z.plots.build(c,free.stream().filter(w->!e.assigned(w)).toList(),seen,z.fab)){
                    planned=0;return true;
                }
            }else if(z.fabs<14 || income<175)save(2200);
        }
        if(t>=deploy && (z.fabs>=3 || money>12000)){
            deploy=t+150;
            if(money>=3600)for(var u:z.sites)if(u.r()==z.hangar && idle(u) && u.getUpgradeLevel()==1 &&
                    c.orders().tryUpgrade(u,null))return true;
            if(money>6600 && z.airfields<Math.min(55,4+income/14) && z.airIdle<3 && !building(crew,z.hangar) &&
                  z.plots.build(c,free.stream().filter(w->!e.assigned(w)).toList(),seen,z.hangar))return true;
        }
        if(t<train || planned>0 || z.missile==null || income<65 || z.airfields<3 || z.airStrike>=440)return false;
        train=t+25;
        // The conventional planner still sees idle workshops on the other callbacks.
        if(money<4200 && z.airStrike>10 && z.fabs<6)return false;
        int required=Math.min(36,3+z.airStrike/6);
        UnitType order=z.airCover<required?z.fighter:z.missile;
        if(money<order.c())return false;
        for(var u:z.sites)if(u.r()==z.hangar && u.getUpgradeLevel()>=2 && idle(u) && make(c,List.of(u),order)){
            if(t%600==25)System.out.println("TOWN_BATCH "+z.p.fieldTeam+" "+t+" "+order.v());
            return true;
        }
        return false;
    }
    private boolean expand(AiContext c,List<BaseUnit> seen){
        // Upgrade the protected income nearest the base before adding more workshops.
        for(int k=0;k<4;k++){
            int n=(k+shortfall)%4;
            var from=n==0?AiUnits.extractorT2():n==1?z.fab:n==2?z.fab2:AiUnits.extractorT3();
            var to=n==0?AiUnits.extractorT3():n==1?z.fab2:n==2?z.fab3:over;
            if(to==null)continue;
            int cost=n==0?4000:n==1?4400:n==2?7500:8000;
            OrderableUnit choice=null;
            float best=n==0?1200:n==3?710:1120;
            for(var u:z.sites)if(u.r()==from && idle(u) && u.currentHealth>.92*u.maxHealth &&
                   distance(z.home,point(u))<best && !MechPlaybook.dangerous(seen,point(u),260)){
                choice=u;best=distance(z.home,point(u));
            }
            if(choice==null)continue;
            if(z.bank>=cost+440 && c.orders().tryUpgrade(choice,to)){
                invest=z.now+(z.topFabs>8?200:415);
                shortfall=(n+1)%4;
                System.out.println("TOWN_INVEST "+z.p.fieldTeam+" "+z.now+" "+to.v());return true;
            }
            if(z.bank<cost && save(cost))return false;
        }
        return false;
    }
}
