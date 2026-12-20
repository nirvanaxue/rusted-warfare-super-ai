package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;

/** A fixed defence stays dangerous in fog until its site is surveyed again.
 * Only value snapshots are retained. Direct attacks require a live contact. */
final class Channel {
    final Town z;
    final boolean enabled;
    record Emplacement(PointF at,float reach,boolean antiAir,boolean ground,boolean top,boolean hq,int tick) {}
    final Map<Long,Emplacement> forts=new LinkedHashMap<>();
    private final Map<String,Integer> next=new HashMap<>();
    private final Map<Long,Integer> rally=new HashMap<>();
    private final Map<Long,Integer> resting=new HashMap<>();
    private final Set<Long> committed=new HashSet<>();
    private long previous=-1;
    private int contactAt;
    private boolean flakRun;
    private PointF outpost;
    private int guardUntil;
    private PointF routeOrigin;
    private int crossingUntil;
    private final Map<Long,PointF> production=new LinkedHashMap<>();
    private final UnitType light=AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    private final UnitType capital=AiUnits.resolve("heavyBattleship");
    boolean coast,wall,advanced,antiAir,nearWall,homeSeen,flakBelt;
    private int sky=-100000,sea=-100000,shield=-100000;
    Channel(Town z){this.z=z;enabled=z.has("seaChannel");}
    void observe(AiContext c,List<BaseUnit> seen){
        if(!enabled && !z.has("seaCoast"))return;
        coast=z.p.islands || z.p.sea.seaRatio>=.13f;
        production.entrySet().removeIf(e->z.p.route.visible(c,e.getValue()) &&
                seen.stream().noneMatch(v->v.objectId==e.getKey()));
        for(var v:seen){
            if(!v.r().isBuildingUnit()){
                if(airborne(v) && v.canAttack())sky=z.now;
                if(v.getMovementType()==UnitMovementType.WATER && v.canAttack())sea=z.now;
                if(v.r()==AiUnits.mechMinigun() || v.shield>30)shield=z.now;
                continue;
            }
            if(v.r()==AiUnits.seaFactory())sea=z.now;
            if(z.factory(v.r()) || v.r()==AiUnits.seaFactory() || v.r()==AiUnits.commandCenter())
                production.put(v.objectId,point(v));
            if(!(v instanceof OrderableUnit a))continue;
            boolean hq=v.r()==AiUnits.commandCenter();
            boolean aa=hitsAir(v) || hq || v.r()==z.aa || v.r()==z.aa2 || v.r()==z.aa3;
            boolean ground=hitsGround(v) || hq || v.r()==z.gun || v.r()==z.gun2 || v.r()==z.gun3;
            if(!aa && !ground)continue;
            forts.put(v.objectId,new Emplacement(point(v),Math.max(a.m(),hq?240:v.r()==z.gun?165:0),aa,ground,
                    v.r()==z.gun3 || v.r()==z.aa3 || ground && !hq && a.m()>=315,hq,z.now));
        }
        forts.values().removeIf(f->f.tick<z.now && z.p.route.visible(c,f.at));
        wall=advanced=nearWall=antiAir=homeSeen=flakBelt=false;
        for(var f:forts.values()){
            if(f.hq){homeSeen=true;continue;}
            if(f.ground){
                wall=true;
                if(f.top)advanced=true;
                if(distance(f.at,z.home)<Math.min(1300,Math.max(800,z.span*.62f)))nearWall=true;
            }
            if(f.antiAir){antiAir=true;if(f.top)flakBelt=true;}
        }
    }
    boolean aerial(){return z.now-sky<3600;}
    boolean supplied(PointF at){return production.values().stream().anyMatch(q->distance(q,at)<425);}
    boolean picket(){return outpost!=null && z.now<guardUntil && !supplied(outpost);}
    boolean contested(){
        // A forward wall can strand an economy with no alternate connected expansion.
        // On rich maps keep the normal opening until a garrison actually blocks expansion.
        return coast && z.p.nearby<=1 && (z.p.islands || z.p.sea.remote*4>=z.p.pools.size() ||
                z.p.incomeCount<2 && z.now>10500) ||
                nearWall && (advanced || antiAir && z.p.incomeCount<3) && !aerial();
    }
    boolean site(UnitType type,float x,float y){
        if(!enabled || !(z.post(type) || type.p() || type==AiUnits.extractorT1()))return true;
        PointF p=new PointF(x,y);
        if(!unsafe(p,p,false,32))return true;
        event("denySite",Math.round(distance(p,z.home)));
        return false;
    }
    private final Map<Long,Integer> waiting=new HashMap<>();
    boolean recover(AiContext c,CrimsonEconomy economy,List<OrderableUnit> own){
        if(!enabled)return false;
        boolean issued=false;
        waiting.values().removeIf(t->z.now-t>400);
        for(var u:own){
            if(u.r()!=AiUnits.builder() && u.r()!=AiUnits.combatEngineer() && u.r()!=UnitTypeEnum.builderShip)continue;
            var wp=u.getCurrentWaypoint();
            if(wp==null){waiting.remove(u.objectId);continue;}
            boolean build=wp.getCommandType()==UnitCommandType.build;
            boolean repair=wp.getCommandType()==UnitCommandType.repair;
            if(!build && !repair){waiting.remove(u.objectId);continue;}
            var target=wp.getTargetUnit();
            boolean gone=repair && (target==null || !own.contains(target));
            boolean exposed=false;
            if(!gone){
                PointF at=build?new PointF(wp.getTargetX(),wp.getTargetY()):point(target);
                exposed=unsafe(at,at,false,20) && (build || !ready(target) && target.buildProgress<.85f ||
                        distance(at,z.home)>530 && target.currentHealth<target.maxHealth*.62f);
            }
            if(!gone && !exposed){waiting.remove(u.objectId);continue;}
            // Allow for the one callback between placing a blueprint and seeing it on the roster.
            if(gone && z.now-waiting.computeIfAbsent(u.objectId,k->z.now)<50)continue;
            PointF back=null,here=point(u);
            if(c.canReach(u,z.home.x,z.home.y) && !unsafe(z.home,z.home,false,48))back=z.home;
            if(back==null){
                double low=Double.POSITIVE_INFINITY;
                for(int j=0;j<16;j++){
                    double a=j*Math.PI/8;
                    float x=here.x+(float)Math.cos(a)*260,y=here.y+(float)Math.sin(a)*260;
                    if(x<0 || y<0 || x>=2*z.p.center.x || y>=2*z.p.center.y || !c.canReach(u,x,y))continue;
                    PointF p=new PointF(x,y);
                    double cost=distance(p,z.home)+(unsafe(p,p,false,45)?1500:0);
                    if(cost<low){low=cost;back=p;}
                }
            }
            economy.release(u);
            if(back==null)back=here;
            c.orders().move(back.x,back.y,u);
            waiting.remove(u.objectId);issued=true;event(gone?"cancelRepair":"withdraw",1);
        }
        return issued;
    }
    boolean navy(){return z.now-sea<5700;}
    boolean jetsUseful(){return aerial() || navy() || z.now-shield<3600;}
    static double segment(PointF a,PointF b,PointF q){
        double dx=b.x-a.x,dy=b.y-a.y;
        double f=Math.max(0,Math.min(1,((q.x-a.x)*dx+(q.y-a.y)*dy)/Math.max(1,dx*dx+dy*dy)));
        return Math.hypot(a.x+f*dx-q.x,a.y+f*dy-q.y);
    }
    boolean unsafe(PointF a,PointF b,boolean air,float pad){
        for(var f:forts.values())if((air?f.antiAir:f.ground) && segment(a,b,f.at)<f.reach+pad)return true;
        return false;
    }
    void event(String key,int count){
        if(z.now<next.getOrDefault(key,0))return;
        next.put(key,z.now+300);
        System.out.println("B_CHANNEL "+z.p.fieldTeam+" "+z.now+" "+key+" "+count);
    }
    private boolean bomber(OrderableUnit u){
        return airborne(u) && hitsGround(u) && (u.r()==z.p.jet || u.r()==z.strike || u.r()==z.missile || u.r()==light);
    }
    private float force(OrderableUnit u,boolean structure){
        // Jet lightning does half damage to buildings. Use separate scores against workers and towers.
        float weight=u.r()==z.p.jet?(structure?.72f:1.45f):u.r()==light?.38f:u.r()==z.missile?1.45f:1f;
        return weight*Math.min(1,u.currentHealth/Math.max(1,u.maxHealth*.83f));
    }
    private boolean upgrading(BaseUnit v){
        return v.buildProgress<1 || v instanceof FactoryQueueInterface q && !q.dy();
    }
    private void hit(AiContext c,OrderableUnit u,BaseUnit v){
        var wp=u.getCurrentWaypoint();
        if(!u.isAttackCommandActive() || wp==null || wp.getTargetUnit()!=v)c.orders().attack(v,u);
    }
    private void move(AiContext c,OrderableUnit u,PointF q){
        var wp=u.getCurrentWaypoint();
        if(wp!=null && wp.getCommandType()==UnitCommandType.move &&
                Math.hypot(wp.getTargetX()-q.x,wp.getTargetY()-q.y)<56)return;
        if(wp!=null || distance(point(u),q)>65)c.orders().move(q.x,q.y,u);
    }
    private PointF toward(PointF a,PointF b,float step){
        float f=step/Math.max(1,distance(a,b));
        return new PointF(a.x+(b.x-a.x)*f,a.y+(b.y-a.y)*f);
    }
    private boolean anti(BaseUnit v){return v.r()==z.aa || v.r()==z.aa2 || v.r()==z.aa3;}
    private boolean routeTarget(BaseUnit v){
        return outpost!=null && z.now<guardUntil && distance(point(v),outpost)>205 &&
                segment(outpost,z.enemy,point(v))<(z.sortiePlan.enabled?395:285) &&
                distance(z.enemy,point(v))>330 && (worker(v) || v.r()==UnitTypeEnum.dropship ||
                v.r()==UnitTypeEnum.hovercraft || v.r()==UnitTypeEnum.builderShip);
    }
    private void mark(PointF q){
        if(!coast || distance(q,z.home)<405 || distance(q,z.enemy)<520 ||
                z.front(q.x,q.y)<z.span*.22 || z.front(q.x,q.y)>z.span*.8)return;
        for(var field:z.p.pools)if(distance(field,q)<225){
            if(outpost==null || z.now>=guardUntil || distance(q,outpost)<300){
                outpost=field;
                guardUntil=z.now+(z.sortiePlan.enabled?21600:12600);
            }
            break;
        }
    }
    private PointF approach(PointF from,PointF watch){
        if(!unsafe(from,watch,true,45))return watch;
        // Route relief flights around the outpost. Both legs must clear remembered defences.
        float d=distance(outpost,z.enemy);
        PointF bend=null;
        double low=Double.POSITIVE_INFINITY;
        for(int offset:new int[]{510,-510,690,-690,885,-885}){
            PointF q=new PointF(outpost.x-offset*(z.enemy.y-outpost.y)/d,outpost.y+offset*(z.enemy.x-outpost.x)/d);
            if(q.x<45 || q.y<45 || q.x>z.p.center.x*2-45 || q.y>z.p.center.y*2-45 ||
                    unsafe(from,q,true,50) || unsafe(q,watch,true,50))continue;
            double cost=distance(from,q)+distance(q,watch);
            if(cost<low){low=cost;bend=q;}
        }
        return bend;
    }
    // Losing sight is not proof of a kill. Cover the route whether the worker died or slipped away.
    private void guard(AiContext c,List<OrderableUnit> pilots,List<BaseUnit> seen,Set<Long> used){
        if(outpost==null || z.now>=guardUntil || z.p.baseThreat() || z.response.localAir>1 ||
                z.response.localGround>2 || production.values().stream().anyMatch(q->distance(q,outpost)<420))return;
        if(seen.stream().anyMatch(v->worker(v) && distance(point(v),outpost)<255))return;
        int take=z.sortiePlan.enabled?Math.min(3,1+pilots.size()/3):pilots.size()>=6?2:1;
        float gap=distance(outpost,z.enemy);
        PointF station=null;
        double best=Double.MAX_VALUE;
        for(float step:new float[]{.45f,.54f,.37f,.63f})for(int side:new int[]{0,110,-110,200,-200}){
            var along=toward(outpost,z.enemy,gap*step);
            var q=new PointF(along.x-side*(z.enemy.y-outpost.y)/gap,along.y+side*(z.enemy.x-outpost.x)/gap);
            if(q.x<20 || q.y<20 || q.x>z.p.center.x*2-20 || q.y>z.p.center.y*2-20 ||
                    distance(q,z.enemy)<365 || unsafe(q,q,true,105))continue;
            double cost=Math.abs(side)+Math.abs(step-.5)*gap;
            if(z.sortiePlan.enabled && routeOrigin!=null && z.now<crossingUntil)
                cost=.25*cost+distance(q,routeOrigin);
            if(cost<best){best=cost;station=q;}
        }
        if(station==null)return;
        final PointF watch=station;
        for(var u:pilots.stream().sorted(Comparator.comparingDouble(a->distance(point(a),watch))).toList()){
            if(take==0)break;
            if(used.contains(u.objectId) || resting.containsKey(u.objectId) || rally.containsKey(u.objectId) ||
                    u.currentHealth<u.maxHealth*.7 || u.r()==z.missile)continue;
            PointF lane=watch;
            if(z.sortiePlan.enabled && take>1){
                int side=take==3?-160:160;
                var q=new PointF(watch.x-side*(z.enemy.y-outpost.y)/gap,watch.y+side*(z.enemy.x-outpost.x)/gap);
                if(q.x>35 && q.y>35 && q.x<z.p.center.x*2-35 && q.y<z.p.center.y*2-35 &&
                        !unsafe(q,q,true,95) && distance(q,z.enemy)>350)lane=q;
            }
            PointF next=approach(point(u),lane);
            if(next==null)continue;
            if(seen.stream().anyMatch(v->hitsAir(v) && !v.r().isBuildingUnit() &&
                    (segment(point(u),next,point(v))<320 || segment(next,watch,point(v))<320)))continue;
            if(distance(point(u),next)>82 || u.getCurrentWaypoint()!=null)move(c,u,next);
            used.add(u.objectId);take--;event("blockade",1);
        }
    }
    PointF egress(OrderableUnit u,PointF station){
        PointF a=point(u);
        if(!unsafe(a,station,true,88))return station;
        // Sample short flight segments. Penalize how far and how long they remain exposed.
        PointF best=station;
        double low=Double.POSITIVE_INFINITY;
        for(int j=0;j<16;j++){
            double dir=j*Math.PI/8;
            PointF b=new PointF(a.x+340*(float)Math.cos(dir),a.y+340*(float)Math.sin(dir));
            if(b.x<35 || b.y<35 || b.x>z.p.center.x*2-35 || b.y>z.p.center.y*2-35)continue;
            double score=distance(b,station)*.45;
            for(var f:forts.values())if(f.antiAir){
                double r=f.reach+80,exit=distance(b,f.at),gap=segment(a,b,f.at);
                if(gap>r+125)continue;
                double weight=f.top?2.4:f.hq?1.35:1;
                score+=weight*(Math.max(0,r-gap)*3+Math.max(0,r+100-exit)*4+
                    Math.max(0,r-distance(toward(a,b,130),f.at))*6+
                    Math.max(0,r-segment(b,station,f.at))*.85);
            }
            if(score<low){low=score;best=b;}
        }
        return best;
    }
    private void wing(AiContext c,List<OrderableUnit> pilots,List<BaseUnit> seen,Set<Long> used){
        if(pilots.isEmpty())return;
        if(flakRun && (z.now-contactAt>100 || seen.stream().noneMatch(v->v.objectId==previous))){
            for(long id:committed)resting.put(id,z.now+1050);
            committed.clear();flakRun=false;
        }
        BaseUnit pick=null;
        double score=-1;
        String task="";
        List<OrderableUnit> flight=new ArrayList<>();
        // Count the aircraft able to join this pass. A second independent AA site covers the approach.
        for(var v:seen){
            boolean convoy=routeTarget(v);
            if(convoy && z.sortiePlan.enabled){
                routeOrigin=point(v);crossingUntil=z.now+4200;
                guardUntil=Math.max(guardUntil,z.now+8500);
            }
            boolean builder=worker(v) || convoy,aa=anti(v),hq=v.r()==AiUnits.commandCenter();
            if(!builder && !aa && !hq)continue;
            PointF at=point(v);
            float gap=distance(at,z.enemy);
            boolean cut=convoy || builder && gap>435 && (distance(at,z.home)<z.span*.87f || z.front(at.x,at.y)<z.span*.8f);
            boolean upgrade=aa && upgrading(v);
            boolean engineer=z.sortiePlan.enabled && builder && z.sortiePlan.working(v);
            List<OrderableUnit> group=new ArrayList<>();
            double strength=0,nearest=1e6;
            for(var u:pilots){
                if(!u.canAttackUnitType(v) || resting.containsKey(u.objectId) && !upgrade ||
                        u.currentHealth<.32f*u.maxHealth && !(cut && distance(point(u),at)<210))continue;
                double d=distance(point(u),at);
                if(d>(cut?970:aa && upgrade?650:aa?560:510))continue;
                boolean blocked=false;
                for(var entry:forts.entrySet()){
                    var f=entry.getValue();
                    if(!f.antiAir || entry.getKey()==v.objectId || f.hq && upgrade)continue;
                    if(segment(point(u),at,f.at)>f.reach+22)continue;
                    if((f.top || f.hq && !builder) && d>u.m()+5 || !builder && !aa && !f.hq){blocked=true;break;}
                }
                if(blocked)continue;
                group.add(u);
                strength+=force(u,!builder)*(d<390 || cut?1:.75);
                nearest=Math.min(d,nearest);
            }
            if(group.isEmpty())continue;
            var forecast=z.exchange.evaluate(v,group.getFirst());
            if(forecast!=null && forecast.choice()!=Exchange.Choice.PRESS)continue;
            double extra=0;
            for(var entry:forts.entrySet()){
                var f=entry.getValue();
                if(entry.getKey()==v.objectId || !f.antiAir || distance(at,f.at)>f.reach+85)continue;
                extra+=f.hq?(upgrade?1.05:1.9):f.top?5.2:1.45;
            }
            for(var enemy:seen)if(!enemy.r().isBuildingUnit() && hitsAir(enemy) && distance(at,point(enemy))<310)extra+=.84;
            double need=builder?Math.max(.65,(v.currentHealth+v.shield)/160.0)+extra*(cut?.46:1):
                    aa?(v.r()==z.aa3?7.5:v.r()==z.aa2?3.15:1.6)*Math.max(.35,v.currentHealth/v.maxHealth)
                    *(upgrade?.83:1)+extra:Math.max(1.5,6.2*v.currentHealth/4000.0)+extra;
            boolean lastVolley=cut && extra<4 && nearest<210 && (group.size()>=2 || v.currentHealth<=90);
            if(engineer && extra<4 && nearest<250 && (strength>=1.3 || v.currentHealth<90))lastVolley=true;
            if(forecast==null && !lastVolley && (strength<need || cut && extra>0 && group.size()<2 && nearest>165) ||
                    hq && group.size()<4 && v.currentHealth>900 || aa && !upgrade && nearest>385 ||
                    builder && extra>=5 && nearest>170)continue;
            double rank=(upgrade?1740:cut?1360:aa?760:builder?700:500)-nearest*.32-extra*12;
            if(forecast!=null)rank+=Math.clamp(forecast.now().utility()/40.0,-100,150);
            if(z.sortiePlan.enabled && builder){
                rank+=engineer && nearest<=380?1650:cut?560:280;
                if(nearest>390)rank-=nearest*.82;
                if(convoy && nearest<380)rank+=430;
            }
            if(z.sortiePlan.enabled && upgrade && nearest<380)rank+=330;
            if(z.sortiePlan.enabled && hq)rank-=290;
            if(aa && previous==v.objectId && z.now-contactAt<=90)rank+=170;
            if(rank>score){
                score=rank;pick=v;flight=group;
                task=upgrade?"interrupt":convoy?"intercept":cut?"cut":builder?"builder":aa?"flak":"headquarters";
            }
        }
        if(pick!=null){
            final var v=pick;
            if(task.equals("cut"))mark(point(v));
            previous=v.objectId;contactAt=z.now;
            flakRun=anti(v);
            if(!flakRun)committed.clear();
            flight.sort(Comparator.comparingDouble(u->distance(point(u),point(v))));
            int max=worker(v) || routeTarget(v)?(v.currentHealth>400?5:3):flight.size();
            for(var u:flight){
                if(max--<=0)break;
                hit(c,u,v);used.add(u.objectId);
                if(flakRun)committed.add(u.objectId);
            }
            event(task,used.size());
        }
        for(var u:pilots)if(!used.contains(u.objectId)){
            PointF here=point(u);
            var wp=u.getCurrentWaypoint();
            // Waypoint coordinates for a tracked unit are never read through fog.
            PointF goal=wp!=null && wp.getTargetUnit()==null?new PointF(wp.getTargetX(),wp.getTargetY()):here;
            if(wp!=null && wp.getTargetUnit()!=null)for(var v:seen)if(v==wp.getTargetUnit())goal=point(v);
            boolean hot=unsafe(here,goal,true,68);
            boolean hq=distance(here,z.enemy)<440 || segment(here,goal,z.enemy)<315;
            boolean leave=resting.containsKey(u.objectId);
            if(!hot && !hq && !rally.containsKey(u.objectId) && !leave)continue;
            double power=0;
            for(var other:pilots)if(distance(here,point(other))<330)power+=force(other,true);
            double limit=hq?6:3;
            for(var f:forts.values())if(f.antiAir && !f.hq && segment(here,goal,f.at)<f.reach+68)limit+=f.top?5:1.6;
            if(!leave && power>=limit && u.currentHealth>.36f*u.maxHealth)continue;
            // Redirect a straggler to a safe target rather than orbit a dangerous position.
            BaseUnit raid=null;
            for(var v:seen)if((worker(v) || v.r().p() || z.factory(v.r())) && u.canAttackUnitType(v) &&
                    distance(here,point(v))<480 && !unsafe(here,point(v),true,24)){
                raid=v;if(worker(v))break;
            }
            if(raid!=null && !leave)hit(c,u,raid);
            else{
                if(hot || hq)rally.put(u.objectId,z.now+490);
                PointF station=toward(z.home,z.enemy,Math.min(425,z.span*.27f));
                if(unsafe(station,station,true,110))station=z.home;
                move(c,u,egress(u,station));
            }
            used.add(u.objectId);event("regroup",1);
        }
        if(pick==null || z.sortiePlan.enabled && pilots.size()-used.size()>=2)guard(c,pilots,seen,used);
    }
    private boolean screen(AiContext c,OrderableUnit u,List<OrderableUnit> army,List<BaseUnit> seen){
        boolean ship=u.getMovementType()==UnitMovementType.WATER && u.r()!=z.p.jet;
        if(!(ship || u.r()==AiUnits.mechArtillery()) || !hitsGround(u))return false;
        PointF here=point(u);
        Emplacement danger=null;
        double margin=210;
        for(var f:forts.values())if(f.ground && f.reach+10>=u.m()){
            double d=distance(here,f.at)-f.reach;
            if(d<margin){margin=d;danger=f;}
        }
        if(danger==null)return false;
        double cover=0;
        for(var ally:army)if(hitsGround(ally) && !airborne(ally) && distance(point(ally),here)<290 &&
            distance(point(ally),danger.at)<ally.m()+185){
            cover+=Math.min(1,ally.currentHealth/Math.max(1,ally.maxHealth*.78))*
                    (ally.r()==capital?2.7:ally.r()==AiUnits.mechArtillery()?.55:1);
        }
        double need=danger.top?5.4:danger.hq?3.5:2.3;
        for(var f:forts.values())if(f!=danger && f.ground && distance(f.at,danger.at)<f.reach+120)need+=f.top?2.2:.8;
        BaseUnit target=null;
        for(var v:seen)if(u.canAttackUnitType(v)){
            if(distance(point(v),danger.at)<15 && (cover>=need || v.currentHealth<200 && margin<20)){target=v;break;}
            if(distance(here,point(v))<=u.getEngagementRange(v) && margin>24)target=v;
        }
        if(target!=null){hit(c,u,target);event("battery",1);return true;}
        if(cover>=need || !danger.top && !danger.hq && margin>80)return false;
        PointF back=toward(danger.at,here,danger.reach+155);
        if(!c.canReach(u,back.x,back.y)){
            back=null;
            double best=-1e6;
            for(int j=0;j<12;j++){
                double a=Math.PI*j/6;
                float x=here.x+(float)Math.cos(a)*185,y=here.y+(float)Math.sin(a)*185;
                if(x<0 || y<0 || !c.canReach(u,x,y))continue;
                PointF q=new PointF(x,y);
                double score=distance(q,danger.at)-distance(q,z.home)*.27-(unsafe(q,q,false,55)?200:0);
                if(score>best){back=q;best=score;}
            }
        }
        if(back!=null){move(c,u,back);event("standoff",1);return true;}
        return false;
    }
    List<OrderableUnit> direct(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!enabled || army.isEmpty())return army;
        if(z.now>=guardUntil && !contested() && !advanced &&
                !(z.sortiePlan.enabled && seen.stream().anyMatch(v->worker(v) && z.sortiePlan.working(v) ||
                        v.r()==AiUnits.commandCenter() && z.airStrike<9)) &&
                seen.stream().noneMatch(v->anti(v) && upgrading(v))){
            if(!flakBelt || z.airStrike>3)return army;
            List<OrderableUnit> rest=new ArrayList<>();
            for(var u:army){
                if(bomber(u) && forts.values().stream().anyMatch(f->f.top && f.antiAir &&
                        distance(point(u),f.at)<f.reach+118)){
                    move(c,u,egress(u,z.home));event("regroup",1);
                }else rest.add(u);
            }
            return rest;
        }
        rally.values().removeIf(t->t<=z.now);
        resting.values().removeIf(t->t<=z.now);
        Set<Long> used=new HashSet<>();
        wing(c,army.stream().filter(this::bomber).toList(),seen,used);
        for(var u:army)if(!used.contains(u.objectId) && screen(c,u,army,seen))used.add(u.objectId);
        return used.isEmpty()?army:army.stream().filter(u->!used.contains(u.objectId)).toList();
    }
}
