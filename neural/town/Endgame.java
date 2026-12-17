package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.actions.AbstractUnitAction;
import com.corrodinggames.rts.game.units.custom.logic.ActionType;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;

/** A room-dependent late-game alternative to sending another wave into a fortified district.
 * Only the locations of buildings observed in a previous sighting are remembered. */
final class Endgame {
    private record Landmark(PointF at,int seen,int weight,boolean shield){}
    private final Map<Long,Landmark> buildings=new LinkedHashMap<>();
    private final Town z;
    private final boolean enabled;
    private final UnitType silo=AiUnits.resolve("nukeLauncherC"),counter=AiUnits.antiNukeLauncher();
    private int sample,check,hold,again,fire,scan,defendUntil,report,noSite,reconsider;
    private PointF objective;
    Endgame(Town town){z=town;enabled=z.has("seaEndgame");}
    private boolean legal(){
        return enabled && silo!=null && counter!=null && !GameEngine.getInstance().networkEngine.roomSettings.noNukes &&
            !silo.w() && !counter.w();
    }
    void update(AiContext c,List<BaseUnit> seen){
        if(!legal() || z.now<19500 || z.now<sample)return;
        sample=z.now+125;
        var current=new HashSet<Long>();
        for(var v:seen)if(v.r().isBuildingUnit()){
            UnitType r=v.r();boolean protection=r==counter;
            if(r==silo)defendUntil=z.now+19800;
            int reward=r==AiUnits.commandCenter()?12:r==silo?14:z.generator(r)?5:z.factory(r) || r==AiUnits.seaFactory()?4:
                       hitsAir(v)?3:Dispatch.isMine(v)?2:1;
            buildings.put(v.objectId,new Landmark(point(v),z.now,reward,protection));
            current.add(v.objectId);
        }
        buildings.entrySet().removeIf(e->z.now-e.getValue().seen>12000 ||
                !current.contains(e.getKey()) && z.p.route.visible(c,e.getValue().at));
        if(z.now<scan || z.now<69000)return;
        scan=z.now+350;
        boolean breach=z.has("seaFinish") && z.sortie.hqCleared && z.cycle.income>230;
        int best=breach?5:14;
        objective=null;
        var points=new ArrayList<>(buildings.values());
        for(var p:points){
            if(p.shield || p.weight<3 || z.now-p.seen>8200 || distance(p.at,z.home)<1060)continue;
            int score=0;
            for(var h:points){
                float gap=distance(p.at,h.at);
                if(h.shield && gap<1060){score=-1;break;}
                if(gap<225)score+=h.weight;
            }
            if(score>best){best=score;objective=p.at;}
        }
    }
    private boolean queue(AiContext c,OrderableUnit u,ActionType kind,PointF tile){
        if(!idle(u))return false;
        for(Object item:u.getAvailableActions())if(item instanceof AbstractUnitAction action &&
              action.getActionTypeForUnit(u)==kind && AiUpgrades.canIssue(u,action)){
            if(tile==null)c.orders().action(action.getQueueId(),u);
            else c.command(u).setActionTarget(action.getQueueId(),new PointF(tile.x,tile.y),null);
            System.out.println("R_FINISH "+z.p.fieldTeam+" "+z.now+" "+kind+" "+u.r().v());
            return true;
        }
        return false;
    }
    boolean buy(AiContext c,CrimsonEconomy e,List<OrderableUnit> own,List<OrderableUnit> crew,
               List<OrderableUnit> free,List<BaseUnit> seen){
        if(!legal() || z.now<19500)return false;
        int t=z.now;
        if(z.airGuard.local>=18000 || z.response.localGround>=3 || z.response.localAir>=5 || z.airStrike<9)hold=0;
        if(t<check)return t<hold;
        check=t+50;
        boolean sensed=t<defendUntil;
        OrderableUnit launcher=null,defense=null;
        for(var u:z.sites){
            if(u.r()==silo)launcher=u;
            if(u.r()==counter)defense=u;
        }
        if(sensed && defense!=null && defense.ammo<3 && queue(c,defense,ActionType.launchAmmo,null))return true;
        if(launcher!=null && ready(launcher)){
            hold=0;
            if(objective==null || t<fire)return false;
            for(var u:own)if(distance(point(u),objective)<345)return false;
            if(queue(c,launcher,ActionType.launch,objective)){
                fire=t+2400;scan=fire;objective=null;return true;
            }
            if(z.bank>11400 && queue(c,launcher,ActionType.launchAmmo,null))return true;
            if(z.has("seaFinish") && z.sortie.hqCleared && launcher.ammo<1 &&
                 idle(launcher) && z.bank>=2300 && z.cycle.income>240 && z.airStrike>18 &&
                 z.response.localAir<3 && z.response.localGround==0 && t%3900<1000)return true;
            return false;
        }
        if(sensed && defense==null && z.bank>=15500 && !building(crew,counter) &&
            e.place(c,free,seen,z.home,counter,820))return true;
        if(launcher!=null || building(crew,silo) || z.now<69000 || z.cycle.income<235 ||
           objective==null || z.airStrike<10 || z.airGuard.local>17000 || z.response.localAir>=5 ||
           z.response.localGround>=3 || z.workers<2){hold=0;return false;}
        if(t>=report){
            System.out.println("R_BUDGET "+z.p.fieldTeam+" "+t+" "+z.bank+" "+free.size()+" "+hold);
            report=t+2400;
        }
        if(z.bank>=45000 && !free.isEmpty()){
            for(int k=0;k<4;k++){
                float f=-120-(k/2)*135,side=(k%2==0?1:-1)*230;
                var at=new PointF(z.home.x+f*z.fx-side*z.fy,z.home.y+f*z.fy+side*z.fx);
                if(e.place(c,free,seen,at,silo,1150)){noSite=0;hold=0;return true;}
            }
            // A packed base may not have room in the four rear construction circles.
            // Check the footprint and path on the broader grid before reserving more funds.
            if(++noSite>=5 && t>=reconsider){
                reconsider=t+250;
                if(z.plots.build(c,free,seen,silo)){noSite=0;hold=0;return true;}
                if(noSite>=10){hold=0;again=t+5400;noSite=0;}
            }
        }
        if(t>=again && z.bank>5200 && z.bank<45000 && !free.isEmpty() && z.airCover>=5){
            hold=t+Math.min(6400,780+Math.round(46f*(45500-z.bank)/z.cycle.income));again=hold+2500;
        }
        return t<hold;
    }
}
