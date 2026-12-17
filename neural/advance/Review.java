package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Audit-only counters. The companion label builder joins the teams after the game. */
final class Review {
    static void record(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen,PointF home){
        int t=c.tick();
        if((t-Integer.getInteger("town.offset",0))%300!=25 || home==null)return;
        String prefix=c.team().teamId+" "+t+" ";
        if(Integer.getInteger("town.offset",0)>0 || t%900==25){
            StringBuilder works=new StringBuilder();
            for(var u:own)if(ready(u) && (u.r().isBuildingUnit() || worker(u))){
                works.append(u.r().v()).append(':').append(Math.round(u.posX)).append(':')
                    .append(Math.round(u.posY)).append(':').append(u.getUpgradeLevel()).append(':')
                    .append(Math.round(u.currentHealth)).append(' ');
            }
            System.out.println("X_WORKS "+prefix+works);
            if(Integer.getInteger("town.offset",0)>0){
                StringBuilder contact=new StringBuilder();
                for(var v:seen)if(worker(v) || v.r().isBuildingUnit() && v.canAttack())
                    contact.append(v.r().v()).append(':').append(Math.round(v.posX)).append(':').append(Math.round(v.posY)).append(' ');
                System.out.println("X_CONTACT "+prefix+contact);
                StringBuilder squad=new StringBuilder();
                for(var u:own)if(!u.r().isBuildingUnit() && ready(u) && u.canAttack()){
                    var wp=u.getCurrentWaypoint();
                    squad.append(u.objectId).append(':').append(u.r().v()).append(':')
                        .append(Math.round(u.posX)).append(':').append(Math.round(u.posY)).append(':')
                        .append(Math.round(u.currentHealth)).append(':')
                        .append(wp!=null && wp.getTargetUnit()!=null?wp.getTargetUnit().objectId:-1).append(' ');
                }
                System.out.println("X_SQUAD "+prefix+squad);
            }
        }
        StringBuilder life=new StringBuilder(128),types=new StringBuilder(64);
        Map<String,Integer> roster=new TreeMap<>();
        double income=0;
        int soldiers=0,force=0,strike=0,hp=0,ground=0,anti=0,cover=0,power=0,mass=0;
        int mines=0,fabs=0,plants=0,hq=0,hit=0,aa=0,sites=0,air=0,mobile=0,heavy=0,readyMissiles=0;
        for(var u:own){
            if(!ready(u))continue;
            boolean b=u.r().isBuildingUnit();
            boolean unit=Clash.mobile(u);
            if(b || unit || worker(u)){
                int price=Math.max(100,u.r().c());
                life.append(u.objectId).append(':').append(price).append(':').append(Math.round(Clash.life(u)*100)).append(' ');
            }
            if(b){
                income+=u.getCreditIncomeRate();
                if(Dispatch.isMine(u))mines++;
                if(u.r()==AiUnits.fabricatorT1() || u.r()==AiUnits.fabricatorT2() || u.r()==AiUnits.fabricatorT3())fabs++;
                if(u.r()==AiUnits.commandCenter())hq++;
                else if(Clash.focus(u))plants++;
                if(hitsAir(u) && u.r()!=AiUnits.commandCenter())aa++;
                if(u.canAttack())sites++;
            }
            if(!unit)continue;
            soldiers++;
            int price=u.r().c();
            force+=price;
            mass+=Math.round(Clash.value(u));
            power+=Math.round(Clash.power(u));
            hp+=Math.round(u.currentHealth+u.shield);
            if(hitsGround(u)){strike+=price;if(!u.i() && u.getMovementType()!=UnitMovementType.WATER)ground+=price;}
            if(hitsAir(u)){anti+=price;if(!hitsGround(u))cover+=price;}
            if(u.i())air+=price;
            if(u.r()==AiUnits.heavyTank() || u.r()==AiUnits.mechMinigun())heavy+=price;
            if(u.r()==AiUnits.resolve("missileAirship") && u.currentEnergy>=1)readyMissiles++;
            if(distance(point(u),home)>700)mobile+=price;
            if(u.attackTarget!=null && seen.contains(u.attackTarget) && u.canAttackUnitType(u.attackTarget) &&
                    u.isWithinEngagementRange(u.attackTarget))hit+=price;
            if(t%900==25)roster.merge(u.r().v(),1,Integer::sum);
        }
        System.out.println("X_ECO "+prefix+Math.round(income)+" "+Math.round(c.credits())+" "+mines+" "+fabs+" "+
                plants+" "+hq+" "+sites+" "+aa+" "+soldiers+" "+force+" "+mass+" "+hp+" "+power+" "+strike+" "+
                ground+" "+anti+" "+cover+" "+air+" "+heavy+" "+mobile+" "+hit+" "+readyMissiles);
        if(!roster.isEmpty()){
            roster.forEach((n,q)->types.append(n).append(':').append(q).append(' '));
            System.out.println("X_MIX "+prefix+types);
        }
        System.out.println("X_LIFE "+prefix+life);
        if(t<3625 || soldiers==0 || seen.isEmpty())return;
        PointF skip=null;
        for(int j=0;j<2;j++){
            var target=Clash.center(own,seen,home,skip);
            if(target==null)break;
            Clash z=new Clash(own,seen,home,target);
            skip=z.contact;
            if(z.friends.isEmpty() || z.foes.isEmpty())continue;
            StringBuilder line=new StringBuilder("X_DUEL ").append(prefix);
            for(float v:z.x)line.append(Math.round(v*1000)).append(' ');
            for(var u:z.friends)line.append(u.objectId).append(',');
            line.append(' ');
            for(var u:z.foes)if(ready(u))line.append(u.objectId).append(',');
            System.out.println(line);
        }
    }
}
