package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;

/** Don't replenish fixed defenses at the expense of the mobile force while the base is already covered. */
final class Tempo {
    final Town z;
    final boolean enabled,capital;
    int t,next,banked,cool,field,expand,quota,report;
    int surface,air,heavy,demand,facilities,forward,aa,rate;
    boolean land,unsafe,pause;
    Tempo(Town z){
        this.z=z;capital=z.has("seaInvest");enabled=capital||z.has("seaTempo");
    }
    void observe(List<OrderableUnit> own){
        if(!enabled || z.now<28000 || z.now<next)return;
        t=z.now;next=t+75;
        land=!z.p.islands && z.p.sea.seaRatio<.11f;
        if(z.has("seaFlex") && t<(z.has("seaResolve")?42900:39100))land=false;
        if(!land)return;
        facilities=surface=heavy=forward=air=aa=rate=0;
        for(var u:own)if(ready(u)){
            if(u.r().isBuildingUnit()){
                rate+=Math.round(u.getCreditIncomeRate());
                if(z.groundPlant(u.r()))facilities++;
            }else if(Clash.mobile(u) && u.getMovementType()!=UnitMovementType.WATER){
                int q=Math.round(Clash.value(u));
                if(hitsAir(u) && !hitsGround(u))aa+=q;
                if(!hitsGround(u))continue;
                if(u.i())air+=q;
                else surface+=q;
                if(u.r()==z.heavy || u.r()==AiUnits.mechMinigun() || u.r()==z.p.laser)heavy++;
                if(distance(point(u),z.home)>690)forward+=q;
            }
        }
        demand=Math.min(78000,4500+Math.max(1,rate)*132);
        unsafe=z.p.baseThreat() || z.response.localAir>3 || z.response.localGround>3;
        pause=!unsafe && !z.response.critical() && z.gunCount>=1 && z.aaCount>=1 && t<91900 &&
                surface+air<demand*.76f && z.bank<4800;
        if(unsafe || t>=banked || t>=96000 || rate<75)banked=0;
    }
    boolean allow(UnitType u){
        if(!land || unsafe || t<33800 || t>93000 || u==AiUnits.builder() || u==AiUnits.combatEngineer())return true;
        if(banked>t && z.bank<quota+u.c() && !z.response.critical())return false;
        if(u==z.p.fighter || u==z.fighter || u==AiUnits.mechMissile()){
            int need=z.has("seaResolve")?Math.max(3350,z.response.localAir*1750+z.flyers*970+z.airStrike*280):
                       Math.max(3900,z.flyers*1800+z.airStrike*620);
            if(aa>need && z.airCover>3 && surface+air<demand && aa>(surface+air)*.48f && z.flyers<z.airCover)return false;
        }
        return true;
    }
    boolean buy(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> available,CrimsonEconomy economy,List<BaseUnit> seen){
        if(!land || t<29800 || t>=94000 || rate<48)return false;
        if(t>=report){
            System.out.println("X_FLOW "+z.p.fieldTeam+" "+t+" "+rate+" "+surface+" "+air+" "+aa+" "+heavy+" "+demand);
            report=t+1800;
        }
        if(z.response.bigAir() && z.airCover<z.flyers+1 && z.response.localAir>1)return false;
        if(z.has("seaResolve") && t>=field && !unsafe && z.bank>1150 && z.bank<3800 && surface+air<demand*.65 &&
                heavy<3 && aa>=3550 && rate>90 && t%2200<610 && facilities>=1 && !z.response.critical()){
            // At most 10 seconds to fund the lead mech, released on warning or at the next cycle.
            return true;
        }
        if(t>=field && t>=34100 && (unsafe || surface+air<demand || forward<demand/4 && z.bank>6250)){
            field=t+145;
            var plants=z.sites.stream().filter(u->z.groundPlant(u.r()) && idle(u)).toList();
            if(heavy<Math.max(3,rate/27) || surface<demand*.55f){
                boolean guns=z.pressure>=4 || heavy==0 || heavy%3==1;
                UnitType type=guns?AiUnits.mechMinigun():z.p.laser;
                if(make(c,plants,type) || make(c,plants,z.heavy)){
                    field=t+260;return true;
                }
                if(heavy<2 && z.bank>2900)for(var u:plants)if(u.getUpgradeLevel()==1 && c.orders().tryUpgrade(u,null)){
                    field=t+360;return true;
                }
            }
            if(z.bank>=2350 && air<Math.max(5400,demand*.33f) && z.p.groundedAA()<3 && z.airfields>=1 &&
                    (z.pressure>1 || surface>2600 || z.bank>6400)){
                var fields=z.sites.stream().filter(u->u.r()==z.hangar && idle(u)).toList();
                if(make(c,fields,z.p.jetCount>=3 && z.bank>=4600?z.missile:z.p.jet)){field=t+350;return true;}
            }
            if(t>=expand && z.bank>=4900 && facilities<Math.min(5,1+rate/68) && plants.isEmpty() &&
                    !building(crew,z.mech) && !unsafe && z.p.incomeCount>=3){
                expand=t+1050;
                if(z.plots.build(c,available.stream().filter(w->!economy.assigned(w)).toList(),seen,z.mech))return true;
            }
        }
        if(!capital || unsafe || z.response.critical() || t<cool || rate<75 || z.p.incomeCount<2 ||
                surface+air<Math.min(18000,demand*.60f) && z.bank<7100 || t>85000)return false;
        int cash=z.bank;
        if(cash<1650 || z.army<5)return false;
        cool=t+145;
        for(int k=0;k<5;k++){
            UnitType from=switch(k){case 0->AiUnits.extractorT1();case 1->AiUnits.extractorT2();case 2->z.fab2;case 3->z.fab;default->AiUnits.extractorT3();};
            UnitType to=switch(k){case 0->AiUnits.extractorT2();case 1->AiUnits.extractorT3();case 2->z.fab3;case 3->z.fab2;default->AiUnits.extractorT3Overclocked();};
            int money=new int[]{1200,4000,7500,4400,8000}[k];
            if(k>=2 && z.now<42100 || k==4 && z.bank<11200)continue;
            OrderableUnit q=null;
            float best=k==0?1200:k==4?630:910;
            for(var u:z.sites)if(u.r()==from && idle(u) && u.currentHealth>=.96f*u.maxHealth && distance(z.home,point(u))<best &&
                    !MechPlaybook.dangerous(seen,point(u),340)){q=u;best=distance(z.home,point(u));}
            if(q==null)continue;
            if(cash>money+780 && c.orders().tryUpgrade(q,to)){
                System.out.println("X_GROW "+z.p.fieldTeam+" "+z.now+" "+to.v()+" "+rate);
                banked=0;cool=t+Math.max(620,Math.min(1860,170000/Math.max(1,rate)));return true;
            }
            if(cash>=money*.7 && cash<money+780 && surface+air>=demand*.85 && t>banked+850 && t%2700<650){
                quota=money+850;banked=t+365;
            }
            return false;
        }
        return false;
    }
}
