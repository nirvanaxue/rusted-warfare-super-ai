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

/** Match production to reachable routes, observed pressure and usable income. */
final class Foundry {
    private final Town z;
    private final boolean steel,stock,ratio;
    private int next,nextBuild,nextGround,workers,gate,nextPlant;
    private int tankPlants,advanced;
    Foundry(Town t){
        z=t;steel=z.has("seaSteel") || z.press;stock=z.has("seaStock") || z.hold;
        ratio=z.has("seaRatio") || z.press || z.hold;
    }
    boolean allow(UnitType type){
        if(z.hold && z.now<42500 && !z.p.baseThreat() && type!=AiUnits.builder() && type!=AiUnits.combatEngineer())return false;
        if(z.budget!=null && (z.budget.arm || z.budget.scale) && z.now>=8000 && !ratio){
            if(type==z.fighter || type==z.p.fighter){
                int ceiling=Math.max(3+z.attack/2,Math.max(z.flyers+1,z.p.observedAir()));
                if(!z.p.islands && z.pressure>=3 && z.attack<z.pressure)ceiling=Math.max(3,z.flyers+1);
                if(z.airCover>=ceiling)return false;
            }
        }
        if(!ratio || z.now<6000)return true;
        if(type==z.fighter || type==z.p.fighter) {
            int floor=z.p.islands?4:2;
            int need=Math.max(floor,z.flyers+Math.max(1,z.p.observedAir()/3));
            if(z.pressure>=4 && z.flyers<2 && z.attack<z.pressure)need=Math.min(need,3);
            int mix=Math.max(need,2+z.attack/(z.p.islands?2:3));
            return z.airCover<mix;
        }
        if(!z.p.islands && z.p.sea.remote*2<z.p.pools.size() && !z.p.navalPressure()
                && z.p.sea.ships>=1 && z.attack<9 &&
                (type==AiUnits.battleShip() || type==AiUnits.heavyBattleship()))return false;
        return true;
    }
    boolean prepare(AiContext c,List<OrderableUnit> own,List<OrderableUnit> crew,
                    List<OrderableUnit> free,List<BaseUnit> seen) {
        if(z.now<2400)return false;
        for(var u:z.sites){
            if(!Dispatch.isMine(u) || !idle(u) || distance(point(u),z.home)>1150)continue;
            var to=u.r()==AiUnits.extractorT1()?AiUnits.extractorT2():
                   u.r()==AiUnits.extractorT2()?AiUnits.extractorT3():
                   u.r()==AiUnits.extractorT3() && z.now>7000?AiUnits.extractorT3Overclocked():null;
            if(to!=null && c.orders().tryUpgrade(u,to))return true;
        }
        if(z.now>11800 && z.bank>2400 && z.fabs<12 && z.towers>=4) {
            if(compound(c,crew,free,List.of(),seen))return true;
        }
        if(z.now<24400 && z.towers>=3 && z.bank<4300 && z.p.incomeCount>0 && !z.p.baseThreat())return true;
        return false;
    }
    boolean update(AiContext c,CrimsonEconomy e,List<OrderableUnit> own,List<OrderableUnit> crew,List<OrderableUnit> idleCrew,
                   List<OrderableUnit> hubs,List<BaseUnit> seen) {
        int t=z.now;
        if(!steel && !stock && !ratio || t<next)return false;
        next=t+50;
        boolean danger=z.pressure>=3 || z.p.baseThreat();
        int made=z.p.incomeCount;
        var free=idleCrew.stream().filter(u->!e.assigned(u)).toList();
        if(stock && (z.hold?t>5700:t>(z.careful?34000:22700)) && made+z.fabs>=2 && z.bank>1800 && !z.p.baseThreat()) {
            if(compound(c,crew,free,hubs,seen))return true;
        }
        if(steel && !z.p.islands && t>(z.press?2900:5600) && (made>=2 || z.bank>3500 || danger) &&
                (t>=nextGround || danger && z.attack<4)){
            if(armored(c,crew,free,seen,danger))return true;
        }
        if(!z.hold && ratio && t>=5800 && danger && z.airCover>=2 && z.attack<Math.max(7,z.pressure)){
            var fields=z.sites.stream().filter(u->u.r()==z.hangar && idle(u) && u.getUpgradeLevel()>=2).toList();
            if(z.p.groundedAA()<=1 && make(c,fields,z.strike))return true;
            if(make(c,fields,z.p.jet))return true;
        }
        if(stock && t>=(z.hold?24500:z.careful?35600:27300) && made+z.fabs>=3){
            if(aviation(c,crew,free,seen))return true;
        }
        return false;
    }
    boolean compound(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<OrderableUnit> hubs,
                             List<BaseUnit> seen){
        int t=z.now;
        if(t<gate)return false;
        int room=z.hold?500:Math.min(3200,1100+z.army*15);
        if(z.p.raid() && z.airCover<z.flyers || !z.hold && z.attack<4 && z.bank<9000)return false;
        if(free.isEmpty() && z.bank>4100 && z.workers<4+z.p.incomeCount/2+z.fabs/4 && t>=workers &&
                make(c,hubs,AiUnits.builder())){workers=t+550;return true;}
        if(z.bank<room+2100)return false;
        gate=t+175;
        for(int k=0;k<2;k++){
            var from=k==0?z.fab:z.fab2;
            var to=k==0?z.fab2:z.fab3;
            if(z.bank<room+(k==0?4400:7600))continue;
            for(var u:z.sites)if(u.r()==from && idle(u) && u.currentHealth>=.94f*u.maxHealth &&
                !MechPlaybook.dangerous(seen,point(u),160) && c.orders().tryUpgrade(u,to)){
                System.out.println("TOWN_SCALE "+z.p.fieldTeam+" "+t+" "+(k+2));return true;
            }
        }
        if(z.fabs<Math.min(68,4+Math.max(0,t-21000)/(z.hold?1500:2550)) && z.fabs-z.topFabs<6
                && !building(crew,z.fab) && z.plots.build(c,free,seen,z.fab)){
            System.out.println("TOWN_SCALE "+z.p.fieldTeam+" "+t+" 1");return true;
        }
        return false;
    }
    boolean armored(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen,boolean danger) {
        int t=z.now;
        int money=z.bank;
        boolean funded=z.press || z.p.incomeCount>=3 && z.p.front>0 || danger && z.pressure>=3;
        if(!funded && money<5300)return false;
        nextGround=t+(z.press || danger || money>6400?50:200);
        int desire=z.press?1+t/6500:1+Math.max(0,z.p.incomeCount-3)/2+z.fabs/6;
        var plants=z.sites.stream().filter(u->u.r()==z.land).toList();
        tankPlants=plants.size();advanced=0;
        for(var u:plants)if(u.getUpgradeLevel()>=2)advanced++;
        if(t>=nextPlant && tankPlants<Math.min(14,desire) && !building(crew,z.land) &&
           (tankPlants==0 || money>4600 && advanced>0 && plants.stream().noneMatch(CrimsonEconomy::idle)) &&
           (money>2400 || z.press && tankPlants==0) && !free.isEmpty()) {
            nextPlant=t+300;
            if(z.plots.build(c,free,seen,z.land))return true;
        }
        for(var u:plants)if(idle(u) && u.getUpgradeLevel()==1 && money>=(danger || z.press?2000:3450)
                && c.orders().tryUpgrade(u,null))return true;
        if(!z.press && z.flyers>z.airCover+1 && z.p.interceptors<3 && money<4500)return false;
        int reserve=z.press || danger?0:z.fabs<2 && z.p.incomeCount<4?1800:900;
        if(z.armor<Math.max(8,4*(z.p.incomeCount+z.fabs)) && money>=reserve+z.heavy.c() &&
                make(c,plants,z.heavy)) {
            System.out.println("TOWN_TRAIN "+z.p.fieldTeam+" "+t+" heavy");return true;
        }
        return false;
    }
    boolean aviation(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen) {
        int t=z.now,money=z.bank;
        if (money<1500 || z.missile==null)return false;
        if (!z.hold && z.fabs<3 && z.bank<5500)return false;
        var fields=z.sites.stream().filter(u->u.r()==z.hangar).toList();
        int supply=z.topFabs*2+z.fabs+z.p.incomeCount;
        int cap=Math.min(52,3+supply/3);
        boolean surplus=money>15000 && supply>=10;
        if(t>=nextBuild && fields.size()<cap && !building(crew,z.hangar) &&
                (fields.size()<3 || z.airIdle<2 || surplus && z.airIdle<5) && money>4800){
            nextBuild=t+310;
            if(z.plots.build(c,free,seen,z.hangar))return true;
        }
        for(var f:fields)if(f.getUpgradeLevel()==1 && idle(f) && money>3000 && c.orders().tryUpgrade(f,null))return true;
        var advanced=fields.stream().filter(u->u.getUpgradeLevel()>=2 && idle(u)).toList();
        if(advanced.isEmpty())return false;
        int target=Math.min(560,14+supply*3);
        if(z.airStrike>=target)return false;
        if(z.airCover<Math.max(3,z.airStrike/5) && make(c,advanced,z.fighter))return true;
        boolean fill=z.airStrike<10 || z.bank>5600 || z.topFabs>7;
        if(fill && make(c,advanced,z.missile)){
            System.out.println("TOWN_TRAIN "+z.p.fieldTeam+" "+t+" fleet "+advanced.size());return true;
        }
        return false;
    }
}
