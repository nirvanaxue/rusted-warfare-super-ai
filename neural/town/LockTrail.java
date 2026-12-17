package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** A red order line belongs to a particular friendly unit. An autonomous weapon lock or
 * an attack-move order does not produce that line. Only previously seen targets qualify. */
final class LockTrail {
    final Town z;
    final boolean enabled,picket;
    // Target is an opaque identity used only to compare against current orders/visible units.
    record Sight(int tick,PointF at,boolean flies,boolean builder,boolean raider){}
    final Map<BaseUnit,Sight> memory=new IdentityHashMap<>();
    final Map<BaseUnit,OrderBearing> first=new IdentityHashMap<>();
    final Set<BaseUnit> visible=Collections.newSetFromMap(new IdentityHashMap<>());
    int next,report,checks,intersections,help,killswitch;
    LockTrail(Town town){z=town;enabled=z.has("seaBearing");picket=z.has("seaPicket");}

    List<OrderableUnit> direct(AiContext c,List<OrderableUnit> all,List<BaseUnit> seen){
        if(!enabled && !picket)return all;
        int now=z.now;
        if(enabled){
            first.clear();visible.clear();
            memory.values().removeIf(m->now-m.tick>420);
            for(var v:seen)if(!v.r().isBuildingUnit() && (worker(v) || v.canAttack())){
                visible.add(v);
                memory.put(v,new Sight(now,point(v),v.i(),worker(v),hitsGround(v)));
            }
        }
        if(all.isEmpty() || z.p.baseThreat() || z.response.localGround>=4 || z.response.localAir>=4)return all;
        var left=new ArrayList<OrderableUnit>(all.size());
        PointF guess=null;Sight event=null;
        int searching=0,lines=0;
        for(var u:all){
            var wp=u.getCurrentWaypoint();
            if(!enabled || wp==null || wp.getCommandType()!=UnitCommandType.attack || !u.i() ||
               Clash.life(u)<.58f || !ready(u) || u.transportContainer!=null){left.add(u);continue;}
            BaseUnit token=wp.getTargetUnit();
            Sight known=memory.get(token);
            if(known==null || visible.contains(token) || lines>=40 || now-known.tick>340 ||
               (!known.builder && !known.raider && !known.flies) || distance(point(u),known.at)>930){
                left.add(u);continue;
            }
            OrderBearing line=OrderBearing.read(u,wp);
            if(line==null){left.add(u);continue;}
            lines++;checks++;
            var other=first.putIfAbsent(token,line);
            PointF q=other==null?null:line.meet(other);
            boolean fix=q!=null && distance(q,known.at)<180+(now-known.tick)*3.6f;
            if(!fix)q=line.tip();else intersections++;
            if(!(q.x>=0 && q.y>=0 && q.x<2*z.p.center.x && q.y<2*z.p.center.y) ||
               z.p.covered(q,85) || z.p.covered(point(u),30) || searching>=4){
                left.add(u);continue;
            }
            // Let the original live order continue. Never reissue an attack against a hidden object.
            searching++;
            if(guess==null || fix){guess=q;event=known;}
        }
        if(guess!=null && now>=next && (event.builder || event.raider || distance(z.home,guess)<970)){
            OrderableUnit best=null;float cost=720;
            for(var u:left)if(u.i() && ready(u) && Clash.life(u)>.7 && (event.flies?hitsAir(u):hitsGround(u)) &&
                !u.isAttackCommandActive() && u.attackTarget==null && u.canExecuteMovementCommands()){
                float gap=distance(point(u),guess);
                if(gap<cost && gap>125){best=u;cost=gap;}
            }
            if(best!=null && c.canReach(best,guess.x,guess.y)){
                c.orders().attackMove(guess.x,guess.y,best);left.remove(best);next=now+155;help++;
            }
        }
        if(picket && now>=killswitch && now<59000){
            for(var v:seen)if(worker(v) && !z.p.covered(point(v),85)){
                int risk=0;
                for(var e:seen)if(hitsAir(e) && distance(point(e),point(v))<Clash.range(e)+160)risk++;
                if(risk>0)continue;
                int sent=0;
                for(var it=left.iterator();it.hasNext() && sent<2;){
                    var u=it.next();
                    if(!u.i() || !ready(u) || !u.canAttackUnitType(v) || !hitsGround(u) ||
                       distance(point(u),point(v))>565 || Clash.life(u)<.48f)continue;
                    if(!u.isAttackCommandActive() || u.getCurrentWaypoint().getTargetUnit()!=v)c.orders().attack(v,u);
                    sent++;it.remove();
                }
                if(sent>0){killswitch=now+55;break;}
            }
        }
        if(checks>0 && now>=report){
            System.out.println("R_LINE "+z.p.fieldTeam+" "+now+" "+checks+" "+intersections+" "+help);
            report=now+600;checks=intersections=help=0;
        }
        return left;
    }
}
