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

/** Don't dispatch a pure surface group against submerged contacts. Submerged units can leave vision. */
final class MaritimeCleanup {
    final Town z;
    final boolean enabled;
    final UnitType bomber=AiUnits.resolve("bomber");
    int sightings,until,deadline,visited,observed,order,built,report,count,threat;
    int airCover;
    PointF last;
    long id;
    boolean cleared;
    MaritimeCleanup(Town town){z=town;enabled=z.has("seaSound");}
    boolean on(){return enabled && z.now>=52500 && z.now<until && z.mature;}
    void watch(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        if(!enabled || z.now<52500 || z.now<observed || !z.mature || z.has("seaResolve") && z.now<72000)return;
        observed=z.now+100;
        count=0;threat=0;airCover=0;
        int n=0;
        BaseUnit best=null;
        double lo=Double.MAX_VALUE;
        for(var u:own)if(u.r()==bomber)count++;
        boolean found=false;
        for(var v:seen){
            if(v.r()==AiUnits.commandCenter())found=true;
            if(v.i() && hitsGround(v))threat+=v.r().c();
            if(!ready(v) || v.r().isBuildingUnit() || (!v.Q() && !v.r().v().startsWith("nautilusSubmarine")))continue;
            if(z.has("seaFinish") && z.sortie.hqCleared && v.r().v().equals("nautilusSubmarineLand"))continue;
            n++;
            double score=distance(point(v),z.home)-Math.min(2100,v.r().c()*.1f)-(id==v.objectId?600:0);
            if(score<lo){lo=score;best=v;}
        }
        if(found)cleared=false;
        else if(z.sortie.hqCleared)cleared=true;
        if(n>0){
            sightings=n;until=z.now+(cleared?7000:3100);id=best.objectId;last=point(best);
            visited=z.now;
            for(var v:seen)if(hitsAir(v) && distance(point(v),last)<Clash.range(v)+60)airCover++;
        }else if(last!=null && z.now-visited>400 && z.p.route.visible(c,last))until=0;
    }
    boolean build(AiContext c){
        if(!on() || bomber==null || z.now<built || z.p.baseThreat() || threat>32500 ||
                airCover>=4 && !(z.has("seaDepthCharge") && cleared && z.airStrike>=20) ||
                z.bank<4050 || z.airfields<3 || !cleared && (z.airStrike<16 || z.topFabs<5))return false;
        int need=cleared?Math.min(48,7+sightings*2):Math.min(8,1+sightings);
        if(z.has("seaDepthCharge") && cleared && sightings>=4)need=Math.min(38,Math.max(need/2,12));
        if(z.has("seaPinch") && cleared && airCover>=4)need=Math.min(need,8);
        if(z.has("seaFinish") && cleared && airCover>=3 && z.airStrike<70)need=Math.min(need,5);
        if(count>=need)return false;
        built=z.now+100;
        for(var u:z.sites)if(u.r()==z.hangar && idle(u) && u.getUpgradeLevel()>=2 && make(c,List.of(u),bomber)){
            System.out.println("X_ASW "+z.p.fieldTeam+" "+z.now+" "+count+" "+need);return true;
        }
        return false;
    }
    List<OrderableUnit> assign(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!on() || last==null || z.p.baseThreat() && !cleared)return army;
        var rest=new ArrayList<OrderableUnit>();
        var priority=new ArrayList<BaseUnit>();
        for(var v:seen)if(v.Q() || v.r().v().startsWith("nautilusSubmarine"))priority.add(v);
        priority.sort(Comparator.comparingDouble(u->distance(z.home,point(u))-Math.min(2150,u.r().c()*.12)));
        // Only the bombers are held back from covered water. Submarines and
        // surface ASW can still enter; the strike group can clear the corridor.
        Set<Long> covered=new HashSet<>();
        if(z.has("seaPinch") && cleared && !priority.isEmpty()){
            for(var v:priority){
                int count=0;
                for(var point:seen)if(point!=v && hitsAir(point) && ready(point) &&
                    Clash.sq(point,v)<Math.pow(Clash.range(point)+80,2) && ++count>=3){
                    covered.add(v.objectId);break;
                }
            }
        }
        int num=0,in=0;
        boolean issue=z.now>=order;
        if(issue)order=z.now+125;
        for(var u:army){
            if(u.r()!=bomber && (!u.canAttackSubmergedUnits() || u.getMovementType()!=UnitMovementType.WATER) ||
                 u.i() && airCover>=4 && !cleared || !cleared && num>=12){rest.add(u);continue;}
            BaseUnit target=null;
            for(int i=0;i<priority.size();i++){
                BaseUnit v=priority.get((num/4+i)%priority.size());
                if(u.i() && covered.contains(v.objectId) && !u.isWithinEngagementRange(v))continue;
                if(!u.canAttackUnitType(v) || !u.i() && !u.isWithinEngagementRange(v) && !c.canReach(u,v.posX,v.posY))continue;
                target=v;break;
            }
            if(target==null && (!c.canReach(u,last.x,last.y) || u.i() && !covered.isEmpty())){rest.add(u);continue;}
            num++;
            if(!issue)continue;
            var wp=u.getCurrentWaypoint();
            if(target!=null){
                if(u.isWithinEngagementRange(target))in++;
                if(wp==null || wp.getTargetUnit()!=target || wp.getCommandType()!=UnitCommandType.attack)c.orders().attack(target,u);
            }else if(distance(point(u),last)>150 && (wp==null || Math.hypot(wp.getTargetX()-last.x,wp.getTargetY()-last.y)>140))
                c.orders().attackMove(last.x,last.y,u);
        }
        if(issue && num>0 && z.now>=report){
            System.out.println("X_DEPTH "+z.p.fieldTeam+" "+z.now+" "+num+" "+in+" "+priority.size());
            report=z.now+300;
        }
        return rest;
    }
}
