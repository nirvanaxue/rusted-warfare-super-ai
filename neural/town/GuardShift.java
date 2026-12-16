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

/** Keep a reserve near industrial assets. Distinguish observed surface threats from an air wave. */
final class GuardShift {
    final Town z;
    final boolean active,delayed,intervene,economy,guard;
    int place,grade,hire,reinforce,power,checked,sight,gradeMine;
    int highAir,highGround,localAir,localGround,reported,airAlarm,groundAlarm,fortified;
    int owed,airAt,landAt,buildingAt;
    float approachX,approachY;
    GuardShift(Town t){
        z=t;
        delayed=z.has("seaDistrict") || z.ward;
        intervene=z.has("seaAlarm") || delayed;
        economy=z.has("seaOre");
        guard=z.has("seaRetain");
        active=intervene || economy || guard;
    }
    void observe(List<BaseUnit> seen){
        if(!active)return;
        int air=0,ground=0,airLocal=0,groundLocal=0,forts=0;
        float min=Float.MAX_VALUE;
        for(var u:seen){
            if(!ready(u))continue;
            if(u.r().isBuildingUnit()){if(hitsAir(u) && u.r()!=AiUnits.commandCenter())forts++;continue;}
            if(!hitsGround(u))continue;
            float d=distance(point(u),z.home);
            if(airborne(u)){
                air++;if(d<1750)airLocal++;
            }else if(u.getMovementType()!=UnitMovementType.WATER && d<2400){
                ground++;if(d<1220)groundLocal++;
            }
            if(d<min){min=d;approachX=u.posX;approachY=u.posY;}
        }
        if(z.now>airAlarm)highAir=0;
        if(z.now>groundAlarm)highGround=0;
        if(forts>=3)fortified=z.now+6700;
        if(air>=4 || airLocal>=2){
            highAir=Math.max(air,highAir);airAlarm=z.now+2600;
        }
        if(ground>=4 || groundLocal>=2){
            highGround=Math.max(ground,highGround);groundAlarm=z.now+2150;
        }
        localAir=airLocal;localGround=groundLocal;
    }
    boolean bigAir(){return highAir>=Math.max(6,z.airCover+2) || localAir>=5;}
    boolean bigLand(){return highGround>=Math.max(5,z.armor*2+2) || localGround>=4;}
    boolean critical(){
        if(z.ward)return z.now>6200 && (highAir>=Math.max(9,z.airCover+5) || highGround>Math.max(8,z.armor+6) ||
                        (localAir>=5 || localGround>=4) && z.now>=9100);
        return intervene && (bigAir() || bigLand()) && z.now>=4700;
    }
    boolean main(){
        if(!delayed)return true;
        if(z.ward){
            if(z.now>=30000)return true;
            return z.now>=21600 && (z.p.incomeCount>=4 && z.attack>=6 && z.bank>=3600 ||
                       z.army>=14 && z.bank>=4500 || z.bank>9200);
        }
        if(z.now<17000)return false;
        return z.now>28000 || z.fabs>=3 || z.bank>11000 || z.attack>=9;
    }
    boolean allow(UnitType type){
        if(!intervene || z.now<6500)return true;
        if(z.ward && !critical() && z.now<20300)return true;
        if(bigAir() && (type==z.missile || type==z.heavy || type==AiUnits.battleShip() || type==z.p.jet) && z.airCover<highAir/2 && z.bank<9000)return false;
        if(bigLand() && highAir<3 && (type==z.fighter || type==z.p.fighter) &&
                z.airCover>Math.max(2,z.p.observedAir()/2) && z.attack<highGround)return false;
        return true;
    }
    private int supplyAt;
    boolean forward(AiContext c,List<OrderableUnit> own,List<OrderableUnit> crew,List<OrderableUnit> staff,
                    List<BaseUnit> seen,CrimsonEconomy e){
        if(z.has("seaSpear") && !z.p.islands && z.now>=5600 && z.now>=supplyAt && z.p.incomeCount>=2 &&
                    (z.pressure>0 || z.airCover>=4 && z.attack<4 || z.bank>4800 || z.armor>0) &&
                    z.p.sea.remote*2<z.p.pools.size()){
            supplyAt=z.now+100;
            if(z.industry.armored(c,crew,staff.stream().filter(w->!e.assigned(w)).toList(),seen,z.pressure>=3))return true;
        }
        return false;
    }
    boolean shift(AiContext c,CrimsonEconomy core,List<OrderableUnit> own,List<OrderableUnit> crew,
                  List<OrderableUnit> staff,List<OrderableUnit> hubs,List<BaseUnit> seen){
        int t=z.now;
        if(economy && t>1500 && t>=gradeMine && !z.p.baseThreat() && !critical() && z.bank>1200 && z.p.incomeCount>=1){
            if(mines(c,seen))return true;
        }
        if(!critical())return false;
        boolean air=bigAir() && (!bigLand() || highAir*2>=highGround || localAir>=localGround);
        int count=air?z.aaCount:z.gunCount;
        int threat=air?highAir:highGround;
        int need=air?Math.min(34,2+threat/4):Math.min(15,2+threat/3);
        var units=staff.stream().filter(w->!core.assigned(w)).toList();
        if(t>=checked){
            checked=t+900;
            System.out.println("TOWN_ALARM "+z.p.fieldTeam+" "+t+" "+air+" "+count+" "+need+" "+localAir+" "+localGround);
        }
        if(count<need && t>=place && z.bank>=630 && !units.isEmpty()){
            place=t+90;
            if(z.plots.build(c,units,seen,air?z.aa:count%3==1 && z.bank>=2400?z.shock:z.gun)){
                place=t+(threat>=14?130:380);
                return true;
            }
        }
        if(t>=grade && count>0 && z.bank>=1300){
            grade=t+95;
            for(int i=0;i<=1;i++)for(var u:z.posts){
                var r=u.r();
                var to=i==0?(air?r==z.aa?z.aa2:null:r==z.gun?z.gun2:r==z.shock?z.shock2:null):
                        (air?r==z.aa2?z.aa3:null:r==z.gun2?z.gun3:null);
                if(to==null || !idle(u) || (i==1 && (z.bank<6800 || count<3)))continue;
                if(c.orders().tryUpgrade(u,to)){
                    System.out.println("TOWN_UP "+z.p.fieldTeam+" "+t+" "+to.v());
                    return true;
                }
            }
        }
        if(units.isEmpty() && count<need && z.workers<Math.min(23,4+threat/6) && t>=hire && z.bank>=1450){
            hire=t+620;
            if(make(c,hubs,AiUnits.builder()))return true;
        }
        if(t>=reinforce){
            reinforce=t+(threat>=13?25:125);
            if(air && z.airCover<Math.min(340,2+2*threat) && z.bank>1000){
                for(var u:z.sites)if(u.r()==z.hangar && idle(u) && make(c,List.of(u),u.getUpgradeLevel()>=2?z.fighter:z.p.fighter))return true;
            }
            if(!air && z.attack<highGround+5){
                for(var u:z.sites)if(idle(u)){
                    if(u.r()==z.hangar && u.getUpgradeLevel()>=2 && z.p.groundedAA()<3 && make(c,List.of(u),z.strike))return true;
                    if(u.r()==z.land && u.getUpgradeLevel()>=2 && make(c,List.of(u),z.heavy))return true;
                    if(u.r()==AiUnits.mechFactoryT2() && make(c,List.of(u),z.p.laser))return true;
                }
            }
        }
        // Give the main economy a turn and keep builders working in broke positions.
        return z.bank<1150 && t%450<300 && (z.airfields>0 || count>0);
    }
    private boolean mines(AiContext c,List<BaseUnit> seen){
        int t=z.now;
        gradeMine=t+95;
        for(int i=0;i<3;i++){
            UnitType old=i==0?AiUnits.extractorT1():i==1?AiUnits.extractorT2():AiUnits.extractorT3();
            UnitType to=i==0?AiUnits.extractorT2():i==1?AiUnits.extractorT3():AiUnits.extractorT3Overclocked();
            if(to==null)continue;
            if(i>=1 && (z.p.raid() || t<4300 || z.p.incomeCount<2 || z.attack+z.airCover<2 && z.bank<6500))continue;
            if(i==2 && (z.bank<10400 || t<9300 || z.attack<3))continue;
            for(var u:z.sites)if(u.r()==old && idle(u) && u.currentHealth>=.94*u.maxHealth &&
                    distance(point(u),z.home)<(i==2?790:1180) && !MechPlaybook.dangerous(seen,point(u),240)){
                if(c.orders().tryUpgrade(u,to)){
                    gradeMine=t+(i==0?225:760);
                    System.out.println("TOWN_ECO "+z.p.fieldTeam+" "+t+" "+(i+2));return true;
                }
                if(i==1 && z.bank>=2550 && z.bank<4000 && z.p.incomeCount>=3 && z.now%1700<970){
                    gradeMine=t+25;return true;
                }
            }
        }
        return false;
    }
    List<OrderableUnit> screen(AiContext c,List<OrderableUnit> all,List<BaseUnit> seen){
        if(!guard || z.now<7200 || highAir<3 && !bigLand() && z.now>=fortified)return all;
        List<OrderableUnit> left=new ArrayList<>(all.size());
        boolean order=z.now>=airAt;
        if(order)airAt=z.now+120;
        int saved=0;
        int pool=bigAir()?z.airCover:Math.max(1,z.airCover/3);
        for(var u:all){
            if(!airborne(u) || u.canAttackSurfaceUnits() || saved>=pool){left.add(u);continue;}
            float gap=distance(point(u),z.home);
            if(gap>1400 && !bigAir()){left.add(u);continue;}
            saved++;
            if(!order)continue;
            BaseUnit priority=null;double best=1e8;
            for(var e:seen){
                if(!airborne(e) || !u.canAttackUnitType(e))continue;
                float dx=distance(point(e),z.home),dy=distance(point(u),point(e));
                if(dx>1030 && !u.isWithinEngagementRange(e))continue;
                double score=dx+.75*dy-(hitsGround(e)?400:0)-(u.isWithinEngagementRange(e)?510:0);
                if(score<best){priority=e;best=score;}
            }
            var wp=u.getCurrentWaypoint();
            if(priority!=null){
                if(wp==null || wp.getCommandType()!=UnitCommandType.attack || wp.getTargetUnit()!=priority)c.orders().attack(priority,u);
            } else {
                int across=(saved%7-3)*65;
                float x=z.home.x+z.fx*225-z.fy*across,y=z.home.y+z.fy*225+z.fx*across;
                if(c.canReach(u,x,y) && Math.hypot(x-u.posX,y-u.posY)>165 &&
                   (wp==null || wp.getCommandType()!=UnitCommandType.move || Math.hypot(x-wp.getTargetX(),y-wp.getTargetY())>200))
                    c.orders().move(x,y,u);
            }
        }
        return left;
    }
}
