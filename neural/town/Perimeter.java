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

/** Maintain a SAM belt at valuable, developed bases. A large sighting is remembered for one production cycle. */
final class Perimeter {
    final Town z;
    final boolean active,flak,beam,anchor;
    final UnitType splash=AiUnits.resolve("antiAirTurretFlak"),ray=AiUnits.resolve("aaBeamGunship");
    int next,plot,upgrade,payUntil,retry,beamAt,staff,force,air,visible,enemyAt,check;
    int t3,t2,cannon,rays,emergency,needed,eta;
    boolean alertMode;
    boolean strong,pressed;
    Perimeter(Town town){
        z=town;flak=z.has("seaFlak");beam=z.has("seaBeam");anchor=z.has("seaAnchor");
        active=flak || beam || anchor || z.has("seaShelter");
    }
    void observe(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!active || z.now<46000 || z.now<check)return;
        if(z.has("seaResolve") && z.now<72000)return;
        int t=z.now;check=t+75;
        strong=z.airfields>=5 && (z.cycle.income>=185 || z.topFabs>=8) || z.topFabs>=16;
        if(!strong && t>emergency){payUntil=0;pressed=false;return;}
        int n=0,near=0;
        for(var u:seen)if(ready(u) && u.i() && hitsGround(u)){
            int price=Math.round(Clash.value(u));
            n+=price;
            if(distance(point(u),z.home)<1350)near+=price;
        }
        visible=near;
        if(t>enemyAt)force=0;
        if(n>=11000){force=Math.max(n,force);enemyAt=t+5050;}
        if(n>=44000 || near>=18000)emergency=t+6650;
        pressed=t<emergency;
        if(z.has("seaRisk")){
            if(n>=48000 || near>=20000 || z.p.baseThreat() && z.response.localAir>=5)alertMode=true;
            if(!alertMode){pressed=strong=false;return;}
        }
        t2=t3=cannon=rays=0;
        for(var u:own)if(ready(u)){
            if(u.r()==z.aa3)t3++;
            if(u.r()==z.aa2)t2++;
            if(u.r()==splash)cannon++;
            if(u.r()==ray)rays++;
        }
        air=z.aaCount+cannon;
        needed=pressed?Math.min(28,10+force/16000):Math.min(18,3+z.topFabs/2);
        if(t>=payUntil)payUntil=0;
    }
    boolean allow(UnitType r){
        if(!active || payUntil<=z.now || r==AiUnits.builder() || r==AiUnits.combatEngineer())return true;
        return z.bank>=11400+r.c();
    }
    boolean order(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<OrderableUnit> hubs,
                  List<BaseUnit> seen,CrimsonEconomy core){
        if(!active || !strong && !pressed || z.now<46000)return false;
        int t=z.now,money=z.bank;
        if(t<next)return payUntil>t;
        next=t+50;
        int pending=0;
        for(var u:z.posts)if(u.r()==z.aa && !ready(u))pending++;
        if(t>=plot && air+pending<needed && pending<(pressed || air<4?5:2) && money>=760){
            plot=t+100;
            var pool=free.stream().filter(w->!core.assigned(w) && distance(point(w),z.home)<1130).toList();
            if(!pool.isEmpty() && z.plots.build(c,pool,seen,z.aa)){
                plot=t+(pressed || air<4?100:300);return true;
            }
            if(t>=staff && pool.isEmpty() && z.workers<Math.min(27,6+needed) && money>=1700 && make(c,hubs,AiUnits.builder())){
                staff=t+440;return true;
            }
        }
        if(t>=upgrade){
            upgrade=t+75;
            for(var u:z.posts)if(idle(u) && u.r()==z.aa && money>=1250){
                UnitType kind=flak && t2+t3>=3 && cannon*4<air && money>=4100 && splash!=null?splash:z.aa2;
                if(c.orders().tryUpgrade(u,kind)){
                    stamp(kind);upgrade=t+90;return true;
                }
            }
            int desired=pressed?Math.min(16,3+force/32000):Math.min(12,1+z.topFabs/5);
            if(t3<desired && t2>0 && (t2>=2 || pressed) && (z.topFabs>=6 || z.cycle.income>190 || pressed)){
                OrderableUnit best=null;
                float high=-1e6f;
                for(var u:z.posts)if(idle(u) && u.r()==z.aa2 && u.currentHealth>.66*u.maxHealth){
                    float q=z.front(u.posX,u.posY)-Math.abs(z.flank(u.posX,u.posY))*.35f;
                    if(q>high){high=q;best=u;}
                }
                if(best!=null && z.aa3!=null){
                    if(money>=11050 && c.orders().tryUpgrade(best,z.aa3)){
                        stamp(z.aa3);payUntil=0;upgrade=t+(pressed?225:560);retry=t+(pressed?240:850);return true;
                    }
                    if(money<11050 && money>=(pressed?1800:3200) && t>=retry && z.cycle.income>185 && visible<52000){
                        payUntil=t+Math.min(1300,160+(11300-money)*28/z.cycle.income);retry=payUntil+445;
                    }
                }
            }
        }
        if(payUntil>t)return true;
        if(beam && ray!=null && t>=beamAt && money>=6170 && rays<Math.min(16,1+force/13000)){
            beamAt=t+175;
            for(var u:z.sites)if(u.r()==z.hangar && u.getUpgradeLevel()>=2 && idle(u) && make(c,List.of(u),ray)){
                stamp(ray);return true;
            }
        }
        return false;
    }
    void stamp(UnitType kind){
        System.out.println("X_LINE "+z.p.fieldTeam+" "+z.now+" "+kind.v()+" "+t3+" "+force);
    }
    List<OrderableUnit> cover(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!anchor || !strong && !pressed || z.airCover<3)return army;
        boolean command=z.now>=eta;
        if(command)eta=z.now+90;
        var out=new ArrayList<OrderableUnit>();
        var targets=new ArrayList<BaseUnit>();
        for(var v:seen)if(v.i() && v.canAttack() && distance(point(v),z.home)<(pressed?1130:850))targets.add(v);
        targets.sort(Comparator.comparingDouble(v->distance(z.home,point(v))+(hitsGround(v)?-245:0)+Clash.life(v)*125));
        int n=0;
        for(var u:army){
            if(!u.i() || !hitsAir(u) || hitsGround(u) || !pressed && n>Math.max(4,2*z.airCover/3) ||
                   !pressed && distance(point(u),z.home)>1400){out.add(u);continue;}
            n++;
            if(!command)continue;
            var wp=u.getCurrentWaypoint();
            if(!targets.isEmpty()){
                BaseUnit tgt=targets.get((n/5)%Math.min(11,targets.size()));
                if(u.canAttackUnitType(tgt) && (wp==null || wp.getTargetUnit()!=tgt))c.orders().attack(tgt,u);
            }else{
                int side=(n%9-4)*82;
                float x=z.home.x+z.fx*96-z.fy*side,y=z.home.y+z.fy*96+z.fx*side;
                if(c.canReach(u,x,y) && Math.hypot(u.posX-x,u.posY-y)>195 &&
                        (wp==null || Math.hypot(wp.getTargetX()-x,wp.getTargetY()-y)>135))c.orders().move(x,y,u);
            }
        }
        return out;
    }
}
