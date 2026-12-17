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

/** Visible land pressure takes priority over generic air production. Keep a mobile reserve
 * between incoming armor and the nearest productive district, including on mixed maps. */
final class FieldReserve {
    final Town z;
    final boolean skirmish,foundry,focus,cadence,opening,assembly;
    int firstPlant,firstVehicle,firstWorker,firstPlane,shop,lightTank;
    int deadline,watch,post,print,train,shift,expand,upgrade,window;
    int bodies,armor,heavy,mechs,fighters,shield,anti,ground,cash,near,income,push,gunships;
    int landPower,airPower,shielded;
    PointF front;
    boolean lane;
    FieldReserve(Town town){
        z=town;skirmish=z.has("seaSkirmish");foundry=z.has("seaFoundry");
        focus=z.has("seaFocus");cadence=z.has("seaCadence");
        opening=z.has("seaFlight");assembly=z.has("seaFlank");
    }
    boolean urgent(){return deadline>z.now && z.now>4900;}
    boolean shortage(){
        return lane && z.now>=9700 && z.now<=80500 && z.p.incomeCount>=2 &&
            (ground<Math.min(32000,3000+income*85) || ground<anti*.88f && ground<32000);
    }
    void observe(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!skirmish && !foundry && !focus && !cadence && !opening && !assembly || z.now<2500 || z.now<watch)return;
        int t=z.now;watch=t+50;
        lane=!z.p.islands && (z.p.sea.seaRatio<.15 || z.p.sea.remote*2<=z.p.pools.size());
        ground=anti=income=heavy=mechs=gunships=fighters=lightTank=0;
        for(var u:own)if(ready(u)){
            if(u.r().isBuildingUnit()){income+=Math.round(u.getCreditIncomeRate());continue;}
            if(!Clash.mobile(u) || u.getMovementType()==UnitMovementType.WATER)continue;
            if(hitsGround(u))ground+=Math.round(Clash.value(u));else anti+=Math.round(Clash.value(u));
            if(u.r()==z.heavy)heavy++;
            if(u.r()==UnitTypeEnum.tank)lightTank++;
            if(u.r()==AiUnits.mechMinigun() || u.r()==AiUnits.mechFlame())mechs++;
            if(u.r()==z.strike)gunships++;
            if(u.i() && !hitsGround(u))fighters++;
        }
        int land=0,air=0;
        bodies=armor=shield=near=0;
        float best=Float.MAX_VALUE;
        for(var v:seen){
            if(!ready(v) || v.r().isBuildingUnit() || !v.canAttack())continue;
            float d=distance(point(v),z.home);
            if(d>1850)continue;
            if(v.i()){
                if(hitsGround(v))air+=Math.round(Clash.value(v));
                if(hitsAir(v))shield++;
                continue;
            }
            if(!hitsGround(v) || v.getMovementType()==UnitMovementType.WATER)continue;
            bodies++;if(d<850)near++;
            if(v.r()==z.heavy || v.r()==AiUnits.mechMinigun() || v.r()==AiUnits.mechFlame())armor++;
            if(hitsAir(v) && v.r()!=z.heavy)shield++;
            land+=Math.round(Clash.value(v));
            if(d<best){best=d;front=point(v);}
        }
        if(t>deadline)landPower=0;
        if(t>push){airPower=0;shielded=0;}
        if(air>0 || shield>0){airPower=Math.max(air,airPower);shielded=Math.max(shielded,shield);push=t+1250;}
        if(armor>=3 || bodies>=6 || near>=2 && land>2400 || land>=9000 && best<1250){
            deadline=t+1340;landPower=Math.max(land,landPower);
        }
        if(urgent() && t>=print){
            System.out.println("R_BREAK "+z.p.fieldTeam+" "+t+" "+armor+" "+landPower+" "+ground+" "+anti);
            print=t+850;
        }
    }
    boolean allow(UnitType type){
        if(type!=z.fighter && type!=z.p.fighter && type!=AiUnits.mechMissile())return true;
        if(z.airCover<3 || airPower>anti*.85f || z.response.localAir>=4)return true;
        if(skirmish && urgent() && anti>3800 && (ground<1.45*landPower || ground<anti))return false;
        return !(foundry && shortage() && !z.p.baseThreat() && anti>Math.max(4600,ground*.65f));
    }
    boolean buy(AiContext c,CrimsonEconomy e,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        int t=z.now;
        if((opening || assembly) && lane && t>=2550 && t<53500 && z.p.incomeCount>=2 && z.response.localAir<4){
            if(opening && t<13500 && !z.p.baseThreat()){
                if(t>=firstWorker && z.workers<Math.min(6,z.p.incomeCount+1) && z.bank>=1150 &&
                    z.p.pools.size()>z.p.incomeCount+2 && make(c,z.sites.stream().filter(u->u.r()==AiUnits.commandCenter()).toList(),AiUnits.builder())){
                    firstWorker=t+520;return true;
                }
                if(z.airfields>0 && t>=firstPlane && z.airStrike<3 && z.bank>=850 && (z.airCover>0 || shielded<2) &&
                    make(c,z.sites.stream().filter(u->u.r()==z.hangar).toList(),z.strike)){
                    firstPlane=t+485;return true;
                }
            }
            if(assembly && !z.workshop.pauseArmor() && t>=5500 && (z.airCover>=1 || z.attack>0 || t>=9600) && z.p.incomeCount>=3 &&
               (z.attack<14 || ground<Math.min(38000,5500+income*110)) && (airPower<=anti+1400 || z.aaCount>=2)){
                List<OrderableUnit> bases=z.sites.stream().filter(u->u.r()==z.land).toList();
                int wanted=income>=125 && z.attack>=5?2:1;
                if(t>=firstPlant && bases.size()<wanted && z.bank>=(bases.isEmpty()?1250:3250) && !building(crew,z.land) && !free.isEmpty()){
                    firstPlant=t+280;
                    if(e.place(c,free,seen,z.home,z.land,490))return true;
                }
                for(var u:bases)if(idle(u)){
                    if(u.getUpgradeLevel()<2 && z.bank>=2000 && c.orders().tryUpgrade(u,null))return true;
                    if(t<firstVehicle)continue;
                    boolean guns=u.getUpgradeLevel()>=2;
                    if(!guns && (lightTank>=3 || z.bank>=1250 || heavy>0))continue;
                    UnitType type=guns?z.heavy:UnitTypeEnum.tank;
                    if(make(c,List.of(u),type)){
                        firstVehicle=t+(urgent()?75:income>120?185:365);
                        System.out.println("R_ARMOR "+z.p.fieldTeam+" "+t+" "+type.v());return true;
                    }
                }
            }
        }
        if(t<4950)return false;
        boolean rush=skirmish && urgent();
        boolean regular=foundry && shortage() && z.response.localAir<=3 && !z.p.baseThreat();
        boolean safe=!z.p.baseThreat() && !urgent() && z.response.localAir<2 && z.pressure<4;
        if(cadence && t>=6800 && t<=64500 && safe && z.attack>=(lane?2:3) && z.p.incomeCount>=3 &&
             z.bank>=1550 && t>=upgrade && ground>Math.min(12000,900+income*32)){
            upgrade=t+110;
            for(int k=0;k<2;k++){
                var old=k==0?AiUnits.extractorT1():AiUnits.extractorT2();
                var next=k==0?AiUnits.extractorT2():AiUnits.extractorT3();
                if(k==1 && (z.bank<4350 || t<9700 || ground<Math.min(21000,3300+income*35)))break;
                OrderableUnit safest=null;float dist=k==0?1710:940;
                for(var u:z.sites)if(u.r()==old && idle(u) && Clash.life(u)>.85f){
                    float dx=distance(point(u),z.home);
                    if(dx<dist && !MechPlaybook.dangerous(seen,point(u),315)){safest=u;dist=dx;}
                }
                if(safest!=null && c.orders().tryUpgrade(safest,next)){
                    upgrade=t+(k==0?420:930);
                    System.out.println("R_INCOME "+z.p.fieldTeam+" "+t+" "+k);return true;
                }
            }
        }
        if(!rush && !regular)return false;
        if(rush && t>=post && z.bank>=620 && front!=null){
            post=t+100;
            if(z.gunCount<Math.min(6,1+landPower/4500) && !building(crew,z.gun) &&
               e.place(c,free,seen,z.home,z.gun,390)){post=t+310;return true;}
            for(var u:z.posts)if(u.r()==z.gun && idle(u) && z.bank>=1100 &&
                    c.orders().tryUpgrade(u,z.gun2)){post=t+145;return true;}
        }
        if(t<train)return false;
        var jets=z.sites.stream().filter(u->u.r()==z.hangar && idle(u)).toList();
        var mech=z.sites.stream().filter(u->u.r()==AiUnits.mechFactoryT2() && idle(u)).toList();
        var land=z.sites.stream().filter(u->u.r()==z.land && idle(u)).toList();
        boolean groundHeavy=shielded>=3 || gunships>=Math.max(3,landPower/2400) || regular && ground>4400;
        if(rush && !groundHeavy && make(c,jets,z.strike)){train=t+75;return true;}
        if(t>=shop && z.bank>=2100)for(var u:land)if(u.getUpgradeLevel()==1 && c.orders().tryUpgrade(u,null)){
            shop=t+350;return true;
        }
        if(z.bank>=z.heavy.c() && make(c,land,z.heavy)){train=t+(rush?50:200);return true;}
        if(!mech.isEmpty() && z.bank>=AiUnits.mechMinigun().c() && make(c,mech,AiUnits.mechMinigun())){
            train=t+(rush?110:290);return true;
        }
        if((rush || z.airCover>=3 && z.attack<=3) && gunships<Math.max(5,landPower/1650) &&
                make(c,jets,z.strike)){train=t+(rush?75:200);return true;}
        if((rush && z.bank>=1000 || regular && z.bank>=2300 && z.army>=3) && t>=expand &&
            z.sites.stream().noneMatch(u->u.r()==z.land) && !building(crew,z.land) && !free.isEmpty()){
            expand=t+235;
            if(e.place(c,free,seen,z.home,z.land,450))return true;
        }
        return false;
    }
    List<OrderableUnit> counter(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!focus || !urgent() || front==null || z.now<4900 || near==0 && distance(front,z.home)>1320)return army;
        var targets=new ArrayList<BaseUnit>();
        for(var v:seen)if(!v.i() && hitsGround(v) && !v.r().isBuildingUnit() && ready(v) &&
                distance(point(v),z.home)<1390 && v.getMovementType()!=UnitMovementType.WATER)targets.add(v);
        if(targets.isEmpty())return army;
        targets.sort(Comparator.comparingDouble(v->distance(point(v),z.home)+Clash.life(v)*150));
        var out=new ArrayList<OrderableUnit>();
        boolean send=z.now>=shift;if(send)shift=z.now+65;
        int n=0;
        for(var u:army){
            if(!hitsGround(u) || !ready(u) || distance(point(u),z.home)>2100 || !u.canAttackUnitType(targets.get(0))){
                out.add(u);continue;
            }
            if(!send)continue;
            BaseUnit pick=targets.get(n++/4%Math.min(6,targets.size()));
            float score=Float.MAX_VALUE;
            for(var v:targets)if(u.canAttackUnitType(v) && u.isWithinEngagementRange(v)){
                float rank=Clash.life(v)*120+distance(point(v),z.home)*.4f-(u.attackTarget==v?90:0);
                if(rank<score){score=rank;pick=v;}
            }
            var wp=u.getCurrentWaypoint();
            if(!u.canAttackUnitType(pick) || wp!=null && wp.getTargetUnit()==pick)continue;
            if(score<Float.MAX_VALUE || u.i() || c.canReach(u,pick.posX,pick.posY))c.orders().attack(pick,u);
        }
        return out;
    }
}
