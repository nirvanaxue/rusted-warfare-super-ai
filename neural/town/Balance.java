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

/** Choose which deficit to service first. Re-evaluate after the next production callback. */
final class Balance {
    final Town z;
    final boolean margin,front,tracks,estate,column,funds,combined;
    int invest,press,plant,stock,pace,protectUntil,reserve,armor;
    int groundCost,coverCost,landUnits,jet,art,rockets,water,income;
    int threatAt,skyAt,shieldAt,lastCheck;
    int recoverUntil;
    boolean correction(){return !z.has("seaResolve") || z.now<recoverUntil;}
    float enemyLand,enemySky,enemyFighter;
    boolean inland,alert;
    Balance(Town z){
        this.z=z;
        margin=z.has("seaMargin");front=z.has("seaFront");tracks=z.has("seaTracks");
        estate=z.has("seaEstate");
        column=z.has("seaColumn");
        funds=z.has("seaFunds");
        combined=z.has("seaCombined");
    }
    boolean on(){return margin || front || tracks || estate || column || funds || combined;}
    void observe(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!on() || z.now<9500 || z.now<lastCheck)return;
        lastCheck=z.now+100;
        inland=!z.p.islands && (z.p.sea.seaRatio<.065 || z.p.sea.remote*3<z.p.pools.size() && z.p.sea.seaRatio<.21);
        groundCost=coverCost=landUnits=jet=art=rockets=water=income=armor=0;
        for(var u:own)if(ready(u)){
            if(u.r().isBuildingUnit()){income+=Math.round(u.getCreditIncomeRate());continue;}
            if(!Clash.mobile(u))continue;
            if(u.getMovementType()==UnitMovementType.WATER){water++;continue;}
            if(!hitsGround(u)){coverCost+=Math.round(Clash.value(u));continue;}
            groundCost+=Math.round(Clash.value(u));
            if(u.r()==AiUnits.mechArtillery())art++;
            if(u.r()==AiUnits.mechMissile())rockets++;
            if(u.r()==z.p.jet)jet++;
            if(!u.i()){landUnits++;if(u.r()==z.heavy || u.r()==AiUnits.mechMinigun())armor++;}
        }
        int t=z.now;
        float ground=0,sky=0,screen=0;
        for(var v:seen)if(ready(v) && v.canAttack() && !v.r().isBuildingUnit()){
            if(v.i()){
                if(hitsGround(v))sky+=Clash.value(v);
                if(hitsAir(v))screen+=Clash.value(v);
            }else if(v.getMovementType()!=UnitMovementType.WATER){
                ground+=Clash.value(v);
                if(v.shield>200)shieldAt=t+2800;
            }
        }
        if(t>=threatAt)enemyLand=0;
        if(t>=skyAt){enemySky=0;enemyFighter=0;}
        if(ground>0){enemyLand=Math.max(ground,enemyLand*.92f);threatAt=t+1900;}
        if(sky+screen>0){enemySky=Math.max(sky,enemySky*.91f);enemyFighter=Math.max(screen,enemyFighter*.93f);skyAt=t+2200;}
        alert=z.p.baseThreat() || z.response.localAir>=4 || z.response.localGround>=4;
        if(column && z.has("seaResolve") && inland && t>=41000 && !alert && z.airCover>=4 &&
                enemySky<=coverCost && groundCost<Math.min(13500,Math.max(4000,coverCost*.7f)) &&
                (z.attack<=3 || surfaceWeak()))recoverUntil=t+1340;
        if(alert || z.bank>=reserve || t>=protectUntil)reserve=0;
    }
    private boolean surfaceWeak(){return landUnits<3 && enemyLand>=Math.max(3800,groundCost*.85f);}
    int goal(){return Math.min(52000,4200+income*100+Math.min(14500,(int)(enemyLand*.55f)));}
    boolean weak(){return groundCost<goal() || groundCost<coverCost*.76f && groundCost<22500;}
    boolean allow(UnitType kind){
        if(!on() || !correction() || z.now<14500 || !inland || alert || kind==AiUnits.builder() || kind==AiUnits.combatEngineer())return true;
        if(z.has("seaResolve") && z.now>=38500 && z.now<98000 && (kind==z.fighter || kind==z.p.fighter) &&
               !z.response.bigAir() && coverCost>=5000 && coverCost>Math.max(groundCost*.8,1.25*enemySky+enemyFighter*.6))return false;
        if((column || combined || funds) && z.now>=33200 && z.now<92000){
            if(reserve>0 && z.now<protectUntil && z.bank<reserve && !z.response.critical())return false;
            if((column || combined) && (kind==z.fighter || kind==z.p.fighter || kind==AiUnits.mechMissile())){
                int desired=Math.min(34,3+z.airStrike/3+(int)((enemySky*.95f+enemyFighter*.65f)/1200));
                if(z.airCover>=desired && (z.airCover*2>z.attack || z.attack<9))return false;
            }
        }
        if(margin && reserve>0 && z.now<protectUntil && z.bank<reserve+kind.c() && !weak())return false;
        if(!front || !weak() || z.now<18000)return true;
        if(kind==z.fighter || kind==z.p.fighter || kind==AiUnits.mechMissile()){
            float floor=Math.max(3300,enemySky*1.35f+enemyFighter*.72f+800);
            if(coverCost>floor && coverCost>groundCost*.57f && z.airCover>=3)return false;
        }
        return true;
    }
    boolean protect(){
        if(!correction())return false;
        if((column || combined || funds) && inland && z.now>=33800 && z.now<75400 && !alert &&
                !z.response.critical() && z.aaCount>=1 && z.gunCount>=1 && z.bank<4300 &&
                (reserve>0 && z.now<protectUntil || groundCost<Math.min(45500,7000+income*100) && (column || combined)))return true;
        if(!front || !inland || z.now<18500 || z.now>95000 || alert || z.bank>=5200 || !weak())return false;
        return z.aaCount>=1 && z.gunCount>=1 && !z.response.critical() && z.fabs>0;
    }
    boolean buy(AiContext c,List<OrderableUnit> own,List<OrderableUnit> crew,List<OrderableUnit> available,
                List<BaseUnit> seen,CrimsonEconomy e){
        if(!on() || !correction() || z.now<14500 || !inland || z.now<pace)return false;
        int t=z.now,bank=z.bank;
        pace=t+50;
        if(z.p.incomeCount<2 && z.fabs==0 && bank<5100)return false;
        if((column || combined || funds) && t>=33200 && t<=92000){
            if(replenish(c,crew,available,e,seen))return true;
        }
        if(front && t>=18000 && t>=press && weak() && (coverCost>=1950 || z.pressure>0 || z.army>=4)){
            press=t+125;
            if(army(c))return true;
        }
        if(tracks && t>20500 && t<89000 && t>=plant && enemySky<coverCost*1.45f+1800 && (weak() || bank>6700)){
            plant=t+175;
            if(z.industry.armored(c,crew,available.stream().filter(w->!e.assigned(w)).toList(),seen,
                    enemyLand>1500 || armor<3 && z.p.incomeCount>=3))return true;
        }
        if(alert || z.response.critical() || t<17400 || t>101000 || z.airCover<2 && groundCost<4000)return false;
        if(margin && t>=invest && (groundCost>=2850 || bank>7100) && bank>=1400){
            invest=t+175;
            if(mines(c,seen))return true;
        }
        if(estate && t>=stock && t>=23100 && z.p.incomeCount+z.fabs>=3 &&
                (groundCost>4200 || bank>8700) && bank>=(weak()?5400:3600) &&
                z.fabs<Math.min(17,1+(t-21500)/2850) && !building(crew,z.fab)){
            stock=t+300;
            if(z.plots.build(c,available.stream().filter(u->!e.assigned(u)).toList(),seen,z.fab)){
                stock=t+1050;return true;
            }
        }
        return false;
    }
    private boolean replenish(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> available,
                              CrimsonEconomy e,List<BaseUnit> seen){
        int t=z.now,bank=z.bank;
        int fieldFloor=Math.min(62000,Math.max(12500,8000+income*105));
        boolean urgent=groundCost<fieldFloor*.60f || z.pressure>landUnits+3 || z.attack<=4;
        boolean productive=income>=75 || z.bank>=7100;
        if(enemySky>coverCost*1.22+3500 && z.response.localAir>=3)return false;
        if(funds && !alert && !z.response.critical() && t>=invest && bank>=2250 &&
                (!urgent || groundCost>6500 && bank>6100 || z.airCover>=6 && bank>8600)){
            invest=t+180;
            if(mines(c,seen))return true;
            if(t>=stock && income<230 && z.fabs<6 && !building(crew,z.fab) && bank>=4900){
                stock=t+850;
                if(z.plots.build(c,available.stream().filter(w->!e.assigned(w)).toList(),seen,z.fab))return true;
            }
        }
        if(!(combined || column) || t<press || !productive && !urgent)return false;
        if(!urgent && (groundCost>=fieldFloor || bank<4600 && t<59900))return false;
        press=t+100;
        if(combined && t>=plant && (z.barracks==0 || z.attack<8 && armor<3 || z.armor>0)){
            plant=t+225;
            if(z.industry.armored(c,crew,available.stream().filter(w->!e.assigned(w)).toList(),seen,
                urgent || bank>=4550))return true;
        }
        var plants=z.sites.stream().filter(u->z.groundPlant(u.r()) && idle(u)).toList();
        var sky=z.sites.stream().filter(u->u.r()==z.hangar && idle(u) && u.getUpgradeLevel()>=2).toList();
        boolean siege=z.p.groundedAA()>1 || z.p.towerCount>1;
        boolean electric=t<shieldAt && enemyFighter<coverCost+2000 && z.p.groundedAA()<3;
        int buffer=urgent?100:1050;
        if(electric && jet<3 && train(c,sky,z.p.jet,buffer))return true;
        if(siege && art*4<landUnits && landUnits>=2 && train(c,plants,AiUnits.mechArtillery(),buffer))return true;
        if(train(c,plants,armor>=2 && (siege || armor%3==2)?z.p.laser:AiUnits.mechMinigun(),buffer))return true;
        if(train(c,plants,z.heavy,buffer))return true;
        if(urgent && !plants.isEmpty()){
            for(var u:plants)if(u.getUpgradeLevel()==1 && bank>=2450 && c.orders().tryUpgrade(u,null))return true;
        }
        if(urgent && z.p.groundedAA()<3 && enemyFighter<=coverCost+3800 && jet<Math.min(6,2+landUnits/2) &&
              train(c,sky,z.p.jet,buffer))return true;
        if((!siege || plants.isEmpty()) && train(c,sky,z.missile,buffer))return true;
        if(!alert && !z.response.critical() && bank>=1300 && t>=protectUntil+625 && income>=55 &&
               (z.airCover>3 || z.aaCount>=2) && (!plants.isEmpty() || !sky.isEmpty())){
            reserve=plants.isEmpty()?4050:5200;
            protectUntil=t+Math.min(795,Math.max(200,(reserve-bank)*23/income));
        }
        return false;
    }
    private boolean mines(AiContext c,List<BaseUnit> seen){
        int cash=z.bank;
        for(int k=0;k<4;k++){
            UnitType from=switch(k){case 0->AiUnits.extractorT1();case 1->AiUnits.extractorT2();case 2->AiUnits.extractorT3();default->z.fab;};
            UnitType to=switch(k){case 0->AiUnits.extractorT2();case 1->AiUnits.extractorT3();case 2->AiUnits.extractorT3Overclocked();default->z.fab2;};
            if(k==2 && z.now<26000 || k==3 && z.now<32500)continue;
            int price=switch(k){case 0->1200;case 1->4000;case 2->8000;default->4400;};
            float best=k==0?1390:k==2?685:1080;
            OrderableUnit next=null;
            for(var u:z.sites)if(u.r()==from && idle(u) && u.currentHealth>.94*u.maxHealth && distance(point(u),z.home)<best &&
                    !MechPlaybook.dangerous(seen,point(u),335)){
                best=distance(point(u),z.home);next=u;
            }
            if(next==null)continue;
            if(cash>=price+(weak()?1250:250) && c.orders().tryUpgrade(next,to)){
                invest=z.now+(k==0?325:820);reserve=0;stamp("yield",to);return true;
            }
            if(!weak() && cash>=price*.65 && z.now>=protectUntil+920 && income>=45){
                reserve=price+300;protectUntil=z.now+435;
            }
            if(k<2)return false;
        }
        return false;
    }
    private boolean army(AiContext c){
        int cash=z.bank;
        if(cash<800 || enemySky>coverCost*1.25f+3000 && !z.response.bigLand())return false;
        int buffer=alert || enemyLand>groundCost || groundCost<3400?0:550;
        boolean ranged=z.p.towerCount>=2 || z.p.standoff() || z.p.groundedAA()>1;
        boolean strike=z.now<shieldAt || enemyLand>Math.max(3200,groundCost);
        var ground=z.sites.stream().filter(u->z.groundPlant(u.r()) && idle(u)).toList();
        if(strike && jet<Math.max(2,armor) && enemyFighter<=coverCost*1.3f && z.p.groundedAA()<3 &&
           train(c,z.sites.stream().filter(u->u.r()==z.hangar && idle(u)).toList(),z.p.jet,buffer))return true;
        if(ranged && art<Math.min(5,armor/2+1) && landUnits>=2 && train(c,ground,AiUnits.mechArtillery(),buffer))return true;
        if(train(c,ground,ranged && armor>=2?z.p.laser:AiUnits.mechMinigun(),buffer))return true;
        if(train(c,ground,z.heavy,buffer))return true;
        if(cash>3150 && z.attack>=3)for(var u:ground)if(u.getUpgradeLevel()==1 && c.orders().tryUpgrade(u,null)){
            press=z.now+410;return true;
        }
        if(groundCost>=goal()*.70f && z.bank<4800)return false;
        var air=z.sites.stream().filter(u->u.r()==z.hangar && idle(u)).toList();
        if(z.p.groundedAA()<3 && (jet<5 || armor<2) && train(c,air,z.p.jet,buffer))return true;
        return cash>4850 && train(c,air,z.missile,buffer);
    }
    boolean train(AiContext c,List<OrderableUnit> factories,UnitType u,int floor){
        if(u==null || z.bank<floor+u.c() || !make(c,factories,u))return false;
        stamp("field",u);press=z.now+175;return true;
    }
    void stamp(String kind,UnitType u){
        System.out.println("X_BUY "+z.p.fieldTeam+" "+z.now+" "+kind+" "+u.v()+" "+income+" "+groundCost+" "+coverCost);
    }
}
