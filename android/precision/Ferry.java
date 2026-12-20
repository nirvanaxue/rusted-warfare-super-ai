package com.corrodinggames.rts.game.ai.custom.training;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.units.actions.AbstractUnitAction;
final class Ferry{
    final Town z;final Formation raid;
    final UnitType mother=AiUnits.resolve("experimentalDropship"),transport=UnitTypeEnum.dropship;
    final Set<Long> held=new HashSet<>(),loaded=new HashSet<>();
    final List<OrderableUnit> team=new ArrayList<>();
    int now,phase,when,until,next,pickAgain,arrive,chooseAt,seekAt,pass,financial,decision,labAt;
    int seats,lastCargo; long vessel=-1;
    boolean manufacture;
    PointF out,across,landing,target;
    float cost;
    int savedClock,lastLab,clock,carrierQuota;
    float oldDamage;
    boolean escapePoint(AiContext c,OrderableUnit ship,List<BaseUnit> seen){
        if(phase<3 || distance(point(ship),z.enemy)>1510 || ship.getTransportedUnitCount()<2)return false;
        PointF best=null;float lowest=1e9f;
        for(float dx:new float[]{0,95,-95,175,-175})for(float dy:new float[]{0,95,-95,175,-175}){
            PointF test=clip(ship.posX+dx,ship.posY+dy);
            if(!ground(test) || !c.canReach(ship,test.x,test.y) ||
                AiMapGraph.regionId(test.x,test.y,UnitMovementType.LAND)!=AiMapGraph.regionId(z.enemy.x,z.enemy.y,UnitMovementType.LAND))continue;
            if(distance(z.enemy,test)>1320 || distance(test,z.enemy)<240)continue;
            boolean blocked=false;
            for(var v:seen)if(v instanceof OrderableUnit a && v.canAttack() && hitsGround(v) && distance(point(v),test)<a.m()+65)blocked=true;
            if(blocked)continue;
            float weight=distance(point(ship),test)*3+distance(z.enemy,test);
            if(weight<lowest){lowest=weight;best=test;}
        }
        if(best==null)return false;
        landing=best;phase=7;until=now+520;log("EARLY",ship.getTransportedUnitCount());return true;
    }
    Ferry(Formation f){raid=f;z=f.z;}
    boolean owns(OrderableUnit u){return held.contains(u.objectId);}
    private void log(String event,int n){
        if("BUILD_FORT".equals(event) || "LANDED".equals(event))
            System.out.println("CT3_AIRLIFT "+raid.id+" "+event+" "+n);
    }
    void clear(int delay){
        phase=0;held.clear();team.clear();loaded.clear();vessel=-1;next=now+delay;pass=0;lastCargo=0;
    }
    boolean danger(PointF a,PointF b,List<BaseUnit> seen){
        if(z.channel.unsafe(a,b,true,40))return true;
        float dx=b.x-a.x,dy=b.y-a.y;
        for(var e:seen)if(e instanceof OrderableUnit v && v.canAttack() && hitsAir(v) && ready(v)){
            float t=Math.min(1,Math.max(0,((v.posX-a.x)*dx+(v.posY-a.y)*dy)/Math.max(1,dx*dx+dy*dy)));
            if(Math.hypot(a.x+t*dx-v.posX,a.y+t*dy-v.posY)<v.m()+65)return true;
        }
        return false;
    }
    boolean ground(PointF at){
        if(at.x<72||at.y<72||at.x>2*z.p.center.x-72||at.y>2*z.p.center.y-72)return false;
        short region=AiMapGraph.regionId(at.x,at.y,UnitMovementType.LAND);
        if(region<=0)return false;
        for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++)
            if(AiMapGraph.regionId(at.x+a*50,at.y+b*50,UnitMovementType.LAND)!=region)return false;
        return true;
    }
    PointF clip(float x,float y){
        return new PointF(Math.max(85,Math.min(x,2*z.p.center.x-85)),Math.max(85,Math.min(y,2*z.p.center.y-85)));
    }
    boolean route(AiContext c,OrderableUnit ship,List<BaseUnit> seen,boolean second){
        int sign=(raid.id%2==0?-1:1)*(second?-1:1);
        PointF best=null;float high=-10000;
        for(int turn:new int[]{sign,-sign})for(int depth:new int[]{95,0,-160,-285})for(int flank:new int[]{390,505,320,630,235}){
            float x=z.enemy.x+z.fx*depth-z.fy*turn*flank,y=z.enemy.y+z.fy*depth+z.fx*turn*flank;
            PointF land=clip(x,y);
            float dist=distance(z.enemy,land);
            if(dist<255 || dist>695 || !ground(land) || !c.canReach(ship,land.x,land.y))continue;
            int entry=AiMapGraph.regionId(land.x,land.y,UnitMovementType.LAND);
            if(entry!=AiMapGraph.regionId(z.enemy.x,z.enemy.y,UnitMovementType.LAND))continue;
            PointF bank=clip(z.home.x+z.fx*420-z.fy*turn*1150,z.home.y+z.fy*420+z.fx*turn*1150);
            PointF rear=clip(z.enemy.x+z.fx*55-z.fy*turn*1150,z.enemy.y+z.fy*55+z.fx*turn*1150);
            if(danger(point(ship),bank,seen)||danger(bank,rear,seen)||danger(rear,land,seen))continue;
            boolean safe=true;
            for(var v:seen)if(hitsGround(v)&&v.canAttack()&&distance(point(v),land)<335)safe=false;
            if(!safe)continue;
            float score=-dist-.1f*distance(point(ship),bank)+(turn==sign?60:0)+depth*.23f;
            if(score>high){high=score;out=bank;across=rear;best=land;}
        }
        if(best==null)return false;
        landing=best;target=z.enemy;
        return true;
    }
    void fly(AiContext c,OrderableUnit ship,PointF to){
        var wp=ship.getCurrentWaypoint();
        if(wp==null||wp.getCommandType()!=UnitCommandType.move || Math.hypot(wp.getTargetX()-to.x,wp.getTargetY()-to.y)>35)
            c.orders().move(to.x,to.y,ship);
    }
    void unload(AiContext c,OrderableUnit ship){
        var action=ship.getUnloadActionId();
        if(action!=null && AbstractUnitAction.isActionIdSpecified(action) && !ship.isTransportUnloadingActive()){
            c.orders().action(action,ship);
            log("UNLOAD",ship.getTransportedUnitCount());
        }
    }
    void act(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        if(!raid.has(16))return;
        now=c.tick();if(now<next)return;
        OrderableUnit ship=null;
        for(var u:own)if(ready(u)&&(u.r()==mother||u.r()==transport) && (vessel<0 || u.objectId==vessel)){
            if(ship==null || u.r()==mother)ship=u;
        }
        if(ship==null){
            if(vessel>=0){log("LOST",lastCargo);clear(2400);}return;
        }
        if(phase==0){
            if(now<chooseAt||z.p.baseThreat()||Clash.life(ship)<.76f)return;
            chooseAt=now+320;
            if(!route(c,ship,seen,false))return;
            var available=new ArrayList<OrderableUnit>();
            for(var u:own)if(ready(u) && !worker(u) && u.canExecuteMovementCommands() && !u.i() && hitsGround(u) &&
                !u.r().isBuildingUnit() && u.transportContainer==null && Clash.life(u)>.72 && gap(u,ship)<850 && ship.d(u,false) &&
                (u.attackTarget==null || !seen.contains(u.attackTarget) || !u.isWithinEngagementRange(u.attackTarget)))available.add(u);
            if(available.size()<3 || z.attack<6 || ship.r()==transport && z.channel.flakBelt)return;
            final var craft=ship;
            available.sort(Comparator.comparingDouble(u->gap(u,craft)-Math.min(550,u.r().c()*.12)));
            seats=Math.min(available.size()-1,ship.r()==mother?8:4);
            oldDamage=0;
            team.addAll(available.subList(0,seats));held.add(ship.objectId);vessel=ship.objectId;
            for(var u:team)held.add(u.objectId);
            phase=1;when=now;until=now+2100;log("PICK",seats);
        }
        int cargo=ship.getTransportedUnitCount();
        if(cargo!=lastCargo){lastCargo=cargo;log("CARGO",cargo);}
        for(var u:team)if(u.transportContainer==ship && loaded.add(u.objectId))oldDamage+=u.totalDamageDealt;
        if(phase==1){
            if(cargo>=seats || cargo>=2 && now>when+660 || now>=until || z.p.baseThreat()){
                if(cargo==0){log("ABORT",0);clear(900);return;}
                if(z.p.baseThreat()){phase=8;until=now+2300;}
                else{phase=2;until=now+Math.min(12600,4500+(int)(z.span*1.5));log("FLIGHT",cargo);}
                for(var u:team)if(u.transportContainer!=ship)held.remove(u.objectId);
            }else{
                for(var u:team)if(!u.isDead && u.transportContainer==null && ship.d(u,false)){
                    var wp=u.getCurrentWaypoint();
                    if(wp==null || wp.getCommandType()!=UnitCommandType.loadInto || wp.getTargetUnit()!=ship)
                        c.command(u).setLoadIntoTarget(ship);
                }
                return;
            }
        }
        if(phase>=2&&phase<=4){
            PointF q=phase==2?out:phase==3?across:landing;
            if(now>=until || Clash.life(ship)<.53f || danger(point(ship),q,seen)){
                if(escapePoint(c,ship,seen))return;
                if(phase<4 && pass==0 && route(c,ship,seen,true) && Clash.life(ship)>.73 && now<until){pass++;phase=2;log("DIVERT",cargo);return;}
                phase=8;until=now+4800;log("HOME",cargo);
            }else if(distance(point(ship),q)<(phase==4?42:98)){
                phase++;
                if(phase==5){until=now+1500;arrive=now;log("REAR",cargo);unload(c,ship);pickAgain=now+150;}
            }else fly(c,ship,q);
        }
        if(phase==7){
            if(distance(point(ship),landing)<48 || ground(point(ship)) && (Clash.life(ship)<.7f || now>=until)){
                phase=5;arrive=now;until=now+1620;log("FLANK",cargo);unload(c,ship);pickAgain=now+150;
            }else if(now>=until){phase=8;until=now+3600;}
            else fly(c,ship,landing);
        }
        if(phase==5 || phase==6){
            if(cargo>0 && now>=pickAgain){unload(c,ship);pickAgain=now+180;}
            if(cargo==0 && phase==5){
                phase=6;until=now+1825;
                int delivered=0;
                for(var u:team)if(!u.isDead && loaded.contains(u.objectId) && u.transportContainer==null && distance(point(u),landing)<370)delivered++;
                log("LANDED",delivered);
            }
            if(now>=seekAt){
                seekAt=now+170;OrderableUnit mark=null;float high=-9999;
                for(var e:seen)if(e instanceof OrderableUnit v && distance(point(v),landing)<760){
                    float value=(worker(v)?1900:z.factory(v.r())?1500:Dispatch.isMine(v)?1100:v.r()==AiUnits.commandCenter()?600:0)-gap(v,ship);
                    if(value>high){mark=v;high=value;}
                }
                for(var u:team)if(loaded.contains(u.objectId)&&!u.isDead && u.transportContainer==null){
                    if(mark!=null && u.canAttackUnitType(mark))c.orders().attack(mark,u);
                    else c.orders().attackMove(target.x,target.y,u);
                }
                if(ship.r()==mother && cargo==0 && ready(ship) && !ship.i() && c.credits()>3600 && idle(ship))
                    c.orders().tryProduceUnit(z.heavy,ship);
            }
            if(now>=until){
                if(cargo>0){phase=8;until=now+4000;}
                else{int damage=0;for(var u:team)if(loaded.contains(u.objectId))damage+=Math.round(u.totalDamageDealt);
                    log("DONE",damage-Math.round(oldDamage));clear(2900);}
            }
        }
        if(phase==8){
            if(cargo==0){clear(2100);return;}
            if(distance(point(ship),z.home)<210 || now>=until && ground(point(ship)))unload(c,ship);
            else fly(c,ship,z.home);
        }
    }
    static float gap(BaseUnit u,BaseUnit v){return Formation.gap(u,v);}
    int gather=-1,rest,produceAt,dropAt;
    boolean finance(AiContext c,CrimsonEconomy base,List<OrderableUnit> own,List<OrderableUnit> workers,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!raid.has(16) || z.p.baseThreat() || z.job.under || z.response.localGround>2 || z.response.localAir>1)return false;
        now=c.tick();
        if(now<rest || now<12500 || z.workers<2 || z.army<10 || z.bank<4200)return false;
        if(z.job.income<75 && z.bank<14500)return false;
        int drops=0,mothers=0,experiment=0,foot=0;
        OrderableUnit lab=null;
        for(var u:own){
            if(u.r()==z.lab){if(ready(u))lab=u;continue;}
            if(u.r()==mother)mothers++;
            if(u.r()==transport)drops++;
            if(u.r()==UnitTypeEnum.experimentalHoverTank)experiment++;
            if(Clash.mobile(u)&&hitsGround(u)&&!u.i()&&u.getMovementType()!=UnitMovementType.WATER)foot++;
        }
        boolean need=foot>=8 && (z.channel.wall || z.job.geo[14]<.5 || z.span>1350 && z.now>15400);
        boolean funds=z.job.income>=83 || z.fabs>=3 || z.bank>=21000;
        boolean safeReserve=z.army>=11 && z.p.incomeCount>=2 && z.job.income*z.job.geo[0]*3>=142 && !z.p.raid() || z.fabs>=4 && z.army>=9;
        boolean labWanted=(now>=14500 || now>=8700 && z.fabs>=4) && funds && (foot>=6 || z.army>=14 || z.fabs>=4) &&
            (z.channel.wall || z.channel.nearWall || z.bank>=15000 || z.fabs>=4 || z.army>=25);
        if(now>=produceAt && lab!=null && idle(lab) && mothers==0){
            var pick=foot>=6 && (!z.channel.flakBelt || z.airCover>=4) && z.span>=950?mother:UnitTypeEnum.experimentalHoverTank;
            if(pick!=mother && experiment>=2)return false;
            if(z.bank>=pick.c()+2000){
                manufacture=true;
                try{
                    if(c.orders().tryProduceUnit(pick,lab)){
                        log(pick==mother?"BUILD_FORT":"BUILD_HOVER",pick.c());
                        produceAt=now+3900;gather=-1;return true;
                    }
                }finally{manufacture=false;}
            }else if(funds && z.army>=15 && z.bank>18500 && safeReserve && save(now))return true;
        }
        if(lab==null && z.bank>=16500 && labWanted && z.artisans==0 && !building(workers,z.lab) && !free.isEmpty()){
            if(z.bank>=z.lab.c()+2250 && now>=labAt){
                labAt=now+420;
                if(base.place(c,free,seen,z.home,z.lab,740)){
                    log("BUILD_LAB",z.lab.c());gather=-1;labAt=now+4900;return true;
                }
            }else if((z.bank>=7200 || safeReserve && z.bank>=3600) && now>=labAt && save(now))return true;
        }
        if((labWanted || lab!=null)&&safeReserve && mothers==0)return false;
        if(!need || drops>0 || mothers>0 || phase!=0 || now<dropAt || z.bank<4200 ||
            z.channel.flakBelt && z.airCover<3 || z.airfields==0)return false;
        dropAt=now+450;
        for(var pad:z.sites)if(pad.r()==z.hangar && idle(pad) && pad.getUpgradeLevel()>=2){
            manufacture=true;
            try{
                if(c.orders().tryProduceUnit(transport,pad)){
                    dropAt=now+12000;log("BUILD_TRANSPORT",transport.c());return true;
                }
            }finally{manufacture=false;}
        }
        return false;
    }
    boolean save(int t){
        if(gather<0)gather=t;
        if(t-gather<Math.min(6100,2150+z.job.income*22))return true;
        rest=t+3000;gather=-1;return false;
    }
}
