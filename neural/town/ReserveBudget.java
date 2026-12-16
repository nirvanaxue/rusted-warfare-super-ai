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

/** Small budget claims expire quickly. Upgrades and new plots share a cooldown. */
final class ReserveBudget {
    final Town z;
    int nextGuard,lastPlot,nextIncome,nextCrew,lastGrade;
    int favorUntil,top,advanced,coreMines;
    boolean arm,scale,fund;
    ReserveBudget(Town town){
        z=town;
        fund=z.has("seaYield");
        arm=z.has("seaDrive");
        scale=z.has("seaBays");
    }
    int tier(){
        int economy=(z.topFabs+top+z.fabs/2);
        return Math.min(16,(z.now>=26000 && z.p.incomeCount>=4?1:0)+Math.max(0,economy-3)/3);
    }
    boolean buildGuard(List<OrderableUnit> workers,boolean urgent){
        int t=z.now;
        if(t<nextGuard || z.bank<1250)return false;
        if(z.ward && !urgent && t<44000 && z.towers>=2 && z.bank<(z.attack>14?4800:7200))return false;
        int base=z.towers;
        boolean rich=tier()>=2 || z.bank>=9400;
        int cap=t<23700?2:t<39700?5:8+2*tier();
        if(urgent)cap+=2;
        int placing=0;
        for(var u:z.posts)if(!ready(u))placing++;
        if(placing>=(rich?2:1) || base>=cap && z.airUpgrade+z.gunUpgrade>=base)return false;
        if(t<24000){
            if(z.p.islands && z.p.sea.away==0 && t<20300 && z.bank<7300 && z.flyers<4)return false;
            if(z.attack<4 && !urgent && z.bank<6800)return false;
            if(!urgent && z.bank<4300 && z.towers>=1)return false;
            if(z.p.incomeCount<3 && !urgent && z.bank<5500)return false;
        }
        if(z.bank<2200 && !urgent && !rich && z.towers>=2)return false;
        return true;
    }
    void spent(boolean grade){
        int wait=z.now<26000?1640:tier()>6?370:tier()>=2?670:1030;
        if(z.ward && z.now<42000)wait+=650;
        nextGuard=z.now+wait;
    }
    boolean update(AiContext c,CrimsonEconomy core,List<OrderableUnit> own,List<OrderableUnit> crew,
                   List<OrderableUnit> available,List<OrderableUnit> hubs,List<BaseUnit> seen){
        if(!z.civic && !arm && !scale && !fund)return false;
        int t=z.now;int cash=z.bank;
        if(t<4200)return false;
        if(t>=nextIncome){
            top=advanced=coreMines=0;
            for(var u:z.sites)if(Dispatch.isMine(u) && ready(u)){
                coreMines++;
                if(u.r()!=AiUnits.extractorT1())advanced++;
                if(u.r()!=AiUnits.extractorT2() && u.r()!=AiUnits.extractorT1())top++;
            }
            nextIncome=t+175;
        }
        if(fund && t>=lastGrade && !z.p.baseThreat() && !z.p.raid() && coreMines>=2 &&
                (z.attack>=2 || z.airCover+z.p.sea.ships>=3 || cash>6500)) {
            if(invest(c,seen))return true;
        }
        if(arm && !z.p.islands && t>6800 && (z.pressure>=4 || z.p.incomeCount>=4 && cash>=4300 ||
                z.attack<=3 && z.airCover>=4 || z.armor>0 && cash>1800)){
            if(z.industry.armored(c,crew,available.stream().filter(w->!core.assigned(w)).toList(),seen,z.pressure>=3))return true;
        }
        if(z.civic && t>12000 && t>=nextCrew && cash>=3800 && !z.p.baseThreat() &&
                z.workers<Math.min(20,3+coreMines/2+z.fabs/5) && available.stream().noneMatch(w->distance(point(w),z.home)<560)){
            nextCrew=t+775;
            if(make(c,hubs,AiUnits.builder()))return true;
        }
        if(!scale || t<28200 || z.p.baseThreat())return false;
        if(z.fabs+top>=4 && (cash>=6500 || z.topFabs>=3)){
            var free=available.stream().filter(w->!core.assigned(w)).toList();
            if((cash>=9000 || z.attack>=10) && z.industry.compound(c,crew,free,hubs,seen))return true;
            if((cash>12500 || z.topFabs>=4) && z.industry.aviation(c,crew,free,seen))return true;
        }
        return false;
    }
    private boolean invest(AiContext c,List<BaseUnit> seen){
        int t=z.now,cash=z.bank;
        for(int layer=0;layer<3;layer++){
            var what=layer==0?AiUnits.extractorT1():layer==1?AiUnits.extractorT2():AiUnits.extractorT3();
            var result=layer==0?AiUnits.extractorT2():layer==1?AiUnits.extractorT3():AiUnits.extractorT3Overclocked();
            if(result==null || layer>0 && (z.pressure>=3 && z.pressure>z.attack || z.p.lostCount()>1 && z.attack<6))continue;
            int price=layer==0?1200:layer==1?4000:8500;
            if(cash<price+(layer==0?400:layer==1?900:3200))continue;
            if(layer==2 && (top<2 || t<24000))continue;
            OrderableUnit choice=null;
            float best=layer==0?1400:layer==1?980:640;
            for(var u:z.sites)if(u.r()==what && idle(u) && u.currentHealth>.96*u.maxHealth &&
                  distance(point(u),z.home)<best && !MechPlaybook.dangerous(seen,point(u),260)){
                choice=u;best=distance(point(u),z.home);
            }
            if(choice!=null && c.orders().tryUpgrade(choice,result)){
                lastGrade=t+(layer==0?380:690);
                System.out.println("TOWN_ECO "+z.p.fieldTeam+" "+t+" "+(layer+2));return true;
            }
        }
        lastGrade=t+75;
        return false;
    }
}
