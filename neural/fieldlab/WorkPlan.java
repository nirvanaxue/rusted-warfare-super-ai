package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.Dispatch.f;

/** Extra project lane. No long-lived live enemy references or direct access to the opponent's team. */
final class WorkPlan {
    static final int CREW=1, PATROL=2, LIGHT=3, HEAVY=4, JET=5, MINE2=6, MINE3=7,
            TECH=8, AA2=9, CLAIM=10, AIR=11, TOWER=12, AA=13, SHIP=14, ENGINEER=15, HELP=16;
    final CrimsonEconomy econ;
    final TidePlan p;
    final int team;
    final String mode;
    final int[] wait=new int[17];
    final Set<Integer> enabled=new LinkedHashSet<>();
    int now, lastPurchase, lastContest=-9000, lastFacility=-9000, lastEscort=-9000, commits;
    private Forecaster forecast;
    private Intent actor;
    private float[] estimate;
    private boolean weighted,once,random;
    private final Random rng=new Random(Long.getLong("field.seed",0L));
    private static final double[] FLOOR={0,.028,.022,.012,.32,.16,.065,.054,.04,.009,.07,.024,.012,.019,.004,.008,.055};
    final PointF rival;
    final Map<Integer,Job> best=new TreeMap<>();
    private final Settlements tracking=new Settlements();
    private Job intent;
    private int due;
    private int saveUntil,nextSave,investAfter;
    private boolean used;
    private record Job(int type,long id,long target,PointF at,float cost,double score) {}
    static WorkPlan create(CrimsonEconomy econ,TidePlan p,int team) {
        String m=System.getProperty("field.mode."+team,"off");
        return m.equals("plain") || m.equals("off") ? null:new WorkPlan(econ,p,team,m);
    }
    private WorkPlan(CrimsonEconomy econ,TidePlan p,int team,String mode) {
        this.econ=econ;this.p=p;this.team=team;this.mode=mode;
        rival=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().tileMap.crimsonPreview
             .publicRival(team,Integer.getInteger("ct3.rival."+team,-1),p.home);
        for(String key:mode.split("\\+")) {
            switch(key) {
                case "mine" -> enabled.add(CLAIM);
                case "builder" -> enabled.add(CREW);
                case "help" -> enabled.add(HELP);
                case "contest" -> enabled.add(TOWER);
                case "cover" -> {enabled.add(AA2);enabled.add(AA);}
                case "upgrade" -> {enabled.add(MINE2);enabled.add(MINE3);}
                case "dock" -> enabled.add(SHIP);
                case "scout" -> enabled.add(LIGHT);
                case "runway" -> enabled.add(AIR);
                case "screen" -> {enabled.add(PATROL);enabled.add(HEAVY);}
                case "power" -> {enabled.add(HEAVY);enabled.add(JET);enabled.add(TECH);enabled.add(ENGINEER);}
                case "priority" -> weighted=true;
                case "once" -> once=true;
                case "random" -> random=true;
                case "look0","look1","look111" -> {
                    weighted=true;
                    forecast=new Forecaster(System.getProperty("field.net."+key));
                }
                case "observe","hunt","dive","layout","parallel","reply","push","surge","risk0","risk1","muster","patrol","release","breakout","compounding","reserveTest","watchdog","mobilize" -> {}
                default -> {
                    if (key.startsWith("net") || key.startsWith("ppo")) {
                        actor=new Intent(key,key.startsWith("ppo"),Long.getLong("field.seed",0L));
                        forecast=new Forecaster(System.getProperty("field.net.look0"));
                    } else throw new IllegalArgumentException(key);
                }
            }
        }
    }
    static boolean reserve(AiContext c) {
        Dispatch d=Dispatch.LOCAL.get();
        return d!=null && d.ongoing!=null && d.ongoing.saveUntil>c.tick() && c.credits()<8050;
    }
    // Only the long-game economic study enables this. Abort saving immediately when the perimeter is threatened.
    private boolean compound(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen) {
        if(!mode.contains("compounding") || now<72025)return false;
        if (p.baseThreat() || p.incomeCount<6 || p.army.size()<24 || p.airCount>p.interceptors+4) {
            saveUntil=0;
            return false;
        }
        if(now<investAfter || now%150!=25)return false;
        OrderableUnit asset=null;float best=Float.POSITIVE_INFINITY;
        for(var u:own) {
            if(u.r()!=AiUnits.extractorT3() || !Dispatch.idle(u) || u.currentHealth<.98f*u.maxHealth)continue;
            PointF q=point(u);
            float dist=distance(q,p.home);
            if(dist>1400 || dist>=best || p.covered(q,300) || MechPlaybook.dangerous(seen,q,300))continue;
            asset=u;best=dist;
        }
        if (asset==null) {saveUntil=0;return false;}
        if(c.credits()>=8050 && c.orders().tryUpgrade(asset,AiUnits.extractorT3Overclocked())) {
            saveUntil=0;investAfter=now+1575;
            System.out.println("LATE_INVEST "+now+" "+asset.objectId);
            return true;
        }
        if(c.credits()>2000 && now>nextSave) { saveUntil=now+835; nextSave=now+2400; }
        return false;
    }
    private static boolean canPlace(AiContext c,OrderableUnit w,UnitType type,PointF q) {
        if(type==null || type.c()>c.credits() || w.isDead || w.team!=c.team()
           || w.canNotBeGivenOrdersByPlayer() || !c.canReach(w,q.x,q.y) || !c.canPlaceBuilding(type,q.x,q.y))return false;
        // RWX tests the cursor tile first. Starting construction later snaps from the footprint origin.
        // Require both checks without moving the native order or altering its price.
        var model=BaseUnit.findTurretPosition(type);
        if (model!=null) {
            float x=q.x-model.getTileOffsetX()+1, y=q.y-model.getTileOffsetY()+1;
            if(x<0 || y<0 || !com.corrodinggames.rts.gameFramework.GameEngine.getInstance()
                    .tileMap.isWorldPointVisibleForTeam(x,y,c.team()) || !c.canPlaceBuilding(type,x,y)) return false;
        }
        var a=w.findActionForUnitType(type,true);
        return a!=null && !a.isAiDisabled(w) && a.b(w) && !a.isNotAvailable(w) && a.canAfford(w,false);
    }
    private static boolean canQueue(AiContext c,OrderableUnit u,int type,UnitType what) {
        if(u.isDead || u.team!=c.team() || !Dispatch.idle(u) || u.canNotBeGivenOrdersByPlayer())return false;
        if (type>=6 && type<=9) {
            var a=what==null?AiUpgrades.defaultUpgradeAction(u):AiUpgrades.findUpgradeAction(u,what);
            return a!=null && AiUpgrades.canIssue(u,a);
        }
        if(what==null || what.c()>c.credits())return false;
        var a=u.getUnitAction(what);
        return a!=null && !a.isAiDisabled(u) && a.b(u) && !a.isNotAvailable(u) && a.canAfford(u,false);
    }
    private void offer(int type,OrderableUnit u,long target,PointF at,float cost,double score) {
        if (now<wait[type]) return;
        Job old=best.get(type);
        if (old==null || old.score<score) best.put(type,new Job(type,u.objectId,target,at,cost,score));
    }
    private void factory(AiContext c,Dispatch d,OrderableUnit u,int k,int price,double score) {
        if (!canQueue(c,u,k,d.types[k])) return;
        offer(k,u,-1,point(u),price,score);
    }
    private void place(AiContext c,Dispatch d,List<BaseUnit> seen,OrderableUnit w,int k,PointF anchor,
                       PointF front,float reach,double score) {
        if (now<wait[k] || best.containsKey(k) && best.get(k).score>=score) return;
        UnitType what=d.types[k];
        double direction=Math.atan2(front.y-anchor.y,front.x-anchor.x);
        float radius=k==TOWER?Math.max(40,Math.min(123,distance(front,anchor)-105)):91f;
        for(int i=0;i<14;i++) {
            double a=direction+((i%2==0?-1:1)*((i+1)/2))*.46;
            var tile=MechFactoryAssignment.constructionPoint(what,anchor.x+radius*(float)Math.cos(a),anchor.y+radius*(float)Math.sin(a));
            if (tracking.blocked(k,tile) || distance(point(w),tile)>reach || k==TOWER && distance(tile,front)>151
                || !p.route.visible(c,tile) || MechPlaybook.dangerous(seen,tile,-5)
                || p.pools.stream().anyMatch(q->distance(q,tile)<(k==AIR?75:56))
                || !canPlace(c,w,what,tile)) continue;
            offer(k,w,-1,tile,what.c(),score);
            return;
        }
    }
    private void generate(AiContext c,Dispatch d,List<OrderableUnit> workers,List<OrderableUnit> own,List<BaseUnit> seen) {
        best.clear();
        int free=0,crew=0,eng=0,work=0,aa=0;
        double cash=c.credits();
        for (var u:own) {
            if (!ready(u) && u.r().isBuildingUnit())work++;
            if(u.r()==d.types[13] || u.r()==d.types[9]) aa++;
        }
        for (var w:workers) {
            if (w.r()==AiUnits.builder())crew++;else eng++;
            if (Dispatch.bare(w) && !econ.assigned(w))free++;
        }
        if (seen.stream().anyMatch(e->e.r()==AiUnits.airFactory())) lastFacility=now;
        if (p.observedAir()>0 || p.raid()) lastEscort=now;
        boolean airRisk=p.raid() || p.airCount>=1 || now-lastFacility<3600 || now-lastEscort<2200;
        boolean danger=d.danger || p.baseThreat();
        boolean aid=now>625 && (cash>500 || work>1);
        for (var w:workers) {
            PointF here=point(w);
            boolean available=Dispatch.bare(w) && !econ.assigned(w);
            boolean moving=w.getCurrentWaypoint()!=null && w.getCurrentWaypoint().getCommandType()==UnitCommandType.move;
            if (w.r()!=AiUnits.builder() && w.r()!=AiUnits.combatEngineer())continue;
            if (w.r()==AiUnits.builder() && (available || moving || econ.assigned(w) && Dispatch.bare(w))
                    && !CrimsonEconomy.building(workers,d.types[TOWER]) && cash>=d.types[TOWER].c()
                    && !MechPlaybook.dangerous(seen,here,15)) {
                for(var e:seen) {
                    if (!worker(e) && !Dispatch.isMine(e) || distance(point(e),here)>258 || TidePlan.airborne(e)) continue;
                    if (p.pools.stream().noneMatch(q->distance(q,point(e))<200))continue;
                    if (own.stream().anyMatch(u->u.r().isBuildingUnit() && hitsGround(u) && distance(point(e),point(u))<161))continue;
                    lastContest=now;
                    place(c,d,seen,w,TOWER,here,point(e),165,2.5-distance(here,point(e))/500);
                }
            }
            if (!available || MechPlaybook.dangerous(seen,here,10))continue;
            if (aid) for(var u:own) {
                if(ready(u) || !u.r().isBuildingUnit() || u.buildProgress>.90f || !w.canRepairTarget(u))continue;
                PointF q=point(u);
                float diff=distance(here,q);
                if(diff>Math.min(510f,630f*(1-u.buildProgress)) || !LandNavigation.reachesNear(c,w,q,105)
                   || MechPlaybook.dangerous(seen,q,30))continue;
                offer(HELP,w,u.objectId,q,0,1.05+(Dispatch.isMine(u)?.18:0)-diff*.001-u.buildProgress*.3);
            }
            if (w.r()==AiUnits.builder() && now<2600 && AiUnits.count(own,d.types[AIR])==0
                    && !CrimsonEconomy.building(workers,d.types[AIR]) && distance(here,p.home)<490 && cash>=1500)
                place(c,d,seen,w,AIR,p.home,p.center,340,1.25);
            if (airRisk && w.r()==AiUnits.builder() && cash>=950 && !CrimsonEconomy.building(workers,d.types[AA])
                && aa<Math.max(1,p.incomeCount/2+1)) {
                for(var u:own) {
                    if (!ready(u) || u.r()!=AiUnits.commandCenter() && !Dispatch.isMine(u))continue;
                    PointF q=point(u);
                    if (distance(q,here)>270 || own.stream().anyMatch(a->a.r().isBuildingUnit() && hitsAir(a)
                            && a.r()!=AiUnits.commandCenter() && distance(point(a),q)<204))continue;
                    float threatened=seen.stream().anyMatch(a->airborne(a) && distance(q,point(a))<410)?1:0;
                    place(c,d,seen,w,AA,q,rival==null?p.center:rival,355,1.35+threatened-distance(here,q)/820);
                }
            }
            if (!danger && now<7000 && !p.maritime && cash>=850 && work<=2 && (p.incomeCount<4 || now<3500)) {
                for (PointF q:p.pools) {
                    float dist=distance(here,q);
                    if (dist>1120 || !econ.claimable(q,now) || p.contested(q)
                         || p.mines.stream().anyMatch(u->distance(point(u),q)<38) || MechPlaybook.dangerous(seen,q,120)
                         || !LandNavigation.reachesNear(c,w,q,75))continue;
                    boolean visible=p.route.visible(c,q);
                    if (visible && seen.stream().anyMatch(e->Dispatch.isMine(e) && distance(point(e),q)<38))continue;
                    double priority=1.4+(visible?.21:0)+(p.recentlyLost(q)?.35:0)-.00065*dist;
                    offer(CLAIM,w,-1,q,700,priority);
                }
            }
        }
        for(var u:own) {
            if (!u.r().isBuildingUnit() || !Dispatch.idle(u))continue;
            float depth=distance(point(u),p.home);
            if (u.r()==AiUnits.commandCenter() && !danger && free<2
                    && (now<3400 && crew<4 && cash>=950 || work>free && crew<2+work*2+p.incomeCount/2
                        && cash>1800 || free==0 && crew<2+p.incomeCount/2 && cash>3200))
                factory(c,d,u,CREW,500,1.05+.18*work-.2*free);
            if (u.r()==d.types[AIR]) {
                if (u.getUpgradeLevel()==1) {
                    if (now<4100 && !p.islands && AiUnits.count(own,d.types[LIGHT])<3 && p.groundedAA()==0)
                        factory(c,d,u,LIGHT,250,1.02);
                    if (p.interceptors<2 && (airRisk || now<4000))factory(c,d,u,PATROL,600,1.25);
                    if(cash>=1700)factory(c,d,u,TECH,1500,1.12);
                } else {
                    if (p.interceptors<Math.min(45,Math.max(2,p.observedAir()+2)) && (airRisk || p.jetCount>=1))
                        factory(c,d,u,HEAVY,1200,1.4);
                    if (p.jetCount<2+p.incomeCount/3 && p.groundedAA()<3)factory(c,d,u,JET,2000,.98);
                }
            }
            if (u.r()==d.types[AA] && cash>=1700 && airRisk) factory(c,d,u,AA2,1200,1.62);
            if (u.r()==AiUnits.seaFactory() && AiUnits.count(own,d.types[SHIP])<2 && cash>=1500 && now<15000)
                factory(c,d,u,SHIP,1500,1.2);
            if (u.r()==AiUnits.landFactory() && p.islands && u.getUpgradeLevel()>=2 && eng<Math.max(2,p.incomeCount/4))
                factory(c,d,u,ENGINEER,d.types[ENGINEER].c(),1.23);
            if (!danger && Dispatch.isMine(u) && !MechPlaybook.dangerous(seen,point(u),80) && u.currentHealth>.85*u.maxHealth) {
                if(u.r()==d.types[10] && cash>=1200)factory(c,d,u,MINE2,1200,1.18-depth*.00015);
                if(u.r()==d.types[6] && cash>=4000)factory(c,d,u,MINE3,4000,1.13-depth*.00015);
            }
        }
    }
    private boolean execute(AiContext c,Dispatch d,Job j,List<OrderableUnit> own,List<BaseUnit> seen) {
        OrderableUnit u=own.stream().filter(a->a.objectId==j.id).findFirst().orElse(null);
        if(u==null || !ready(u) || u.isDead || u.team!=c.team() || u.canNotBeGivenOrdersByPlayer())return false;
        int k=j.type;UnitType type=d.types[k];
        if(k==HELP) {
            var dest=own.stream().filter(a->a.objectId==j.target).findFirst().orElse(null);
            if(!Dispatch.bare(u) || econ.assigned(u) || dest==null || ready(dest) || !u.canRepairTarget(dest)
                    || MechPlaybook.dangerous(seen,j.at,30) || !LandNavigation.reachesNear(c,u,j.at,105))return false;
            c.orders().repair(dest,u);return true;
        }
        if(k==TOWER || k==AA || k==AIR) {
            if(k==TOWER && u.getCurrentWaypoint()!=null && u.getCurrentWaypoint().getCommandType()!=UnitCommandType.move)return false;
            if(k!=TOWER && (!Dispatch.bare(u) || econ.assigned(u)))return false;
            if (!p.route.visible(c,j.at) || MechPlaybook.dangerous(seen,j.at,-5) || !canPlace(c,u,type,j.at))return false;
            if(k==TOWER && seen.stream().noneMatch(e->(worker(e) || Dispatch.isMine(e)) && distance(point(e),j.at)<166))return false;
            if(!c.orders().tryBuildBuilding(type,j.at.x,j.at.y,u))return false;
            econ.release(u);return true;
        }
        if (d.danger && k!=PATROL && k!=HEAVY && k!=AA2)return false;
        if(k==CLAIM) return Dispatch.bare(u) && !MechPlaybook.dangerous(seen,j.at,110)
                  && p.mines.stream().noneMatch(m->distance(point(m),j.at)<38) && econ.claim(c,u,j.at,seen);
        if(!canQueue(c,u,k,type))return false;
        return k>=6 && k<=9 ? c.orders().tryUpgrade(u,type) : c.orders().tryProduceUnit(type,u);
    }
    private int choose() {
        if (once && used) return 0;
        if (random) {
            List<Integer> good=new ArrayList<>();good.add(0);
            for(int k:enabled) if(best.containsKey(k))good.add(k);
            return good.get(rng.nextInt(good.size()));
        }
        int pick=0;
        double high=.90;
        for(int k:enabled) {
            Job j=best.get(k);
            if (j==null)continue;
            if (!weighted)return k;
            double value=j.score;
            if (forecast!=null) {
                value+=.49*Math.tanh(Math.log((estimate[k]+.00001)/FLOOR[k]));
                if(k==AA || k==AA2) value+=.42*(estimate[18]-.25);
                if(k==CREW || k==HELP || k==CLAIM)value+=.25*(estimate[17]-.3);
            }
            if (value>high){high=value;pick=k;}
        }
        return pick;
    }
    boolean visit(AiContext c,List<OrderableUnit> workers,List<OrderableUnit> own,List<BaseUnit> seen) {
        Dispatch d=Dispatch.LOCAL.get();
        if (d==null || d.team!=team)throw new IllegalStateException("missing dispatch");
        now=c.tick();
        d.ongoing=this;
        // A local exchange also counts as combat. Do not mark a unit fighting near its own base as idle.
        if(d.pulse!=null && d.pulse.observed==now &&
                (d.pulse.features[15]>0 || d.pulse.features[16]>0 || d.pulse.features[17]>0))
            p.actualContact=now;
        p.risk=d.risk;
        tracking.check(now,d,own);
        if (intent!=null) {
            Job j=intent;intent=null;
            boolean ok=now==due && execute(c,d,j,own,seen);
            wait[j.type]=now+(ok ? switch(j.type){case AA,TOWER,CREW->730;case HELP->240;case SHIP->970;default->340;} : 175);
            Dispatch.report((ok?"F_APPLY ":"F_REJECT ")+now+" "+j.type+" "+j.id+" "+j.at.x+" "+j.at.y);
            if(ok) {
                tracking.add(now,j.type,j.id,j.target,j.at);
                used=true;commits++;lastPurchase=now;return !d.parallel || j.type!=HELP;
            }
            tracking.reject(j.type,j.at,now);
        }
        if ((now-25)%150!=0)return false;
        boolean invested=compound(c,own,seen);
        if(forecast!=null) {
            estimate=forecast.step(d);
            Dispatch.report("F_NET ["+now+","+Arrays.toString(estimate)+"]");
        }
        if(now==25 || now+25>=d.horizon || invested) {
            if(actor!=null)actor.step(d,estimate,1);
            return invested;
        }
        generate(c,d,workers,own,seen);
        d.planner=this;
        return false;
    }
    void propose(Dispatch d) {
        // Native orders issued on this exact frame are visible only when the callback finishes.
        best.values().removeIf(j->d.booked.contains(j.id) || j.type!=TOWER &&
                (j.type==AA || j.type==AIR || j.type==CLAIM || j.type==HELP) && econ.reserved(j.id));
        int bits=1;
        for(int k:best.keySet()) bits|=1<<k;
        int choice=actor==null ? choose():actor.step(d,estimate,bits);
        Dispatch.report("F_OPTIONS "+now+" "+bits+" "+choice);
        if (choice!=0) {
            intent=best.get(choice);due=now+25;
            Dispatch.report("F_BIND "+now+" "+choice+" "+intent.id+" "+intent.target+" "+intent.at.x+" "+intent.at.y);
        }
    }
}
