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

// Marginal spending only. The input includes the room rate, never enemy cash or an enemy build queue.
final class Reserve{
    final Formation action;final Town z;
    final UnitType rocket=AiUnits.resolve("missileShip");
    int check,now,limit,air,ground,boats,spare,aaShip,bulwark,plane,missiles,missileShips,next,guardAt,allowAt,hire;
    int reserveUntil,techAt;
    float flow;
    boolean buildingLine,forward;
    final Map<Long,Integer> avoid=new HashMap<>();
    Reserve(Formation f){action=f;z=f.z;}
    boolean rich(){return action.has(8) && z.job.geo[0]>.56f;}
    boolean bridge(){return z.job.geo[14]>.5f && (z.job.geo[15]>.36f || !z.p.islands);}
    void snapshot(AiContext c,List<OrderableUnit> own){
        now=c.tick();
        if(!action.has(8) && !action.has(32) || now<check)return;
        check=now+100;
        air=ground=boats=plane=missiles=aaShip=bulwark=missileShips=0;
        for(var u:own)if(Clash.mobile(u)){
            var type=u.r();
            if(u.i()){
                air+=type.c();if(hitsGround(u))plane++;
                if(type==z.missile)missiles++;
            }else if(u.getMovementType()==UnitMovementType.WATER){
                boats+=type.c();if(hitsAir(u))aaShip++;if(type==rocket)missileShips++;
            }else{ground+=type.c();if(type==z.heavy || type==AiUnits.mechMinigun())bulwark++;}
        }
        flow=z.job.income*z.job.geo[0]*3f;
        boolean lead=z.job.primary==Specialty.AIR && z.job.geo[1]>.21f && z.job.geo[13]<-.1f;
        limit=lead?2:1;
        forward=bridge() && !lead && !z.job.under;
    }
    boolean gating(UnitType factory,UnitType type){
        if(!rich() || !z.job.enabled || now<11200 || z.bank<5000 || air<17500 || !bridge() || z.job.under || factory!=z.hangar || z.job.sweepOrder || action.lift.manufacture ||
            type==UnitTypeEnum.dropship || type==AiUnits.builder())return false;
        if(type==z.fighter && (z.job.cover<2 || z.p.observedAir()>z.job.cover || z.response.localAir>0))return false;
        if(type==z.missile && missiles>=Math.max(limit,plane/5) && z.bank<14000)return true;
        if(!forward)return false;
        if(z.job.sky && z.job.cover<3)return false;
        boolean line=z.job.lines[0] || z.job.lines[1];
        boolean high=air>Math.max(4000,ground*1.14f+1450);
        return high && (line && z.landIdle>0 && z.bank<8100 || now<reserveUntil && z.bank<5300);
    }
    boolean site(UnitType plant){
        if(!rich() || z.job.under || now<11200 || air<14500 || ground<4200)return true;
        return plant!=z.hangar || !forward || z.airfields==0 || !(!z.job.sky && z.airfields>=1 && air>ground+2350 && z.bank<12000);
    }
    boolean allocate(AiContext c,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!rich() || !bridge() || now<8500 || now<next || z.job.under || flow<100 || z.bank<5600 ||
             air<6400 || ground>air*.78f || z.army<5)return false;
        next=now+130;
        if(z.job.lines[3] && z.job.waterTask() && (z.job.primary==3 || !bridge()) && z.bank>=2200 &&
           (boats>=1250 || z.job.seaAttack) && (aaShip<1 && z.job.sky || missileShips<1 && z.job.seaAttack)){
            for(var yard:z.sites)if(yard.r()==AiUnits.seaFactory() && idle(yard)){
                if(yard.getUpgradeLevel()<2 && z.bank>=3300 && c.orders().tryUpgrade(yard,null))return true;
                UnitType ship=aaShip<1 && z.job.sky?AiUnits.resolve("heavyAAShip"):rocket;
                if(yard.getUpgradeLevel()>=2 && ship!=null && z.bank>=ship.c()+400 && c.orders().tryProduceUnit(ship,yard)){
                    return true;
                }
            }
        }
        if(!forward || z.response.localAir>=3 && z.job.cover<2)return false;
        boolean mature=flow>=105 && z.bank>=2100 && now>=6600;
        if(ground>=Math.max(5200,air*1.45f) && !z.channel.wall && z.bank<8000)return false;
        boolean absent=!z.job.lines[0] && !z.job.lines[1];
        boolean crowded=z.barracks>0 && z.landIdle==0 && now>=9600 && z.bank>=6300 &&
           z.barracks<Math.min(5,1+(int)(flow/72)) && bulwark>=3;
        if(now>=techAt && (absent && air>=1800 || crowded) && !free.isEmpty() && z.bank>=2250 &&
                !building(crew,z.land)&&!building(crew,z.mech)){
            UnitType plant=z.job.lines[1] && !z.job.lines[0]?z.land:z.job.lines[0] && !z.job.lines[1]?z.mech:
                z.channel.wall || z.job.bid[1]>z.job.bid[0]?z.mech:z.land;
            if(z.job.linesHeld<2 || z.job.lines[z.job.kind(plant)] ||
                  z.job.lines[0] && z.job.lines[1] || !z.job.lines[3] && z.bank>=7000 && z.army>=7){
                buildingLine=true;
                try{
                    techAt=now+420;
                    if(base.place(c,free,seen,z.home,plant,540)){techAt=now+1650;return true;}
                }finally{buildingLine=false;}
            }
        }
        if(absent || z.bank<(mature?1300:1750))return false;
        for(var u:z.sites)if(z.groundPlant(u.r()) && idle(u) && !Dispatch.busy(u)){
            int k=z.job.kind(u.r());
            UnitType kind;
            if(k==0){
                if(u.getUpgradeLevel()<2 && z.bank>=2350 && c.orders().tryUpgrade(u,null))return true;
                kind=u.getUpgradeLevel()>=2?z.heavy:UnitTypeEnum.tank;
            }else{
                if(u.r()==z.mech && z.bank>=4150 && c.orders().tryUpgrade(u,AiUnits.mechFactoryT2()))return true;
                if(u.r()==z.mech && z.job.sky && z.job.cover<2)kind=AiUnits.mechMissile();
                else if(u.r()==z.mech){if(air>=4000 && z.army>=3 && now>=allowAt){reserveUntil=now+580;allowAt=now+1700;}continue;}
                else kind=bulwark>=3 && bulwark%4==3 && z.channel.wall?z.p.laser:AiUnits.mechMinigun();
            }
            if(z.bank<kind.c()+475){if(air>ground && now>=allowAt && z.bank>=2350){
                reserveUntil=now+680;allowAt=now+1300;}continue;}
            buildingLine=true;
            try{
                if(c.orders().tryProduceUnit(kind,u)){
                    return true;
                }
            }finally{buildingLine=false;}
        }
        return false;
    }
    boolean hold(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        if(!action.has(32)||z.job.geo[14]>.5f||z.bank<3600||now<4850||now<guardAt||!z.channel.coast||z.bank<1250||z.job.under)return false;
        guardAt=now+150;
        for(var mine:z.sites)if(Dispatch.isMine(mine) && ready(mine)&&distance(z.home,point(mine))>580 && now>=avoid.getOrDefault(mine.objectId,0)){
            boolean groundHit=false,airHit=false;OrderableUnit near=null;float best=385;
            for(var u:own){
                float d=Formation.gap(u,mine);
                if(d<238 && u.r().isBuildingUnit()){
                    if(hitsGround(u))groundHit=true;
                    if(hitsAir(u))airHit=true;
                }
                if(d<best && ready(u) && (u.r()==UnitTypeEnum.builderShip || u.r()==AiUnits.combatEngineer() || u.r()==AiUnits.builder()) &&
                   u.transportContainer==null && !Dispatch.busy(u)){
                    var wp=u.getCurrentWaypoint();if(wp!=null && wp.getCommandType()!=UnitCommandType.move)continue;
                    near=u;best=d;
                }
            }
            if(near==null || groundHit && airHit)continue;
            var r=(!airHit && (z.job.sky || groundHit || z.flyers>0))?z.aa:z.gun;
            if(groundHit && r==z.gun || airHit && r==z.aa || z.bank<r.c()+550)continue;
            double approach=Math.atan2(z.enemy.y-mine.posY,z.enemy.x-mine.posX);
            for(float delta:new float[]{0,.7f,-.7f,1.45f,-1.45f,2.3f,-2.3f,3.14f})for(int radius:new int[]{85,135}){
                var at=new PointF((float)(mine.posX+Math.cos(approach+delta)*radius),(float)(mine.posY+Math.sin(approach+delta)*radius));
                if(!z.p.route.visible(c,at)||z.channel.unsafe(at,at,false,32)||MechPlaybook.dangerous(seen,at,145) ||
                   near.r()==UnitTypeEnum.builderShip && distance(point(near),at)>190)continue;
                if(c.orders().tryBuildBuilding(r,at.x,at.y,near)){
                    avoid.put(mine.objectId,now+1470);guardAt=now+475;
                    return true;
                }
            }
            avoid.put(mine.objectId,now+720);
        }
        return false;
    }
}
