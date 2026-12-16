package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.WorkPlan.*;

/** Verify new construction by persistent friendly object ID. Native order acceptance is not completion. */
final class Settlements {
    private static final class Ticket {
        final int tick,k;
        final long actor;
        final PointF pos;
        long site;
        boolean began;
        Ticket(int tick,int k,long actor,long site,PointF pos) {
            this.tick=tick;this.k=k;this.actor=actor;this.site=site;this.pos=pos;
        }
    }
    private record Avoid(int kind,PointF at,int until) {}
    private final List<Ticket> open=new ArrayList<>();
    private final List<Avoid> blocked=new ArrayList<>();
    void add(int tick,int kind,long actor,long target,PointF q) {
        open.add(new Ticket(tick,kind,actor,target,new PointF(q.x,q.y)));
    }
    boolean blocked(int kind,PointF q) {
        for (Avoid a:blocked) if(a.kind==kind && distance(q,a.at)<62)return true;
        for (Ticket t:open) if(t.k==kind && distance(t.pos,q)<72)return true;
        return false;
    }
    void reject(int kind,PointF q,int tick) {
        if (kind==TOWER || kind==AA || kind==AIR) blocked.add(new Avoid(kind,q,tick+1300));
    }
    private static void event(Ticket t,int now,String status) {
        Dispatch.report("F_STATUS "+t.tick+" "+t.k+" "+t.actor+" "+now+" "+status+" "+t.site);
    }
    void check(int now,Dispatch d,List<OrderableUnit> own) {
        blocked.removeIf(x->now>=x.until);
        if(open.isEmpty())return;
        for (var it=open.iterator();it.hasNext();) {
            Ticket t=it.next();
            int age=now-t.tick;
            OrderableUnit actor=null,building=null;
            for (var u:own) {
                if (u.objectId==t.actor)actor=u;
                if (t.site>=0 && u.objectId==t.site)building=u;
                if (t.site<0 && (t.k==TOWER || t.k==AA || t.k==AIR || t.k==CLAIM)
                        && u.r()==d.types[t.k] && distance(point(u),t.pos)<29) building=u;
            }
            String done=null;
            if(t.k==TOWER || t.k==AA || t.k==AIR || t.k==CLAIM || t.k==HELP) {
                if (building!=null) {
                    t.site=building.objectId;
                    if (!t.began) {event(t,now,t.k==HELP?"linked":"started");t.began=true;}
                    if (building.buildProgress>=1)done="finished";
                    else if (age>=5400)done="unfinished";
                } else if (t.site>=0)done="lost";
                else {
                    var wp=actor==null?null:actor.getCurrentWaypoint();
                    boolean active=wp!=null && (wp.getCommandType()==UnitCommandType.build ||
                            wp.getCommandType()==UnitCommandType.move || wp.getCommandType()==UnitCommandType.repair);
                    if (actor==null)done="actor_gone";
                    else if(age>=5400 || age>=225 && !active)done="not_started";
                }
                if (done!=null && !done.equals("finished") && (t.k==AA || t.k==AIR || t.k==TOWER))
                    blocked.add(new Avoid(t.k,t.pos,now+5000));
            } else if (actor==null) done="producer_gone";
            else if(t.k>=MINE2 && t.k<=AA2 &&
                (t.k==TECH ? actor.getUpgradeLevel()>=2 : actor.r()==d.types[t.k]))done="upgraded";
            else if (!Dispatch.idle(actor)) {
                if (!t.began) {event(t,now,"queued");t.began=true;}
                if (age>=5400)done="pending";
            } else if(t.began) done="queue_empty";
            else if(age>=125) done="not_queued";
            if (done!=null) {event(t,now,done);it.remove();}
        }
    }
}
