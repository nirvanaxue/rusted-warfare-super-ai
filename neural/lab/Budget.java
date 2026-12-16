package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;

/** A single, optional spending decision. Training JVM only. Each team has independent state. */
final class Budget {
    static final int DIM=34, N=10;
    private final int seat;
    private final PointF home,rival;
    private final List<PointF> pools;
    private final int horizon;
    private final String mode;
    private final int branchTick,branchAction;
    private final Random rng;
    private final BudgetNet network;
    private final UnitType[] types={null,AiUnits.builder(),AiUnits.resolve("c_interceptor","interceptor"),
            AiUnits.resolve(AiUnits.LIGHT_GUNSHIP),AiUnits.heavyInterceptor(),AiUnits.amphibiousJet(),
            AiUnits.extractorT2(),AiUnits.extractorT3(),null,AiUnits.antiAirTurretT2()};
    private final long[] ids=new long[N];
    private final List<List<Long>> available=new ArrayList<>();
    private final LandNavigation navigation=new LandNavigation();
    private int frame,previous,feedback,lastAir=-9000,lastTower=-9000,chosen,label,blocked=-1;
    private double logp,value;
    private boolean snapshot,intervene,paid;
    private int pending=-1;
    private long selectedId;
    private float[] x;
    private int[] mask;
    private static final ThreadLocal<Budget> CURRENT=new ThreadLocal<>();
    static Budget create(int seat,PointF home,List<PointF> pools) {
        String m=System.getProperty("budget.mode."+seat,"off");
        return m.equals("off")?null:new Budget(seat,home,pools,m);
    }
    private Budget(int seat,PointF home,List<PointF> pools,String mode) {
        this.seat=seat; this.home=home; this.mode=mode; this.pools=pools;
        for (int i=0;i<N;i++) available.add(new ArrayList<>());
        horizon=60*Integer.getInteger("ct3.seconds",1800);
        rival=GameEngine.getInstance().tileMap.crimsonPreview.publicRival(seat,
            Integer.getInteger("ct3.rival."+seat,-1),home);
        branchTick=Integer.getInteger("budget.tick",-1);
        branchAction=Integer.getInteger("budget.action",-1);
        rng=new Random(Long.getLong("ct3.seed",0)+seat*37L);
        network=mode.equals("sample") || mode.equals("greedy") ? new BudgetNet(System.getProperty("budget.net."+seat)) : null;
        System.out.println("BUDGET_START "+seat+" "+mode+" "+(rival!=null));
    }
    private static boolean mine(BaseUnit u) {return u.r().p() || u.r()==AiUnits.extractorT1();}
    private int kind(OrderableUnit u,UnitType type,boolean upgrade) {
        if (upgrade && type==null && u.r()==AiUnits.airFactory()) return 8;
        if (type!=null) for(int k=upgrade?6:1;k<(upgrade?N:6);k++) if (types[k]==type) return k;
        return -1;
    }
    boolean legal(OrderableUnit u,int k,AiContext c) {
        if (u==null || u.team!=c.team() || u.isDead || u.canNotBeGivenOrdersByPlayer()
                || u.buildProgress<1 || !CrimsonEconomy.idle(u)) return false;
        var type=types[k];
        if (k>=6) {
            if (k==6 && u.r()!=AiUnits.extractorT1() || k==7 && u.r()!=AiUnits.extractorT2()
                || k==8 && (u.r()!=AiUnits.airFactory() || u.getUpgradeLevel()!=1)
                || k==9 && u.r()!=AiUnits.antiAirTurret()) return false;
            var action=k==8?AiUpgrades.defaultUpgradeAction(u):AiUpgrades.findUpgradeAction(u,type);
            return action!=null && AiUpgrades.canIssue(u,action);
        }
        if (type==null || type.w() || type.isBuildingUnit() || c.credits()<type.c()) return false;
        var a=u.getUnitAction(type);
        return a!=null && !a.isAiDisabled(u) && a.b(u) && a.canAfford(u,false)
            && !a.isNotAvailable(u) && !(a.isQueuable() && GameEngine.getInstance().isDemo);
    }
    private static float norm(double v,double d) {return (float)Math.max(-1,Math.min(4,v/d));}
    void begin(AiContext c,List<OrderableUnit> own) {
        CURRENT.set(this);
        int tick=c.tick();
        snapshot=(tick-25)%150==0;
        var seen=c.visibleEnemies();
        int workers=0,airports=0,tech=0,mines=0,advanced=0,top=0,building=0,jet=0,escort=0,free=0,armor=0,aa=0;
        int air=0,strike=0,towers=0,enemyCrew=0,mobile=0,visible=0;
        boolean danger=false;
        double wealth=0;
        for (var u:own) {
            wealth+=u.r().c()*u.buildProgress;
            if (u.buildProgress<1) {building++;continue;}
            if (u.r()==types[1]) {workers++;if (u.getCurrentWaypoint()==null) free++;}
            if (u.r()==AiUnits.airFactory()) {airports++;if(u.getUpgradeLevel()>1)tech++;}
            if (mine(u)) {mines++; if(u.r()!=AiUnits.extractorT1())advanced++; if(u.r()==types[7])top++;}
            if (u.r()==types[5]) jet++;
            if (u.r()==types[2] || u.r()==types[4]) escort++;
            if (u.canAttack() && !u.r().isBuildingUnit() && !TidePlan.airborne(u)) armor++;
            if (u.r().isBuildingUnit() && u.canAttackFlyingUnits()) aa++;
        }
        for (var u:seen) {
            if (TidePlan.airborne(u)) {air++; if (TidePlan.hitsGround(u))strike++;}
            else if (TidePlan.worker(u)) enemyCrew++;
            else if (u.r().isBuildingUnit() && u.canAttack()) towers++;
            else if (u.canAttack()) mobile++;
            if (u.canAttack() && distance(point(u),home)<385) danger=true;
        }
        if (air>0) lastAir=tick;
        if (towers>0) lastTower=tick;
        if (pending>=0) {
            int status=-1;
            if (tick==frame+25 && !danger) {
                if (pending==0) status=0;
                else {
                    for (var u:own) if(u.objectId==selectedId && legal(u,pending,c)) {
                        boolean ok=pending>=6?c.orders().tryUpgrade(u,types[pending]):c.orders().tryProduceUnit(types[pending],u);
                        if (ok) {blocked=tick;status=1;}
                        break;
                    }
                }
            }
            previous=pending;feedback=status;
            System.out.println("BCOMMIT "+seat+" "+frame+" "+tick+" "+pending+" "+status);
            pending=-1;
        }
        if (!snapshot) return;
        frame=tick; paid=false;label=0;
        mask=new int[N];mask[0]=1;Arrays.fill(ids,-1);
        for (var choices:available) choices.clear();
        if (!danger && tick>25 && tick+25<horizon && c.credits()>=400) {
            for (var u:own) {
                if (!u.r().isBuildingUnit() || !CrimsonEconomy.idle(u)) continue;
                for (int k=1;k<N;k++) {
                    if (k>=2 && k<=5 && u.r()!=AiUnits.airFactory()) continue;
                    if (!legal(u,k,c)) continue;
                    available.get(k).add(u.objectId);
                    if (mask[k]==0) {
                        ids[k]=u.objectId;
                        mask[k]=1;
                    }
                }
            }
        }
        for (var q:pools) if (navigation.visible(c,q)) visible++;
        x=new float[]{norm(tick,36000),norm(horizon-tick,horizon),norm(c.credits(),4000),norm(wealth,40000),
                norm(workers,5),norm(free,5),norm(mines,6),norm(advanced,6),norm(top,6),norm(building,4),
                norm(airports,4),norm(tech,3),norm(jet,5),norm(escort,5),norm(armor,5),norm(aa,4),
                norm(air,5),norm(strike,5),norm(towers,5),norm(mobile,6),norm(enemyCrew,3),
                norm(tick-lastAir,4000),norm(tick-lastTower,4000),danger?1:0,norm(seen.size(),12),
                norm(pools.size(),32),norm(visible,12),rival==null?0:norm(distance(home,rival),3000),
                (float)c.team().getSpectatorEnergyFactor(),GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier/3f,
                previous/10f,feedback,air==0?0:1,towers==0?0:1};
        chosen=0;logp=0;value=0;
        if (network!=null) {
            var d=network.step(x,mask,mode.equals("sample")?rng:null);
            chosen=(int)d[0];logp=d[1];value=d[2];
        }
        if (tick==branchTick && branchAction>=0 && mask[branchAction]==1) chosen=branchAction;
        intervene=Arrays.stream(mask).sum()>1 && (network!=null || tick==branchTick && branchAction>=0);
    }
    // Only a contested order can occupy the scheduled slot. Unrelated production and repairs continue.
    static boolean order(AiContext c,OrderableUnit u,UnitType type,boolean upgrade) {
        Budget b=CURRENT.get();
        if (b==null || b.seat!=c.team().teamId) return issue(c,u,type,upgrade);
        if (b.blocked==c.tick()) return false;
        if (!b.snapshot || b.paid) return issue(c,u,type,upgrade);
        int k=b.kind(u,type,upgrade);
        if (k<=0) return issue(c,u,type,upgrade);
        if (b.mask[k]==0 || !b.available.get(k).contains(u.objectId)) {
            boolean ok=issue(c,u,type,upgrade);
            if(ok && !b.intervene)
                System.out.println("BOUT "+b.seat+" "+b.frame+" "+k+" "+u.objectId+" "+b.mask[k]);
            return ok;
        }
        if (!b.legal(u,k,c)) return false;
        if (!b.intervene && !issue(c,u,type,upgrade)) return false;
        b.label=k;b.paid=true;
        // The policy chooses a spend type. Within that type retain the original producer when still legal.
        b.ids[k]=u.objectId;
        return true;
    }
    private static boolean issue(AiContext c,OrderableUnit u,UnitType type,boolean upgrade) {
        return upgrade?c.orders().tryUpgrade(u,type):c.orders().tryProduceUnit(type,u);
    }
    void end() {
        CURRENT.remove();
        if (!snapshot) return;
        if (intervene) {
            pending=chosen;selectedId=ids[chosen];
        } else {
            chosen=label; previous=label;feedback=label==0?0:1;
        }
        System.out.println("BSTEP ["+seat+","+frame+","+Arrays.toString(x)+","+Arrays.toString(mask)+","+
            Arrays.toString(ids)+","+label+","+chosen+","+logp+","+value+","+intervene+","+available+"]");
    }
}
