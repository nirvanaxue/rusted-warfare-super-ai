package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitCommandType;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.game.units.UnitType;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

import com.corrodinggames.rts.game.units.UnitTypeEnum;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** One purchase per decision. Keep income, expansion and replacements alive even without an army. */
final class TideIndustry {
    private final TidePlan p;
    private final CrimsonEconomy base;
    final TideFleet fleet;
    private int nextWorker, nextDefense, nextSupport, nextStatus;
    private int scouts, patrols;
    private int nextRepair;
    private int nextSite;
    private int nextInvestment;
    private int bankUntil, bankCheck, lastForge;
    private boolean reserve(AiContext c,int cost) {
        if (c.credits()>=cost) {bankUntil=0; return false;}
        if (c.tick()>=bankCheck) {
            bankUntil=c.tick()+1700;
            bankCheck=c.tick()+2350;
        }
        return c.tick()<bankUntil;
    }

    private boolean buildUp(AiContext c,List<OrderableUnit> own,List<OrderableUnit> workers,
                            List<OrderableUnit> free,List<BaseUnit> seen,List<OrderableUnit> mines,
                            List<OrderableUnit> plants,List<OrderableUnit> hangars) {
        int t=c.tick();
        if (!p.buildReserve() || t<4200 || mines.isEmpty() || p.raid() || hangars.isEmpty()) return false;
        if (p.patient() && p.incomeCount<=2 && p.jetCount<=1
                && AiUnits.count(own,AiUnits.mechArtillery())<2 && make(c,plants,AiUnits.mechArtillery())) return true;
        if (p.jetCount==0 && make(c,hangars,p.jet)) return true;
        if (improve(c,mines,seen,false)) return true;
        if (mines.stream().anyMatch(m->idle(m) && m.r()==AiUnits.extractorT2() && !p.covered(point(m),170))) {
            if (reserve(c,4000) || improve(c,mines,seen,true)) return true;
        }
        if (p.jetCount<5 && make(c,hangars,p.jet)) return true;
        if (!plants.isEmpty() && AiUnits.count(own,AiUnits.mechArtillery())<2
                && make(c,plants,AiUnits.mechArtillery())) return true;
        if (t<8700 || p.jetCount<2 && !p.patient()) return false;
        int level3=AiUnits.count(own,AiUnits.fabricatorT3());
        int level2=AiUnits.count(own,AiUnits.fabricatorT2());
        int level1=AiUnits.count(own,AiUnits.fabricatorT1());
        int goal=Math.min(12,2+(t-8700)/3800);
        if (level3+level2+level1<goal && !free.isEmpty() && !building(workers,AiUnits.fabricatorT1())
                && t>lastForge+510 && (reserve(c,2200) || site(c,free,seen,AiUnits.fabricatorT1()))) {
            if (c.credits()>=2200) lastForge=t;
            return true;
        }
        for (OrderableUnit m:mines) {
            if (m.r()==AiUnits.extractorT3() && idle(m) && !p.covered(point(m),300)
                    && m.currentHealth>=.98*m.maxHealth && !MechPlaybook.dangerous(seen,point(m),350)
                    && (reserve(c,8000) || base.upgrade(c,List.of(m),m.r(),AiUnits.extractorT3Overclocked()))) return true;
        }
        if (own.stream().anyMatch(u->u.r()==AiUnits.fabricatorT1() && idle(u))
                && (reserve(c,4400) || base.upgrade(c,own,AiUnits.fabricatorT1(),AiUnits.fabricatorT2()))) return true;
        if (own.stream().anyMatch(u->u.r()==AiUnits.fabricatorT2() && idle(u))
                && (reserve(c,7500) || base.upgrade(c,own,AiUnits.fabricatorT2(),AiUnits.fabricatorT3()))) return true;
        if (level2+level3>=1 && hangars.size()<Math.min(8,2+level2+level3)
                && !building(workers,AiUnits.airFactory()) && site(c,free,seen,AiUnits.airFactory())) return true;
        if (hangars.size()>1 && upgradeHangar(c,hangars)) return true;
        if (p.jetCount<Math.min(26,4+level2*2+level3*3) && make(c,hangars,p.jet)) return true;
        return false;
    }
    private int savingUntil;

    // Save in short, interruptible windows. Only invest in completed, safe, working mines.
    private boolean invest(AiContext c,List<OrderableUnit> mines,List<BaseUnit> seen,int power) {
        int now=c.tick();
        if (p.baseThreat() || p.distress!=null && p.airCount>0
                || now<5800 || mines.size()<2 || power<1 || p.strikeCount>p.interceptors+1) return false;
        int high=0, upgrading=0;
        OrderableUnit best=null;
        double low=Double.MAX_VALUE;
        for (OrderableUnit m:mines) {
            if (m.r()==AiUnits.extractorT1()) continue;
            if (m.r()!=AiUnits.extractorT2()) {high++;continue;}
            if (!idle(m)) {upgrading++;continue;}
            if (m.currentHealth<.94*m.maxHealth || MechPlaybook.dangerous(seen,point(m),260)) continue;
            double cost=distance(point(m),p.home);
            if (cost<low) {best=m;low=cost;}
        }
        if (best==null || high+upgrading>=Math.max(1,(mines.size()+1)/2) || upgrading>=2) return false;
        if (!p.islands && (p.front==0 && p.jetCount<2
                || p.front<2 && p.groundCount>p.front+1 || p.lostCount()>0 && power<3)) return false;
        if (c.credits()>=4000 && base.upgrade(c,List.of(best),AiUnits.extractorT2(),AiUnits.extractorT3())) {
            savingUntil=0;
            nextInvestment=now+440;
            return true;
        }
        if (now>=nextInvestment && c.credits()>=1250 && c.credits()<4000) {
            savingUntil=now+1000;
            nextInvestment=now+1800;
        }
        return now<savingUntil && c.credits()<4000;
    }
    private final UnitType light = AiUnits.resolve(AiUnits.LIGHT_GUNSHIP);
    private final UnitType ship = AiUnits.resolve("missileAirship");

    TideIndustry(TidePlan p, CrimsonEconomy base) {
        this.p=p;
        this.base=base;
        fleet=new TideFleet(p);
    }

    void update(AiContext c, List<OrderableUnit> own, List<BaseUnit> seen, List<OrderableUnit> workers,
                List<OrderableUnit> available, List<OrderableUnit> plants, List<OrderableUnit> mines,
                List<OrderableUnit> hubs) {
        int t=c.tick();
        double cash=c.credits();
        boolean alert=p.baseThreat();
        boolean island=p.islands;
        boolean rich=p.rich;
        boolean airStart=rich || island;
        boolean armorStart=p.style.equals("armor") && !island;
        boolean airFocus=p.style.equals("squadron") || island;
        List<OrderableUnit> hangars=own.stream().filter(u->u.r()==AiUnits.airFactory()).toList();
        boolean hasAir=hangars.stream().anyMatch(u->u.getUpgradeLevel()>=2);
        boolean advanced=plants.stream().anyMatch(u->u.r()==AiUnits.mechFactoryT2() && ready(u));
        boolean towerRush=seen.stream().anyMatch(e -> worker(e) && distance(point(e),p.home)<470);
        int builders=AiUnits.count(own,AiUnits.builder());
        int screen=AiUnits.count(own,AiUnits.mechMissile());
        int net=p.jetCount+p.front;
        int needed=Math.min(7,2 + Math.min(2,mines.size()) + net/4);
        if (p.third && t>5100 && cash>2200 && available.size()<2) {
            int demand=(int)own.stream().filter(u->u.r().isBuildingUnit() && !ready(u)).count();
            needed=Math.max(needed,2+mines.size()/2+demand*2+hangars.size()/2+plants.size()/2);
        }
        if (t >= nextStatus) {
            nextStatus=t+1800;
            System.out.printf("TIDE team=%d tick=%d cash=%.0f mines=%d builders=%d front=%d jets=%d interceptors=%d towers=%d seenAir=%d lost=%d%n",
                    c.team().teamId,t,cash,mines.size(),builders,p.front,p.jetCount,p.interceptors,p.towerCount,p.airCount,p.lostCount());
        }
        boolean airDanger=p.raid() || p.recentAirLoss>=2 && p.observedAir()>=2;
        if (p.third && !p.maritime) {
            if (!island && t<3200 && builders<3 && t>=nextWorker && make(c,hubs,AiUnits.builder())) {
                nextWorker=t+280;
                return;
            }
            if (!alert && hangars.isEmpty() && !building(workers,AiUnits.airFactory())
                    && (!p.mines.isEmpty() || t>=1100 || p.remoteFields)
                    && site(c,available,seen,AiUnits.airFactory())) return;
            if (!hasAir && !hangars.isEmpty() && t<3600 && !island) {
                if (patrols<2 && (patrols==0 || scouts>=1 || p.airCount>=1)
                        && make(c,hangars,p.fighter)) {patrols++;return;}
                if (scouts<2 && p.groundedAA()==0 && make(c,hangars,light)) {scouts++;return;}
            }
            if (!alert && cash>=1200 && improve(c,mines,seen,false)) return;
            if (!alert && t<3100 && !island && !hangars.isEmpty() && !towerRush) {
                if (t>=nextRepair && !available.isEmpty()) {
                    nextRepair=t+75;
                    base.assist(c,available,own,seen);
                }
                return;
            }
            if (!alert && t>5200 && cash>=4000 && (net>0 || p.interceptors>=2) && improve(c,mines,seen,true)) return;
            if (hasAir && p.interceptors<Math.min(16,2+p.airPeak()) && (p.aircraft() || p.jetCount>0)
                    && make(c,hangars,AiUnits.heavyInterceptor())) return;
            if (airDanger && t>=nextDefense && !available.isEmpty() && cash>=1350) {
                nextDefense=t+240;
                if (base.defend(c,own,workers,available,seen,p.home,true)) return;
            }
        }
        // A defensive opponent can pivot from towers to a large wave. Keep production available.
        if (p.emergencyAir() && p.interceptors<Math.min(24,2+p.observedAir())) {
            int capacity=Math.min(6,1+p.observedAir()/3);
            if (hasAir && make(c,hangars,AiUnits.heavyInterceptor())) return;
            if (cash>=1800 && upgradeHangar(c,hangars)) return;
            if (hangars.size()<capacity && !building(workers,AiUnits.airFactory())
                    && site(c,available,seen,AiUnits.airFactory())) return;
            if (!hasAir && make(c,hangars,p.fighter)) return;
            if (screen<3 && make(c,plants,AiUnits.mechMissile())) return;
        }
        if (island && airDanger && hasAir && p.interceptors<Math.min(14,2+p.observedAir())
                && (p.interceptors<2 || p.recentAirLoss>=2) && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (island && !alert && t>=4950 && t<17200 && p.jetCount+p.interceptors>=1
                && p.incomeCount>=2 && p.incomeCount<p.pools.size() && p.strikeCount<=p.interceptors) {
            int goal=p.maritime ? 2 : 1;
            int count=AiUnits.count(own,AiUnits.combatEngineer());
            if (count<goal) {
                for (OrderableUnit w:own) {
                    if (w.r()!=AiUnits.landFactory() || !idle(w)) continue;
                    if (w.getUpgradeLevel()==1 && c.orders().tryUpgrade(w,null)) return;
                    if (w.getUpgradeLevel()>=2) {
                        if (make(c,List.of(w),AiUnits.combatEngineer())) return;
                        if (cash<3500 && !p.raid() && t%2200<1850) return;
                    }
                }
            }
        }
        if (invest(c,mines,seen,net)) return;
        if (!island && hasAir && p.aircraft() && p.interceptors<Math.min(4,p.airPeak()+1)
                && (p.jetCount>0 || p.interceptors==0 && p.raid())
                && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (fleet.update(c,own,workers,available,seen)) return;
        if (buildUp(c,own,workers,available,seen,mines,plants,hangars)) return;
        // A one-mine island cannot finance a prolonged contest without a second shore.
        if (island && p.incomeCount>=1 && p.incomeCount<4
                && !alert && t>4900 && p.pools.size()>1
                && AiUnits.count(own,AiUnits.combatEngineer())==0 && (p.jetCount>0 || t>7500)) {
            List<OrderableUnit> crew=available.stream().filter(w->!fleet.assigned(w)).toList();
            if (shoreEconomy(c,own,crew,workers,seen,2)) return;
            if (cash<3500 && !p.raid() && t%2500<1950
                    && own.stream().anyMatch(u->u.r()==AiUnits.landFactory() && idle(u))) return;
        }
        if (island && !alert && !p.raid() && p.incomeCount>=3 && p.jetCount>=1
                && t>6700 && t<32000 && cash>0 && p.interceptors+p.jetCount>=2
                && mines.stream().filter(m->m.r()==AiUnits.extractorT2() && idle(m)
                        && !MechPlaybook.dangerous(seen,point(m),100)).count()>=Math.max(1,mines.size()/2)) {
            if (cash>=4000 && improve(c,mines,seen,true)) return;
            if (cash<4000 && t%2400<1300) return;
        }
        List<OrderableUnit> free=available.stream().filter(w->!fleet.assigned(w)).toList();
        if (p.maritime || island && incomeBoom(mines, t)) {
            coastal(c,own,seen,workers,free,mines,hubs,hangars);
            return;
        }
        if (p.remoteFields && builders<3 && t>=nextWorker && cash>=1250 && t<2000
                && make(c,hubs,AiUnits.builder())) {
            nextWorker=t+280;
            return;
        }
        if (t>=nextWorker && builders<needed && (builders<2 || !alert && (rich || t>4000)
                && cash>=(builders<3 ? 900 : 1750))) {
            if (make(c,hubs,AiUnits.builder()) || hubs.isEmpty() && (make(c,plants,AiUnits.builder())
                    || make(c,own.stream().filter(u->u.r()==AiUnits.landFactory()).toList(),AiUnits.builder()))) {
                nextWorker=t+280;
                return;
            }
        }
        if (t>=nextRepair && !free.isEmpty()) {
            nextRepair=t+75;
            if (base.assist(c,free,own,seen)) return;
        }
        if (t>=8500 && cash>11900 && net>=3 && breakthrough(c,own,workers,free,seen)) return;
        if (t>850 && t>=nextSite && !free.isEmpty() && cash>=500 && outpost(c,own,free,workers,seen,mines)) return;
        if ((alert || towerRush) && base.defend(c,own,workers,free,seen,p.home,false)) return;

        // Protect the first airfield. The second worker can build it while the first takes the mine.
        if (airStart && !armorStart && hangars.isEmpty() && (!p.mines.isEmpty() || t>=1450 || p.remoteFields)
                && !building(workers,AiUnits.airFactory()) && !free.isEmpty() && site(c,free,seen,AiUnits.airFactory())) return;
        if (!alert && rich && t<2900 && !mines.isEmpty() && cash>=1750
                && base.upgrade(c,mines,AiUnits.extractorT1(),AiUnits.extractorT2())) return;
        if (!island && plants.isEmpty() && (!airStart || armorStart || !hangars.isEmpty() || t>=1950)
                && (!p.mines.isEmpty() || t>=1450) && !building(workers,AiUnits.mechFactory())
                && site(c,free,seen,AiUnits.mechFactory())) return;
        if (t>=nextDefense && (p.raid() || p.airCount>=2) && cash>650) {
            nextDefense=t+95;
            for (BaseUnit e : seen) {
                if (!airborne(e) || !hitsGround(e)) continue;
                if (distance(point(e),p.home)<490 && base.defend(c,own,workers,free,seen,p.home,true)) return;
                for (OrderableUnit m : mines) if (distance(point(e),point(m))<400
                        && base.defend(c,own,workers,free,seen,point(m),true)) return;
            }
        }
        // Fast scouts and a combat air patrol. Stop buying fragile scouts after an actual interception.
        int scoutsWanted=armorStart ? 0 : p.style.equals("escort") ? 2 : 4;
        int patrolWanted=p.style.equals("escort") || island ? 2 : 1;
        if (rich && !p.shortList) {
            scoutsWanted=0;
            patrolWanted=1;
        }
        if (!hangars.isEmpty() && !hasAir && !alert && t<5100) {
            if (p.remoteFields && patrols==0 && make(c,hangars,p.fighter)) {
                patrols++;return;
            }
            if (!p.shortList && patrols<1 && make(c,hangars,p.fighter)) {patrols++;return;}
            if (patrols<patrolWanted && (scouts>=2 || p.aircraft() || p.style.equals("escort"))
                    && make(c,hangars,p.fighter)) {patrols++;return;}
            if (scouts<scoutsWanted && p.groundedAA()==0 && !p.aircraft() && make(c,hangars,light)) {
                scouts++;return;
            }
        }
        if (!advanced && (alert || !rich && t<5000) && !island
                && AiUnits.count(own,AiUnits.mechGun())<(alert?4:1) && make(c,plants,AiUnits.mechGun())) return;
        if (p.raid() && p.jetCount+screen+p.interceptors<Math.min(!island && !alert ? 1 : 3,p.airPeak())
                && !advanced && make(c,plants,AiUnits.mechMissile())) return;

        boolean airTech=airStart || p.aircraft() || p.front>=1;
        if (airTech && !hasAir && upgradeHangar(c,hangars)) return;
        if (!p.shortList && hasAir && p.aircraft() && p.interceptors<2 && t<9800
                && make(c,hangars,AiUnits.heavyInterceptor())) return;
        boolean needGround=!island && !alert && t>7700 && p.front==0 && !airFocus;
        if (hasAir && p.jetCount==0 && (rich || island || p.raid()) && (!needGround || p.strikeCount>=3)
                && make(c,hangars,p.jet)) return;
        if (p.raid() && p.airPeak()>=2 && p.interceptors<Math.min(4,1+p.airPeak()/2)
                && p.jetCount<Math.max(3,p.strikeCount) && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (cash>=1650 && !mines.isEmpty() && (!alert || net>1)
                && (rich || net>0 || p.crisis) && improve(c,mines,seen,false)) return;
        if (island && p.jetCount>=1 && !alert && p.incomeCount>=2 && t>5100
                && p.pools.size()>p.incomeCount+1) {
            if (shoreEconomy(c,own,free,workers,seen,Math.max(2,net))) return;
            if (AiUnits.count(own,AiUnits.combatEngineer())==0 && cash<3500 && !p.raid()
                    && own.stream().anyMatch(u->u.r()==AiUnits.landFactory() && idle(u)
                        && u.getUpgradeLevel()>=2)) return;
        }
        if (island && p.jetCount>=2 && !alert) {
            if (shoreEconomy(c,own,free,workers,seen,net)) return;
            if (AiUnits.count(own,AiUnits.combatEngineer())==0 && t>6100 && p.airCount<3 && cash<3600
                    && own.stream().anyMatch(u -> u.r()==AiUnits.landFactory() && ready(u))) return;
        }
        boolean jetWindow=hasAir && !alert && !needGround && p.jetCount < (island ? 3 : p.raid()?3:2)
                && (p.groundedAA()<2 || p.raid() || p.jetCount==0);
        if (jetWindow && make(c,hangars,p.jet)) return;
        if (!island && !advanced && (!airStart || armorStart || t>5700 || p.jetCount>0 || alert)
                && base.upgrade(c,plants,AiUnits.mechFactory(),AiUnits.mechFactoryT2())) return;

        if (!island && advanced && p.front==0) {
            UnitType first=(p.raid() && p.jetCount<2 || p.armor() || p.towerCount>=2) ? p.laser : AiUnits.mechMinigun();
            if (make(c,plants,first)) return;
        }

        // Never leave a one-mine economy stuck at T1/T2 just because the field army is gone.
        if (!alert && cash>=4050 && (net>=2 || p.crisis || island && net>0)
                && improve(c,mines,seen,true)) return;
        if (!island && hangars.isEmpty() && !building(workers,AiUnits.airFactory())
                && (p.aircraft() || advanced && (net>=1 || rich && cash>=3900))
                && site(c,free,seen,AiUnits.airFactory())) return;
        if (island && net>=3 && !alert && cash<4200 && p.airCount<3
                && mines.stream().anyMatch(m -> idle(m) && m.r()==AiUnits.extractorT2()
                    && !MechPlaybook.dangerous(seen,point(m),125))) return;

        int airLimit=island ? (cash>19500 ? 7 : 4) : airFocus ? 3 : 2;
        boolean queued=hangars.stream().noneMatch(CrimsonEconomy::idle);
        if (hasAir && hangars.size()<airLimit && (island && p.jetCount>=2 || net>=4 && (queued || cash>7000))
                && !building(workers,AiUnits.airFactory()) && cash>=2800 && site(c,free,seen,AiUnits.airFactory())) return;
        if (hasAir && (net>=2 || island) && cash>1900 && upgradeHangar(c,hangars)) return;
        if (t>6200 && !island && advanced && !alert && net>=3 && cash>4850 && t>=nextSupport) {
            if (base.upgrade(c,plants,AiUnits.mechFactory(),AiUnits.mechFactoryT2())) return;
            boolean busy=plants.stream().noneMatch(CrimsonEconomy::idle);
            if (plants.size()<Math.min(6,1+mines.size()) && !building(workers,AiUnits.mechFactory()) && (busy || cash>8000)) {
                PointF pos=mines.stream().map(MechPlaybook::point).filter(at -> !MechPlaybook.dangerous(seen,at,250)
                        && free.stream().anyMatch(w -> distance(at,point(w))<340))
                        .min(Comparator.comparingDouble(at -> distance(at,p.center))).orElse(p.home);
                if (base.place(c,free,seen,pos,AiUnits.mechFactory(),420) || site(c,free,seen,AiUnits.mechFactory())) {
                    nextSupport=t+330;return;
                }
            }
        }
        if (t>=nextSupport && !alert && net>=3 && cash>3500 && !building(workers,AiUnits.repairBay())
                && AiUnits.count(own,AiUnits.repairBay())==0 && p.army.stream().anyMatch(u->u.currentHealth<.8f*u.maxHealth)
                && site(c,free,seen,AiUnits.repairBay())) { nextSupport=t+330;return; }
        if ((island || mines.size()<2 || cash>=12000) && net>=2 && !alert && cash>=5200
                && t>=nextSupport && !building(workers,AiUnits.fabricatorT1())) {
            if (base.upgrade(c,own,AiUnits.fabricatorT1(),AiUnits.fabricatorT2())
                    || base.upgrade(c,own,AiUnits.fabricatorT2(),AiUnits.fabricatorT3())) return;
            if (own.stream().filter(u->u.r()==AiUnits.fabricatorT1() || u.r()==AiUnits.fabricatorT2()
                    || u.r()==AiUnits.fabricatorT3()).count()<10 && site(c,free,seen,AiUnits.fabricatorT1())) {
                nextSupport=t+410;
                return;
            }
        }

        int cap=island ? (cash>18000?32:21) : airFocus ? 10 : Math.max(2, Math.min(7, 2 + p.front));
        boolean screened=p.groundedAA()>=3 && !p.raid();
        int desiredAir=screened && !island ? 2 : cap;
        if (!island && advanced) {
            if (p.airPeak()>=4 && p.raid() && p.front>=1 && AiUnits.count(own,p.shield)==0
                    && make(c,plants,p.shield)) return;
            if (p.guns>=3 && (p.meleeCount>=4 || p.towerCount>=2) && AiUnits.count(own,AiUnits.mechFlame())==0
                    && cash>12300 && make(c,plants,AiUnits.mechFlame())) return;
            boolean range=p.lasers<p.guns && (p.armor() || p.raid() || p.siege() || p.guns>=2);
            if (make(c,plants,range ? p.laser : AiUnits.mechMinigun())) return;
        }
        if (hasAir && (!needGround || alert) && (island || p.front>0 || p.aircraft() || !advanced || airFocus)) {
            if (p.raid() && p.interceptors<Math.min(p.airPeak()+1,6) && p.jetCount>=2
                    && make(c,hangars,AiUnits.heavyInterceptor())) return;
            if (island && p.jetCount>=3 && !alert) {
                UnitType bomber=AiUnits.resolve("bomber");
                int gunships=AiUnits.count(own, ship);
                if (p.groundedAA()>=1 && AiUnits.count(own,bomber)<2 && make(c,hangars,bomber)) return;
                if (gunships<p.jetCount && gunships<10 && make(c,hangars,ship)) return;
                if (cash<4100 && p.airCount<3 && gunships<3) return;
            }
            boolean rebuildFront=!island && !airFocus && p.front==1 && p.jetCount>=2 && !p.raid() && p.armor();
            if (!rebuildFront && p.jetCount<desiredAir && (p.front>0 || island || p.jetCount<2 || airFocus)
                    && make(c,hangars,p.jet)) return;
            if ((island || p.front>=3) && AiUnits.count(own,ship)<Math.min(14,Math.max(island?10:3,p.front))
                    && make(c,hangars,ship)) return;
            UnitType bomber=AiUnits.resolve("bomber");
            if (island && p.jetCount>6 && AiUnits.count(own,bomber)<5)
                make(c,hangars,bomber);
        }
        if (cash>=3500 && p.jetCount+p.front>0 && !alert && nextDefense<=t) {
            for (OrderableUnit mine:mines) {
                if (distance(p.home,point(mine))<380) continue;
                if (base.defend(c,own,workers,free,seen,point(mine),p.raid())) {
                    nextDefense=t+240;return;
                }
            }
        }
    }

    private boolean scaled;
    private boolean incomeBoom(List<OrderableUnit> mines, int tick) {
        if (mines.size()>=8 && tick>15000) scaled=true;
        if (mines.size()<5) scaled=false;
        return scaled;
    }

    // Scale production after securing the local deposits or establishing multiple colonies.
    private void coastal(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen,
                         List<OrderableUnit> workers,List<OrderableUnit> free,List<OrderableUnit> mines,
                         List<OrderableUnit> hubs,List<OrderableUnit> hangars) {
        int t=c.tick(), income=mines.size();
        double cash=c.credits();
        int builders=AiUnits.count(own,AiUnits.builder());
        int engineers=AiUnits.count(own,AiUnits.combatEngineer());
        int heavy=AiUnits.count(own,AiUnits.heavyInterceptor());
        int blimps=AiUnits.count(own,ship);
        int strike=p.jetCount+blimps;
        int t2=(int)mines.stream().filter(m->m.r()!=AiUnits.extractorT1()).count();
        int t3=(int)mines.stream().filter(m->m.r()!=AiUnits.extractorT1() && m.r()!=AiUnits.extractorT2()).count();
        int pending=p.mines.size()-income;
        boolean tech=hangars.stream().anyMatch(u->ready(u) && u.getUpgradeLevel()>=2);
        boolean airBuild=building(workers,AiUnits.airFactory());
        boolean active=p.baseThreat() || p.raid() || p.navalPressure();
        boolean opening=income<Math.min(8,p.nearby) && t<5000;
        boolean wantAir=hangars.isEmpty() && !airBuild;
        List<OrderableUnit> land=own.stream().filter(u->u.r()==AiUnits.landFactory()).toList();
        int goal=Math.min(7,3+income/4);
        if (t>=nextWorker && builders<goal && (builders<3 || cash>1100 && income>=3)
                && (make(c,hubs,AiUnits.builder()) || hubs.isEmpty() && make(c,land,AiUnits.builder()))) {
            nextWorker=t+280;
            return;
        }
        if (wantAir && (income>=2 || active || t>2400) && site(c,free,seen,AiUnits.airFactory())) return;
        if (t>=nextDefense && (p.raid() || p.baseThreat()) && !free.isEmpty() && cash>=650) {
            nextDefense=t+160;
            PointF at=p.distress==null ? p.home : p.distress;
            if (base.defend(c,own,workers,free,seen,at,p.raid())) return;
        }
        if (!tech && (patrols==0 || p.raid() && p.interceptors<3)
                && make(c,hangars,p.fighter)) { patrols++; return; }
        if (opening && income<5 && !active) return;
        if (opening && cash<1100+pending*380 && !p.baseThreat()) return;
        if (!tech && (income>=5 || t>=3300) && upgradeHangar(c,hangars)) return;
        if (hangars.size()<2 && !airBuild && income>=5 && cash>=1500 && site(c,free,seen,AiUnits.airFactory())) return;
        if (income>=4 && cash>=1700 && (t2*2<income || t>8000 && income>=p.nearby)
                && (!active || heavy>0 || t2<3) && improve(c,mines,seen,false)) return;
        if (t>=nextRepair && !free.isEmpty()) {
            nextRepair=t+95;
            if (base.assist(c,free,own,seen)) return;
        }
        if (tech && heavy<2 && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (tech && p.jetCount==0 && make(c,hangars,p.jet)) return;
        boolean expand=income<p.pools.size();
        if (expand && income>=5 && land.isEmpty() && !building(workers,AiUnits.landFactory())
                && site(c,free,seen,AiUnits.landFactory())) return;
        if (expand && engineers<Math.min(6,2+income/5)) {
            for (OrderableUnit f:land) {
                if (!idle(f)) continue;
                if (f.getUpgradeLevel()==1 && c.orders().tryUpgrade(f,null)) return;
                if (f.getUpgradeLevel()>=2 && make(c,List.of(f),AiUnits.combatEngineer())) return;
            }
            if (land.size()<2 && !building(workers,AiUnits.landFactory()) && income>=10
                    && cash>=3000 && site(c,free,seen,AiUnits.landFactory())) return;
        }
        if (income>=5 && !tech && t<6600 && cash<2400) return;
        if (tech && heavy<2 && cash<1400 && !p.baseThreat()) return;
        if (cash>1700 && improve(c,mines,seen,false)) return;
        int desired=Math.min(14,2+income/3+t3/3+(cash>=12500?3:0));
        if (t3<3 && heavy<5 && cash<6000) desired=Math.min(desired,4);
        if (hangars.size()<desired && !airBuild && cash>=1800 && site(c,free,seen,AiUnits.airFactory())) return;
        if (cash>=1600 && upgradeHangar(c,hangars)) return;
        if (income>=6 && cash>=3800 && t3<Math.max(2,income/3) && improve(c,mines,seen,true)) return;
        if (p.third && tech && t>7100 && income>=5) {
            if (heavy>=3 && t3<income && cash>=4000 && improve(c,mines,seen,true)) return;
            int guard=Math.min(64,Math.max(6+income,6+(int)(1.6*p.observedAir())));
            if (heavy<guard && (strike>=2 || p.observedAir()>=3) && make(c,hangars,AiUnits.heavyInterceptor())) return;
            if (heavy>=5 && p.jetCount<Math.min(22,heavy/2) && make(c,hangars,p.jet)) return;
        }
        int escorts=Math.min(35,Math.max(3+strike/2,3+(int)(1.35*p.observedAir())));
        if (p.recentAirLoss==0 && !p.aircraft()) escorts=Math.min(escorts,5+strike/3);
        if (p.observedAir()>=4 && heavy<Math.min(32,5+p.observedAir())
                && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (tech && (heavy<3 || heavy<escorts && (p.aircraft() || strike>=3))
                && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (tech && strike<4 && make(c,hangars,p.jet)) return;
        boolean secure=heavy>=3 && strike>=4 && !p.baseThreat();
        if (secure && expand && engineers<2 && income>=6 && cash<3500 && !p.raid()
                && land.stream().anyMatch(f->idle(f) && f.getUpgradeLevel()>=2)) return;
        if (secure && cash<4100 && t3*3<2*income && !p.raid() && t2>t3
                && mines.stream().anyMatch(m->idle(m) && m.r()==AiUnits.extractorT2()
                        && !MechPlaybook.dangerous(seen,point(m),80))) return;
        if (cash>=4000 && improve(c,mines,seen,true)) return;
        if (cash>=12800 && t>7300 && breakthrough(c,own,workers,free,seen)) return;
        if (secure && !active && cash<3900 && blimps<p.jetCount/2 && blimps<14
                && hangars.stream().anyMatch(h->idle(h) && h.getUpgradeLevel()>=2)) return;
        if (tech && blimps<Math.min(25,2+p.jetCount) && make(c,hangars,ship)) return;
        if (tech && p.jetCount<32 && make(c,hangars,p.jet)) return;
        if (cash>=4600 && tech && heavy<Math.min(35,escorts+6) && make(c,hangars,AiUnits.heavyInterceptor())) return;
        if (cash>=5500 && AiUnits.count(own,UnitTypeEnum.heavyHoverTank)<18
                && make(c,land,UnitTypeEnum.heavyHoverTank)) return;
        if (!free.isEmpty() && cash>=6800 && t>=nextSupport && !building(workers,AiUnits.fabricatorT1())) {
            if (base.upgrade(c,own,AiUnits.fabricatorT1(),AiUnits.fabricatorT2())
                    || base.upgrade(c,own,AiUnits.fabricatorT2(),AiUnits.fabricatorT3())) return;
            if (AiUnits.count(own,AiUnits.fabricatorT3())+AiUnits.count(own,AiUnits.fabricatorT2())
                    +AiUnits.count(own,AiUnits.fabricatorT1())<10 && site(c,free,seen,AiUnits.fabricatorT1())) {
                nextSupport=t+440;
                return;
            }
        }
        if (cash>2300 && t>=nextSite && !free.isEmpty() && !p.baseThreat()) outpost(c,own,free,workers,seen,mines);
    }

    private boolean breakthrough(AiContext c,List<OrderableUnit> own,List<OrderableUnit> crew,
                                 List<OrderableUnit> free,List<BaseUnit> seen) {
        UnitType lab=UnitTypeEnum.experimentalLandFactory;
        List<OrderableUnit> labs=own.stream().filter(u->u.r()==lab).toList();
        int limit=c.credits()>55000 ? 5 : c.credits()>23500 ? 3 : 1;
        if (labs.size()<limit && !building(crew,lab) && site(c,free,seen,lab)) return true;
        UnitType fireBee=AiUnits.resolve("fireBee");
        UnitType hover=UnitTypeEnum.experimentalHoverTank;
        boolean needHover=p.islands || p.groundedAA()>=2 || p.raid();
        if (labs.isEmpty() || labs.stream().noneMatch(CrimsonEconomy::idle)) return false;
        if (needHover && AiUnits.count(own,hover)<9 && make(c,labs,hover)) return true;
        if (AiUnits.count(own,fireBee)<10 && make(c,labs,fireBee)) return true;
        return !p.islands && AiUnits.count(own,hover)<8 && make(c,labs,hover);
    }

    private boolean upgradeHangar(AiContext c, List<OrderableUnit> hangars) {
        for (OrderableUnit h:hangars) {
            if (idle(h) && h.getUpgradeLevel()==1 && c.orders().tryUpgrade(h,null)) {
                System.out.printf("TIDE_AIR_TECH team=%d tick=%d%n",c.team().teamId,c.tick());
                return true;
            }
        }
        return false;
    }

    private boolean improve(AiContext c, List<OrderableUnit> mines, List<BaseUnit> seen, boolean late) {
        for (OrderableUnit u:mines) {
            if (!idle(u) || MechPlaybook.dangerous(seen,point(u),80)) continue;
            UnitType dest=late ? (u.r()==AiUnits.extractorT2() ? AiUnits.extractorT3()
                    : u.r()==AiUnits.extractorT3() && c.credits()>9500 && distance(point(u),p.home)<550 ?
                    AiUnits.extractorT3Overclocked() : null) : (u.r()==AiUnits.extractorT1() ? AiUnits.extractorT2() : null);
            if (dest!=null && base.upgrade(c,List.of(u),u.r(),dest)) return true;
        }
        return false;
    }

    private boolean site(AiContext c, List<OrderableUnit> free, List<BaseUnit> seen, UnitType type) {
        if (free.isEmpty() || type==null || c.credits()<type.c()) return false;
        if (base.place(c,free,seen,p.home,type,560)) return true;
        if (c.tick()<1900) return false;
        for (OrderableUnit w:free) {
            if (!MechPlaybook.dangerous(seen,point(w),220)
                    && base.place(c,List.of(w),seen,point(w),type,250)) return true;
        }
        return false;
    }

    private boolean shoreEconomy(AiContext c, List<OrderableUnit> own, List<OrderableUnit> free,
                                 List<OrderableUnit> crew, List<BaseUnit> seen, int power) {
        if (power<2 || c.credits()<1600 || p.pools.size()<=p.incomeCount) return false;
        List<OrderableUnit> factories=own.stream().filter(u -> u.r()==AiUnits.landFactory()).toList();
        if (factories.isEmpty() && !building(crew,AiUnits.landFactory()) && site(c,free,seen,AiUnits.landFactory())) return true;
        if (factories.size()==1 && power>=6 && c.credits()>7200 && !building(crew,AiUnits.landFactory())
                && site(c,free,seen,AiUnits.landFactory())) return true;
        for (OrderableUnit factory:factories) {
            if (!idle(factory)) continue;
            if (factory.getUpgradeLevel()==1 && c.orders().tryUpgrade(factory,null)) return true;
            int needs=Math.min(5,Math.min(2+p.incomeCount/6, Math.max(1,p.pools.size()-p.incomeCount)));
            if (factory.getUpgradeLevel()>=2 && AiUnits.count(own,AiUnits.combatEngineer())<needs
                    && make(c,List.of(factory),AiUnits.combatEngineer())) return true;
            if (power>4 && c.credits()>4600 && AiUnits.count(own,com.corrodinggames.rts.game.units.UnitTypeEnum.heavyHoverTank)<17
                    && make(c,List.of(factory),com.corrodinggames.rts.game.units.UnitTypeEnum.heavyHoverTank)) return true;
        }
        return false;
    }

    /** Place a tower toward an actual contest while the worker still has vision and a safe tile. */
    private boolean outpost(AiContext c, List<OrderableUnit> own, List<OrderableUnit> free,
                            List<OrderableUnit> crew, List<BaseUnit> seen, List<OrderableUnit> mines) {
        nextSite=c.tick()+90;
        List<OrderableUnit> local=free.stream().filter(w -> distance(point(w),p.home)>320).toList();
        if (local.isEmpty()) return false;
        for (OrderableUnit w:local) {
            PointF here=point(w);
            BaseUnit threat=seen.stream().filter(e->!airborne(e) && (worker(e) || e.r().p() || e.r().isBuildingUnit())
                    && distance(here,point(e))<=310).min(Comparator.comparingDouble(e->distance(here,point(e)))).orElse(null);
            boolean localAir=seen.stream().anyMatch(e->airborne(e) && hitsGround(e) && distance(point(e),here)<450);
            boolean av=localAir && threat==null;
            UnitType type=av ? AiUnits.antiAirTurret() : AiUnits.turretT1();
            if (type==null || building(crew,type)) continue;
            boolean neutral=threat==null && !localAir;
            if (neutral && (c.credits()<1500 || !p.rich && p.front==0 || c.tick()>10400
                    || mines.stream().noneMatch(m->distance(here,point(m))<150))) continue;
            PointF toward=threat==null ? new PointF(p.center.x*2-p.home.x,p.center.y*2-p.home.y) : point(threat);
            if (own.stream().anyMatch(u -> u.r().isBuildingUnit() && u.canAttack() && distance(point(u),here)<218
                    && (av ? hitsAir(u) : hitsGround(u)))) continue;
            double dir=Math.atan2(toward.y-here.y,toward.x-here.x);
            for (int i=0;i<16;i++) {
                double a=dir + (i%2==0 ? 1 : -1)*((i+1)/2)*.40;
                float radius=neutral ? 84 : Math.max(58,Math.min(134,distance(here,toward)-100));
                float x=here.x+radius*(float)Math.cos(a), y=here.y+radius*(float)Math.sin(a);
                PointF tile=MechFactoryAssignment.constructionPoint(type,x,y);
                if (!p.route.visible(c,tile) || !c.canReach(w,tile.x,tile.y)
                        || !neutral && threat!=null && distance(tile,toward)>163
                        || p.pools.stream().anyMatch(q -> distance(q,tile)<44)
                        || MechPlaybook.dangerous(seen,tile,-10)) continue;
                if (c.orders().tryBuildBuilding(type,tile.x,tile.y,w)) {
                    nextSite=c.tick()+230;
                    System.out.printf("TIDE_SITE team=%d tick=%d x=%.0f y=%.0f contest=%s%n",
                            c.team().teamId,c.tick(),tile.x,tile.y,!neutral);
                    return true;
                }
            }
        }
        return false;
    }
}
