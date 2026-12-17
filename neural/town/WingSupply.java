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

/** Sustained, mixed long-game output. Set aside the price of a strike unit when cheap orders keep interrupting. */
final class WingSupply {
    final Town z;
    final boolean active,mix,conserve;
    int train,expand,build,invest,reserve,limit,waitUntil;
    int ships,jets,bombers,loaded,focus,reported,interceptors,other;
    int enemyForce,watch,local,scarce,checked;
    boolean engaged;
    int account,accountEnds,investAgain;
    final UnitType bomber=AiUnits.resolve("bomber");
    WingSupply(Town z){
        this.z=z;active=z.has("seaWing") || z.has("seaMix");
        mix=z.has("seaMix");conserve=z.has("seaPool");
    }
    void observe(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!active || z.now<37100 || z.now<checked)return;
        checked=z.now+75;
        engaged=z.mature && z.airfields>=3 && (z.topFabs>=4 || z.fabs>=8 && z.cycle.income>140 ||
                z.cycle.income>=205 || z.now>82000 && z.cycle.income>=90 && z.airfields>=5);
        engaged=engaged && z.campaign();
        if(!engaged){account=0;return;}
        loaded=ships=jets=bombers=interceptors=other=0;
        int force=0,near=0;
        for(var u:own)if(ready(u) && u.i()){
            if(u.r()==z.missile){ships++;if(u.currentEnergy>=2)loaded++;}
            else if(u.r()==z.p.jet)jets++;
            else if(u.r()==bomber)bombers++;
            else if(u.canAttackFlyingUnits())interceptors++;
            else other++;
        }
        for(var v:seen)if(ready(v) && v.i() && v.canAttack()){
            int q=(int)Clash.value(v);
            force+=q;
            if(distance(point(v),z.home)<1340)near+=q;
        }
        if(z.now>watch)enemyForce=0;
        if(force>0){enemyForce=Math.max(force,(int)(.92*enemyForce));watch=z.now+3750;}
        local=near;
        int ratio=Math.max(3,Math.min(76,4+(ships+jets)/4));
        limit=Math.max(ratio,Math.min(240,(int)(enemyForce/2850)));
        if(near>25000)limit=Math.max(limit,Math.min(260,(int)(near/1900)));
        if(z.now>reserve || z.bank>=4050 || local>42000)reserve=0;
        if(account!=0 && (z.now>=accountEnds || local>=16000 || z.p.baseThreat() || z.airStrike<=8)){
            account=0;investAgain=z.now+730;
        }
        if(z.now>=reported){
            System.out.println("X_STOCK "+z.p.fieldTeam+" "+z.now+" "+ships+" "+loaded+" "+interceptors+" "+enemyForce+" "+limit);
            reported=z.now+2400;
        }
    }
    boolean allow(UnitType r){
        if(!engaged || r==AiUnits.builder() || r==AiUnits.combatEngineer())return true;
        if(account>0 && local<14000 && z.bank<account+r.c())return false;
        if(r==z.missile || r==bomber)return true;
        if(r==z.fighter || r==z.p.fighter){
            if(interceptors>=limit && z.airStrike<440)return false;
            if(local>=20000 || interceptors<Math.min(limit,4+enemyForce/6200))return true;
        }
        if(r==z.p.jet && jets>=Math.max(mix?7:4,ships/(mix?4:9)) && local<25000)return false;
        if(reserve>z.now && z.bank<3950 && local<18000)return false;
        return true;
    }
    boolean buy(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen,CrimsonEconomy e){
        if(!engaged)return false;
        int t=z.now,cash=z.bank;
        boolean critical=local>25000 || z.p.baseThreat() && z.response.localAir>2;
        if(z.has("seaCompound") && !critical && t>=investAgain && z.workers>0 && local<14000 &&
                z.airStrike>8 && z.topFabs<52 && z.cycle.income>=115){
            if(account==0){
                account=z.fabs>z.topFabs?9300:5500;accountEnds=t+1050;
            }
            if(cash<account && t<accountEnds)return true;
            account=0;investAgain=t+1320;
            for(int j=0;j<2;j++)for(var u:z.sites)if(u.r()==(j==0?z.fab2:z.fab) &&
                    idle(u) && u.currentHealth>.90*u.maxHealth && c.orders().tryUpgrade(u,j==0?z.fab3:z.fab2)){
                System.out.println("X_EXPAND "+z.p.fieldTeam+" "+t+" "+j);
                return true;
            }
            if(cash>3500 && z.fabs<65 && !building(crew,z.fab) &&
              z.plots.build(c,free.stream().filter(w->!e.assigned(w)).toList(),seen,z.fab))return true;
        }
        int idleT2=0;
        for(var u:z.sites)if(u.r()==z.hangar && u.getUpgradeLevel()>=2 && idle(u))idleT2++;
        if(!critical && t>=invest && cash>5000 && z.fabs>z.topFabs && z.topFabs<40){
            invest=t+200;
            for(int k=0;k<2;k++)for(var u:z.sites)if(u.r()==(k==0?z.fab2:z.fab) &&
                 cash>(k==0?9300:6000) && idle(u) && !MechPlaybook.dangerous(seen,point(u),225) &&
                 c.orders().tryUpgrade(u,k==0?z.fab3:z.fab2)){
                invest=t+460;return true;
            }
        }
        if(t>=expand && cash>3300 && (idleT2<2 || z.airIdle>idleT2+1 && cash>8000)){
            expand=t+100;
            for(var u:z.sites)if(u.r()==z.hangar && u.getUpgradeLevel()<2 && idle(u) && c.orders().tryUpgrade(u,null)){
                expand=t+(critical?225:155);return true;
            }
        }
        if(!critical && cash>7100 && t>=build && idleT2<3 && z.airfields<Math.min(65,5+z.cycle.income/13)
                && !building(crew,z.hangar)){
            build=t+165;
            if(z.plots.build(c,free.stream().filter(w->!e.assigned(w)).toList(),seen,z.hangar))return true;
        }
        if(t<train || idleT2==0)return false;
        train=t+25;
        boolean escort=interceptors<limit && (interceptors<4 || interceptors*3<ships ||
               critical && local>interceptors*1800 || enemyForce>30000 && interceptors<ships);
        UnitType next=escort?z.fighter:z.missile;
        if(mix && !escort && ships>=8 && z.now%175<75){
            if(jets<Math.min(65,1+ships/4))next=z.p.jet;
            else if(bomber!=null && bombers<Math.min(18,ships/12) && z.p.groundedAA()<5 && !critical)next=bomber;
        }
        if(next==null)return false;
        if(cash<next.c()){
            if(!escort && !critical && cash>1450 && t>=waitUntil && interceptors>=3 && z.topFabs>=3){
                reserve=t+275;waitUntil=t+480;
            }
            if(critical && cash>=z.fighter.c() && interceptors<limit)next=z.fighter;
            else return conserve && reserve>t && !critical && t%450>=125;
        }
        for(var u:z.sites)if(u.r()==z.hangar && u.getUpgradeLevel()>=2 && idle(u) && make(c,List.of(u),next)){
            reserve=0;
            System.out.println("X_ARM "+z.p.fieldTeam+" "+t+" "+next.v());
            return true;
        }
        return false;
    }
}
