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

/** Retain part of the fleet at a safe rally. Let it fight on contact and release it on losses. */
final class Muster {
    final Town z;
    final boolean join;
    private final Group air=new Group(true),land=new Group(false);
    final Map<Long,Integer> expires=new HashMap<>();
    private final Map<Long,PointF> publicTargets=new LinkedHashMap<>();
    private final Map<Long,Integer> lastSeen=new HashMap<>();
    private final Map<Long,Integer> value=new HashMap<>();
    private int refresh;
    Muster(Town t){z=t;join=t.has("seaMuster") || t.has("seaForm") || t.press || t.hold;}
    List<OrderableUnit> concentrate(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!z.sortiePlan.massed || !z.sortiePlan.lineFight() && land.members.isEmpty() && air.members.isEmpty())return army;
        return group(c,army,seen);
    }
    List<OrderableUnit> manage(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!join || z.now<(z.press?4200:z.hold?1800:9300))return army;
        if(z.has("seaForm") && z.now<21000)return army;
        if(z.careful && z.now<24000 && z.attack<13)return army;
        if(z.careful && z.now<38500 && z.p.incomeCount<4 && z.fabs<3)return army;
        return group(c,army,seen);
    }
    private List<OrderableUnit> group(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(z.now>=refresh){
            refresh=z.now+175;
            expires.entrySet().removeIf(e->e.getValue()<z.now);
            publicTargets.entrySet().removeIf(e->lastSeen.get(e.getKey())+6200<z.now ||
                    z.p.route.visible(c,e.getValue()) && seen.stream().noneMatch(u->u.objectId==e.getKey()));
            for(var e:seen) if(e.r().isBuildingUnit()){
                int score=e.r()==AiUnits.commandCenter()?1150:z.generator(e.r())?1040:z.factory(e.r())?950:
                                Dispatch.isMine(e)?760:0;
                if(score>0){publicTargets.put(e.objectId,point(e));lastSeen.put(e.objectId,z.now);value.put(e.objectId,score);}
            }
            lastSeen.keySet().retainAll(publicTargets.keySet());
            value.keySet().retainAll(publicTargets.keySet());
        }
        var ground=land.turn(c,army,seen);
        return air.turn(c,ground,seen);
    }
    private final class Group {
        final boolean flight;
        final Set<Long> members=new LinkedHashSet<>(),support=new LinkedHashSet<>();
        final Map<Long,Float> dealt=new HashMap<>();
        PointF ready,goal,approach;
        int next,formed,phase,until,started,initial,stalls,wave,commandAt;
        float score;boolean reached;
        Group(boolean air){flight=air;}
        boolean matches(OrderableUnit u){
            if(airborne(u)!=flight || !u.canAttackSurfaceUnits() || u.getMovementType()==UnitMovementType.WATER)return false;
            if(z.has("seaForm"))return flight?u.r()==z.missile:u.r()==z.heavy;
            if(flight)return u.r()==z.missile || u.r()==z.p.jet || u.r()==z.strike || u.r()==AiUnits.resolve("bomber");
            if(z.sortiePlan.massed && (u.r()==AiUnits.mechMissile() || u.r()==AiUnits.plasmaTank() ||
                    u.r()==z.p.shield || u.r()==UnitTypeEnum.tank))return true;
            return u.r()==z.heavy || u.r()==AiUnits.mechMinigun() || u.r()==z.p.laser || u.r()==AiUnits.mechFlame();
        }
        PointF nearby(AiContext c,OrderableUnit u,PointF q){
            if(q==null)return null;
            return MechPlaybook.reachableNear(c,u,q,List.of(),180);
        }
        PointF rally(AiContext c,OrderableUnit u){
            float forward=Math.min(z.span*.26f,flight?380:510);
            for(float d:new float[]{forward,215,110})for(int k:new int[]{0,1,-1,2,-2}){
                float x=z.home.x+z.fx*d+z.fy*k*120,y=z.home.y+z.fy*d-z.fx*k*120;
                if(x<50 || y<50 || x>z.p.center.x*2-50 || y>z.p.center.y*2-50)continue;
                if(z.sortiePlan.massed && z.channel.unsafe(new PointF(x,y),new PointF(x,y),flight,95))continue;
                if(c.canReach(u,x,y) && (!flight || !z.p.noFly(new PointF(x,y),100)))return new PointF(x,y);
            }
            return null;
        }
        PointF destination(AiContext c,OrderableUnit u){
            double best=-Double.MAX_VALUE;
            PointF chosen=null;
            for(var item:publicTargets.entrySet()){
                PointF q=item.getValue();
                float d=distance(z.home,q);
                if(d<610 || nearby(c,u,q)==null)continue;
                int cover=0;
                for(var s:z.p.contacts())if(s.building() && (flight?s.aa():s.tower()) && distance(s.at(),q)<s.reach()+170)cover++;
                double reward=value.get(item.getKey())-.11*distance(point(u),q)-230*Math.min(5,cover);
                if(best<reward){chosen=q;best=reward;}
            }
            return nearby(c,u,chosen==null?z.enemy:chosen);
        }
        void clear(int t,String result,boolean urgent){
            if(phase>0){
                System.out.println("TOWN_RETURN "+z.p.fieldTeam+" "+t+" "+flight+" "+result+" "+reached+" "+(int)score+" "+initial);
                stalls=!reached && score<initial*500?stalls+1:0;
            }
            phase=0;members.clear();support.clear();dealt.clear();
            formed=0;goal=ready=approach=null;
            next=t+(urgent?540:1080);
        }
        List<OrderableUnit> turn(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
            int t=z.now;
            boolean tight=z.sortiePlan.massed;
            int belt=z.sortiePlan.fort(flight);
            if(tight && members.isEmpty() && (belt<2 || !z.sortiePlan.lineFight()))return army;
            boolean alarm=z.p.baseThreat() || t-z.warning<650 && distance(z.home,new PointF(z.sx,z.sy))<680;
            if(alarm){
                if(!members.isEmpty())clear(t,"return",true);
                return army;
            }
            if(t<next && members.isEmpty())return army;
            if(!flight && z.p.islands)return army;
            int target=flight ? (z.hold?65:Math.min(64,10+z.topFabs*2+z.fabs/3)) : Math.min(45,8+z.p.incomeCount+z.fabs);
            if(z.press && !flight)target=10+Math.min(22,t/4200);
            if(tight)target=Math.min(flight?26:34, (flight?5:6)+belt*2+Math.min(8,z.field.income/60));
            target+=Math.min(20,stalls*5);
            if(phase==0){
                int skipped=0;
                for(var u:army){
                    if(!matches(u) || u.currentHealth<u.maxHealth*.66f || expires.getOrDefault(u.objectId,0)>t ||
                            distance(point(u),z.home)>Math.min(1450,z.span*.68f) || members.contains(u.objectId))continue;
                    if(!z.hold && skipped++<(tight?0:flight?2:1))continue;
                    if(ready==null)ready=rally(c,u);
                    if(ready==null || !c.canReach(u,ready.x,ready.y))continue;
                    members.add(u.objectId);
                    if(formed==0)formed=t;
                    if(members.size()>=target+8)break;
                }
            }
            if(members.isEmpty())return army;
            List<OrderableUnit> selected=new ArrayList<>();
            int close=0;float value=0;
            for(var u:army)if(members.contains(u.objectId)){
                selected.add(u);
                if(phase==0 && distance(point(u),ready)<285){
                    close++;
                    float weight=u.r()==z.heavy?1.05f:u.r()==AiUnits.mechMinigun()?1.9f:u.r()==AiUnits.mechFlame()?2.7f:
                        u.r()==z.p.laser || u.r()==z.missile?1.8f:u.r()==z.p.jet?.72f:u.r()==UnitTypeEnum.tank?.34f:1f;
                    value+=weight*Clash.life(u);
                }
                if(phase>0){
                    var old=dealt.put(u.objectId,u.totalDamageDealt);
                    if(old!=null)score+=Math.max(0,u.totalDamageDealt-old);
                    if(distance(point(u),goal)<430)reached=true;
                }
            }
            if(selected.isEmpty() || phase>0 && selected.size()*2<initial){
                clear(t,"loss",false);return army;
            }
            if(phase==0){
                members.clear();for(var u:selected)members.add(u.objectId);
                boolean waited=t-formed>(z.hold?13200:flight?4200:2900);
                if(!tight && waited && selected.size()<Math.max(4,target/3)){clear(t,"small",false);return army;}
                boolean readyNow=close>=target || waited;
                if(tight){
                    // A time limit alone never authorizes charging a wall. Reassess if it is no longer visible.
                    readyNow=close>=Math.max(6,target/2) && value>=target ||
                            close>=target+2 && value>=.75f*target;
                    if(!readyNow && t-formed>4400 && (belt<2 || !z.sortiePlan.lineFight())){
                        clear(t,"recon",false);return army;
                    }
                }
                if(readyNow && (!z.hold || t>=36000)){
                    OrderableUnit lead=selected.get(0);
                    goal=destination(c,lead);
                    if(tight && goal!=null && flight && z.channel.unsafe(ready,goal,true,80) && close<target){
                        goal=null;
                        if(t-formed>6000)formed=t-3800;
                        return station(c,army,selected,ready);
                    }
                    if(goal==null){clear(t,"path",false);return army;}
                    started=t;initial=selected.size();phase=2;wave++;
                    score=0;reached=false;until=t+(int)(distance(ready,goal)*(flight?1.75:2.7))+(flight?4100:5800);
                    if(flight && distance(ready,goal)>1800 && (z.p.groundedAA()>1 || stalls>0)){
                        int sign=(wave%2==1?1:-1);
                        float lateral=Math.min(880,.26f*z.span)*sign;
                        var q=new PointF((ready.x+goal.x)/2-z.fy*lateral,(ready.y+goal.y)/2+z.fx*lateral);
                        if(q.x>80 && q.y>80 && q.x<2*z.p.center.x-80 && q.y<2*z.p.center.y-80 &&
                                c.canReach(lead,q.x,q.y) && !z.p.noFly(q,35)){approach=q;phase=1;}
                    }
                    if(flight){
                        int n=Math.min(initial/3,Math.max(0,z.airCover-3));
                        for(var f:army)if(n>0 && airborne(f) && !f.canAttackSurfaceUnits() && f.currentHealth>=f.maxHealth*.65){
                            support.add(f.objectId);n--;
                        }
                    }
                    commandAt=0;
                    System.out.println("TOWN_OUT "+z.p.fieldTeam+" "+t+" "+flight+" "+initial+" "+support.size()+" "+phase);
                }
            }else if(t>=until || reached && z.p.route.visible(c,goal) &&
                      seen.stream().noneMatch(e->e.r().isBuildingUnit() && distance(point(e),goal)<440)){
                for(var u:selected)expires.put(u.objectId,t+2450);
                clear(t,t>=until?"elapsed":"finish",false);return army;
            }
            if(phase==1 && (t-started>5400 ||
                selected.stream().filter(u->distance(point(u),approach)<375).count()*2>=selected.size())){
                phase=2;commandAt=0;
            }
            var left=new ArrayList<OrderableUnit>(army.size());
            var march=new ArrayList<OrderableUnit>();
            if(!support.isEmpty())for(var u:army)if(support.contains(u.objectId))selected.add(u);
            for(var u:army)if(!members.contains(u.objectId) && !support.contains(u.objectId))left.add(u);
            if(t>=commandAt){
                commandAt=t+145;
                PointF q=phase==0?ready:phase==1?approach:goal;
                for(var u:selected){
                    if(u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))continue;
                    if(distance(point(u),q)<(phase==0?175:110))continue;
                    var wp=u.getCurrentWaypoint();
                    if(wp!=null && wp.getCommandType()==UnitCommandType.attackMove &&
                            Math.hypot(wp.getTargetX()-q.x,wp.getTargetY()-q.y)<120)continue;
                    if(c.canReach(u,q.x,q.y))march.add(u);
                }
                for(int i=0;i<march.size();i+=32)c.orders().attackMove(q.x,q.y,
                        march.subList(i,Math.min(i+32,march.size())).toArray(new OrderableUnit[0]));
            }
            return left;
        }
        private List<OrderableUnit> station(AiContext c,List<OrderableUnit> army,List<OrderableUnit> selected,PointF q){
            if(z.now>=commandAt){
                commandAt=z.now+175;
                for(var u:selected)if(distance(point(u),q)>175)c.orders().move(q.x,q.y,u);
            }
            return army.stream().filter(u->!members.contains(u.objectId)).toList();
        }
    }
}
