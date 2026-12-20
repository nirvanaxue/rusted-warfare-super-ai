package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.make;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.building;

/** Per-side economy and staging state. No world-unit scans. */
final class Town {
    final TidePlan p;
    final boolean grid,wall,press,hold,careful,civic,ward;
    final ReserveBudget budget;
    final GuardShift response;
    final Balance balance;
    final ContactOrder contact;
    final WingSupply wing;
    final Strike sortie;
    final Perimeter perimeter;
    final MaritimeCleanup cleanup;
    final LockTrail trail;
    final ArcStep duel;
    final Maneuver maneuver;
    final Workshop workshop;
    final OrePriority oreFirst;
    final Channel channel;
    final Coast coast;
    final Sortie sortiePlan;
    final Exchange exchange;
    final AirGuard airGuard;
    final FieldReserve field;
    final Endgame endgame;
    final Tempo tempo;
    final boolean staged;
    boolean mature;
    int surplusSince=-1;
    final ProductionCycle cycle;
    final FleetReserve airGroup;
    final TownGrid plots;
    final GuardPosts guard;
    final Foundry industry;
    final Muster reserve;
    final boolean permit;
    final Set<String> modes;
    final PointF home,enemy;
    final float fx,fy,span;
    final UnitType fab=AiUnits.fabricatorT1(), fab2=AiUnits.fabricatorT2(),fab3=AiUnits.fabricatorT3();
    final UnitType aa=AiUnits.antiAirTurret(), aa2=AiUnits.antiAirTurretT2(), aa3=AiUnits.resolve("c_antiAirTurretT3");
    final UnitType gun=AiUnits.turretT1(), gun2=AiUnits.turretT2Gun(), gun3=AiUnits.turretT3Gun();
    final UnitType shock=AiUnits.turretT1Lightning(),shock2=AiUnits.turretT2Lightning();
    final UnitType repair=AiUnits.repairBay(),screen=AiUnits.laserDefence(),missile=AiUnits.resolve("missileAirship");
    final UnitType hangar=AiUnits.airFactory(),land=AiUnits.landFactory(),mech=AiUnits.mechFactory();
    final UnitType lab=UnitTypeEnum.experimentalLandFactory;
    final UnitType fighter=AiUnits.heavyInterceptor(), heavy=AiUnits.heavyTank(), strike=AiUnits.gunShip();
    final List<OrderableUnit> sites=new ArrayList<>();
    final List<OrderableUnit> posts=new ArrayList<>();
    int now,aaCount,gunCount,pads,shields,fabs,topFabs,airfields,barracks,army,airCover,attack,airStrike,
        towers,workers,airIdle,landIdle,crowded,forward,airUpgrade,gunUpgrade,armor,artisans;
    int lastRaid=-9000,lastPush=-9000,pressure,flyers,lastSky=-9000;
    float sx,sy;
    int warning=-9000;
    int bank;
    Town(TidePlan p){
        this.p=p;
        modes=new HashSet<>(Arrays.asList(p.sea.config.split("\\+")));
        press=has("seaStudentPress");hold=has("seaStudentHold");
        careful=has("seaPrudent");
        ward=has("seaWard");
        staged=has("seaStaged");
        mature=!staged;
        civic=has("seaCivic") || has("seaDistrict") || ward;
        grid=has("seaGrid") || hold || press || civic;
        wall=has("seaWall") || hold || civic;
        permit=has("seaCheck") || hold || press || civic;
        home=p.home;
        enemy=p.sea.rival!=null?p.sea.rival:p.center;
        span=Math.max(1,distance(home,enemy));
        fx=(enemy.x-home.x)/span;fy=(enemy.y-home.y)/span;
        plots=new TownGrid(this);
        guard=new GuardPosts(this);
        industry=new Foundry(this);
        reserve=new Muster(this);
        budget=new ReserveBudget(this);
        response=new GuardShift(this);
        balance=new Balance(this);
        contact=new ContactOrder(this);
        wing=new WingSupply(this);
        sortie=new Strike(this);
        perimeter=new Perimeter(this);
        cleanup=new MaritimeCleanup(this);
        trail=new LockTrail(this);
        duel=new ArcStep(this);
        maneuver=new Maneuver(this);
        workshop=new Workshop(this);
        oreFirst=new OrePriority(this);
        channel=new Channel(this);
        coast=new Coast(this);
        sortiePlan=new Sortie(this);
        exchange=new Exchange(this);
        airGuard=new AirGuard(this);
        field=new FieldReserve(this);
        endgame=new Endgame(this);
        tempo=new Tempo(this);
        cycle=new ProductionCycle(this);
        airGroup=new FleetReserve(this);
    }
    boolean has(String tag){return modes.contains(tag);}
    // The full strategic reserve is costly. Leave ordinary low-income battles under local control.
    boolean campaign(){
        if(has("seaResolve") && now<72000)return false;
        if(has("seaResolve") && !p.islands && p.sea.seaRatio<.11f && now<97000 &&
                topFabs<15 && airStrike<60)return false;
        if(!has("seaFlex"))return true;
        return airfields>=5 && (topFabs>=9 || cycle.income>=325 && fabs>=8) ||
               airStrike>=43 || now>=88800 && airfields>=3 && (fabs>=6 || cycle.income>=175);
    }
    float front(float x,float y){return (x-home.x)*fx+(y-home.y)*fy;}
    float flank(float x,float y){return (y-home.y)*fx-(x-home.x)*fy;}
    boolean generator(UnitType r){return r==fab || r==fab2 || r==fab3;}
    boolean groundPlant(UnitType r){return r==land || r==mech || r==AiUnits.mechFactoryT2();}
    boolean post(UnitType r){return r==aa || r==aa2 || r==aa3 || r==gun || r==gun2 || r==gun3 ||
            r==shock || r==shock2 || r==screen || r==repair;}
    boolean factory(UnitType r){return r==hangar || groundPlant(r) || r==lab;}
    void frame(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        now=c.tick(); bank=(int)c.credits();
        if(!p.sea.track)return;
        Dispatch record=Dispatch.LOCAL.get();
        if(record!=null)record.city=this;
        plots.begin(now,own);
        aaCount=gunCount=pads=shields=fabs=topFabs=airfields=barracks=airIdle=landIdle=0;
        army=airCover=attack=airStrike=towers=workers=forward=airUpgrade=gunUpgrade=armor=artisans=0;
        sites.clear();posts.clear();
        for(var u:own){
            UnitType r=u.r();
            if(!r.isBuildingUnit()){
                if(!ready(u))continue;
                if(r==AiUnits.builder() || r==AiUnits.combatEngineer()){workers++;continue;}
                if(!u.canAttack() || !u.canExecuteMovementCommands())continue;
                army++;
                if(airborne(u) && !hitsGround(u))airCover++;
                if(r==heavy || r==AiUnits.mechMinigun())armor++;
                if(hitsGround(u) && u.getMovementType()!=UnitMovementType.WATER){attack++;if(airborne(u))airStrike++;}
                continue;
            }
            sites.add(u);
            float d=distance(home,point(u)),depth=front(u.posX,u.posY);
            if(generator(r)){
                if(ready(u)){fabs++;if(r==fab3)topFabs++;if(depth>400 || d>1100)forward++;}
                continue;
            }
            if(r==hangar){airfields++;if(idle(u))airIdle++;continue;}
            if(groundPlant(r)){barracks++;if(idle(u))landIdle++;continue;}
            if(r==lab){artisans++;continue;}
            if(d>840 || !post(r))continue;
            posts.add(u);
            if(!ready(u))continue;
            if(r==aa || r==aa2 || r==aa3){aaCount++;if(r!=aa)airUpgrade++;}
            else if(r==repair)pads++;
            else if(r==screen)shields++;
            else {gunCount++;if(r!=gun && r!=shock)gunUpgrade++;}
        }
        towers=aaCount+gunCount;
        int ground=0,air=0;
        double near=Double.POSITIVE_INFINITY;
        for(var v:seen){
            if(v.r().isBuildingUnit() || !v.canAttack() || !ready(v))continue;
            if(airborne(v)){if(hitsGround(v))air++;}
            else if(v.getMovementType()!=UnitMovementType.WATER && hitsGround(v))ground++;
            float d=distance(point(v),home);
            if(d<1250 && hitsGround(v) && d<near){
                near=d;sx=v.posX;sy=v.posY;warning=now;
            }
        }
        if(now-lastPush>2400)pressure=0;
        if(now-lastRaid>2400)flyers=0;
        if(ground>0){lastPush=now;pressure=Math.max(ground,pressure);}
        if(air>0){lastRaid=now;flyers=Math.max(air,flyers);}
        if(p.observedAir()>0)lastSky=now;
        response.observe(seen);
        balance.observe(own,seen);
        if(!mature){
            if(bank<10500 || attack<9 || p.baseThreat())surplusSince=-1;
            else if(surplusSince<0)surplusSince=now;
            boolean funded=surplusSince>0 && now-surplusSince>=1800;
            boolean imminent=response.localAir>=7 || response.localGround>=8;
            if(now>=57600 || now>=43200 && (attack>=11 || fabs>=5 || imminent) ||
                    now>=31500 && funded || now>=25200 && imminent && towers<=1 && bank>=4700){
                mature=true;
                System.out.println("TOWN_ACTIVE "+p.fieldTeam+" "+now+" "+bank+" "+attack+" "+towers);
            }
        }
        cycle.record();
        wing.observe(own,seen);
        perimeter.observe(own,seen);
        airGuard.see(own,seen);
        field.observe(own,seen);
        channel.observe(c,seen);
        coast.observe(own,seen);
        sortiePlan.observe(own,seen);
        exchange.update(seen);
        workshop.sample(own,seen);
        endgame.update(c,seen);
        cleanup.watch(c,own,seen);
        tempo.observe(own);
        if(now%900==25)measure(c);
    }
    private void measure(AiContext c){
        int paired=0,total=0,inside=0;
        for(var u:sites)if(ready(u) && (u.r()==hangar || u.r()==land)){
            total++;if(distance(point(u),home)<780)inside++;
            for(var b:sites)if(u!=b && b.r()==u.r() && ready(b) &&
                    (Math.abs(u.posX-b.posX)<3 || Math.abs(u.posY-b.posY)<3) && distance(point(u),point(b))<=165) {
                paired++;break;
            }
        }
        System.out.println("TOWN_STATE "+p.fieldTeam+" "+now+" "+p.incomeCount+" "+workers+" "+fabs+" "+topFabs+
            " "+forward+" "+airfields+" "+barracks+" "+airIdle+" "+landIdle+" "+aaCount+" "+gunCount+" "+pads+
            " "+shields+" "+airUpgrade+" "+gunUpgrade+" "+army+" "+airCover+" "+attack+" "+airStrike+" "+armor+
            " "+bank+" "+total+" "+paired+" "+inside+" "+pressure+" "+flyers);
    }
    boolean decide(AiContext c,CrimsonEconomy economy,List<OrderableUnit> own,List<OrderableUnit> crew,
                   List<OrderableUnit> free,List<OrderableUnit> hubs,List<BaseUnit> seen){
        if(!p.sea.track || now<2100)return false;
        if(coast.buy(c,own,crew,free,seen))return true;
        if(airGuard.buy(c,crew,free,seen,economy))return true;
        if(sortiePlan.buy(c,economy,crew,free,seen))return true;
        if(oreFirst.spend(c,seen))return true;
        if(workshop.buy(c,economy,crew,free,seen))return true;
        if(field.buy(c,economy,crew,free,seen))return true;
        if(endgame.buy(c,economy,own,crew,free,seen))return true;
        if(tempo.buy(c,crew,free,economy,seen))return true;
        if(balance.buy(c,own,crew,free,seen,economy))return true;
        if(!mature)return false;
        if(perimeter.order(c,crew,free,hubs,seen,economy))return true;
        if(cleanup.build(c))return true;
        if(wing.buy(c,crew,free,seen,economy))return true;
        if(hold && industry.prepare(c,own,crew,free,seen))return true;
        if(response.shift(c,economy,own,crew,free,hubs,seen))return true;
        if(ward && response.forward(c,own,crew,free,seen,economy))return true;
        if(response.delayed && !response.main())return false;
        if(budget.update(c,economy,own,crew,free,hubs,seen))return true;
        if(balance.protect() || tempo.pause)return false;
        if(wall && guard.update(c,own,crew,free,hubs,seen,economy))return true;
        if(cycle.step(c,economy,own,crew,free,hubs,seen))return true;
        if(industry.update(c,economy,own,crew,free,hubs,seen))return true;
        return false;
    }
    boolean checked(){
        if(!permit || !mature)return false;
        if(ward)return now>21700 || response.critical();
        if(response.delayed)return response.main() || response.critical();
        return civic?now>=11500:!careful || now>=6800;
    }
}
