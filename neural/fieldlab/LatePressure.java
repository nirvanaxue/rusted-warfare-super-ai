package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** A lab-only alternative objective for high-income island deadlocks. Limited to a share of a large group. */
final class LatePressure {
    private final TidePlan p;
    private final boolean enabled;
    private final PointF rival;
    private final Set<Long> wing=new HashSet<>();
    private final Map<Long,Integer> orders=new HashMap<>();
    private final Map<Long,Float> previous=new HashMap<>();
    private PointF corner,goal;
    private int tick,waitUntil,started,attempt,departure,size,failed;
    private boolean turning,visited;
    private float dealt;
    LatePressure(TidePlan p) {
        this.p=p;
        enabled=Arrays.asList(System.getProperty("field.mode."+p.fieldTeam,"off").split("\\+")).contains("breakout");
        rival=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().tileMap.crimsonPreview
                .publicRival(p.fieldTeam,Integer.getInteger("ct3.rival."+p.fieldTeam,-1),p.home);
    }
    private void assemble(List<OrderableUnit> army) {
        int direction=(attempt++)%2;
        float x=direction==0?p.home.x:rival.x,y=direction==0?rival.y:p.home.y;
        if (Math.min(distance(new PointF(x,y),p.home),distance(new PointF(x,y),rival))<680) {
            x=(p.home.x+rival.x)/2;y=(p.home.y+rival.y)/2;
            if(Math.abs(p.home.x-rival.x)>Math.abs(p.home.y-rival.y))y=direction==0?200:p.center.y*2-200;
            else x=direction==0?200:p.center.x*2-200;
        }
        corner=new PointF(.85f*x+.15f*p.center.x,.85f*y+.15f*p.center.y);
        List<OrderableUnit> group=army.stream().filter(u->airborne(u) && u.currentHealth>=.67f*u.maxHealth)
          .sorted(Comparator.comparingDouble(u->distance(point(u),corner)+.4*distance(point(u),p.home))).toList();
        int n=(int)group.stream().filter(OrderableUnit::canAttackSurfaceUnits).count();
        if(n<12 || group.size()<20){waitUntil=tick+430;return;}
        int attack=Math.min(25,(n+1)/2);
        int escort=Math.min((group.size()-n)/2,attack);
        for(var u:group) {
            if(u.canAttackSurfaceUnits()) {if(attack<=0)continue;attack--;}
            else {if(escort<=0)continue;escort--;}
            wing.add(u.objectId);previous.put(u.objectId,u.totalDamageDealt);
        }
        goal=rival;
        size=wing.size();started=tick;
        turning=false;visited=false;dealt=0;
        departure=tick+Math.round(distance(p.home,corner)/1.2f)+1250;
        System.out.println("LATE_FORM "+tick+" "+size+" "+direction);
    }
    private void end(String why) {
        System.out.println("LATE_END "+tick+" "+why+" "+(tick-started)+" "+Math.round(dealt)+" "+visited);
        wing.clear();orders.clear();previous.clear();waitUntil=tick+(dealt>2500?1250:2400);
        if (why.equals("depleted") || !visited) {
            if (++failed>=2) {
                waitUntil=Integer.MAX_VALUE;
                System.out.println("LATE_HALTED "+tick);
            }
        } else failed=0;
    }
    private int value(BaseUnit u) {
        if(u.r()==AiUnits.commandCenter())return 4800;
        if(u.r()==AiUnits.airFactory() || u.r()==AiUnits.mechFactoryT2())return 2500;
        if(u.r()==AiUnits.landFactory() || u.r()==AiUnits.seaFactory() || u.r()==AiUnits.mechFactory())return 2200;
        if(u.r()==AiUnits.fabricatorT3() || Dispatch.isMine(u))return 1900;
        if(worker(u))return 1700;
        return u.r().isBuildingUnit()?750:0;
    }
    List<OrderableUnit> filter(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen) {
        tick=c.tick();
        if(!enabled || rival==null || tick<72025 || tick<waitUntil)return army;
        if(wing.isEmpty()) {
            if(p.baseThreat() || p.incomeCount<5 || army.size()<20)return army;
            assemble(army);
            if(wing.isEmpty())return army;
        }
        int here=0,alive=0,combat=0;
        for(var u:army) if(wing.contains(u.objectId)) {
            alive++;
            if(u.canAttackSurfaceUnits())combat++;
            if(distance(point(u),corner)<520)here++;
            if(distance(point(u),rival)<390)visited=true;
            float was=previous.put(u.objectId,u.totalDamageDealt);
            dealt+=Math.max(0,u.totalDamageDealt-was);
        }
        if(!turning && (here>=Math.max(3,alive*.60) || tick>departure))turning=true;
        if(combat<3 || alive*2<size || tick>departure+5400 || p.baseThreat() && p.incomeCount<4) {
            end(combat<3 || alive*2<size?"depleted":"release");
            return army;
        }
        BaseUnit valuable=null;
        double high=0;
        if(turning) for(var e:seen) {
            double d=distance(point(e),rival);
            if(d>980)continue;
            double score=value(e)-.4*d;
            if(score>high) {valuable=e;high=score;}
        }
        if(valuable!=null)goal=point(valuable);
        else if(visited && p.route.visible(c,goal)) {
            end("searched");
            return army;
        }
        List<OrderableUnit> others=new ArrayList<>();
        for(var u:army) {
            if(!wing.contains(u.objectId) || u.currentHealth<.22f*u.maxHealth){others.add(u);continue;}
            if(tick<orders.getOrDefault(u.objectId,0))continue;
            BaseUnit selected=null;
            if(valuable!=null && distance(point(u),point(valuable))<660 && u.canAttackUnitType(valuable))selected=valuable;
            if(selected==null && !u.canAttackSurfaceUnits())selected=seen.stream().filter(e->airborne(e)
                && u.canAttackUnitType(e) && distance(point(u),point(e))<315)
                .min(Comparator.comparingDouble(e->distance(point(u),point(e)))).orElse(null);
            var wp=u.getCurrentWaypoint();
            if(selected!=null) {
                if(wp==null || wp.getCommandType()!=UnitCommandType.attack || wp.getTargetUnit()!=selected)
                    c.orders().attack(selected,u);
            } else {
                PointF dest=turning?goal:corner;
                if(distance(point(u),dest)>110 && (wp==null || wp.getCommandType()!=UnitCommandType.move
                        || Math.hypot(wp.getTargetX()-dest.x,wp.getTargetY()-dest.y)>140))
                    c.orders().move(dest.x,dest.y,u);
            }
            orders.put(u.objectId,tick+75);
        }
        return others;
    }
}
