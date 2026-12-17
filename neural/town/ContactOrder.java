package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Short local assignments. A regroup cannot be reissued indefinitely. No reference to hidden targets survives a tick. */
final class ContactOrder {
    final Town z;
    final ClashNet model;
    final boolean rule,group,probe,press;
    final Set<Long> assigned=new HashSet<>();
    int until,refresh,avoidUntil,hitUntil,check,reported;
    long id;
    PointF at;
    boolean withdraw;
    ContactOrder(Town town){
        z=town;
        rule=z.has("seaCheckFire");
        group=z.has("seaGroup");
        probe=z.has("seaObserve");
        press=z.has("seaPursuit");
        model=z.has("seaJudge") || probe || press ?new ClashNet():null;
    }
    boolean active(){return model!=null || rule;}
    double chance(Clash g){
        return model==null?.5+.48*g.x[33]:model.score(g.x);
    }
    List<OrderableUnit> assign(AiContext c,List<OrderableUnit> army,List<OrderableUnit> own,List<BaseUnit> seen){
        if(!active())return army;
        int t=c.tick();
        if(t<11200 || z.p.baseThreat() || z.response.localAir>3 || z.response.localGround>4 || army.size()>105 ||
           z.has("seaResolve") && t<53400 ||
           z.has("seaSelective") && (t<24100 || z.airStrike>=14 || z.p.islands || z.airfields>=5 && z.topFabs>=4)){
            assigned.clear();return army;
        }
        if(t>=until)assigned.clear();
        if(assigned.isEmpty() && t>=check && !seen.isEmpty() && !army.isEmpty()){
            check=t+150;
            var focus=Clash.center(own,seen,z.home,null);
            if(focus!=null){
                var g=new Clash(own,seen,z.home,focus);
                if(!g.friends.isEmpty() && !g.foes.isEmpty()){
                    double prob=chance(g);
                    if(reported++<120)System.out.println("X_PROB "+z.p.fieldTeam+" "+t+" "+prob+" "+Arrays.toString(g.x));
                    boolean pivotal=!z.has("seaResolve") || (prob<.095 && g.risk>g.support*1.65 && g.targets>=3 ||
                            prob>.85 && g.immediate>=3 && (Clash.focus(focus) || focus.r().isBuildingUnit() || worker(focus)));
                    if(!probe && pivotal && (!z.has("seaFlex") || t>=33200 && g.friends.size()>=3 && g.foes.size()>=2 &&
                            (prob>=.78 || prob<.16) && (g.immediate>0 || g.targets>=2)))plan(c,g,army,seen,prob,t);
                }
            }
        }
        if(assigned.isEmpty())return army;
        var ret=new ArrayList<OrderableUnit>();
        BaseUnit dest=null;
        if(!withdraw){
            for(var v:seen)if(v.objectId==id)dest=v;
            if(dest==null){assigned.clear();return army;}
        }
        for(var u:army){
            if(!assigned.contains(u.objectId)){ret.add(u);continue;}
            if(t<refresh)continue;
            if(withdraw){
                if(distance(point(u),at)>110 && c.canReach(u,at.x,at.y))c.orders().move(at.x,at.y,u);
            }else if(dest!=null && u.canAttackUnitType(dest)){
                var wp=u.getCurrentWaypoint();
                if(wp==null || wp.getTargetUnit()!=dest)c.orders().attack(dest,u);
            }
        }
        if(t>=refresh)refresh=t+100;
        return ret;
    }
    private void plan(AiContext c,Clash g,List<OrderableUnit> army,List<BaseUnit> seen,double prob,int t){
        float d=distance(z.home,g.contact);
        if(d<800 || z.p.distress!=null && distance(z.home,z.p.distress)<650 || g.friends.size()>40)return;
        if(t>=avoidUntil && prob<(group?.32:.225) && g.risk>500 && g.support<g.risk*1.2 && !press){
            float back=Math.min(460,Math.max(240,d*.22f));
            PointF rally=new PointF(g.contact.x+(z.home.x-g.contact.x)*back/d,g.contact.y+(z.home.y-g.contact.y)*back/d);
            for(var u:g.friends)if(!u.r().isBuildingUnit() && army.contains(u) && u.getMovementType()!=UnitMovementType.WATER &&
                    distance(point(u),rally)>145 && distance(point(u),g.contact)<420 && c.canReach(u,rally.x,rally.y) &&
                    !(u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget)
                    && Clash.life(u)>.62f && prob>.11))assigned.add(u.objectId);
            if(!assigned.isEmpty()){
                at=rally;withdraw=true;until=t+300;avoidUntil=t+1660;
                hitUntil=t+355;refresh=0;
                System.out.println("X_BREAK "+z.p.fieldTeam+" "+t+" "+assigned.size()+" "+prob);
            }
        }
        if(t<hitUntil || prob<(press?.59:.71) || g.friends.size()<2)return;
        BaseUnit best=null;double score=-1;
        for(var v:g.foes){
            int n=0,in=0;
            for(var u:g.friends)if(!u.r().isBuildingUnit() && army.contains(u) && u.canAttackUnitType(v)){
                if(u.isWithinEngagementRange(v))in++;
                if(Math.sqrt(Clash.sq(u,v))<u.getEngagementRange(v)+135)n++;
            }
            if(n<2 || in<1)continue;
            double w=(v.r()==AiUnits.commandCenter()?10:worker(v)?7:Clash.focus(v)?4:v.canAttack()?5:1)+
                    Math.min(6,in)*1.5+Math.min(5,n)*.4+(1-Clash.life(v))*3;
            if(w>score){score=w;best=v;}
        }
        if(best==null)return;
        for(var u:g.friends)if(!u.r().isBuildingUnit() && army.contains(u) && u.canAttackUnitType(best)
                && Math.sqrt(Clash.sq(u,best))<u.getEngagementRange(best)+105 && Clash.life(u)>.32 &&
                (u.isWithinEngagementRange(best)||c.canReach(u,best.posX,best.posY))) {
            assigned.add(u.objectId);
            if(assigned.size()>=(best.r().isBuildingUnit()?16:6))break;
        }
        if(assigned.size()<2){assigned.clear();return;}
        withdraw=false;id=best.objectId;at=point(best);until=t+180;hitUntil=t+340;refresh=0;
        System.out.println("X_FOCUS "+z.p.fieldTeam+" "+t+" "+assigned.size()+" "+prob+" "+best.r().v());
    }
}
