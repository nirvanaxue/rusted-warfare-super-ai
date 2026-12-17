package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.air.AmphibiousJet;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.Engagement.*;

/** Bounded order ownership: a few seconds for a volley or a relief move.
 * No target is retained when sight breaks. Other units stay with the existing controller. */
final class Maneuver {
    final Town z;
    private final Set<Long> group=new HashSet<>(), fall=new HashSet<>();
    private final Map<Long,Integer> dives=new HashMap<>();
    private int move,until,refresh,next,now,sent;
    private PointF center;
    private final boolean enabled;
    private boolean teamOnly,measured;
    private final boolean steady;
    private boolean brief;
    private int began,raiders;
    private final Set<Long> pulled=new HashSet<>();
    private final MoveNet selector;
    Maneuver(Town z){
        this.z=z;
        steady=z.has("seaSteady");
        brief=z.has("seaCycle");
        teamOnly=z.has("seaTeamplay");measured=z.has("seaMeasured");
        enabled=z.has("seaManeuver") || measured || z.has("seaFrontline") || teamOnly;
        selector=enabled?new MoveNet():null;
    }
    private int choose(Engagement e){
        if(selector==null)return 0;
        int mask=e.mask;
        double threshold=selector.floor;
        if(steady && z.field.lane){
            // Do not let a scouting or screening assignment break up the first
            // ore race. Later require another shooter able to cover the handoff.
            if(now<20100 || z.p.baseThreat() || e.x[30]<.46f || e.squad.size()<3 ||
               e.x[61]>0 || e.x[44]==0 || e.x[42]==0 && e.x[58]==0)return 0;
            mask&=(1<<FOCUS)|(1<<RELAY)|(1<<COVER)|(1<<RANGE);
            if(e.x[41]==0)mask&=~(1<<RELAY);
            if(e.x[47]==0)mask&=~(1<<COVER);
            threshold=Math.max(.156,threshold);
        }
        if(measured){
            if(z.p.baseThreat() || e.squad.size()<2 || now<8400)return 0;
            threshold=Math.max(threshold,.115);
            if(e.x[60]>0 || e.x[30]<.66f)mask&=~(1<<INTERDICT);
        }
        if(z.has("seaFrontline")){
            if(now<10500 || z.p.baseThreat() || e.squad.size()<2 || e.x[42]==0 && e.x[44]==0)return 0;
            mask&=(1<<RELAY)|(1<<RANGE)|(1<<COVER)|(1<<FOCUS);
            threshold=Math.max(.05,threshold*.8);
        }
        if(teamOnly){
            // Do not break up opening scouts, the last defense or the main assault.
            if(now<14400 || e.squad.size()<2 || z.response.localAir>=4 || z.response.localGround>=5 ||
               z.p.baseThreat() || e.x[61]>0 || e.x[30]<.40f || e.x[30]>6 ||
               now>=78000 && z.airStrike>28 || z.sortie.hqCleared)return 0;
            // Require a concrete handoff: fire support, an active duel or aircraft in contact.
            boolean wing=e.x[47]>0 && e.x[58]>0;
            boolean shield=e.x[39]>0 && (e.x[40]<.68f || e.x[43]>=.5f);
            boolean gunline=e.x[52]>0 && (e.x[45]+e.x[46]+e.x[55]>0);
            if(!wing && !shield && !gunline && e.x[41]==0)return 0;
            if(e.x[41]==0 && e.x[44]==0 && e.x[30]>1f)return 0;
            if(!wing)mask&=~(1<<COVER);
            if(e.x[41]==0 && !shield)mask&=~(1<<RELAY);
            if(!gunline)mask&=~(1<<RANGE);
            if(e.x[60]>0 || e.x[41]>.34f || e.x[33]<-.2f)mask&=~(1<<INTERDICT);
            threshold=Math.max(.074,threshold);
        }
        if(selector.actions==11)mask|=(mask&124)<<5;
        if(steady && z.field.lane && selector.actions==11 && e.x[45]>=.5f)mask&=~(1<<RELAY);
        if(teamOnly && selector.actions==11){
            mask&=~(1<<DIVE);
            if(e.x[45]>=.5f && e.x[65]>=.5f)mask&=~(1<<RELAY);
        }
        double[] scores=selector.score(e.x);
        int choice=selector.choose(scores,mask,threshold);
        if(choice>0)System.out.println("B_MOVE "+z.p.fieldTeam+" "+now+" "+choice+" "+Math.round(scores[choice]*1000)+" "+e.squad.size()+" "+e.mask);
        if(selector.actions==11){
            brief=choice>=7;
            if(brief)return choice-5;
        }
        return choice;
    }
    List<OrderableUnit> apply(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!enabled)return army;
        now=c.tick();
        if(!dives.isEmpty())surface(c,army,seen);
        if(now>=until || group.isEmpty()){
            group.clear();
            if(now<next || now<2400 || seen.isEmpty())return army;
            next=now+100;
            Engagement e=Engagement.sample(z,army,seen,c);
            if(e==null)return army;
            move=choose(e);
            if(move<=0 || !e.legal(move))return army;
            prepare(e);
        }
        if(group.isEmpty())return army;
        if(brief && distance(z.home,center)>860 && z.p.baseThreat()){group.clear();return army;}
        if(now<refresh)return army.stream().filter(u->!group.contains(u.objectId)).toList();
        refresh=now+50;
        var targets=new ArrayList<OrderableUnit>();
        for(var v:seen)if(v instanceof OrderableUnit a && !v.isDead && v.transportContainer==null && distance(point(v),center)<540)targets.add(a);
        if(targets.isEmpty()){group.clear();return army;}
        var left=new ArrayList<OrderableUnit>();
        Map<Long,Float> committed=new HashMap<>();
        for(var u:army){
            if(!group.contains(u.objectId)){left.add(u);continue;}
            if(!act(c,u,targets,committed)){
                group.remove(u.objectId);left.add(u);
            }
        }
        return left;
    }
    private void prepare(Engagement e){
        group.clear();fall.clear();sent=0;center=e.contact;
        began=now;pulled.clear();raiders=0;
        until=now+switch(move){case FOCUS->225;case RELAY->300;case RANGE->300;case COVER->325;case INTERDICT->275;default->150;};
        next=until+(steady && z.field.lane?950:teamOnly?790:measured?530:300);refresh=0;
        int limit=Math.min(16,e.squad.size());
        for(var u:e.squad){
            if(group.size()>=limit)break;
            if(move==DIVE && !(u instanceof AmphibiousJet))continue;
            if(move==COVER && !hitsAir(u))continue;
            group.add(u.objectId);
        }
        if(brief && move==DIVE && group.size()>1){
            var decoy=e.squad.stream().filter(u->group.contains(u.objectId))
                    .max(Comparator.comparingDouble(u->pressure(u,e.battle.foes))).orElse(null);
            group.clear();
            if(decoy!=null)group.add(decoy.objectId);
        }
        if(move==RELAY || move==COVER){
            var rank=new ArrayList<>(e.squad);
            rank.sort(Comparator.comparingDouble(u->-pressure(u,e.battle.foes)));
            for(var u:rank){
                if(fall.size()>=Math.max(1,group.size()/4) || fall.size()+1>=group.size())break;
                if(group.contains(u.objectId) && pressure(u,e.battle.foes)>.16f){
                    if(brief){
                        long aiming=e.battle.foes.stream().filter(v->v.attackTarget==u && v.isWithinEngagementRange(u)).count();
                        if(aiming==0 || aiming<2 && Clash.life(u)>.73f)continue;
                        boolean backup=e.squad.stream().anyMatch(p->p!=u && gap(p,u)<245 && Clash.life(p)>.54f &&
                                e.battle.foes.stream().anyMatch(v->p.canAttackUnitType(v) && gap(p,v)<=p.getEngagementRange(v)+45));
                        if(!backup)continue;
                    }
                    fall.add(u.objectId);
                }
            }
        }
    }
    private float pressure(OrderableUnit u,List<OrderableUnit> seen){
        float cost=1-Clash.life(u);
        if(u.unitShieldMax>10)cost+=.45f*(1-u.shield/u.unitShieldMax);
        if(missile(z,u) && u.currentEnergy<1)cost+=.9f;
        for(var v:seen)if(v.canAttack() && v.attackTarget==u && v.canAttackUnitType(u) && v.isWithinEngagementRange(u))cost+=.37f;
        return cost;
    }
    private void issued(){sent++;}
    private boolean steer(AiContext c,OrderableUnit u,float dx,float dy,float range,float side){
        float len=Math.max(1,(float)Math.hypot(dx,dy));dx/=len;dy/=len;
        for(float angle:new float[]{0,.45f,-.45f,.9f,-.9f}){
            float ca=(float)Math.cos(angle),sa=(float)Math.sin(angle);
            float x=dx*range-dy*side,y=dy*range+dx*side;
            float px=u.posX+x*ca-y*sa,py=u.posY+x*sa+y*ca;
            if(px<18 || py<18 || px>2*z.p.center.x-18 || py>2*z.p.center.y-18 || !c.canReach(u,px,py))continue;
            if(u.i() && z.p.noFly(new PointF(px,py),20))continue;
            var wp=u.getCurrentWaypoint();
            if(wp==null || wp.getCommandType()!=UnitCommandType.move || Math.hypot(px-wp.getTargetX(),py-wp.getTargetY())>62){
                c.orders().move(px,py,u);issued();
            }
            return true;
        }
        return false;
    }
    private boolean act(AiContext c,OrderableUnit u,List<OrderableUnit> targets,Map<Long,Float> committed){
        if(!ready(u) || u.isDead || u.transportContainer!=null || z.sortie.committed(u.objectId))return false;
        if(move==DIVE)return submerge(c,u,targets);
        float sign=(u.objectId&1)==0?1:-1;
        if(fall.contains(u.objectId)){
            int remaining=until-now;
            float dx=u.posX-center.x,dy=u.posY-center.y;
            if(brief){
                if(pulled.contains(u.objectId) && now-began<90)return true;
                for(var v:targets)if(v.attackTarget==u && v.isWithinEngagementRange(u)){
                    dx=u.posX-v.posX;dy=u.posY-v.posY;break;
                }
                if(!pulled.contains(u.objectId) && steer(c,u,dx,dy,u.i()?98:49,sign*(u.i()?58:17))){
                    pulled.add(u.objectId);return true;
                }
                fall.remove(u.objectId);
                if(Clash.life(u)<.25f)return false;
            }else{
            if(remaining>155 && (pressure(u,targets)>.12f || remaining>=235)){
                float gap=(float)Math.hypot(dx,dy);
                if(gap<22){dx=z.home.x-u.posX;dy=z.home.y-u.posY;}
                if(steer(c,u,dx,dy,move==COVER?148:96,sign*(move==COVER?88:22)))return true;
            }
            if(Clash.life(u)<.32f && remaining<165)return false;
            fall.remove(u.objectId);
            }
        }
        if(brief && move!=FOCUS && move!=INTERDICT && u.r()==AiUnits.mechMinigun() &&
           u.attackTarget!=null && targets.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget) &&
           u.movementLevels.length>1 && u.movementLevels[1].speed>=45)return true;
        OrderableUnit best=null,threat=null;
        double top=-1e9,closest=1e9;
        for(var v:targets){
            float d=gap(u,v);
            if(v.canAttack() && v.canAttackUnitType(u) && d-v.getEngagementRange(u)<closest){
                threat=v;closest=d-v.getEngagementRange(u);
            }
            if(!u.canAttackUnitType(v))continue;
            boolean repair=worker(v) && v.getCurrentWaypoint()!=null && v.getCurrentWaypoint().getCommandType()==UnitCommandType.repair;
            if(move==INTERDICT && !(worker(v)||v.r().isBuildingUnit() && !ready(v)))continue;
            if(move==COVER && !v.i())continue;
            float excess=d-u.getEngagementRange(v);
            if(brief && move==INTERDICT){
                if(excess>55 || raiders>=2 && !pulled.contains(u.objectId))continue;
                if(excess>5 && (Clash.life(u)<.70f || z.p.covered(point(v),35)))continue;
                if(!worker(v) && v.buildProgress<.45f)continue;
            }
            if(excess>(move==INTERDICT || move==COVER?188:128))continue;
            if(excess>0 && !u.i() && !c.canReach(u,v.posX,v.posY))continue;
            if(excess>0 && u.i() && z.p.noFly(point(v),36) && !hitsAir(v))continue;
            float hp=v.currentHealth+v.shield;
            float claimed=committed.getOrDefault(v.objectId,0f);
            double score=(excess<=0?240:0)-Math.max(0,excess)*2.2-.42*d-Math.min(hp,2000)*.04+
                    (repair?275:worker(v)?155:0)+(Clash.focus(v)?140:0)+(v.canAttack() && v.canAttackUnitType(u)?160:0)+
                    (u.attackTarget==v?52:0)+(hitsGround(v)&&v.i()&&guard(u)?175:0)+
                    (hp<=120?90:0)+(1-Clash.life(v))*125+(claimed>0?78:0)-(claimed>=hp?630:0);
            if(move==COVER && v.attackTarget!=null && fall.contains(v.attackTarget.objectId))score+=260;
            if(score>top){top=score;best=v;}
        }
        if(move==RANGE && threat!=null && !threat.r().isBuildingUnit() && u.canAttackUnitType(threat)){
            float superior=u.getEngagementRange(threat)-threat.getEngagementRange(u);
            float d=gap(u,threat);
            boolean escape=superior>=28 && closest<Math.min(58,superior-8) ||
               superior>=-10 && d<u.getEngagementRange(threat)*.68f && (u.m()>=210 || Clash.life(u)<.76f);
            if(brief){
                if(pulled.contains(u.objectId) && now-began<125)return true;
                if((superior<42 || closest>35 || pulled.contains(u.objectId)) && u.r()!=AiUnits.mechArtillery())escape=false;
            }
            if(escape && steer(c,u,u.posX-threat.posX,u.posY-threat.posY,
                      Math.min(brief?72:110,Math.max(42,u.getEngagementRange(threat)-d-12)),sign*28)){
                if(brief)pulled.add(u.objectId);
                return true;
            }
        }
        if(best==null)return false;
        if(move==INTERDICT && brief && pulled.add(u.objectId))raiders++;
        if(missile(z,u) && u.currentEnergy<1)return false;
        committed.merge(best.objectId,bruiser(u)?105f:guard(u)?50f:80f,Float::sum);
        var wp=u.getCurrentWaypoint();
        if(wp==null || wp.getCommandType()!=UnitCommandType.attack || wp.getTargetUnit()!=best){
            c.orders().attack(best,u);issued();
        }
        return true;
    }
    private boolean submerge(AiContext c,OrderableUnit u,List<OrderableUnit> targets){
        if(!(u instanceof AmphibiousJet jet) || !jet.isOverWater())return false;
        if(dives.containsKey(u.objectId))return true;
        boolean exposed=false;
        for(var v:targets){
            if(v.canAttackSubmergedUnits() && v.canAttack() && gap(u,v)<v.m()+120)return false;
            if(hitsAir(v) && gap(u,v)<v.m()+60)exposed=true;
        }
        if(!exposed || !AmphibiousJet.z.canAfford(jet,false))return false;
        if(brief && targets.stream().noneMatch(v->v.attackTarget==u && v.isWithinEngagementRange(u)) &&
           Clash.life(u)>.5f)return false;
        c.orders().action(AmphibiousJet.z.getActionId(),u);issued();
        dives.put(u.objectId,now);return true;
    }
    private void surface(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        for(var u:army)if(u instanceof AmphibiousJet jet && dives.containsKey(u.objectId)){
            int age=now-dives.get(u.objectId);if(age<110)continue;
            boolean safe=true,asw=false;
            for(var v:seen)if(v instanceof OrderableUnit b && b.canAttack() && gap(b,u)<b.m()+85){
                if(hitsAir(b))safe=false;
                if(b.canAttackSubmergedUnits())asw=true;
            }
            if(!jet.Q()){if(age>230)dives.remove(u.objectId);continue;}
            if(age>=470 || asw || age>=165 && safe){
                if(AmphibiousJet.y.canAfford(jet,false)){
                    c.orders().action(AmphibiousJet.y.getActionId(),jet);issued();dives.remove(u.objectId);
                }
            }else if(age%150==0)steer(c,u,z.home.x-u.posX,z.home.y-u.posY,185,0);
        }
        dives.values().removeIf(t->now-t>1200);
    }
}
