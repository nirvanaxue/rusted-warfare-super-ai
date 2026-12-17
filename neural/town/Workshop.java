package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;

/** Once there are enough cheap screens, protect a short window for a stronger
 * second rank. A close attack or falling income cancels the reserve. */
final class Workshop {
    private final Town z;
    private final boolean active,banked,early,delayed,selective;
    private int check,order,due,release,saving,site,alert,price;
    private int ranged,gauntlet,mills,upgraded,hostile,desired;
    private boolean land,pressure;
    Workshop(Town z){
        this.z=z;early=z.has("seaFormation");delayed=z.has("seaPhase");selective=z.has("seaDepthLine");
        banked=z.has("seaFoundryWindow")||early||delayed||selective;
        active=z.has("seaLine")||banked;
    }
    boolean hot(){return pressure || z.response.localGround>=3 || z.response.localAir>=3;}
    boolean working(){
        if(!active || !land || z.now<(early?7100:delayed?21400:12800) || z.now>85000)return false;
        if(selective && (z.field.income<85 || z.p.incomeCount<4 || z.now<16200 ||
              z.field.ground>Math.min(45000,6000+138*z.field.income) || z.field.airPower>z.field.anti+1300))return false;
        return true;
    }
    void sample(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!active || z.now<6400 || z.now<check)return;
        check=z.now+75;
        land=!z.p.islands && z.field.lane && z.p.sea.seaRatio<.185 && z.p.incomeCount>=2;
        if(!working()){saving=0;return;}
        ranged=gauntlet=mills=upgraded=hostile=0;
        for(var u:own)if(ready(u)){
            if(u.r()==AiUnits.mechMinigun())gauntlet++;
            if(u.r()==z.p.laser)ranged++;
            if(u.r()==z.mech || u.r()==AiUnits.mechFactoryT2())mills++;
            if(u.r()==AiUnits.mechFactoryT2())upgraded++;
        }
        int air=0;boolean urgent=false;
        for(var v:seen)if(ready(v) && v.canAttack() && !v.r().isBuildingUnit()){
            float d=distance(z.home,point(v));
            if(v.i() && hitsGround(v) && d<1600)air+=Math.round(Clash.value(v));
            if(d<805 && hitsGround(v))hostile+=Math.round(Clash.value(v));
            if(d<440 && hitsGround(v))urgent=true;
        }
        if(urgent || hostile>Math.max(3200,z.field.ground*.50f) ||
              air>Math.max(2500,z.field.anti*1.3f))alert=z.now+510;
        pressure=alert>z.now;
        desired=Math.min(16,2+z.field.income/45+z.field.armor/3);
        if(hot() || z.field.income<56 || z.now>=due || z.bank>=price || gauntlet+ranged>=desired)saving=0;
    }
    boolean pauseArmor(){
        if(!working() || hot())return false;
        if(selective && z.field.heavy<3 && z.field.anti<6400 && z.field.ground<7500)return false;
        if(early && z.p.incomeCount>=3 && z.attack>=2 && z.field.heavy>=1)return true;
        return z.field.heavy>=Math.min(6,2+z.field.income/75) ||
            mills>0 && z.field.income>=65 && (gauntlet+ranged<2 || z.field.heavy>gauntlet+ranged+1);
    }
    boolean allow(UnitType r){
        if(!working() || hot() || r==AiUnits.builder() || r==AiUnits.combatEngineer())return true;
        if(r==z.p.laser || r==AiUnits.mechMinigun())return true;
        if((r==z.fighter || r==z.p.fighter || r==AiUnits.mechMissile()) && z.airCover>=4 &&
              z.field.anti>Math.max(5400,Math.max(z.field.ground*.44f,z.field.airPower*1.32f+1300)) &&
              z.field.shielded<z.airCover && z.response.localAir==0 && gauntlet+ranged<desired)return false;
        return !banked || saving==0 || z.bank>=price+r.c();
    }
    boolean buy(AiContext c,CrimsonEconomy core,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!working() || !banked || hot() || z.field.income<56 || gauntlet+ranged>=desired)return false;
        int t=z.now;
        if(t<order)return saving>0;
        order=t+50;
        if(mills==0 && t>=site && z.bank>=1600 && z.p.incomeCount>=3 && z.attack>=2 &&
               !building(crew,z.mech) && !free.isEmpty()){
            site=t+420;
            if(core.place(c,free,seen,z.home,z.mech,530))return true;
        }
        if(mills==0 || z.workers<1 || (z.army<2 && z.field.income<90))return false;
        OrderableUnit factory=null;
        for(var u:z.sites)if(idle(u) && (u.r()==AiUnits.mechFactoryT2() || u.r()==z.mech && upgraded==0)){
            factory=u;break;
        }
        if(factory==null){saving=0;return false;}
        boolean tech=factory.r()==z.mech;
        boolean rear=z.p.laser!=null && (gauntlet>ranged || z.field.heavy>=3 && ranged==0 ||
            z.field.armor>=2 && ranged<=gauntlet || z.pressure<2 && z.flyers>1 && ranged<=gauntlet);
        UnitType type=tech?AiUnits.mechFactoryT2():rear?z.p.laser:AiUnits.mechMinigun();
        price=tech?4000:type.c();
        if(z.bank>=price){
            saving=0;
            if(tech?c.orders().tryUpgrade(factory,type):make(c,List.of(factory),type)){
                order=t+120;release=t+330;
                System.out.println("B_FORGE "+z.p.fieldTeam+" "+t+" "+type.v()+" "+z.bank+" "+z.field.ground);
                return true;
            }
            return false;
        }
        if(t>=release && z.bank>=Math.min(2100,price*.4f) && z.field.income>=65 && z.p.incomeCount>=3 &&
           (z.field.heavy>=2 || z.attack>=3 || z.airCover>=4 || z.field.income>=125)){
            due=t+Math.min(980,125+32*(price-z.bank)/Math.max(40,z.field.income));
            release=due+(early?360:selective?1350:710);
            saving=price;
        }
        return saving>0;
    }
}
