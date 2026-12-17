package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.ready;

/** Short edge-of-range passes, exclusively against a visible first-tier lightning tower. */
final class ArcStep {
    private final Town z;
    private final boolean on;
    private final Map<Long,Pass> passes=new HashMap<>();
    private static final class Pass {
        long tower;
        boolean back,odd;
        int last,shot=-1000,turn,start;
    }
    ArcStep(Town town){z=town;on=town.has("seaArcStep");}
    List<OrderableUnit> act(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!on || army.isEmpty())return army;
        int t=c.tick();
        passes.values().removeIf(p->t-p.last>100);
        var guns=new ArrayList<OrderableUnit>();
        for(var e:seen)if(e instanceof OrderableUnit v && v.r()==z.shock && ready(v))guns.add(v);
        if(guns.isEmpty()){passes.clear();return army;}
        var free=new ArrayList<OrderableUnit>(army.size());
        for(var u:army){
            if(u.r()!=AiUnits.mechMinigun() || !ready(u) || u.transportContainer!=null ||
               !step(c,u,guns,seen,t))free.add(u);
        }
        return free;
    }
    private boolean step(AiContext c,OrderableUnit u,List<OrderableUnit> guns,List<BaseUnit> seen,int t){
        OrderableUnit tower=null;
        float d=280;
        for(var v:guns){
            float r=(float)Math.hypot(v.posX-u.posX,v.posY-u.posY);
            if(r<d && u.canAttackUnitType(v)){tower=v;d=r;}
        }
        if(tower==null || d<90 || tower.movementLevels==null || tower.movementLevels.length==0)return false;
        float own=u.getEngagementRange(tower),enemy=tower.getEngagementRange(u);
        if(enemy>own+1 || d>own+64)return false;
        // Never bait a higher tier, a second overlapping gun, or a covered position.
        for(var v:seen)if(v!=tower && ready(v) && v instanceof OrderableUnit a && a.canAttack() &&
             !a.i() && a.canAttackUnitType(u) && Math.hypot(v.posX-u.posX,v.posY-u.posY)<a.getEngagementRange(u)+50)return false;
        var muzzle=tower.movementLevels[0];
        if(muzzle==null)return false;
        float dx=(u.posX-tower.posX)/d,dy=(u.posY-tower.posY)/d;
        float angle=(float)Math.abs(Math.IEEEremainder(Math.toDegrees(Math.atan2(dy,dx))-muzzle.targetX,360));
        Pass p=passes.get(u.objectId);
        if(p==null || p.tower!=tower.objectId || t-p.last>50){
            p=new Pass();p.tower=tower.objectId;p.odd=muzzle.isOddShot;p.start=t;
            passes.put(u.objectId,p);
        }
        if(p.odd!=muzzle.isOddShot)p.shot=t;
        p.odd=muzzle.isOddShot;p.last=t;
        // 25 ticks between decisions. T1 rotates at 3 deg/tick and needs a 30-tick charge.
        // Use only the observed firing edge to count the short recovery window.
        boolean recovery=t-p.shot<75;
        boolean edge=own>enemy+5 && d>enemy+1 && d<own;
        boolean opening=angle>=112 || recovery || edge;
        if(d>enemy+31 && !opening && !p.back)return false;
        if(p.back && d>=enemy+3 && opening && t>=p.turn)p.back=false;
        if(!p.back && !edge && !recovery && angle<=80 && d<=enemy+8){
            p.back=true;p.turn=t+50;
        }
        var wp=u.getCurrentWaypoint();
        if(p.back || d>enemy && !opening){
            if(t-p.start>675 && d>enemy+3){passes.remove(u.objectId);return false;}
            if(d<enemy+6 || wp!=null && wp.getCommandType()==UnitCommandType.attack){
                float r=enemy+18;
                float x=tower.posX+r*dx,y=tower.posY+r*dy;
                if(x<15 || y<15 || x>=2*z.p.center.x-15 || y>=2*z.p.center.y-15 || !c.canReach(u,x,y))return false;
                if(wp==null || wp.getCommandType()!=UnitCommandType.move || Math.hypot(wp.getTargetX()-x,wp.getTargetY()-y)>8){
                    c.orders().move(x,y,u);
                    System.out.println("R_DODGE "+z.p.fieldTeam+" "+t+" "+u.objectId+" "+Math.round(d)+" "+Math.round(angle));
                }
            }
            return true;
        }
        if(wp==null || wp.getCommandType()!=UnitCommandType.attack || wp.getTargetUnit()!=tower){
            c.orders().attack(tower,u);
            System.out.println("R_PEEK "+z.p.fieldTeam+" "+t+" "+u.objectId+" "+Math.round(d)+" "+Math.round(angle));
        }
        return true;
    }
}
