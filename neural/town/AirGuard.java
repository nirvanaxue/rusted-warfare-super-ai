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

/** Cover an exposed fabrication district before a large raid reaches it. */
final class AirGuard {
    final Town z;
    final boolean battery,rally,scramble;
    int expires,readyAt,order,plot,upgrade,train,saveAt,notify;
    int air,mass,local,income,coast,nearby,shots,missiles,beams;
    boolean fortified;
    AirGuard(Town town){
        z=town;battery=z.has("seaBattery");rally=z.has("seaRally");scramble=z.has("seaScramble");
    }
    boolean warning(){return expires>z.now;}
    void see(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!battery && !rally && !scramble || z.now<26000 || z.now<readyAt)return;
        readyAt=z.now+50;
        int total=0;coast=local=nearby=air=0;
        for(var v:seen)if(ready(v) && v.canAttack() && !v.r().isBuildingUnit()){
            float d=distance(point(v),z.home);
            if(v.i() && hitsGround(v)){
                int value=Math.round(Clash.value(v));total+=value;air++;
                if(d<1350)local+=value;
                if(d<730)nearby++;
            }else if(hitsAir(v) && v.getMovementType()==UnitMovementType.WATER && d<2250)coast+=v.r().c();
        }
        if(!warning())mass=0;
        if(total>=25000 || local>14000 || coast>=94000 && z.airStrike>=10){
            expires=z.now+3950;mass=Math.max(total,Math.max(mass,Math.min(72000,coast/3)));
        }
        income=z.cycle.income;
        fortified=z.mature && z.airfields>=3 && (z.topFabs>=5 && income>=165 || income>310 && z.fabs>=4);
        if(!fortified && !warning())return;
        shots=missiles=beams=0;
        for(var u:own)if(ready(u)){
            if(u.r()==z.missile){missiles++;if(u.currentEnergy>=2)shots++;}
            if(u.r()==z.perimeter.ray)beams++;
        }
    }
    boolean buildingLine(){return battery && (fortified || warning() && z.airfields>=2 && income>=95);}
    int goal(){
        int safe=Math.min(17,3+z.topFabs/3+income/180);
        return warning()?Math.min(32,Math.max(safe,9+mass/14000)):safe;
    }
    boolean buy(AiContext c,List<OrderableUnit> workers,List<OrderableUnit> free,List<BaseUnit> seen,CrimsonEconomy core){
        int now=z.now;
        if(buildingLine()){
            if(now>=upgrade){
                upgrade=now+50;
                for(var u:z.posts)if(idle(u) && u.r()==z.aa && z.bank>=1200 && c.orders().tryUpgrade(u,z.aa2)){
                    upgrade=now+75;return true;
                }
            }
            int pending=0;
            for(var w:workers){
                var wp=w.getCurrentWaypoint();
                if(wp!=null && wp.getCommandType()==UnitCommandType.build && wp.getBuildUnitType()==z.aa)pending++;
            }
            if(now>=plot && z.aaCount+pending<goal() && pending<(warning()?6:2) &&
                    z.bank>=(warning()?610:2400)){
                plot=now+75;
                var localCrew=free.stream().filter(u->!core.assigned(u) && distance(point(u),z.home)<1040).toList();
                if(!localCrew.isEmpty() && z.plots.build(c,localCrew,seen,z.aa)){
                    plot=now+(warning()?75:325);return true;
                }
            }
            if(now>=saveAt && z.aa3!=null && z.airUpgrade>=4 && z.bank>=11000 && income>=200){
                var best=z.posts.stream().filter(u->u.r()==z.aa2 && idle(u) && Clash.life(u)>.8)
                    .min(Comparator.comparingDouble(u->Math.abs(z.front(u.posX,u.posY)-210)+Math.abs(z.flank(u.posX,u.posY))*.55));
                if(best.isPresent() && c.orders().tryUpgrade(best.get(),z.aa3)){saveAt=now+530;return true;}
            }
        }
        if(!scramble || !warning() || !fortified || now<train || mass<42000)return false;
        // Missile ships have area damage. Spending the entire budget on air-only interceptors
        // sends an endless trickle of low-range aircraft into bunched enemy formations.
        boolean needBeam=z.perimeter.ray!=null && beams<Math.min(8,1+mass/64000) && shots>=7;
        UnitType type=needBeam?z.perimeter.ray:z.missile;
        List<OrderableUnit> readyPads=z.sites.stream().filter(u->u.r()==z.hangar && u.getUpgradeLevel()>=2 && idle(u)).toList();
        if(readyPads.isEmpty() || type==null)return false;
        if(z.bank<type.c() && z.airCover>=6 && nearby<15 && now%850<690)return true;
        if(make(c,readyPads,type)){train=now+100;return true;}
        return false;
    }
    float ring(float depth,float flank,float d){
        if(!buildingLine())return 0;
        // Cross fire in front; include the generators and HQ in the second line's coverage.
        int col=z.aaCount%5;
        float y=(col==0?0:col%2==1?-1:1)*((col+1)/2)*140;
        float x=switch((z.aaCount/5)%4){case 0->245;case 1->110;case 2->380;default->-35;};
        return 2.8f*Math.abs(x-depth)+2.2f*Math.abs(y-flank)+Math.max(0,d-490)*1.7f;
    }
    List<OrderableUnit> cover(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!rally || !warning() || !fortified || mass<40000 || z.response.localGround>=8)return army;
        int now=z.now;
        boolean issue=now>=order;
        if(issue)order=now+50;
        var raiders=new ArrayList<BaseUnit>();
        for(var v:seen)if(v.i() && hitsGround(v) && distance(point(v),z.home)<920)raiders.add(v);
        raiders.sort(Comparator.comparingDouble(v->distance(z.home,point(v))+Clash.life(v)*110));
        int i=0;
        var rest=new ArrayList<OrderableUnit>();
        for(var u:army){
            if(!u.i() || !hitsAir(u) || !ready(u) || z.sortie.committed(u.objectId)){rest.add(u);continue;}
            int k=i++;
            if(!issue)continue;
            var wp=u.getCurrentWaypoint();
            BaseUnit tgt=null;
            if(!raiders.isEmpty()){
                int start=(k/6)%Math.min(18,raiders.size());
                for(int j=0;j<Math.min(8,raiders.size());j++){
                    var v=raiders.get((start+j)%raiders.size());
                    if(u.canAttackUnitType(v) && (u.isWithinEngagementRange(v) ||
                       distance(point(v),z.home)<510 && distance(point(v),point(u))<490)){tgt=v;break;}
                }
            }
            if(tgt!=null){
                if(wp==null || wp.getTargetUnit()!=tgt)c.orders().attack(tgt,u);
            }else{
                float flank=((k%11)-5)*62;
                float depth=(u.r()==z.perimeter.ray?10:u.r()==z.missile?75:160)+(k/11%3)*52;
                float x=Math.max(35f,Math.min(z.home.x+z.fx*depth-z.fy*flank,2*z.p.center.x-35));
                float y=Math.max(35f,Math.min(z.home.y+z.fy*depth+z.fx*flank,2*z.p.center.y-35));
                if(Math.hypot(x-u.posX,y-u.posY)>100 && (wp==null || wp.getCommandType()!=UnitCommandType.move ||
                        Math.hypot(wp.getTargetX()-x,wp.getTargetY()-y)>80))c.orders().move(x,y,u);
            }
        }
        if(i>0 && now>=notify){
            System.out.println("R_RALLY "+z.p.fieldTeam+" "+now+" "+i+" "+mass+" "+raiders.size());
            notify=now+900;
        }
        return rest;
    }
}
