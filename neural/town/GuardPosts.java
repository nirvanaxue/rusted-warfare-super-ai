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

/** Build a small perimeter before seeing an attack, then increase the investment with income. */
final class GuardPosts {
    final Town z;
    int next,hire,nextGrade;
    GuardPosts(Town z){this.z=z;}
    private boolean grade(AiContext c,List<BaseUnit> seen,int needAir,int needGround){
        int money=z.bank;
        boolean airFirst=z.flyers>=2 || z.gunCount>0 && z.aaCount>0 && z.airUpgrade<z.gunUpgrade;
        for(int pass=0;pass<2;pass++){
            boolean air=pass==0?airFirst:!airFirst;
            OrderableUnit choice=null;UnitType to=null;
            double high=-10000;
            for(var u:z.posts){
                var r=u.r();
                boolean aa=r==z.aa || r==z.aa2;
                if(aa!=air || !ready(u) || !idle(u) || u.currentHealth<u.maxHealth*.56)continue;
                UnitType upgrade= r==z.aa?z.aa2:r==z.aa2?z.aa3:r==z.gun?z.gun2:
                        r==z.gun2?z.gun3:r==z.shock?z.shock2:null;
                if(upgrade==null || money<((r==z.gun2 || r==z.aa2)?8600:2700) && !z.hold)continue;
                if(r==z.gun2 && z.gunUpgrade<2 || r==z.aa2 && z.airUpgrade<2)continue;
                if(!AiUpgrades.canIssue(u,AiUpgrades.findUpgradeAction(u,upgrade)))continue;
                double s=(r==z.aa || r==z.gun?2:0)+z.front(u.posX,u.posY)/650;
                if(s>high){high=s;choice=u;to=upgrade;}
            }
            if(choice!=null && c.orders().tryUpgrade(choice,to)){
                System.out.println("TOWN_UP "+z.p.fieldTeam+" "+z.now+" "+to.v());return true;
            }
        }
        return false;
    }
    boolean update(AiContext c,List<OrderableUnit> own,List<OrderableUnit> workers,List<OrderableUnit> available,
                   List<OrderableUnit> hubs,List<BaseUnit> seen,CrimsonEconomy e){
        int now=z.now;
        if(now<next)return false;
        next=now+125;
        boolean emergency=now-z.warning<1250;
        boolean air=z.flyers>1 || z.p.airCount>=4 && z.p.airCount>z.airCover;
        boolean ground=z.pressure>=3;
        int income=z.p.incomeCount;
        if(z.civic){
            if(now<11500 || !z.budget.buildGuard(workers,emergency))return false;
        }
        if(z.careful && !z.hold){
            boolean spend=z.bank>=(z.towers<=1?3300:5800);
            boolean late=z.now>26500 && (z.fabs>=3 || income>=6);
            boolean threat=emergency || z.pressure>=6 || z.flyers>=4;
            if(z.now<9000 && (!emergency || z.bank<4400))return false;
            if(z.p.islands && z.p.sea.away==0 && z.now<16700 && !emergency && z.bank<7200)return false;
            if(!spend && !late && !(threat && z.bank>2200))return false;
            if(!late && !threat && z.towers>=2 && z.bank<7000)return false;
            if(!late && !threat && z.attack<5 && z.bank<6200)return false;
        }
        if(!z.hold && !emergency && now<Math.max(4300,z.p.islands?7500:5400))return false;
        if (!z.hold && !emergency && (income<2 || z.army<3 && z.bank<5900 || z.bank<1750))return false;
        if(z.bank<(z.hold?650:emergency?950:1550))return false;
        int tier=(now>12000 && (income>=4 || z.fabs>1 || z.bank>7500)?1:0)
                   + (now>24500 && (z.fabs>=3 || z.bank>10500 || income>=6)?1:0)
                   + Math.min(12,z.topFabs/3);
        if(z.hold)tier+=Math.min(10,now/6400+1);
        if(z.careful && !z.hold && now<23000 && z.bank<8800)tier=0;
        if(z.civic)tier=z.budget.tier();
        int aa=1+tier+(air?Math.min(4,z.flyers/3+1):0);
        int land=1+tier+(ground?Math.min(3,1+z.pressure/5):0);
        int repairs=tier<1?0:1+tier/4;
        int shields=tier<2?0:1+tier/3;
        if(z.civic && !z.hold && now<25500 && z.fabs<2){
            aa=1+(air && z.flyers>=4?1:0);land=1+(ground && z.pressure>=6?1:0);
        }
        boolean placed=false;
        if (now>=nextGrade && z.bank>=(z.careful && !emergency && now<26000?5600:2000) && z.towers>0 && (emergency || air || ground || z.towers>=3 ||
                 z.hold || z.bank>=5600 || now>13000)){
            nextGrade=now+350;
            if(grade(c,seen,aa,land)) {
                if(z.civic)z.budget.spent(true);
                next=now+(emergency || z.hold?230:tier>=3?410:750);
                return true;
            }
        }
        if(z.aaCount>=aa && z.gunCount>=land && z.shields>=shields && z.pads>=repairs)return false;
        var free=available.stream().filter(w->!e.assigned(w) && distance(point(w),z.home)<1040).toList();
        if(free.isEmpty()){
            if(now>=hire && z.bank>3200 && z.workers<Math.min(22,4+tier+income/2) &&
                    make(c,hubs,AiUnits.builder())){hire=now+670;return true;}
            return false;
        }
        var options=new LinkedHashSet<UnitType>();
        boolean antiair=z.response.bigAir() && z.flyers>=z.pressure*.65f ||
                air && !ground || z.aaCount<z.gunCount && !ground || z.p.islands && !ground;
        if(z.towers>=2 && z.pads<repairs && z.bank>2700)options.add(z.repair);
        if(z.towers>=3 && z.shields<shields && z.bank>3700)options.add(z.screen);
        if(z.aaCount<aa && antiair)options.add(z.aa);
        if(z.gunCount<land){
            if(z.gunCount%3==1 && z.bank>2800)options.add(z.shock);
            options.add(z.gun);
        }
        if(z.aaCount<aa)options.add(z.aa);
        for(var type:options)if(type!=null && !building(workers,type) && z.plots.build(c,free,seen,type)){
            placed=true;break;
        }
        if(placed){
            if(z.civic)z.budget.spent(false);
            next=now+(emergency || z.hold?260:tier>=3?460:900);
            return true;
        }
        return false;
    }
}
