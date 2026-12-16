package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Turn a recovered defense into a bounded outward task. All contacts are visible now or stored as positions. */
final class Counterplay {
    private record Mark(PointF at,int tick,int worth) {}
    private final TidePlan p;
    private final PointF spawn;
    private final float span,edge;
    private final boolean enabled,eager,balanced,muster,patrol;
    private final Recovery recovery;
    private final boolean releaseOnly;
    private final boolean watchdog,mobilize;
    private int lastSize,lossStreak;
    private int lastCommit,lastEngaged,probeCount;
    private int activeUntil,lastRebuild=-9000;
    private final Map<Long,Mark> known=new LinkedHashMap<>();
    private final Map<Long,Integer> next=new HashMap<>();
    private final Map<Long,Float> lastHit=new HashMap<>();
    private final Map<Long,Float> lastDist=new HashMap<>();
    private final Set<Long> party=new LinkedHashSet<>();
    private final Map<PointF,Integer> surveyed=new HashMap<>();
    private int now,check,under=-20000,sortie,push,finished,repeat,watch,quietSince;
    private int forming,nextFormation,searchAgain;
    private long scout=-1;
    private PointF explore;
    private int startForce,staticCover,forward,homeCrew,lastProgress;
    private float nearest,damage;
    private PointF goal,lastGoal,stage;
    private UnitMovementType role;
    private boolean hit,reached;
    Counterplay(TidePlan plan) {
        p=plan;
        var style=Arrays.asList(System.getProperty("field.mode."+p.fieldTeam,"off").split("\\+"));
        muster=style.contains("muster");
        releaseOnly=style.contains("release");
        mobilize=style.contains("mobilize");
        watchdog=style.contains("watchdog") || mobilize;
        patrol=style.contains("patrol") || releaseOnly;
        balanced=style.contains("surge") || style.contains("risk0") || style.contains("risk1") || muster;
        enabled=style.contains("reply") || style.contains("push") || balanced;
        eager=style.contains("push");
        var map=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().tileMap;
        spawn=map.crimsonPreview.publicRival(p.fieldTeam,Integer.getInteger("ct3.rival."+p.fieldTeam,-1),p.home);
        span=spawn==null?distance(p.center,p.home)*2:distance(spawn,p.home);
        edge=Math.max(485,Math.min(1020,span*.34f));
        recovery=new Recovery(plan.fieldTeam,plan.home,edge);
    }
    static boolean mobile(OrderableUnit u) {
        return u.canAttack() && u.canExecuteMovementCommands() && u.r()!=AiUnits.combatEngineer()
                && u.r()!=AiUnits.builder() && !u.r().isBuildingUnit() && ready(u);
    }
    private static boolean healthy(OrderableUnit u) {return u.currentHealth>u.maxHealth*.59f;}
    private static UnitMovementType group(OrderableUnit a) {
        var t=a.getMovementType();
        return t==UnitMovementType.AIR || t==UnitMovementType.WATER ? t : UnitMovementType.LAND;
    }
    private static int worth(BaseUnit e) {
        if(e.r()==AiUnits.commandCenter())return 1180;
        if(Dispatch.isMine(e))return 890;
        if(e.r()==AiUnits.landFactory() || e.r()==AiUnits.mechFactory() || e.r()==AiUnits.mechFactoryT2()
                || e.r()==AiUnits.airFactory() || e.r()==AiUnits.seaFactory())return 990;
        if(worker(e))return 880;
        return e.r().isBuildingUnit() && !e.canAttack()?660:0;
    }
    private void history(AiContext c,List<BaseUnit> seen) {
        for(var e:seen) {
            int score=worth(e);
            if(score!=0 && e.r().isBuildingUnit())known.put(e.objectId,new Mark(point(e),now,score));
        }
        known.entrySet().removeIf(e -> now-e.getValue().tick>6900 || p.route.visible(c,e.getValue().at)
                                      && seen.stream().noneMatch(u->u.objectId==e.getKey()));
        for(var q:p.pools) if(p.route.visible(c,q))surveyed.put(q,now);
        if(spawn!=null && p.route.visible(c,spawn))surveyed.put(spawn,now);
    }
    private boolean localThreat(List<BaseUnit> seen) {
        int hits=0;
        for(var e:seen) if(hitsGround(e) && !e.r().isBuildingUnit()) {
            if(distance(point(e),p.home)<440)return true;
            if(distance(point(e),p.home)<edge+200 && ++hits>=3)return true;
        }
        return p.baseThreat();
    }
    private void released(String reason) {
        if(goal==null)return;
        System.out.println("RETURN "+p.fieldTeam+" "+now+" "+reason+" "+(now-sortie)+" "+Math.round(damage)+" "+reached);
        lastGoal=goal;
        if(mobilize) {
            lastSize=startForce;
            if(reason.equals("loss") || !reached && damage<500) lossStreak++;
            else if (damage>800 || reached) lossStreak=0;
        }
        goal=null;
        finished=now;
        repeat=now+(reason.equals("home")?405:damage>150?870:1380);
        party.clear();next.clear();
    }
    private PointF approach(AiContext c,OrderableUnit lead,PointF q) {
        if(airborne(lead))return q;
        PointF a=MechPlaybook.reachableNear(c,lead,q,List.of(),115);
        return a!=null?a:MechPlaybook.reachableNear(c,lead,q,List.of(),175);
    }
    private PointF target(AiContext c,OrderableUnit lead,int power) {
        PointF chosen=null;
        double best=-Double.MAX_VALUE;
        List<Mark> candidates=new ArrayList<>(known.values());
        if(spawn!=null && !p.route.visible(c,spawn))candidates.add(new Mark(spawn,now,590));
        for(PointF q:p.pools) if(!p.route.visible(c,q))candidates.add(new Mark(q,now,460));
        for(Mark m:candidates) {
            PointF q=m.at;
            if(distance(q,p.home)<edge*.9 || now-surveyed.getOrDefault(q,-9000)<920 && m.worth<700)continue;
            boolean blocked=airborne(lead)?p.noFly(q,100):p.covered(q,85);
            if(blocked && power<15000)continue;
            double score=m.worth-.045*(now-m.tick)-.16*distance(q,point(lead))
                   +(spawn!=null ? Math.max(0,330-distance(q,spawn)*.18):0)
                   -(blocked?280:0)-(lastGoal!=null && now-finished<5400 && distance(q,lastGoal)<470?490:0);
            if(score<=best || approach(c,lead,q)==null)continue;
            chosen=q;best=score;
        }
        return chosen;
    }
    private void launch(AiContext c,List<OrderableUnit> army) {
        var groups=new EnumMap<UnitMovementType,List<OrderableUnit>>(UnitMovementType.class);
        for(var u:army) {
            if(!mobile(u) || !healthy(u) || !u.canAttackSurfaceUnits() || distance(point(u),p.home)>edge+450)continue;
            groups.computeIfAbsent(group(u),t->new ArrayList<>()).add(u);
        }
        List<OrderableUnit> launch=null;
        int power=0;
        for(var entry:groups.entrySet()) {
            List<OrderableUnit> force=entry.getValue();
            int value=force.stream().mapToInt(u->u.r().c()).sum();
            if (value<power || value<(eager?3900:balanced?4600:5550) || force.size()<2)continue;
            var lead=force.getFirst();
            PointF objective=target(c,lead,value);
            if(objective==null)continue;
            power=value;goal=objective;launch=force;role=entry.getKey();
        }
        if(launch==null)return;
        launch.sort(Comparator.comparingDouble(u->distance(point(u),goal)));
        int leave=(staticCover<2 && launch.size()>2 || launch.size()>=6) ? 1 : 0;
        int size=Math.min(mobilize?114:28,launch.size()-leave);
        if(size<2){goal=null;return;}
        for(int i=0;i<size;i++)party.add(launch.get(i).objectId);
        if (mobilize) {
            int combined=0;
            for(var u:army) {
                if(party.contains(u.objectId) || !mobile(u) || !healthy(u) || !u.canAttackSurfaceUnits()
                   || group(u)==role || group(u)==UnitMovementType.WATER || distance(point(u),p.home)>edge+250) continue;
                if(approach(c,u,goal)==null) continue;
                party.add(u.objectId);
                if(++combined>=40)break;
            }
        }
        if(role==UnitMovementType.AIR || mobilize) {
            int escort=Math.min(Math.max(p.interceptors-1,0),1+size);
            for(var u:army) if(escort>0 && mobile(u) && healthy(u) && airborne(u) && !u.canAttackSurfaceUnits()) {
                party.add(u.objectId);escort--;
            }
        }
        var lead=launch.getFirst();
        PointF src=point(lead);
        float scale=Math.min(.4f,215f/Math.max(1,distance(src,goal)));
        stage=approach(c,lead,new PointF(src.x+(goal.x-src.x)*scale,src.y+(goal.y-src.y)*scale));
        if(stage==null)stage=src;
        startForce=party.size();
        push=now+330;
        sortie=now;
        lastProgress=now;
        nearest=distance(src,goal);
        hit=false;reached=false;damage=0;
        System.out.println("SORTIE "+p.fieldTeam+" "+now+" "+role+" "+startForce+" "+power+" "
                +Math.round(goal.x)+" "+Math.round(goal.y)+" "+(now-under));
    }
    private void assess(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen) {
        history(c,seen);
        boolean pressure=localThreat(seen);
        if(pressure)under=now;
        staticCover=0;
        for(var u:c.ownUnits()) if(ready(u) && u.r().isBuildingUnit() && u.r()!=AiUnits.commandCenter() && u.canAttack())staticCover++;
        int home=0,abroad=0,advance=0,readyPower=0,wave=0,inGroup=0,cluster=0;
        float awayDamage=0;
        Set<Long> alive=new HashSet<>();
        for(var u:army) if(mobile(u)) {
            alive.add(u.objectId);
            float r=distance(p.home,point(u));
            float delta=u.totalDamageDealt-lastHit.getOrDefault(u.objectId,u.totalDamageDealt);
            if(delta>20 && u.canAttackSurfaceUnits() && r>edge*.75f)lastEngaged=now;
            if(r>edge)awayDamage+=Math.max(0,delta);
            if (u.canAttackSurfaceUnits() && healthy(u)) {
                if (r>edge)abroad++;
                else {home++;readyPower+=u.r().c();}
                if(r>edge*.6 && r>lastDist.getOrDefault(u.objectId,r)+50)advance++;
            }
            if (goal!=null && party.contains(u.objectId)) {
                inGroup++;
                if(distance(point(u),stage)<245)cluster++;
                if(u.canAttackSurfaceUnits()) {
                    wave++;
                    float dst=distance(point(u),goal);
                    if(dst+55<nearest){nearest=dst;lastProgress=now;}
                    if(dst<310)reached=true;
                }
                if(delta>0){damage+=delta;hit=true;lastProgress=now;}
            }
            lastDist.put(u.objectId,r);
            lastHit.put(u.objectId,u.totalDamageDealt);
        }
        lastHit.keySet().retainAll(alive);lastDist.keySet().retainAll(alive);
        recovery.observe(now,pressure,staticCover,army);
        if(pressure || awayDamage>140 || advance>=3)quietSince=now;
        if(pressure && goal!=null)released("home");
        if(goal!=null) {
            party.retainAll(alive);
            if(cluster*3>=party.size()*2)push=now;
            if(inGroup*2<startForce || wave==0)released("loss");
            else if (now-lastProgress>950)released("stuck");
            else if (reached && p.route.visible(c,goal) && seen.stream().noneMatch(e->distance(point(e),goal)<345))released("clear");
            else if (now-sortie>(mobilize?5750:3650))released("rotate");
        }
        if(now>=watch) {
            watch=now+300;
            System.out.println("POSTURE "+p.fieldTeam+" "+now+" "+(pressure?1:0)+" "+home+" "+abroad+" "+advance+" "
                    +readyPower+" "+staticCover+" "+Math.round(awayDamage)+" "+party.size());
        }
        homeCrew=home;forward=abroad;
        if (watchdog) {
            // A base may have no tower at all. Large reserves still need a way out.
            if (pressure || advance>=3 && abroad>=2 || awayDamage>120)lastCommit=now;
            if (goal!=null || pressure || now<repeat || now<5500 || now-under<550) return;
            int need=mobilize?Math.min(18,Math.max(4,lossStreak==0?4:lastSize+2)):3;
            boolean strong=home>=need && readyPower>=5400 || home>=Math.max(need,6) && readyPower>=3700;
            boolean held=staticCover>0 && home>=2 && readyPower>=4500 && now-under<4800
                     && now-under>=1150 && under>finished;
            boolean stalled=now-lastCommit>4300 && now-lastEngaged>4300 && now-p.actualContact>4300 && home>abroad;
            if ((held && now-lastCommit>900 && now-lastEngaged>1200 && (!mobilize || lossStreak==0 || strong) || strong && stalled)
                   && (abroad<3 || home>=2*abroad)) {
                launch(c,army);
                if (goal==null)repeat=now+450;
            } else if (stalled && now>=21600 && home+abroad<2 && staticCover>0 && now-lastRebuild>2300
                       && p.incomeCount>0 && c.credits()>=4000) {
                p.reformUntil=now+475;
                lastRebuild=now;
            }
            return;
        }
        // An active push is allowed to finish. Rebuild or launch only if the ordinary AI did not respond.
        if(releaseOnly) {
            if(awayDamage>20 || advance>=2 || abroad>=3 && home<abroad)activeUntil=now+1350;
            if(now<7600 || now-under<675 || pressure || now<activeUntil || goal!=null || now<repeat
                    || staticCover==0)return;
            boolean recent=now-under<5300 && under>finished;
            if(!recent && now-quietSince<4050)return;
            double risk=p.risk==null?0:Math.max(p.risk[0],p.risk[1]);
            if (risk>.62 && now-quietSince<6500)return;
            if(home>=2 && readyPower>=Math.round(4800+3000*risk)) {
                launch(c,army);
                if(goal==null)repeat=now+425;
            } else if (abroad<2 && p.incomeCount>=1 && now-lastRebuild>1350 &&
                       (now-quietSince>3700 || recent && now-under>1600)) {
                p.reformUntil=now+500;
                lastRebuild=now;
            }
            return;
        }
        if(muster) {
            if (pressure || goal!=null || staticCover==0 || now<6500) {
                if(forming>0) {forming=0;nextFormation=now+550;}
                return;
            }
            boolean after=now-under>=400 && now-under<4600 && under>finished;
            boolean quiet=now-quietSince>=3300 && home>=abroad && abroad<3;
            boolean likelyRaid=p.risk!=null && (p.risk[0]>.62 || p.risk[1]>.7);
            if (forming==0 && now>=repeat && now>=nextFormation && (after || quiet) && !likelyRaid
                    && abroad<3 && p.incomeCount>0 && now-under>=425) {
                forming=now;
                System.out.println("MUSTER "+p.fieldTeam+" "+now+" "+home+" "+readyPower+" "+(after?1:0));
            }
            if (forming>0) {
                int age=now-forming;
                if (age>1650 || likelyRaid || abroad>=3 || awayDamage>180) {
                    forming=0;nextFormation=now+2200;
                    return;
                }
                if (home<3 || readyPower<5000)p.reformUntil=now+250;
                if (home>=2 && readyPower>=4600 && (home>=3 || age>=700)) {
                    launch(c,army);
                    if (goal!=null || age>=1450) {forming=0;nextFormation=now+2200;}
                }
            }
            return;
        }
        if(p.risk!=null) {
            float raid=p.risk[0], loss=p.risk[1], idle=p.risk[2], thin=p.risk[3];
            if (!pressure && staticCover>0 && now>6800 && now-under>=400 && home+abroad<4 && p.incomeCount>0 &&
                    (thin>.40 || idle>.45) && raid<.68 && loss<.68) p.reformUntil=now+325;
            if (goal!=null || pressure || now<repeat || now<6100 || staticCover<1 || now-under<500)return;
            boolean cleared=now-under<4300 && under>finished;
            boolean pause=now-quietSince>1650 && idle>.27;
            if(!cleared && !pause || awayDamage>200 || home<2 || advance>=2 || abroad>home+1)return;
            int threshold=Math.round(3900+3200*raid+2500*loss+1450*thin);
            if(raid<.68 && loss<.77 && readyPower>=threshold)launch(c,army);
            return;
        }
        if (balanced && !pressure && staticCover>0 && now>8200 && now-under>=400 && home+abroad<3
               && (now-under<5400 || now-quietSince>2850) && p.incomeCount>=1) p.reformUntil=now+350;
        if (goal!=null || !enabled || pressure || now<repeat || now<6200 || now-under<400 || staticCover<1) return;
        boolean recover=now-under<3800 && under>finished && (!balanced || now-under>=600 && home>=abroad);
        boolean stalled=now-quietSince>(eager?1500:3100) && (abroad<2 || home>=abroad);
        if(balanced && (awayDamage>120 || advance>=2 || abroad>home))return;
        if((recover || stalled) && home>=2 && readyPower>=(eager?3600:balanced?4600:5400))launch(c,army);
    }
    List<OrderableUnit> direct(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen) {
        now=c.tick();
        if(now>=check){check=now+100;assess(c,army,seen);}
        if (goal==null) {
            if(forming>0 && !localThreat(seen)) {
                List<OrderableUnit> others=new ArrayList<>(army.size());
                for(var u:army) {
                    if(!mobile(u) || !healthy(u) || !u.canAttackSurfaceUnits() || group(u)==UnitMovementType.WATER
                         || distance(point(u),p.home)>edge || seen.stream().anyMatch(e->u.canAttackUnitType(e)
                              && (u.isWithinEngagementRange(e) || distance(point(u),point(e))<320))) {
                        others.add(u); continue;
                    }
                    PointF toward=spawn==null?p.center:spawn;
                    double a=Math.atan2(toward.y-p.home.y,toward.x-p.home.x);
                    PointF node=new PointF(p.home.x+210*(float)Math.cos(a),p.home.y+210*(float)Math.sin(a));
                    PointF rally=approach(c,u,node);
                    if(rally==null){others.add(u);continue;}
                    if(now>=next.getOrDefault(u.objectId,0) && distance(point(u),rally)>125) {
                        c.orders().move(rally.x,rally.y,u);next.put(u.objectId,now+175);
                    }
                }
                return others;
            }
            if (patrol && !p.baseThreat() && now>=6300 && now-quietSince>(releaseOnly?5400:3000) && now>=searchAgain
                    && (!releaseOnly || probeCount<2)
                    && (!releaseOnly || now>activeUntil)) {
                OrderableUnit u=army.stream().filter(a->mobile(a) && airborne(a) && healthy(a))
                    .min(Comparator.comparingDouble(a->a.r().c()+(a.canAttackSurfaceUnits()?400:0))).orElse(null);
                if (u!=null) {
                    PointF q=target(c,u,0);
                    if(q!=null) {
                        scout=u.objectId;explore=q;searchAgain=now+1800;probeCount++;
                        c.orders().move(q.x,q.y,u);
                        System.out.println("PROBE "+p.fieldTeam+" "+now+" "+scout);
                    }
                }
            }
            if (explore!=null && now<searchAgain-450 && !p.route.visible(c,explore) && !p.baseThreat()
                    && seen.stream().noneMatch(e->hitsAir(e) && distance(point(e),explore)<250))
                return army.stream().filter(u->u.objectId!=scout).toList();
            explore=null;
            return army;
        }
        List<OrderableUnit> left=new ArrayList<>(army.size());
        for(var u:army) {
            if(!party.contains(u.objectId) || u.currentHealth<u.maxHealth*.3f){left.add(u);continue;}
            if(now<next.getOrDefault(u.objectId,0))continue;
            BaseUnit target=null;
            double score=-1e10;
            for(var e:seen) {
                if(!u.canAttackUnitType(e))continue;
                double gap=distance(point(u),point(e));
                if(gap>Math.max(370,u.getEngagementRange(e)+90) && distance(point(e),goal)>250)continue;
                boolean range=u.isWithinEngagementRange(e);
                if(!range && (!airborne(u) && !LandNavigation.reachesNear(c,u,point(e),u.getEngagementRange(e)*.85f)
                        || gap>620))continue;
                double rank=worth(e)+ (range?1200:0)+(airborne(u)?hitsAir(e)?800:0:hitsGround(e)?580:0)
                        -gap*.6-Math.min(360,(e.currentHealth+e.shield)*.14);
                if(rank>score){score=rank;target=e;}
            }
            var order=u.getCurrentWaypoint();
            if (target!=null) {
                if(order==null || order.getCommandType()!=UnitCommandType.attack || order.getTargetUnit()!=target)
                    c.orders().attack(target,u);
                next.put(u.objectId,now+50);continue;
            }
            PointF to=now<push?stage:goal;
            PointF q=approach(c,u,to);
            if(q==null){left.add(u);continue;}
            if (distance(point(u),q)>85 && (order==null || order.getCommandType()!=UnitCommandType.attackMove
                    || Math.hypot(q.x-order.getTargetX(),q.y-order.getTargetY())>100))c.orders().attackMove(q.x,q.y,u);
            next.put(u.objectId,now+125);
        }
        return left;
    }
}
