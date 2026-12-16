package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** A bounded construction fund for sustained production in long games. */
final class Capital {
    private final UnitType fab=AiUnits.fabricatorT1(),up=AiUnits.fabricatorT2(),max=AiUnits.fabricatorT3();
    private final UnitType airport=AiUnits.airFactory();
    private int expires,retry,nextSpend,siteCooldown,deploy;
    private long candidate=-1;
    private int option;
    private boolean save(int tick,long id,int k) {
        if(tick<expires && candidate==id && option==k)return true;
        if(tick<retry)return false;
        expires=tick+685; retry=tick+1650; candidate=id;option=k;
        return true;
    }
    private boolean paid(int t,int k) {
        expires=0;nextSpend=t+525;
        System.out.println("SEA_REINVEST "+t+" "+k);
        return true;
    }
    boolean update(AiContext c,TidePlan p,List<OrderableUnit> own,List<OrderableUnit> workers,List<OrderableUnit> idle,
                   List<BaseUnit> seen,CrimsonEconomy economy) {
        int t=c.tick();
        if(t<36025 || t<nextSpend || !(p.sea.config.contains("seaFund") || p.sea.config.contains("seaScale")
                || p.sea.config.contains("seaFlow")))return false;
        double money=c.credits();
        if(p.baseThreat() || p.incomeCount<3 || p.army.size()<9 || p.strikeCount>p.interceptors+3
                || p.airCount>p.interceptors*2+5 || p.front+p.jetCount<1 && money<6000) {expires=0;return false;}
        int basic=AiUnits.count(own,fab),advanced=AiUnits.count(own,up),top=AiUnits.count(own,max);
        int n=basic+advanced+top;
        if(t%3000==25)System.out.println("SEA_INDUSTRY "+t+" "+basic+" "+advanced+" "+top+" "+p.army.size());
        boolean strong=p.army.size()>=25 || p.incomeCount>=6 && p.jetCount+p.front>=6;
        if((p.sea.config.contains("seaScale") || p.sea.config.contains("seaFlow")) && t>=deploy && strong && top>=3) {
            int hangars=AiUnits.count(own,airport);
            if (money>6200 && hangars<Math.min(30,6+top+p.incomeCount/2) && !building(workers,airport)
                     && place(c,p,own,idle,seen,economy,airport)) {deploy=t+550;return true;}
            if (money>8200) for (var u:own) if (u.r()==airport && idle(u) && u.getUpgradeLevel()==1
                   && c.orders().tryUpgrade(u,null)){deploy=t+275;return true;}
        }
        boolean permitted=money>1600 && (strong || n<3 || money>6200);
        if(!permitted)return false;
        for(int phase=1;phase<=2;phase++){
            if(phase==2 && (advanced<=1 && n<5 || !strong && money<9500))continue;
            UnitType source=phase==1?fab:up,type=phase==1?up:max;
            int price=phase==1?4400:7500;
            var asset=own.stream().filter(u->u.r()==source && idle(u) && u.currentHealth>=.94*u.maxHealth &&
                    !dangerous(seen,point(u),200)).min(Comparator.comparingDouble(u->distance(point(u),p.home))).orElse(null);
            if(asset==null)continue;
            if(money>=price+400 && economy.upgrade(c,List.of(asset),source,type))return paid(t,phase);
            if(money<price+400 && strong && (money>=price*.52 || t>60000) && save(t,asset.objectId,phase))return true;
        }
        if (money>2650 && n<Math.min(40,4+(t-36000)/3300) && !building(workers,fab) && !idle.isEmpty()
                && t>=siteCooldown && basic<3) {
            siteCooldown=t+350;
            if(place(c,p,own,idle,seen,economy,fab))return paid(t,0);
        }
        return false;
    }
    private boolean place(AiContext c,TidePlan p,List<OrderableUnit> own,List<OrderableUnit> crew,
                          List<BaseUnit> seen,CrimsonEconomy economy,UnitType type) {
        if(crew.isEmpty())return false;
        for (var w:crew) {
            PointF q=point(w);
            if(distance(q,p.home)>1200 || dangerous(seen,q,280)) continue;
            if(economy.place(c,List.of(w),seen,q,type,320))return true;
        }
        return false;
    }
}
