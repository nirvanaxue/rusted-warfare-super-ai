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

// Controlled units only. Each focus entry is authorized by the unit's own current line of sight.
final class Formation {
    final Reserve funds;
    final Burst burst;
    final Ferry lift;
    final Town z;
    final int id,mask;
    final UnitType mammoth=AiUnits.resolve("c_mammothTank"),gun=AiUnits.mechMinigun();
    final Map<Long,Integer> back=new HashMap<>(),release=new HashMap<>();
    final Map<Long,Float> previous=new HashMap<>();
    final Map<Long,Long> targets=new HashMap<>();
    static final Map<Integer,Board> channels=new HashMap<>();
    static class Board{
        int tick=-1000;
        final Map<Long,Float> promise=new HashMap<>();
        final Map<Long,Integer> marks=new HashMap<>();
        void clear(int t){if(t!=tick){tick=t;promise.clear();marks.clear();}}
    }
    int now,assembly,recover,start,goalSize,press,refresh,traceAt;
    PointF goal,stage;
    final Set<Long> held=new HashSet<>();
    Formation(Town town){
        z=town;id=z.p.fieldTeam;lift=new Ferry(this);burst=new Burst(this);funds=new Reserve(this);
        int style=MobileBoard.CHOICE;
        mask=style>=100 && MobileBoard.enabled(id)?style-100:0;
    }
    boolean has(int flag){return (mask&flag)!=0;}
    static float gap(BaseUnit a,BaseUnit b){return (float)Math.hypot(a.posX-b.posX,a.posY-b.posY);}
    boolean ok(OrderableUnit u){return ready(u) && u.transportContainer==null && !u.isDead && !u.r().isBuildingUnit()
        && !worker(u) && u.canExecuteMovementCommands() && u.canAttack() && !z.sortie.committed(u.objectId);}
    boolean safe(AiContext c,OrderableUnit u,PointF at,List<BaseUnit> seen){
        if(at.x<30 || at.y<30 || at.x>z.p.center.x*2-30 || at.y>z.p.center.y*2-30 ||
            !c.canReach(u,at.x,at.y) || z.channel.unsafe(point(u),at,airborne(u),18))return false;
        for(var q:seen)if(q instanceof OrderableUnit b && b.canAttack() && b.canAttackUnitType(u) &&
             distance(at,point(b))<b.getEngagementRange(u)+15 && distance(at,point(b))+6<gap(u,b))return false;
        return true;
    }
    boolean kite(AiContext c,OrderableUnit u,List<OrderableUnit> army,List<BaseUnit> seen){
        if(u.r()!=gun)return false;
        OrderableUnit target=null;float best=320;int friends=0;
        float then=previous.getOrDefault(u.objectId,u.shield);
        previous.put(u.objectId,u.shield);
        for(var q:army)if(q!=u && q.canAttack() && !airborne(q) && gap(u,q)<260)friends++;
        boolean cracked=then-u.shield>65 && u.shield<400 && friends>0;
        for(var e:seen)if(e instanceof OrderableUnit v && v.canAttack() && v.canAttackUnitType(u) &&
            u.canAttackUnitType(v) && !v.r().isBuildingUnit()){
            float d=gap(u,v);
            if(d<best && (v.r()==mammoth || cracked && v.attackTarget==u && u.getEngagementRange(v)>=v.getEngagementRange(u))){
                best=d;target=v;
            }
        }
        if(target==null)return false;
        float own=u.getEngagementRange(target),threat=target.getEngagementRange(u);
        if(best<25 || best>own+32 || own<threat+8 && !cracked)return false;
        if(friends>=2 && target.attackTarget!=u && best>threat+4 && !cracked && target.r()!=mammoth)return false;
        boolean pursuing=target.attackTarget==u || best<threat+7;
        if(target.currentHealth<155 && u.isWithinEngagementRange(target) && (u.shield>180 || u.currentHealth>180))return false;
        int end=back.getOrDefault(u.objectId,-1);
        boolean alone=has(64) && friends==0;
        float threshold=alone?threat+16:threat+8;
        if(best<threshold && (pursuing || cracked) || cracked && best<own){
            if(now<end && u.getCurrentWaypoint()!=null)return true;
            float dx=(u.posX-target.posX)/best,dy=(u.posY-target.posY)/best;
            float length=Math.min(116,Math.max(cracked?42:26,own-best+(alone?16:5)));
            for(int side:new int[]{0,-28,28}){
                PointF dest=new PointF(u.posX+dx*length-dy*side,u.posY+dy*length+dx*side);
                if(!safe(c,u,dest,seen))continue;
                c.orders().move(dest.x,dest.y,u);back.put(u.objectId,now+(length>60?90:45));
                return true;
            }
        }
        if(best>=threat+3 && best<=own && target.r()==mammoth){
            if(u.attackTarget!=target && now>=release.getOrDefault(u.objectId,0)){
                c.orders().attack(target,u);release.put(u.objectId,now+70);
            }
            return true;
        }
        return now<end;
    }
    float worth(OrderableUnit v){
        UnitType r=v.r();float price=Math.max(100,r.c());
        if(worker(v)){
            var w=v.getCurrentWaypoint();
            boolean busy=w!=null && (w.getCommandType()==UnitCommandType.build || w.getCommandType()==UnitCommandType.repair);
            return (busy?2450:1350)+(now<17100?1000:0);
        }
        if(r==AiUnits.commandCenter())return v.currentHealth<700?2400:90;
        if(v.canAttack() && v.r().isBuildingUnit())return 1400+(r==z.gun3 || r==z.aa3?990:0)+(1-Clash.life(v))*700;
        if(z.factory(r) || r==AiUnits.seaFactory())return 1370;
        if(Dispatch.isMine(v))return 870;
        return v.canAttack()?Math.min(2800,640+price*.32f):270;
    }
    boolean focus(AiContext c,OrderableUnit u,List<BaseUnit> seen,Board board,int force){
        float top=0;OrderableUnit winner=null;float shot=0;
        for(var e:seen)if(e instanceof OrderableUnit v && !v.isDead && v.transportContainer==null && u.canAttackUnitType(v)){
            float d=gap(u,v),reach=u.getEngagementRange(v);
            boolean valuable=worker(v) || v.currentHealth+v.shield<=170 && v.r().c()>=1200;
            if(d>reach+(valuable?68:18))continue;
            if(d>reach && (z.channel.unsafe(point(u),point(v),airborne(u),0) || !c.canReach(u,v.posX,v.posY)))continue;
            if(v.r()==AiUnits.commandCenter() && force<8 && v.currentHealth>650)continue;
            float hp=Math.max(1,v.currentHealth+v.shield);
            float promised=board.promise.getOrDefault(v.objectId,0f);
            if(promised>hp*1.18f)continue;
            float strength=Math.min(320,Math.max(42,Clash.power(u)*.075f));
            boolean danger=v.canAttack() && v.canAttackUnitType(u);
            float score=worth(v)+Math.min(1050,Math.max(0,1-Clash.life(v))*1250)+(danger?490:0)
                    +(hp-promised<strength*1.5f?580:0)+(board.marks.containsKey(v.objectId)?500:0)
                    -(d>reach?360:0)-d*.84f;
            if(u.attackTarget==v)score+=245;
            if(worker(v) && (now<15000 || v.getCurrentWaypoint()!=null) && d<reach+34)score+=1550;
            if(u.r()==gun && u.attackTarget==v && u.isWithinEngagementRange(v))score+=295;
            if(score>top){top=score;winner=v;shot=strength;}
        }
        if(winner==null || top<900)return false;
        if(u.attackTarget!=null && u.attackTarget!=winner && now<release.getOrDefault(u.objectId,0) &&
           seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget) && !worker(winner) &&
           targets.getOrDefault(u.objectId,-1L)==u.attackTarget.objectId)return true;
        if(force<3 && !worker(winner) && top<2100)return false;
        if(winner.r().isBuildingUnit() && winner.canAttack() && winner.canAttackUnitType(u) && force<4 &&
            winner.currentHealth>580 && u.getEngagementRange(winner)<winner.getEngagementRange(u))return false;
        board.promise.merge(winner.objectId,shot,Float::sum);board.marks.put(winner.objectId,id);
        if(now>=release.getOrDefault(u.objectId,0) || targets.getOrDefault(u.objectId,-1L)!=winner.objectId){
            if(u.attackTarget!=winner || !u.isWithinEngagementRange(winner))c.orders().attack(winner,u);
            targets.put(u.objectId,winner.objectId);release.put(u.objectId,now+125);
        }
        return true;
    }
    List<OrderableUnit> field(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(mask==0 || army.isEmpty())return army;
        now=c.tick();
        if(now>=refresh){refresh=now+950;back.values().removeIf(q->q<now);release.values().removeIf(q->q<now);
            previous.keySet().removeIf(k->army.stream().noneMatch(u->u.objectId==k));
            targets.keySet().retainAll(release.keySet());}
        var board=channels.computeIfAbsent(c.team().teamColorId,x->new Board());board.clear(now);
        var spare=new ArrayList<OrderableUnit>();var main=new ArrayList<OrderableUnit>();
        int budget=56;
        for(var u:army){
            if(lift.owns(u) || u.transportContainer!=null)continue;
            if(has(2) && ok(u) && seen.size()>0 && u.r()!=gun && !airborne(u) && u.r().c()<550 && army.size()<4){
                spare.add(u);continue;
            }
            if(!ok(u)){spare.add(u);continue;}
            if(!has(512) && has(2) && army.size()>1 && u.canAttackSurfaceUnits() && !z.job.under &&
                seen.stream().anyMatch(v->worker(v) && v instanceof OrderableUnit a && u.canAttackUnitType(a) &&
                  gap(u,a)<=u.getEngagementRange(a)+48 && (now<15000 || a.getCurrentWaypoint()!=null)) &&
                  focus(c,u,seen,board,army.size()))continue;
            if(has(1)&&kite(c,u,army,seen))continue;
            if(!has(512) && has(2) && budget>0 && !seen.isEmpty() && focus(c,u,seen,board,army.size())){budget--;continue;}
            if(has(4) && !airborne(u) && hitsGround(u) && u.getMovementType()!=UnitMovementType.WATER && Clash.life(u)>.44f && !z.p.baseThreat())main.add(u);
            else spare.add(u);
        }
        if(!main.isEmpty())pack(c,main,seen,spare);
        return spare;
    }
    void pack(AiContext c,List<OrderableUnit> fighters,List<BaseUnit> seen,List<OrderableUnit> spare){
        if(!has(4) || now<recover || fighters.size()<4 || z.p.baseThreat()){spare.addAll(fighters);return;}
        var group=new ArrayList<OrderableUnit>();int walls=0;
        PointF aim=null;float best=-1e9f;
        for(var v:seen)if(v instanceof OrderableUnit a && v.r().isBuildingUnit() && (v.canAttack() || z.factory(v.r()) || Dispatch.isMine(v))){
            if(v.canAttack() && hitsGround(v))walls++;
            float score=worth(a)-.35f*distance(z.home,point(v));
            if(score>best){aim=point(v);best=score;}
        }
        if(aim!=null)goal=aim;
        if(goal==null || z.p.route.visible(c,goal) && aim==null)goal=z.enemy;
        if(!z.job.enabled || z.job.geo[14]<.5f || now<press && held.isEmpty()){spare.addAll(fighters);return;}
        boolean wall=walls>=2 || z.channel.wall;
        if(has(512) && now>=press){
            int count=0;
            for(var h:z.channel.forts.values())if(!h.hq() && h.ground() && now-h.tick()<7800 && distance(h.at(),goal)<780)count++;
            if(count<3 || !z.channel.advanced || now<9500 || fighters.size()<9 || z.intent.lockUntil>now ||
               fighters.stream().anyMatch(u->distance(point(u),goal)<735)){
                spare.addAll(fighters);start=0;return;
            }
        }
        for(var u:fighters){
            if(u.attackTarget!=null && seen.contains(u.attackTarget)&&u.isWithinEngagementRange(u.attackTarget)){
                spare.add(u);continue;
            }
            if(!LandNavigation.reachesNear(c,u,goal,155)){spare.add(u);continue;}
            group.add(u);
        }
        if(!wall && now>press){spare.addAll(group);return;}
        if(group.size()<5 || !wall && group.size()<10 && now>press){spare.addAll(group);return;}
        if(now<press){
            for(var u:group)if(!held.contains(u.objectId))spare.add(u);
            return;
        }
        if(start==0){
            start=now;float d=Math.max(1,distance(goal,z.home));
            float gap=Math.min(1000,d*.43f);
            stage=new PointF(z.home.x+(goal.x-z.home.x)*gap/d,z.home.y+(goal.y-z.home.y)*gap/d);
            goalSize=Math.max(10,Math.min(32,8+3*walls+(z.channel.wall?4:0)));
        }
        float x=0,y=0;for(var u:group){x+=u.posX;y+=u.posY;}
        PointF center=new PointF(x/group.size(),y/group.size());
        int near=0;for(var u:group)if(distance(point(u),center)<440)near++;
        boolean tight=near>=group.size()*.66;
        float strength=0,debt=0;
        for(var u:group)strength+=(u.r()==gun?2.25f:u.r()==z.p.laser?1.7f:Math.min(1.75f,Math.max(.3f,u.r().c()/1200f)))*Clash.life(u);
        for(var h:z.channel.forts.values())if(!h.hq()&& h.ground() && now-h.tick()<9000 && distance(h.at(),goal)<910)
            debt+=h.top()?1:.67f;
        if(debt>=1.5f){
            float chance=Outcome.test(strength,debt,tight);
            goalSize=Math.max(8,Math.min(48,Math.round(Outcome.need(debt)*group.size()/Math.max(1,strength))));
        }
        if((group.size()>=goalSize && tight || now-start>2000 && group.size()>=8 && !wall ||
           now-start>3300 && group.size()>=Math.max(11,goalSize-3) && near>=8)){
            held.clear();for(var u:group)held.add(u.objectId);
            c.orders().attackMove(goal.x,goal.y,group.toArray(new OrderableUnit[0]));
            press=now+Math.min(2800,600+(int)(distance(center,goal)*1.35));start=0;
            return;
        }
        if(now-start>=(has(512)?1400:Math.min(7800,3400+goalSize*110)) || !c.canReach(group.get(0),stage.x,stage.y) || z.channel.unsafe(stage,stage,false,80)){
            start=0;recover=now+1850;spare.addAll(group);return;
        }
        if(now>=traceAt){
            traceAt=now+185;var moving=new ArrayList<OrderableUnit>();
            for(var u:group)if(distance(point(u),stage)>185 && c.canReach(u,stage.x,stage.y))moving.add(u);
            if(!moving.isEmpty())c.orders().move(stage.x,stage.y,moving.toArray(new OrderableUnit[0]));
        }
    }
}
