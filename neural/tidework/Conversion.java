package com.corrodinggames.rts.game.ai.custom.training;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;

/** Convert an observed surplus into a mobile group, with a separate route from the main front. */
final class Conversion {
    private final UnitType lab=UnitTypeEnum.experimentalLandFactory,hover=UnitTypeEnum.experimentalHoverTank;
    private final UnitType bee=AiUnits.resolve("fireBee");
    private final Set<Long> party=new HashSet<>();
    private final Map<Long,Integer> orders=new HashMap<>();
    private final Map<Long,Float> baseline=new HashMap<>();
    private int check,attempt,started,readyAt,size,gather,quiet,report,spent,phase,forming;
    private int unsuccessful,lastJob;
    private boolean lift;
    private boolean mass;
    private int commitment;
    private float dealt;
    private boolean reached;
    private PointF goal,turn;
    private final Map<PointF,Integer> explored=new HashMap<>();
    boolean fund(AiContext c,TidePlan p,List<OrderableUnit> own,List<OrderableUnit> crew,
                 List<OrderableUnit> available,List<BaseUnit> seen,CrimsonEconomy econ) {
        var m=p.sea;
        int now=m.now;
        boolean adapt=m.config.contains("seaFlow");
        if (now<48025)return false;
        if (adapt && commitment==0 && now%150==25 && own.stream().anyMatch(u->u.r()==lab && ready(u))) {
            int industry=14*AiUnits.count(own,AiUnits.fabricatorT3())+7*AiUnits.count(own,AiUnits.fabricatorT2());
            int stable=20*p.incomeCount;
            commitment=industry>=stable && stable>0 ? 1:2;
            System.out.println("SEA_SWITCH "+now+" "+industry+" "+stable+" "+commitment);
        }
        mass=m.config.contains("seaMass");
        lift=mass || m.config.contains("seaLift") || adapt && commitment==1;
        if (!(adapt || lift || m.config.contains("seaConvert")))return false;
        if (now%3000==25) {
            System.out.println("SEA_CAP "+now+" "+AiUnits.count(own,lab)+" "+AiUnits.count(own,hover)+" "+
                 AiUnits.count(own,bee)+" "+p.army.size()+" "+Math.round(c.credits()));
        }
        if (now<check || c.credits()<14800 || p.incomeCount<4 || p.baseThreat() || p.interceptors<3 && p.raid())return false;
        check=now+125;
        List<OrderableUnit> factories=own.stream().filter(u->u.r()==lab).toList();
        int cap=c.credits()>75000?18:c.credits()>32000?9:5;
        if(factories.size()<cap && !building(crew,lab)) {
            for (var w:available) {
                PointF at=point(w);
                if (distance(at,p.home)>1380 || dangerous(seen,at,240))continue;
                if(econ.place(c,List.of(w),seen,at,lab,450))return true;
            }
            if(lift && c.credits()>39000 && now>lastJob) {
                lastJob=now+340;
                for (var w:available) {
                    if(w.r()!=AiUnits.builder() || dangerous(seen,point(w),210))continue;
                    for (int step=0;step<24;step++) {
                        double a=step*Math.PI/12;
                        float r=step%2==0?180:275;
                        PointF plot=new PointF(w.posX+r*(float)Math.cos(a),w.posY+r*(float)Math.sin(a));
                        if (p.route.visible(c,plot) && c.canReach(w,plot.x,plot.y) && econ.place(c,List.of(w),seen,plot,lab,380))return true;
                    }
                }
            }
        }
        if (factories.stream().noneMatch(CrimsonEconomy::idle))return false;
        int force=AiUnits.count(own,hover);
        if(lift && AiUnits.count(own,bee)<(mass?96:65) && make(c,factories,bee))return true;
        if(force<Math.min(60,16+factories.size()*3) && make(c,factories,hover))return true;
        return AiUnits.count(own,bee)<22 && make(c,factories,bee);
    }

    PointF near(AiContext c,OrderableUnit u,PointF q) {
        if(q==null || c.canReach(u,q.x,q.y))return q;
        return reachableNear(c,u,q,List.of(),145);
    }
    private void begin(AiContext c,TidePlan p,List<OrderableUnit> army) {
        var m=p.sea;
        UnitType kind=lift?bee:hover;
        List<OrderableUnit> group=army.stream().filter(u->u.r()==kind && u.currentHealth>=.7*u.maxHealth)
                .sorted(Comparator.comparingDouble(u->distance(point(u),p.home))).toList();
        readyAt=m.now+400;
        if (m.now>=report) {
            report=m.now+3000;
            System.out.println("SEA_STAGE "+m.now+" "+army.size()+" "+group.size()+" "+(!group.isEmpty() && near(c,group.getFirst(),m.rival)!=null));
        }
        if (group.size()<(mass?24:lift?14:9)+Math.min(15,5*unsuccessful))return;
        goal=m.rival;
        if(goal==null)return;
        if(p.route.visible(c,goal) || explored.containsKey(goal) && explored.get(goal)+12500>m.now){
            goal=p.pools.stream().filter(q->!p.route.visible(c,q) && distance(q,p.home)>950 && !explored.containsKey(q))
                    .min(Comparator.comparingDouble(q->distance(q,m.rival))).orElse(m.rival);
        }
        if (near(c,group.get(0),goal)==null){
            goal=p.pools.stream().filter(q->!p.route.visible(c,q) && near(c,group.getFirst(),q)!=null
                    && !explored.containsKey(q)).min(Comparator.comparingDouble(q->distance(q,m.rival))).orElse(null);
            if (goal==null)return;
        }
        turn=(attempt%3==0)?new PointF(goal.x,p.home.y):attempt%3==1?new PointF(p.home.x,goal.y):null;
        if(turn!=null && (distance(turn,p.home)<1100 || distance(turn,goal)<1100))turn=null;
        if(turn!=null) turn=near(c,group.getFirst(),turn);
        if(turn==null)turn=near(c,group.getFirst(),new PointF(.55f*p.home.x+.45f*goal.x,.55f*p.home.y+.45f*goal.y));
        if(turn==null)turn=goal;
        started=m.now;attempt++;phase=0;size=Math.min(mass?60:44,group.size()-1);dealt=0;reached=false;
        for(int i=0;i<size;i++) {
            var u=group.get(i);party.add(u.objectId);baseline.put(u.objectId,u.totalDamageDealt);
        }
        if(mass) {
            int guards=Math.min(size/2,Math.max(0,p.interceptors-8));
            for(var u:army)if(guards>0 && airborne(u) && !u.canAttackSurfaceUnits() && u.currentHealth>.7*u.maxHealth){
                party.add(u.objectId);baseline.put(u.objectId,u.totalDamageDealt);guards--;
            }
        }
        gather=started+(int)(distance(p.home,turn)*1.7)+2200;
        System.out.println("SEA_WAVE "+started+" "+size+" "+(int)goal.x+" "+(int)goal.y);
    }
    private void end(int now,String reason) {
        System.out.println("SEA_WAVE_END "+now+" "+reason+" "+reached+" "+Math.round(dealt)+" "+size);
        if(!reached || dealt<size*900)unsuccessful++;else unsuccessful=0;
        if(reached)explored.put(goal,now);
        readyAt=unsuccessful>=2?Integer.MAX_VALUE:now+1600;
        party.clear();baseline.clear();orders.clear();
    }
    List<OrderableUnit> advance(AiContext c,TidePlan p,List<OrderableUnit> army,List<BaseUnit> seen) {
        var m=p.sea;
        if((!m.config.contains("seaColumn") && !lift) || m.now<54025 || m.rival==null)return army;
        if(party.isEmpty() && m.now>=readyAt && !p.baseThreat())begin(c,p,army);
        if(party.isEmpty())return army;
        int alive=0,close=0;
        for(var u:army)if(party.contains(u.objectId)){
            if (u.r()==(lift?bee:hover)) {
                alive++;
                if(distance(point(u),turn)<380)close++;
                if(distance(point(u),goal)<400)reached=true;
            }
            float old=baseline.put(u.objectId,u.totalDamageDealt);
            dealt+=Math.max(0,u.totalDamageDealt-old);
        }
        if (alive*2<size || m.now>gather+13500 || p.baseThreat() && p.incomeCount<4) {
            end(m.now,alive*2<size?"loss":"regroup");return army;
        }
        if(close>=(mass?.72:.5)*alive || m.now>gather)phase=1;
        ArrayList<OrderableUnit> left=new ArrayList<>();
        for(var u:army) {
            if(!party.contains(u.objectId)){left.add(u);continue;}
            if (orders.getOrDefault(u.objectId,0)>m.now)continue;
            BaseUnit best=null;double high=-Double.MAX_VALUE;
            for(var v:seen) {
                if(!u.canAttackUnitType(v))continue;
                float g=distance(point(u),point(v));
                boolean income=Dispatch.isMine(v);
                boolean main=v.r()==AiUnits.commandCenter() || v.r()==AiUnits.airFactory() ||
                      v.r()==AiUnits.landFactory() || v.r()==lab || v.r()==AiUnits.fabricatorT3();
                boolean range=u.isWithinEngagementRange(v);
                if (!range && !(phase==1 && main && g<510))continue;
                double score=(main?2000:income?1500:worker(v)?1100:hitsGround(v)?850:0)+(range?475:0)-g-.06*v.currentHealth;
                if(score>high){best=v;high=score;}
            }
            var wp=u.getCurrentWaypoint();
            if(best!=null){
                if(wp==null || wp.getCommandType()!=UnitCommandType.attack || wp.getTargetUnit()!=best)c.orders().attack(best,u);
            } else {
                PointF at=near(c,u,phase==0?turn:goal);
                if(at!=null && distance(point(u),at)>120 && (wp==null || wp.getCommandType()!=UnitCommandType.move ||
                        Math.hypot(wp.getTargetX()-at.x,wp.getTargetY()-at.y)>135))c.orders().move(at.x,at.y,u);
                if(phase==1 && reached && p.route.visible(c,goal) && seen.stream().noneMatch(e->e.r().isBuildingUnit() &&
                   distance(point(e),goal)<400)){end(m.now,"clear");return army;}
            }
            orders.put(u.objectId,m.now+110);
        }
        return left;
    }
}
