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

/** Select production from the routes and threats on this board. The economic
 * and combat callbacks share only friendly state and the latest visible contacts. */
final class Sortie {
    static final ThreadLocal<Sortie> ACTIVE=new ThreadLocal<>();
    private final Town z;
    private final UnitType gatling=AiUnits.mechMinigun(), flame=AiUnits.mechFlame();
    private final UnitType t2=AiUnits.mechFactoryT2();
    final boolean enabled, spear, massed;
    private boolean inland,road,water,defending,coverNeeded,raiding;
    private int lastCounter=-100000,lastWorker=-100000,lastAirPlant=-100000;
    private int lastFleet=-100000,lastAir=-100000,lastContact=-100000;
    private int guns,lasers,flames,gunships,heavy,jets,plants,advanced,counter,sky;
    private int tracked,shields,armorAfter,vehicles,foot,landCost,airCost;
    private int saturated=-1,groundFull=-1,buildAfter;
    private int saveUntil,release,price,orderAfter,postpone,airAfter,groundAfter;
    private List<BaseUnit> visible=List.of();
    private int beamCount,net,wall,check,lastBeams=-100000;
    private final Map<String,Integer> logAt=new HashMap<>();
    Sortie(Town z){
        this.z=z;
        enabled=z.has("seaRoster");spear=z.has("seaSpear");massed=z.has("seaMassed");
    }
    private void event(String name,int n){
        if(z.now<logAt.getOrDefault(name,0))return;
        logAt.put(name,z.now+300);
        System.out.println("B_SORTIE "+z.p.fieldTeam+" "+z.now+" "+name+" "+n);
    }
    void observe(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!enabled)return;
        visible=seen;
        inland=!z.p.islands && z.p.sea.seaRatio<.12f;
        road=!z.p.islands && (inland || z.p.sea.remote*2<=z.p.pools.size());
        water=z.p.sea.seaRatio>.08f && (z.p.islands || z.p.sea.remote>0 || z.p.sea.coastal>1);
        guns=lasers=flames=gunships=heavy=jets=plants=advanced=0;
        tracked=shields=vehicles=foot=landCost=airCost=0;
        for(var u:own){
            var r=u.r();
            if(r==z.land)vehicles++;
            if(r==z.heavy)tracked++;
            if(r==AiUnits.mechMissile() || r==z.p.shield)shields++;
            if(Clash.mobile(u)){
                if(airborne(u))airCost+=r.c();
                else if(u.getMovementType()!=UnitMovementType.WATER){foot++;landCost+=r.c();}
            }
            if(r==z.mech || r==t2){plants++;if(r==t2 && ready(u))advanced++;}
            if(r==gatling)guns++;
            if(r==z.p.laser)lasers++;
            if(r==flame)flames++;
            if(r==z.strike)gunships++;
            if(r==z.fighter)heavy++;
            if(r==z.p.jet)jets++;
            if((r==z.hangar || r==t2) && u instanceof FactoryQueueInterface queue && !queue.dy()){
                if(r==z.hangar){
                    jets+=queue.h(z.p.jet);heavy+=queue.h(z.fighter);gunships+=queue.h(z.strike);
                }else{
                    guns+=queue.h(gatling);lasers+=queue.h(z.p.laser);flames+=queue.h(flame);
                }
            }
        }
        int observed=0,air=0,beams=0;
        for(var v:seen){
            var r=v.r();
            if(r==z.screen && ready(v))beams++;
            if(r==z.hangar)lastAirPlant=z.now;
            if(r==AiUnits.seaFactory())lastFleet=z.now;
            if(r.isBuildingUnit())continue;
            if(worker(v))lastWorker=z.now;
            if(r==gatling || v.shield>0 && !airborne(v)){observed++;lastCounter=z.now;}
            if(!v.canAttack())continue;
            if(airborne(v)){lastAir=z.now;air++;}
            else if(v.getMovementType()==UnitMovementType.WATER)lastFleet=z.now;
            else if(hitsGround(v))lastContact=z.now;
        }
        counter=z.now-lastCounter>2200?0:Math.max(observed,1);
        if(beams>0){lastBeams=z.now;beamCount=beams;}
        else if(z.now-lastBeams>3900)beamCount=0;
        if(massed && z.now>=check){
            check=z.now+150;net=wall=0;
            for(var f:z.channel.forts.values())if(!f.hq() && z.now-f.tick()<6000){
                int anti=0,ground=0;
                for(var q:z.channel.forts.values())if(!q.hq() && distance(f.at(),q.at())<465 && z.now-q.tick()<6000){
                    if(q.antiAir())anti+=q.top()?3:1;
                    if(q.ground())ground+=q.top()?3:1;
                }
                net=Math.max(net,anti);wall=Math.max(wall,ground);
            }
        }
        sky=z.now-lastAir>2200?0:Math.max(air,1);
        defending=z.response.localGround>=3 || z.response.localAir>=2 || z.p.baseThreat() && z.army<3;
        if(z.plots.districts){
            int pads=0,padBusy=0,lines=0,lineBusy=0;
            for(var u:z.sites)if(ready(u)){
                if(u.r()==z.hangar){pads++;if(!idle(u))padBusy++;}
                if(z.groundPlant(u.r())){lines++;if(!idle(u))lineBusy++;}
            }
            if(pads==0 || padBusy*3<pads*2)saturated=-1;
            else if(saturated<0)saturated=z.now;
            if(lines==0 || lineBusy*3<lines*2)groundFull=-1;
            else if(groundFull<0)groundFull=z.now;
        }
        coverNeeded=sky>0 || z.now-lastAirPlant<2900 || z.p.raid();
        raiding=z.now-lastWorker<1700 || z.now-lastContact<1450 || z.channel.nearWall || z.channel.picket() ||
                water && (z.p.islands || z.p.sea.remote>0);
        if(defending || z.now>=saveUntil || z.bank>=price)price=0;
    }
    // Water alone is not a target. Count queued aircraft as well as deployed ones.
    private int jetLimit(){
        // Instant lightning can pass a projectile-interception screen. This permits
        // a supporting flight, never a blanket order to dive through upgraded AA.
        if(beamCount>0 && !z.channel.flakBelt)return Math.min(6,beamCount+1);
        if(counter>0)return Math.min(5,1+counter);
        if(!water || inland)return 0;
        if(z.now-lastFleet<3300)return Math.min(6,1+heavy/3+gunships/3);
        if(z.p.islands && z.p.sea.remote>0 && z.now-lastWorker<1500 && !z.channel.antiAir && gunships>=3)return 1;
        return 0;
    }
    private int cover(){
        if(!coverNeeded)return 0;
        if(expandColumn() && z.response.localAir<3 && sky<=1)return Math.min(6,2+foot/7);
        return Math.min(45,Math.max(2,Math.max(sky,z.p.observedAir())+1+(gunships+jets)/4));
    }
    private int strike(){
        if(!raiding)return 0;
        if(z.channel.picket() && !defending)return Math.max(3,Math.min(6,z.p.incomeCount+1));
        if(z.channel.flakBelt && z.now-lastContact>1300)return 2;
        if(expandColumn() && airCost>landCost)return Math.min(3,1+foot/5);
        if(road)return Math.min(12,2+guns+z.field.heavy/2);
        return Math.min(28,3+z.p.incomeCount+heavy/2);
    }
    boolean site(UnitType r){
        if(!enabled)return true;
        if(z.plots.districts && r==z.hangar && z.airfields>0){
            if(saturated<0 || z.now-saturated<350)return false;
            if(road && !coverNeeded && z.airfields>=Math.max(1,z.barracks/2+1))return false;
            if(road && z.airfields>z.barracks && sky<=heavy && z.airfields>=2)return false;
        }
        if(r==AiUnits.seaFactory())return water && (z.p.islands || z.p.sea.remote>0 || z.now-lastFleet<4100);
        if(r==z.hangar && inland && !coverNeeded && !raiding && counter==0 && z.now<6200)return false;
        if(r==z.mech && z.p.islands && !defending && z.now-lastContact>2250 && z.now-lastAir>2250)return false;
        return true;
    }
    UnitType replace(UnitType r,OrderableUnit factory){
        if(!enabled)return r;
        if(r==AiUnits.mechArtillery())return r; // Rejected by allow before the native queue.
        if(factory.r()==z.hangar && factory.getUpgradeLevel()>=2 &&
                (r==z.p.jet || r==z.fighter || r==z.strike)){
            if(heavy<cover() && (sky>0 || heavy==0))return z.fighter;
            if((counter>0 || beamCount>0) && jets<jetLimit() && !z.channel.flakBelt)return z.p.jet;
            if(gunships<strike() && (r!=z.fighter || heavy>=cover()))return z.strike;
            if(heavy<cover())return z.fighter;
            if(r==z.p.jet && jets>=jetLimit() && z.channel.antiAir && z.bank>=z.missile.c() &&
                    AiUnits.count(z.p.army,z.missile)<Math.min(8,z.p.incomeCount+1))return z.missile;
        }
        if(factory.r()==t2 && road && (r==z.p.laser || r==flame || r==gatling || r==AiUnits.mechGun())){
            if(massed && r==flame && guns>=2 && flames*5<guns && (wall>=2 || z.p.meleeCount>=4))return flame;
            if(massed && r==z.p.laser && guns>=2 && lasers*3<guns && (z.p.armor() || wall>=2))return z.p.laser;
            if(guns<2 || guns<lasers*2 && !z.p.armor())return gatling;
            if(r==flame && (guns<3 || !z.channel.wall && z.p.meleeCount<4))return gatling;
            if(r==z.p.laser && lasers*2>=guns && !z.p.armor())return gatling;
        }
        return r;
    }
    boolean allow(UnitType r){
        if(!enabled)return true;
        if(r==AiUnits.mechArtillery())return false;
        if(r==z.p.jet && jets>=jetLimit())return false;
        if(r==z.fighter && heavy>=cover() && !z.p.raid())return false;
        if(r==z.strike && gunships>=strike())return false;
        if(expandColumn() && !defending && (r==z.p.fighter || r==z.fighter || r==z.strike ||
                r==z.missile || r==z.p.jet) && sky<=heavy && airCost>Math.max(4600,landCost*.88f) && !z.channel.picket())return false;
        if(r==AiUnits.battleShip() && !water)return false;
        if(price==0 || defending || r==AiUnits.builder() || r==AiUnits.combatEngineer() ||
                r==gatling || r==z.fighter && sky>heavy || r==AiUnits.mechMissile() && z.p.raid())return true;
        return z.bank>=price+r.c();
    }
    private boolean bank(int amount){
        if(z.bank>=amount || defending || z.p.incomeCount<2 || z.workers<1)return false;
        if(price>0 && z.now<saveUntil)return true;
        if(z.now<release || z.bank<Math.min(1900,amount*.34f))return false;
        int wait=Math.min(2600,250+Math.round(32f*(amount-z.bank)/Math.max(25,z.field.income)));
        price=amount;saveUntil=z.now+wait;release=saveUntil+640;
        return true;
    }
    boolean buy(AiContext c,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!enabled || z.now<2250)return false;
        int now=z.now;
        if(massed && lineDefense(c,crew,free,seen))return true;
        if(z.plots.districts && factory(c,base,crew,free,seen))return true;
        if(expandColumn() && column(c,base,crew,free,seen))return true;
        if(spear && road && z.p.incomeCount>=1 && z.workers>0 && now>=groundAfter){
            boolean opening=now>=(inland?2450:4700) && (z.p.incomeCount>=2 || now>=7200);
            boolean line=opening && (inland || !z.channel.navy() && !z.channel.nearWall || z.pressure>0);
            if(line && plants==0 && !free.isEmpty() && !building(crew,z.mech) && now>=postpone && z.bank>=1000){
                postpone=now+320;
                if(base.place(c,free,seen,z.home,z.mech,520)){event("plant",z.bank);return true;}
            }
            if(line && plants>0 && !defending && (sky<=heavy+1 || z.airCover>=2)){
                boolean grow=expandColumn();
                int goal=Math.min(26,(grow?4:2)+z.field.income/(grow?28:40)+z.field.heavy/3);
                boolean push=advanced==0 || guns<goal;
                if(push && now>=orderAfter){
                    for(var u:z.sites)if(idle(u) && (advanced==0?u.r()==z.mech:u.r()==t2)){
                        boolean tech=u.r()==z.mech;
                        if(tech && now<(inland?3250:6600))break;
                        UnitType unit=gatling;
                        if(!tech && guns>=2 && (z.p.armor() || guns>=4) && lasers*3<guns)unit=z.p.laser;
                        if(!tech && guns>=3 && flames==0 && (z.p.meleeCount>=5 || z.channel.wall) &&
                                z.bank>=flame.c()+1300)unit=flame;
                        int amount=tech?4000:unit.c();
                        if(z.bank>=amount){
                            if(tech?c.orders().tryUpgrade(u,t2):make(c,List.of(u),unit)){
                                price=0;orderAfter=now+(tech?120:guns<2?320:grow?430:950);
                                groundAfter=now+75;release=now+220;
                                event(tech?"mech2":unit.v(),z.bank);return true;
                            }
                        }else if((tech || guns<2 || grow && z.army>=4) &&
                                (z.army>=1 || now>4600) && bank(amount))return true;
                        break;
                    }
                }
            }
        }
        if(now<airAfter || price>0 || z.bank<950)return false;
        boolean needAir=heavy<cover() || gunships<strike() || jets<jetLimit();
        if(!needAir || inland && !coverNeeded && guns==0 && now<7200 && !defending)return false;
        for(var pad:z.sites)if(pad.r()==z.hangar && idle(pad) && pad.getUpgradeLevel()>=2){
            UnitType choice=heavy<cover()?z.fighter:gunships<strike()?z.strike:z.p.jet;
            if(c.orders().tryProduceUnit(choice,pad)){
                airAfter=now+(sky>heavy?220:road?810:480);return true;
            }
        }
        return false;
    }
    int fort(boolean flight){return flight?net:wall;}
    private boolean factory(AiContext c,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!road || z.now<8600 || z.now<buildAfter || z.workers<2 || z.p.incomeCount<2 ||
                z.response.localAir>3 || z.bank<1050 || price>0 || free.isEmpty())return false;
        boolean offBalance=z.airfields>z.barracks || z.field.income>=56 && vehicles==0 && advanced>0;
        boolean busy=groundFull>=0 && z.now-groundFull>=340;
        if(!offBalance && !busy)return false;
        int desired=Math.min(8,1+z.field.income/35+(wall>=3?1:0));
        if(z.barracks>=desired || !offBalance && z.bank<2450)return false;
        UnitType type=plants==0?z.mech:vehicles==0?z.land:plants<=vehicles?z.mech:z.land;
        if(building(crew,z.land) || building(crew,z.mech))return false;
        buildAfter=z.now+240;
        if(!base.place(c,free,seen,z.home,type,500))return false;
        buildAfter=z.now+950;event("expand",z.barracks);return true;
    }
    private boolean expandColumn(){
        if(!massed || !road || z.now<10400)return false;
        if(z.now>=16300 && lineFight() && (guns>=1 || tracked>=3 || z.army>=7))return true;
        if(!inland && (z.channel.aerial() || z.channel.navy()) && !lineFight())return false;
        return (guns>=2 || guns>0 && tracked>=3 || z.now>26000 && foot>=5) &&
                (z.field.income>=80 || z.p.incomeCount>=4 || z.pressure>=4);
    }
    private boolean column(AiContext c,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!road || z.now<4600 || z.now<armorAfter || price>0 || z.response.localAir>=4 ||
                z.p.incomeCount<2 && !defending)return false;
        boolean bulk=lineFight() || z.field.income>=95 && z.now>14800;
        int goal=Math.min(40,3+z.field.income/16+Math.min(12,wall*2));
        if(z.now<8800 && advanced==0 && !defending)return false;
        if(foot>=goal*2 && !bulk && !defending)return false;
        if(coverNeeded && shields<Math.min(6,1+foot/6) && sky>=heavy && z.bank>1400){
            for(var u:z.sites)if((u.r()==z.mech || u.r()==t2) && idle(u) &&
                    make(c,List.of(u),AiUnits.mechMissile())){
                armorAfter=z.now+345;event("mobileAA",shields);return true;
            }
        }
        if((guns>0 || defending || z.now>12000) && vehicles<(bulk && z.bank>4800 && foot>9?2:1) &&
                !free.isEmpty() && z.bank>1300 && !building(crew,z.land) &&
                base.place(c,free,seen,z.home,z.land,490)){
            armorAfter=z.now+510;event("vehiclePlant",z.bank);return true;
        }
        if(bulk && guns>=2 && plants<Math.min(4,1+z.field.income/105) && !building(crew,z.mech) &&
                !free.isEmpty() && z.bank>=5200 && base.place(c,free,seen,z.home,z.mech,490)){
            armorAfter=z.now+350;return true;
        }
        if(advanced>0 && bulk && z.bank>6700)for(var u:z.sites)
            if(u.r()==z.mech && idle(u) && c.orders().tryUpgrade(u,t2)){armorAfter=z.now+220;return true;}
        for(var u:z.sites)if(u.r()==z.land && idle(u) && tracked<goal){
            if(u.getUpgradeLevel()<2 && !defending && z.bank>=2100 && c.orders().tryUpgrade(u,null)){
                armorAfter=z.now+200;return true;
            }
            if(!defending && guns<2 && z.army>2 && z.bank<3600)continue;
            if(u.getUpgradeLevel()<2 && !defending && foot>=4)continue;
            UnitType vehicle=u.getUpgradeLevel()<2?UnitTypeEnum.tank:z.heavy;
            if(u.getUpgradeLevel()>=2 && z.p.armor() && tracked>=4 && tracked%4==0 &&
                    AiUnits.count(z.p.army,AiUnits.plasmaTank())<tracked/4 && z.bank>=4600 &&
                    make(c,List.of(u),AiUnits.plasmaTank())){
                armorAfter=z.now+240;event("plasma",tracked);return true;
            }
            if(make(c,List.of(u),vehicle)){armorAfter=z.now+(bulk?165:390);event("armor",tracked);return true;}
        }
        return false;
    }
    boolean lineFight(){
        return massed && z.now>9600 && (wall>=3 || net>=3 || z.channel.nearWall && wall>=2);
    }
    private int guardAt;
    private boolean lineDefense(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!lineFight() || z.now<guardAt || z.bank<550 || z.workers<1 ||
                z.now<17500 && !z.channel.nearWall && z.pressure<3 && z.flyers<2)return false;
        guardAt=z.now+155;
        boolean air=coverNeeded && (sky>=2 || z.flyers>0);
        boolean pressing=z.channel.nearWall || z.pressure>=3;
        int ground=pressing?3:2;
        for(var u:z.posts)if(idle(u) && u.currentHealth>.74*u.maxHealth){
            var r=u.r();
            UnitType to=r==z.gun?z.gun2:r==z.aa && air?z.aa2:
                    r==z.gun2 && (pressing || z.army>=8) && z.bank>=11250?z.gun3:null;
            if(to!=null && c.orders().tryUpgrade(u,to)){event("grade",z.bank);return true;}
        }
        if(free.isEmpty() || z.bank<850)return false;
        UnitType post=air && z.aaCount<1?z.aa:z.gunCount<ground?z.gun:null;
        if(post!=null && !building(crew,post) && z.plots.build(c,free,seen,post)){
            guardAt=z.now+500;event("line",z.bank);return true;
        }
        return false;
    }
    boolean working(BaseUnit worker){
        for(var v:visible)if(v.r().isBuildingUnit() && distance(point(worker),point(v))<=166 &&
                (v.buildProgress<1 || v.currentHealth<v.maxHealth*.98f || Dispatch.isMine(v) ||
                 v.r()==z.aa || v.r()==z.aa2 || v.r()==z.aa3))return true;
        return false;
    }
    private boolean enough(BaseUnit hub,OrderableUnit caller){
        float damage=0;int ready=0;
        for(var u:z.p.army){
            if(!hitsGround(u) || !u.canAttackUnitType(hub) || u.currentHealth<u.maxHealth*.32f ||
                    distance(point(u),point(hub))>u.m()+210 || distance(point(u),point(caller))>480)continue;
            if(u.r()==z.missile && u.currentEnergy<1)continue;
            float power=u.r()==z.p.jet?.68f:u.r()==z.strike?1:u.r()==z.missile?1.55f:
                    u.r()==gatling?2.35f:u.r()==flame?3.4f:u.r()==z.heavy?1.55f:.75f;
            damage+=power*Math.min(1,u.currentHealth/Math.max(1,u.maxHealth*.8f));ready++;
        }
        double need=Math.max(1.3,hub.currentHealth/550.0);
        for(var f:z.channel.forts.values())if(!f.hq() && distance(point(hub),f.at())<f.reach()+100 &&
                (airborne(caller)?f.antiAir():f.ground()))need+=f.top()?5:1.5;
        return damage>=need && (hub.currentHealth<700 || ready>=4);
    }
    // Last check for direct attacks issued by legacy air, naval and column planners.
    private void regroup(AiContext c,OrderableUnit u,BaseUnit target,boolean wait){
        PointF here=point(u),safe=z.home;
        double best=Double.POSITIVE_INFINITY;
        double bearing=Math.atan2(here.y-target.posY,here.x-target.posX);
        float radius=Math.max(355,Clash.range(target)+125);
        for(int i=0;i<12;i++){
            double a=bearing+i*Math.PI/6;
            var q=new PointF(target.posX+radius*(float)Math.cos(a),target.posY+radius*(float)Math.sin(a));
            if(q.x<20 || q.y<20 || q.x>z.p.center.x*2-20 || q.y>z.p.center.y*2-20 ||
                    !c.canReach(u,q.x,q.y) || z.channel.unsafe(q,q,airborne(u),70))continue;
            double score=distance(here,q)*.83+distance(z.home,q)*.44;
            if(score<best){safe=q;best=score;}
        }
        if(airborne(u))safe=z.channel.egress(u,safe);
        if((airborne(u) || c.canReach(u,safe.x,safe.y)) &&
                (u.getCurrentWaypoint()!=null || distance(here,safe)>55))c.orders().move(safe.x,safe.y,u);
        event(wait?"form":"disengage",1);
    }
    static boolean intercept(AiContext c,BaseUnit target,OrderableUnit[] units){
        var plan=ACTIVE.get();
        if(plan==null || plan.z.p.fieldTeam!=c.team().teamId || !plan.visible.contains(target))return false;
        Town z=plan.z;
        boolean hq=target.r()==AiUnits.commandCenter();
        boolean staticFire=target.r().isBuildingUnit() && target.canAttack();
        boolean valuable=hq || staticFire || worker(target) || Dispatch.isMine(target) || z.factory(target.r());
        if(!valuable)return false;
        for(var u:units){
            BaseUnit pick=null;
            double low=Double.MAX_VALUE;
            if(!worker(target))for(var v:plan.visible)if(worker(v) && u.canAttackUnitType(v) && distance(point(v),point(target))<=178){
                double d=distance(point(u),point(v));
                if(d>u.m()+170 || d>u.m()+12 && z.channel.unsafe(point(u),point(v),airborne(u),-60) && !plan.working(v))continue;
                if(d<low){low=d;pick=v;}
            }
            BaseUnit goal=pick==null?target:pick;
            var outcome=z.exchange.evaluate(goal,u);
            boolean bad=outcome!=null && outcome.choice()!=Exchange.Choice.PRESS;
            if(bad && pick!=null){
                goal=target;outcome=z.exchange.evaluate(goal,u);
                bad=outcome!=null && outcome.choice()!=Exchange.Choice.PRESS;
            }
            if(hq && goal==target && (outcome==null && !plan.enough(target,u) ||
                    outcome!=null && outcome.count()<4 && target.currentHealth>800))bad=true;
            if(bad && distance(point(goal),z.home)>440){
                plan.regroup(c,u,goal,outcome!=null && outcome.choice()==Exchange.Choice.FORM);
            }else{
                if(goal!=target)plan.event("workerFirst",1);
                c.command(u).setAttackTarget(goal);
            }
        }
        return true;
    }
}
