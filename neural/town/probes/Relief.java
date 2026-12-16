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

/** Probe the cost of letting emergency construction preempt the last mobile force. */
final class Relief {
    private final Town z;
    final boolean protect,field;
    private int last,keep;
    Relief(Town town){
        z=town;protect=z.has("seaRelief");field=z.has("seaRotations");
    }
    boolean active(){
        return (protect || field) && z.now>6400 && !z.p.islands && z.p.incomeCount>0 &&
          (z.attack<=Math.max(4,z.airCover/2) || z.response.highGround>Math.max(4,z.attack) || z.now<keep);
    }
    boolean quiet(){
        return z.bank<3500 && z.response.localAir<5 && z.response.localGround<5 &&
              (z.towers>=2 || z.p.incomeCount<3 || z.attack<2);
    }
    boolean allow(UnitType kind){
        if(!active())return true;
        if(kind==AiUnits.builder() && z.workers>=4 && z.bank<3350)return false;
        if(kind==z.fighter || kind==z.p.fighter){
            int need=Math.max(3,z.flyers-z.aaCount*2);
            return z.airCover<need || z.attack>z.airCover;
        }
        return true;
    }
    boolean run(AiContext c,CrimsonEconomy e,List<OrderableUnit> crew,List<BaseUnit> seen){
        if(z.now<last || z.bank<500)return false;
        if(z.response.highGround>=6)keep=z.now+5100;
        last=z.now+100;
        if(!field)return false;
        for(var u:z.sites){
            if(!idle(u))continue;
            UnitType r=u.r();
            if(r==z.land && u.getUpgradeLevel()>=2 && make(c,List.of(u),z.heavy))return done("tank");
            if(r==z.hangar && u.getUpgradeLevel()>=2 && z.response.localAir<4){
                if(z.airCover>=1 && z.p.groundedAA()<3 && make(c,List.of(u),z.strike))return done("gunship");
                if(z.airCover>=1 && make(c,List.of(u),z.p.jet))return done("jet");
            }
            if(r==AiUnits.mechFactoryT2()){
                if(z.bank>3600 && make(c,List.of(u),z.p.laser))return done("laser");
                if(make(c,List.of(u),AiUnits.mechMinigun()))return done("mech");
            }
        }
        if(z.bank>3000 && z.p.incomeCount>=3 && z.response.localGround<3 && z.barracks<3){
            var free=crew.stream().filter(w->!e.assigned(w)).toList();
            if(z.industry.armored(c,crew,free,seen,true))return done("workshop");
        }
        return false;
    }
    private boolean done(String order){
        System.out.println("TOWN_RELIEF "+z.p.fieldTeam+" "+z.now+" "+order);
        return true;
    }
}
