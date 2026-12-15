package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Per-side air scouting and reassignment. Only observed positions survive a frame. */
final class TideAirLanes {
    private record Mark(PointF at,int tick,int value,boolean fixed) {}
    private record Hazard(PointF at,float radius,float weight) {}
    private final TidePlan p;
    private final Map<Long,Mark> economy=new LinkedHashMap<>();
    private final Map<Long,PointF> previous=new LinkedHashMap<>();
    private final List<Mark> losses=new ArrayList<>();
    private final List<Hazard> danger=new ArrayList<>();
    private final Map<PointF,Integer> visit=new LinkedHashMap<>();
    private final Map<Long,Integer> recovering=new HashMap<>();
    private final List<PointF> scouts=new ArrayList<>();
    private final Lane primary, flank;
    private final int nx,ny;
    private final float sx,sy;
    private final float[] costs;
    private final PointF[] cells;
    private int nextSurvey, lastLoss=-9999, lastTrace, lastChange;
    private int defenses;
    private int assembleUntil, pushUntil;
    private PointF assembly;
    private final com.corrodinggames.rts.game.units.UnitType airship=AiUnits.resolve("missileAirship");
    private int now;
    private PointF rally;

    TideAirLanes(TidePlan plan) {
        p=plan;
        nx=Math.max(4,Math.min(52,(int)Math.ceil(p.center.x*2/116)));
        ny=Math.max(4,Math.min(52,(int)Math.ceil(p.center.y*2/116)));
        sx=p.center.x*2/nx;
        sy=p.center.y*2/ny;
        cells=new PointF[nx*ny];
        costs=new float[cells.length];
        for (int i=0;i<cells.length;i++) cells[i]=new PointF((i%nx+.5f)*sx,(i/nx+.5f)*sy);
        primary=new Lane();
        flank=new Lane();
        scouts.addAll(p.pools);
        scouts.addAll(p.opening.candidates());
        // Even an empty or nonstandard map can be explored without reading who joined.
        for (int x=1;x<=5;x++) for(int y=1;y<=5;y++)
            scouts.add(new PointF(p.center.x*x/3,p.center.y*y/3));
    }

    private static int value(BaseUnit e) {
        if (worker(e)) return 1050;
        if (e.r()==AiUnits.commandCenter()) return 1250;
        if (e.r().p() || e.r()==AiUnits.extractorT1()) return 1450;
        if (e.r()==AiUnits.airFactory() || e.r()==AiUnits.seaFactory()) return 1230;
        if (e.r()==AiUnits.fabricatorT3() || e.r()==AiUnits.fabricatorT2()) return 1350;
        return e.r().isBuildingUnit() ? (hitsAir(e)?340:780) : 0;
    }

    private void observe(AiContext c,List<OrderableUnit> air,List<BaseUnit> seen) {
        for (OrderableUnit unit:air) previous.remove(unit.objectId);
        for (PointF site:previous.values()) {
            if (distance(site,p.home)>400) {
                losses.add(new Mark(site,now,0,false));
                lastLoss=now;
            }
        }
        previous.clear();
        for (OrderableUnit unit:air) previous.put(unit.objectId,point(unit));
        losses.removeIf(m->now-m.tick>3400);
        while (losses.size()>20) losses.remove(0);
        recovering.entrySet().removeIf(e->now>e.getValue());
        for (BaseUnit e:seen) {
            int worth=value(e);
            if (worth>0) economy.put(e.objectId,new Mark(point(e),now,worth,e.r().isBuildingUnit()));
        }
        economy.values().removeIf(m->now-m.tick>(m.fixed?9500:360) || (m.tick!=now && p.route.visible(c,m.at)));
        danger.clear();
        defenses=0;
        for (TidePlan.Sight s:p.contacts()) {
            if (!s.aa()) continue;
            float r=Math.max(140,s.reach())+105;
            danger.add(new Hazard(s.at(),r,s.building()?5.8f:3.2f));
            if (s.building()) defenses++;
        }
        for (Mark m:losses) danger.add(new Hazard(m.at,340,3f*(1f-(now-m.tick)/3500f)));
        for (BaseUnit e:seen) if (airborne(e) && hitsAir(e)) danger.add(new Hazard(point(e),260,1.7f));
        for (PointF q:scouts) if (p.route.visible(c,q)) visit.put(q,now);
    }

    private float exposure(PointF q) {
        float risk=0;
        for (Hazard h:danger) {
            float dx=q.x-h.at.x, dy=q.y-h.at.y, d2=dx*dx+dy*dy;
            if (d2<h.radius*h.radius) risk+=h.weight*(1-.5f*d2/(h.radius*h.radius));
        }
        return risk;
    }

    private int cell(PointF q) {
        return Math.min(nx-1,Math.max(0,(int)(q.x/sx)))+nx*Math.min(ny-1,Math.max(0,(int)(q.y/sy)));
    }

    private record Step(int index,double cost) implements Comparable<Step> {
        public int compareTo(Step s) {
            int order=Double.compare(cost,s.cost);
            return order!=0 ? order : Integer.compare(index,s.index);
        }
    }

    /** A reverse shortest-path search shares a route across the entire formation. */
    private final class Lane {
        private final double[] dist=new double[cells.length];
        private final int[] next=new int[cells.length];
        private PointF goal;

        void plan(PointF at) {
            goal=at;
            if (goal==null) return;
            Arrays.fill(dist,Double.POSITIVE_INFINITY);
            Arrays.fill(next,-1);
            int end=cell(goal);
            PriorityQueue<Step> open=new PriorityQueue<>();
            open.add(new Step(end,0));
            dist[end]=0;
            while (!open.isEmpty()) {
                Step s=open.poll();
                int i=s.index;
                if (s.cost>dist[i]) continue;
                for (int dy=-1;dy<=1;dy++) for (int dx=-1;dx<=1;dx++) {
                    int x=i%nx+dx, y=i/nx+dy;
                    if (x<0 || y<0 || x>=nx || y>=ny || (dx==0 && dy==0)) continue;
                    int j=y*nx+x;
                    double len=dx==0?sy:dy==0?sx:Math.hypot(sx,sy);
                    double total=s.cost+len*(1+.85*costs[i]+.85*costs[j]);
                    if (total+.001<dist[j]) {
                        dist[j]=total;
                        next[j]=i;
                        open.add(new Step(j,total));
                    }
                }
            }
        }

        PointF waypoint(PointF at) {
            int i=cell(at);
            if (goal==null || next[i]<0 || distance(at,goal)<145) return goal;
            int j=next[i];
            // Look ahead only along straight segments so corners cannot cut through a hot cell.
            for (int k=0;k<3 && next[j]>=0 && next[j]-j==j-i;k++) {
                i=j;
                j=next[j];
            }
            return next[j]<0 ? goal:cells[j];
        }
    }

    private PointF choose(AiContext c,PointF here,PointF current,PointF avoid,int strength) {
        double best=-Double.MAX_VALUE;
        PointF target=null;
        for (Mark m:economy.values()) {
            PointF q=m.at;
            float risk=exposure(q);
            boolean vulnerable=m.value==1250 && p.weakHub(q);
            if (vulnerable) risk=Math.max(0,risk-5.8f);
            if (avoid!=null && distance(q,avoid)<580) continue;
            if (risk>=(strength<6?3.2:7) && strength<15) continue;
            double score=m.value+.12*distance(p.home,q)-.21*distance(here,q)
                    -(strength>=15?75:235)*risk-(now-m.tick)*.04;
            if (current!=null && distance(q,current)<90) score+=180;
            if (strength>=10 && m.value==1250) score+=780;
            if (p.standoff() && m.value==1250 && risk<3) score+=1850;
            if (vulnerable) score+=1500;
            if (score>best) {best=score;target=q;}
        }
        for (PointF q:scouts) {
            if (p.route.visible(c,q) || distance(q,p.home)<440 || avoid!=null && distance(q,avoid)<580) continue;
            int age=now-visit.getOrDefault(q,-8500);
            double score=(p.pools.contains(q)?480:p.opening.candidates().contains(q)?350:-250)
                    +.058*Math.min(10000,age)-.21*distance(here,q)+.11*distance(p.home,q)
                    -280*exposure(q);
            if (current!=null && distance(q,current)<70) score+=200;
            if (p.standoff() && p.opening.candidates().contains(q) && !visit.containsKey(q)) score+=1150;
            if (score>best) {best=score;target=q;}
        }
        return target;
    }

    private boolean closeToHome(BaseUnit e) {
        return distance(point(e),p.home)<500 || p.mines.stream().anyMatch(m->distance(point(m),point(e))<365);
    }

    boolean direct(TideFlight control,AiContext c,List<OrderableUnit> army,List<BaseUnit> seen) {
        now=c.tick();
        List<OrderableUnit> air=army.stream().filter(TidePlan::airborne).toList();
        observe(c,air,seen);
        if (air.isEmpty() || !(p.standoff() || p.islands || defenses>=2 || losses.size()>=2)) return false;
        if (p.baseThreat()) return false;
        int strength=(int)air.stream().filter(OrderableUnit::canAttackSurfaceUnits).count();
        boolean split=strength>=7;
        PointF here=point(air.get(0));
        if (now>=nextSurvey || primary.goal==null || now==lastLoss) {
            nextSurvey=now+135;
            for (int i=0;i<cells.length;i++) costs[i]=exposure(cells[i]);
            PointF q=choose(c,here,primary.goal,null,strength);
            if (strength>=12 && pushUntil>now && primary.goal!=null
                    && (!p.route.visible(c,primary.goal) || economy.values().stream()
                    .anyMatch(m->m.fixed && distance(m.at,primary.goal)<250))) q=primary.goal;
            if (q==null) return false;
            if (primary.goal==null || distance(q,primary.goal)>300) lastChange=now;
            if (now-lastChange>3250) {
                losses.add(new Mark(q,now-600,0,false));
                lastChange=now;
            }
            primary.plan(q);
            flank.plan(split?choose(c,here,flank.goal,q,3):null);
            rally=p.mines.stream().filter(TidePlan::ready).map(MechPlaybook::point)
                    .filter(m->exposure(m)<1.5f).min(Comparator.comparingDouble(m->distance(m,primary.goal))).orElse(p.home);
            if (strength>=8 && defenses>0 && now>pushUntil && now>assembleUntil) {
                PointF spot=null;
                double best=Double.POSITIVE_INFINITY;
                for (int i=0;i<cells.length;i++) {
                    if (costs[i]>.7 || distance(cells[i],q)<465) continue;
                    double cost=distance(cells[i],q)+.43*distance(p.home,cells[i]);
                    if (cost<best) {best=cost;spot=cells[i];}
                }
                assembly=spot;
                assembleUntil=now+990;
                pushUntil=assembleUntil+1440;
            }
            if (now-lastTrace>=1200) {
                lastTrace=now;
                System.out.printf("TIDE_LANE team=%d tick=%d goal=%.0f,%.0f split=%s hazards=%d losses=%d%n",
                        c.team().teamId,now,q.x,q.y,flank.goal!=null,defenses,losses.size());
            }
        }
        if (primary.goal==null) return false;
        boolean screening=p.islands && !p.maritime && p.crossing!=null && exposure(p.crossing)<2.5f;
        int cover=Math.min(4,1+air.size()/4);
        int support=0;
        boolean refit=now-lastLoss<560 && strength<3 && losses.size()>=2;
        boolean forming=assembly!=null && now<assembleUntil && strength>=7;
        if (forming && air.stream().filter(u->u.canAttackSurfaceUnits()
                && distance(point(u),assembly)<320).count()>=Math.min(10,strength*.55)) {
            assembleUntil=now;
            forming=false;
        }
        boolean committed=strength>=8 && !forming && now<pushUntil;
        boolean hubPush=p.standoff() && economy.values().stream().anyMatch(m->m.value==1250
                && distance(m.at,primary.goal)<75 && p.weakHub(m.at));
        int guard=0;
        Map<BaseUnit,Float> riskAt=new IdentityHashMap<>();
        for (BaseUnit enemy:seen) riskAt.put(enemy,exposure(point(enemy)));
        for (int i=0;i<air.size();i++) {
            OrderableUnit u=air.get(i);
            PointF at=point(u);
            boolean fighter=!u.canAttackSurfaceUnits();
            Lane lane=split && i%4==2 && flank.goal!=null ? flank : primary;
            boolean damaged=u.currentHealth<.26f*u.maxHealth || u.r()==airship && u.currentEnergy<1;
            boolean protect=fighter && guard++<Math.max(1,p.interceptors/4);
            boolean help=screening && (protect || !fighter && support++<cover);
            if (damaged && distance(at,p.home)>420) recovering.put(u.objectId,now+390);
            BaseUnit best=null;
            double high=Double.NEGATIVE_INFINITY;
            for (BaseUnit enemy:seen) {
                if (!u.canAttackUnitType(enemy)) continue;
                PointF q=point(enemy);
                float d=distance(at,q);
                boolean inRange=u.isWithinEngagementRange(enemy);
                boolean defense=(hitsGround(enemy)||worker(enemy)) && (d<690 || protect) && closeToHome(enemy);
                if (help && distance(q,p.crossing)<380 && (hitsGround(enemy)||worker(enemy))) defense=true;
                boolean finish=hubPush && !fighter && enemy.r()==AiUnits.commandCenter()
                        && distance(q,primary.goal)<75 && d<580;
                if (!inRange && !defense && !finish && d>(fighter?490:390)) continue;
                float risk=riskAt.get(enemy);
                if (!inRange && !defense && !finish && risk>(committed?12:2.8f)) continue;
                double score=value(enemy)-.85*d+(defense?1700:0)+(inRange?720:0)
                        +(airborne(enemy) && hitsAir(enemy)?1450:0)+(hitsAir(enemy)?450:0)
                        +(distance(q,lane.goal)<135?600:0)-.13*(enemy.currentHealth+enemy.shield);
                if (finish) score+=4200;
                if (committed && !fighter && enemy.r().isBuildingUnit() && distance(q,lane.goal)<380)
                    score+=enemy.r()==AiUnits.commandCenter()?3800:hitsAir(enemy)?2500:1800;
                if (score>high) {high=score;best=enemy;}
            }
            if (best!=null && (u.isWithinEngagementRange(best) || !recovering.containsKey(u.objectId))) {
                control.fire(c,u,best);
                continue;
            }
            if (recovering.containsKey(u.objectId) || refit && !fighter) {
                control.move(c,u,p.workshop==null?p.home:p.workshop,90);
                continue;
            }
            if (protect && p.distress!=null && p.raid() && exposure(p.distress)<2.5f) {
                control.move(c,u,p.distress,80);
                continue;
            }
            if (help) {
                control.move(c,u,p.crossing,105);
                continue;
            }
            if (fighter && strength==0 && air.size()<2 && now-lastLoss<500) {
                control.move(c,u,rally,80);
                continue;
            }
            PointF dest=lane.waypoint(at);
            if (hubPush && !fighter && lane==primary && distance(at,lane.goal)<430) dest=lane.goal;
            if (forming && lane==primary && distance(at,primary.goal)>360 &&
                    distance(at,assembly)<650 && exposure(assembly)<1.5f) dest=assembly;
            if (committed && lane==primary && distance(at,lane.goal)<660) dest=lane.goal;
            if (dest!=null) control.move(c,u,dest,52);
        }
        return true;
    }
}
