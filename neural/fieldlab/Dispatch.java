package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** Records native orders on all six substeps. No opponent object is stored across ticks. */
public final class Dispatch {
    static final ThreadLocal<Dispatch> LOCAL=new ThreadLocal<>();
    final int team;
    final String mode;
    final boolean opponent;
    final boolean layout,parallel;
    static void report(String message) {
        Dispatch d=LOCAL.get();
        if (d==null || !d.opponent)System.out.println(message);
    }
    final PointF home,rival,center;
    final List<PointF> pools;
    final LandNavigation navigation=new LandNavigation();
    final int horizon,nearby;
    final int normalTime;
    int lastAir=-9000,lastGround=-9000,lastTower=-9000,paid;
    int[] previous=new int[17];
    int[] window=new int[17];
    float[] state;
    int tick;
    final Set<Long> booked=new HashSet<>();
    WorkPlan planner;
    WorkPlan ongoing;
    BattlePulse pulse;
    Outlook watch;
    float[] risk;
    boolean danger;
    final UnitType fighter=AiUnits.resolve("c_interceptor","interceptor"),scout=AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    final UnitType[] types={null,AiUnits.builder(),fighter,scout,AiUnits.heavyInterceptor(),AiUnits.amphibiousJet(),
        AiUnits.extractorT2(),AiUnits.extractorT3(),null,AiUnits.antiAirTurretT2(),AiUnits.extractorT1(),
        AiUnits.airFactory(),AiUnits.turretT1(),AiUnits.antiAirTurret(),AiUnits.battleShip(),AiUnits.combatEngineer(),null};
    static Dispatch open(int team,PointF home,List<PointF> pools,PointF center) {
        String mode=System.getProperty("field.mode."+team,"off");
        return mode.equals("off") ? null : new Dispatch(team,mode,home,pools,center);
    }

    private Dispatch(int team,String mode,PointF home,List<PointF> pools,PointF center) {
        this.team=team; this.mode=mode; this.home=home; this.center=center;this.pools=pools;
        opponent=Boolean.getBoolean("field.quiet."+team);
        List<String> tokens=Arrays.asList(mode.split("\\+"));
        layout=tokens.contains("layout");
        parallel=tokens.contains("parallel");
        for(String key:tokens) if(key.equals("risk0") || key.equals("risk1"))watch=new Outlook(System.getProperty("field.net."+key));
        this.rival=GameEngine.getInstance().tileMap.crimsonPreview.publicRival(team,Integer.getInteger("ct3.rival."+team,-1),home);
        nearby=(int)pools.stream().filter(q->distance(home,q)<590).count();
        horizon=Integer.getInteger("ct3.seconds",1800)*60;
        normalTime=Integer.getInteger("field.clock",horizon/60)*60;
        System.out.println("FIELD_START "+team+" "+mode+" "+(rival!=null));
    }
    static boolean isMine(BaseUnit u) {return u.r().p() || u.r()==AiUnits.extractorT1();}
    static float f(double x,double scale) {return (float)Math.max(-1,Math.min(4,x/scale));}
    static boolean idle(OrderableUnit u) {return !u.isDead && u.buildProgress>=1 && CrimsonEconomy.idle(u);}
    static boolean bare(OrderableUnit u) {return u.buildProgress>=1 && u.getCurrentWaypoint()==null;}
    static boolean busy(OrderableUnit u) {
        Dispatch d=LOCAL.get();
        return d!=null && d.parallel && d.booked.contains(u.objectId);
    }
    public static boolean checkOrigin(AiContext c,UnitType type,float x,float y) {
        Dispatch d=LOCAL.get();
        if(d==null || !d.layout || d.team!=c.team().teamId || type.p() || type==AiUnits.extractorT1()) return true;
        var model=BaseUnit.findTurretPosition(type);
        if(model==null)return true;
        float sx=x-model.getTileOffsetX()+1, sy=y-model.getTileOffsetY()+1;
        if(sx<0 || sy<0 || !GameEngine.getInstance().tileMap.isWorldPointVisibleForTeam(sx,sy,c.team()))return false;
        return c.canPlaceBuilding(type,sx,sy);
    }
    void begin(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen) {
        LOCAL.set(this);
        tick=c.tick();paid=0;booked.clear();planner=null;
        int air=0,strike=0,tower=0,ground=0,enemyWorkers=0;
        danger=false;
        for (var u:seen) {
            if (TidePlan.airborne(u)) {air++;if (TidePlan.hitsGround(u)) strike++;}
            else if (TidePlan.worker(u)) enemyWorkers++;
            else if (u.canAttack()) {if (u.r().isBuildingUnit())tower++;else ground++;}
            if (u.canAttack() && distance(point(u),home)<385) danger=true;
        }
        if (air>0) lastAir=tick;
        if (ground>0) lastGround=tick;
        if (tower>0) lastTower=tick;
        if ((tick-25)%150!=0) return;
        int crew=0,free=0,mines=0,t2=0,t3=0,airports=0,tech=0,jet=0,escort=0,armor=0,aa=0,work=0;
        int visible=0,held=0,builders=0,repairing=0,docks=0,ships=0,eng=0,intercept=0,open=0;
        int idleHq=0,idleAir=0,idleT2=0,idleM1=0,idleM2=0,scouts=0;
        double assets=0;
        float nearest=4000;
        for(var u:own) {
            var a=u.r();
            assets+=a.c()*u.buildProgress;
            if(u.buildProgress<1) {work++;continue;}
            if(a==types[1]) {
                crew++;
                var order=u.getCurrentWaypoint();
                if(order==null)free++;
                else if(order.getCommandType()==UnitCommandType.build)builders++;
                else if(order.getCommandType()==UnitCommandType.repair)repairing++;
            }
            if(a==AiUnits.commandCenter() && idle(u))idleHq++;
            if(a==types[11]) {airports++; if(u.getUpgradeLevel()>1)tech++;
                if(idle(u)){idleAir++; if(u.getUpgradeLevel()>1)idleT2++;}}
            if(isMine(u)) {
                mines++;
                if(a!=types[10]) t2++;
                if(a!=types[6] && a!=types[10]) t3++;
                if(idle(u)){if(a==types[6])idleM2++;else if(a==types[10])idleM1++;}
            }
            if(a==types[5]) jet++;
            if(a==types[2] || a==types[4])escort++;
            if(a==types[3])scouts++;
            if(a==types[4])intercept++;
            if(a==types[15]) eng++;
            if(a==AiUnits.seaFactory()) docks++;
            if(a==types[14])ships++;
            if(u.canAttack() && !a.isBuildingUnit() && !TidePlan.airborne(u))armor++;
            if(a.isBuildingUnit() && u.canAttackFlyingUnits())aa++;
        }
        for (var q:pools) if(navigation.visible(c,q)) {
            visible++;
            boolean occupied=false;
            for(var u:own) if(isMine(u) && distance(q,point(u))<38) {occupied=true; break;}
            if(!occupied) for(var e:seen) if (isMine(e) && distance(q,point(e))<38) {occupied=true;break;}
            if(!occupied) {open++;nearest=Math.min(nearest,distance(q,home));}
        }
        state=new float[]{
            f(tick,36000),f(Math.max(0,normalTime-tick),normalTime),f(c.credits(),4000),f(assets,40000),
            f(crew,5),f(free,5),f(mines,6),f(t2,6),f(t3,6),f(work,4),f(airports,4),f(tech,3),
            f(jet,5),f(escort,5),f(armor,5),f(aa,4),f(air,5),f(strike,5),f(tower,5),f(ground,6),
            f(enemyWorkers,3),f(tick-lastAir,4000),f(tick-lastTower,4000),danger?1:0,f(seen.size(),12),
            f(pools.size(),32),f(visible,12),rival==null?0:f(distance(home,rival),3000),
            (float)c.team().getSpectatorEnergyFactor(),GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier/3f,
            f(builders,4),f(repairing,4),f(eng,3),f(docks,3),f(ships,3),f(intercept,6),f(open,4),f(nearest,1000),
            f(idleHq,2),f(idleAir,4),f(idleT2,4),f(idleM1,4),f(idleM2,4),f(scouts,3),
            f(nearby,6),f(tick-lastGround,4000),f(distance(home,center),1800),f(pools.size()-mines,32)
        };
        previous=window;window=new int[17];
        if(watch!=null && pulse.observed==tick) {
            risk=watch.step(state,pulse.features);
            report("F_RISK ["+tick+","+Arrays.toString(risk)+"]");
        }
        if (!opponent)report("F_OBS ["+tick+","+Arrays.toString(state)+","+Arrays.toString(previous)+"]");
    }
    int label(OrderableUnit actor,UnitType type,String event) {
        if(event.equals("help"))return 16;
        if(event.equals("upgrade")) {
            UnitType src=actor.r();
            if(src==types[10])return 6;
            if(src==types[6])return 7;
            if(src==types[11])return 8;
            if(src==types[13])return 9;
            return 0;
        }
        for(int k=1;k<=15;k++) if(type!=null && type==types[k])return k;
        return 0;
    }
    public static void receipt(AiContext c,OrderableUnit actor,UnitType type,String event,float x,float y) {
        Dispatch d=LOCAL.get();
        if(d==null || c.team().teamId!=d.team)return;
        int kind=d.label(actor,type,event);
        if(!event.equals("help"))d.paid++;
        d.window[kind]++;
        d.booked.add(actor.objectId);
        if (!d.opponent) report("F_ORDER "+c.tick()+" "+kind+" "+actor.objectId+" "+event+" "
            +(type==null?actor.r().v():type.v())+" "+Math.round(x)+" "+Math.round(y));
    }
    void finish(AiContext c) {
        if(planner!=null)planner.propose(this);
        LOCAL.remove();
    }
}
