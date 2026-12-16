package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;
import static com.corrodinggames.rts.game.units.UnitMovementType.WATER;

final class FleetChoice {
    final Maritime m;
    static final int PIER=1,SEED=2,ROUTE=4,ESCORT=8,SEA=16;
    int action,saveDeadline,saveAgain,focusUntil,focusSince,guardCalls;
    PointF focus,guide;
    long lead=-1;
    final Map<Long,Integer> next=new HashMap<>();
    final List<PointF> shoreMarks=new ArrayList<>();
    final Map<Integer,Integer> cooldown=new HashMap<>();
    final Map<Long,Mark> reports=new LinkedHashMap<>();
    record Mark(PointF q,int tick,int weight){}
    CrossingNet prediction;
    private Opening opening;
    private int recommendation;
    FleetChoice(Maritime m) {
        this.m=m;
        if(Arrays.asList(m.config.split("\\+")).contains("seaNav"))
            opening=new Opening(System.getProperty("field.net.seaNav"));
        for(String token:m.config.split("\\+"))
            if(token.equals("seaM0") || token.equals("seaM1"))prediction=new CrossingNet(m,token);
    }
    void frame(AiContext c,TidePlan p,List<OrderableUnit> own,List<BaseUnit> seen) {
        if(m.now==25) {
            for(var site:m.sites)if(site.coast()>0)shoreMarks.add(site.q());
        }
        if(m.now==925 && opening!=null)recommendation=opening.suggest(m,p);
        if(m.now==950){
            action=recommendation;
            for (String s:m.config.split("\\+")) action|=switch(s){
                case "seaPier"->PIER;
                case "seaSeed"->SEED;
                case "seaRoute"->ROUTE;
                case "seaGuard"->ESCORT;
                case "seaFleet"->SEA;
                default->0;
            };
            System.out.println("SEA_SELECT "+m.now+" "+action);
        }
        if((action&SEA)!=0 && m.now%150==25) {
            reports.entrySet().removeIf(entry->m.now-entry.getValue().tick>5400 ||
                p.route.visible(c,entry.getValue().q) && seen.stream().noneMatch(e->e.objectId==entry.getKey()));
            for(var e:seen)if(e.r().isBuildingUnit()){
                int v=e.r()==AiUnits.seaFactory()?1300:e.r()==AiUnits.commandCenter()?1250:
                    e.r()==AiUnits.airFactory()||e.r()==AiUnits.landFactory()?1140:Dispatch.isMine(e)?930:390;
                reports.put(e.objectId,new Mark(point(e),m.now,v));
            }
        }
        if(m.now%1500==25)next.entrySet().removeIf(e->e.getValue()<m.now);
    }
    boolean navy(TidePlan p) {
        return (action&PIER)!=0 && m.seaRatio>.065 && m.coastal>0 && (p.islands || m.seaRatio>.115);
    }
    boolean seed(AiContext c,TidePlan p,List<OrderableUnit> own,List<OrderableUnit> workers,List<OrderableUnit> free,
                 List<BaseUnit> seen,CrimsonEconomy economy) {
        if ((action&SEED)==0 || m.now<2100 || m.remote==0 || !p.islands || p.incomeCount==0 ||
                m.now>21800 || p.baseThreat() || p.strikeCount>p.interceptors+1 || m.away>=m.remote)return false;
        int target=p.incomeCount>7 ? 3 : p.incomeCount>=3?2:1;
        if(m.engineers>=target || m.engineers>=1 && m.now<5800)return false;
        if (p.incomeCount<=1 && p.interceptors+p.jetCount==0 && m.now<4750)return false;
        var factories=own.stream().filter(a->a.r()==AiUnits.landFactory()).toList();
        if (factories.isEmpty()) {
            if (c.credits()>1200 && !CrimsonEconomy.building(workers,AiUnits.landFactory()) && !free.isEmpty())
                return economy.place(c,free,seen,p.home,AiUnits.landFactory(),480);
            return false;
        }
        for(var f:factories) {
            if(!idle(f))continue;
            if(f.getUpgradeLevel()==1) {
                if(c.credits()>1500 && c.orders().tryUpgrade(f,null))return true;
                continue;
            }
            if(CrimsonEconomy.make(c,List.of(f),AiUnits.combatEngineer())) {saveDeadline=0;return true;}
            if(m.engineers==0 && c.credits()>1050 && m.now>saveAgain && !p.raid()) {
                saveDeadline=m.now+1250;saveAgain=m.now+2050;
            }
            if(m.now<saveDeadline && c.credits()<3500 && !p.raid())return true;
        }
        return false;
    }
    double route(TidePlan p,OrderableUnit unit,PointF q,List<BaseUnit> seen) {
        if(m.remote==0 || (action&ROUTE)==0 && prediction==null)return 0;
        var s=m.site(q);
        if(s==null)return 0;
        if(prediction!=null)return prediction.cost(s,unit);
        if(!s.remote())return p.recentlyLost(q)?0:1150;
        float x=distance(point(unit),q);
        double bonus=-Math.min(3,s.other())*215;
        if(Maritime.region(point(unit))==s.region())bonus-=620;
        if (m.rival!=null) {
            if(s.rival()<585)bonus+=830;
            bonus+=Math.max(-480,Math.min(920,(s.depth()-s.rival())*.48));
        }
        for (var r:m.runs.values()) if(r.site().region()==s.region() && r.unit()!=unit.objectId)bonus+=460;
        for(var e:seen)if(hitsGround(e)) {
            float risk=Math.max(0,510-distance(q,point(e)));
            bonus+=risk*2;
        }
        for(var pos:reports.values())if(distance(pos.q,q)<370)bonus+=160;
        for(var other:m.sites) if(cooldown.getOrDefault(other.id(),0)>m.now && distance(q,other.q())<400)bonus+=1250;
        return bonus;
    }
    void protect(TidePlan p,OrderableUnit w,PointF q) {
        if((action&(SEA|ESCORT))==0)return;
        var s=m.site(q);
        if(s==null || !s.remote())return;
        if (m.now>focusUntil || w.objectId==lead || focus==null) {
            if(w.objectId!=lead)focusSince=m.now;
            lead=w.objectId;focus=q;focusUntil=m.now+525;
            PointF a=point(w);
            float k=Math.min(1,155f/Math.max(1,distance(a,q)));
            guide=new PointF(a.x+k*(q.x-a.x),a.y+k*(q.y-a.y));
            if ((action&ESCORT)!=0 && !p.noFly(guide,90))p.protect(guide);
        }
    }
    private void move(AiContext c,OrderableUnit u,PointF q) {
        if (m.now<next.getOrDefault(u.objectId,0) || distance(point(u),q)<75)return;
        var order=u.getCurrentWaypoint();
        if (order!=null && (order.getCommandType()==UnitCommandType.move ||
                order.getCommandType()==UnitCommandType.attackMove) &&
                Math.hypot(q.x-order.getTargetX(),q.y-order.getTargetY())<80)return;
        c.orders().attackMove(q.x,q.y,u);next.put(u.objectId,m.now+145);
    }
    private void target(AiContext c,OrderableUnit u,BaseUnit e) {
        var order=u.getCurrentWaypoint();
        if(order==null || order.getCommandType()!=UnitCommandType.attack || order.getTargetUnit()!=e)c.orders().attack(e,u);
        next.put(u.objectId,m.now+65);
    }
    private boolean ship(AiContext c,TidePlan p,OrderableUnit u,List<BaseUnit> seen,boolean help) {
        PointF here=point(u);
        double high=-1e10;
        BaseUnit chosen=null;
        for(var enemy:seen) {
            if(!u.canAttackUnitType(enemy))continue;
            float gap=distance(here,point(enemy));
            boolean inRange=u.isWithinEngagementRange(enemy);
            if(!inRange && (gap>850 || !LandNavigation.reachesNear(c,u,point(enemy),u.getEngagementRange(enemy)*.85f)))continue;
            boolean threat=hitsGround(enemy) || worker(enemy);
            double v=(inRange?1400:0)+(threat?460:0)+(worker(enemy)?680:0)+(enemy.r()==AiUnits.seaFactory()?710:0)
                +(help && distance(point(enemy),guide)<400?530:0)-.76*gap-.065*(enemy.currentHealth+enemy.shield);
            if(v>high){high=v;chosen=enemy;}
        }
        if (chosen!=null){target(c,u,chosen);return true;}
        if(m.now<next.getOrDefault(u.objectId,0))return true;
        double best=Double.NEGATIVE_INFINITY;PointF dest=null;
        List<Mark> candidates=new ArrayList<>(reports.values());
        if(help)candidates.add(new Mark(guide,m.now,1350));
        if(m.rival!=null)candidates.add(new Mark(m.rival,m.now,605));
        for(var q:shoreMarks)if(!p.route.visible(c,q))candidates.add(new Mark(q,m.now,690));
        for(var g:candidates){
            if(distance(here,g.q)<165)continue;
            double v=g.weight-.075*(m.now-g.tick)-.31*distance(here,g.q)+.09*distance(p.home,g.q);
            if(v<=best)continue;
            PointF a=MechPlaybook.reachableNear(c,u,g.q,List.of(),170);
            if(a==null)a=MechPlaybook.reachableNear(c,u,g.q,List.of(),240);
            if(a!=null) {best=v;dest=a;}
        }
        if(dest==null)return false;
        move(c,u,dest);return true;
    }
    List<OrderableUnit> support(AiContext c,TidePlan p,List<OrderableUnit> army,List<BaseUnit> seen) {
        if((action&(ESCORT|SEA))==0)return army;
        boolean help=guide!=null && m.now<focusUntil && !p.baseThreat();
        boolean air=help && (action&ESCORT)!=0 && !p.noFly(guide,45);
        if(!air && (action&SEA)==0)return army;
        List<OrderableUnit> left=new ArrayList<>(army.size());
        int patrol=0,cover=0,hulls=0;
        for(var u:army){
            if(u.getMovementType()==WATER && u.r()!=p.jet && (action&SEA)!=0 && ship(c,p,u,seen,help && hulls++<2))continue;
            if (!air || !airborne(u) || u.currentHealth<.65*u.maxHealth || distance(point(u),guide)>1850 ||
                (u.canAttackSurfaceUnits()?cover>=Math.min(2,p.jetCount):patrol>=Math.min(2,p.interceptors))){
                left.add(u);continue;
            }
            if(u.canAttackSurfaceUnits())cover++;else patrol++;
            BaseUnit foe=seen.stream().filter(e->u.canAttackUnitType(e) &&
                (u.isWithinEngagementRange(e) || distance(point(e),guide)<345 && !p.noFly(point(e),20)))
                .min(Comparator.comparingDouble(e->distance(point(u),point(e))-(worker(e)?325:0)-(hitsAir(e)?280:0))).orElse(null);
            if(foe!=null)target(c,u,foe);else move(c,u,guide);
        }
        if(air && m.now%300==25)System.out.println("SEA_SCREEN "+m.now+" "+lead+" "+patrol+" "+cover);
        return left;
    }
}
