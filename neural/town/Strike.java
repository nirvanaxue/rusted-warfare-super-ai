package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Active reconnaissance and commitment. Never dereference a target from a previous observation. */
final class Strike {
    private record Mark(long id,PointF at,int when,int rank,float range,float cost) {}
    final Town z;
    final boolean active,edge,large,screen,follow,depth;
    private final Map<Long,Mark> sites=new LinkedHashMap<>();
    private final Set<Long> wing=new HashSet<>();
    boolean committed(long id){return wing.contains(id);}
    private int now,observed,order,depart,deadline,retry,formed,first,routeStep,started,passes;
    private int failed,hqSeen,localRisk,report;
    private PointF objective,via;
    private long target=-1;
    private int role;
    boolean hqCleared;

    private int dispatchSweep;
    private int epoch;
    private boolean clearedSector;
    private List<OrderableUnit> sectors(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!z.has("seaResolve") || !hqCleared || z.airStrike<255 || now<91900 || z.p.baseThreat() || localRisk>57000)return null;
        final int count=16;
        if(!clearedSector){
            wing.clear();objective=null;formed=0;target=-1;clearedSector=true;
        }
        var rest=new ArrayList<OrderableUnit>();
        var cells=new ArrayList<List<OrderableUnit>>();
        for(int i=0;i<count;i++)cells.add(new ArrayList<>());
        for(var u:army){
            if(!strike(u) || !readyNow(u)){rest.add(u);continue;}
            cells.get((int)Math.floorMod(u.objectId,count)).add(u);
        }
        if(now<dispatchSweep)return rest;
        dispatchSweep=now+220;
        epoch=now/2950;
        Set<Long> targeted=new HashSet<>();
        int ordered=0;
        for(int k=0;k<count;k++){
            var part=cells.get(k);
            if(part.isEmpty())continue;
            int cell=(k+7*epoch)%count;
            PointF waypoint=new PointF(z.p.center.x*2*(.5f+cell%4)/4,z.p.center.y*2*(.5f+cell/4)/4);
            PointF pos=point(part.get(0));
            Mark pick=null;double best=7200;
            for(Mark m:sites.values())if(!targeted.contains(m.id)){
                double cost=distance(pos,m.at)+.25*distance(m.at,waypoint)-120*m.rank;
                if(cost<best){best=cost;pick=m;}
            }
            BaseUnit lock=null;
            if(pick!=null){
                targeted.add(pick.id);waypoint=pick.at;
                for(var v:seen)if(v.objectId==pick.id){lock=v;break;}
            }else if(z.p.route.visible(c,waypoint)){
                for(int j=0;j<z.p.pools.size();j++){
                    PointF p=z.p.pools.get((cell+j*7)%z.p.pools.size());
                    if(!z.p.route.visible(c,p)){waypoint=p;break;}
                }
            }
            move(c,part,waypoint,lock,false,seen);
            ordered+=part.size();
        }
        System.out.println("X_SWEEP "+z.p.fieldTeam+" "+now+" "+ordered+" "+targeted.size());
        return rest;
    }
    private boolean confirmed;
    Strike(Town town){
        z=town;
        edge=z.has("seaEdge");large=z.has("seaMassive");screen=z.has("seaScreen");
        active=z.has("seaArc") || edge || large;
        follow=z.has("seaFollow") || z.has("seaDepth");
        depth=z.has("seaDepth");
    }
    private PointF offset(PointF q,float forward,float cross){
        return new PointF(Math.max(42,Math.min(z.p.center.x*2-42,q.x+z.fx*forward-z.fy*cross)),
               Math.max(42,Math.min(z.p.center.y*2-42,q.y+z.fy*forward+z.fx*cross)));
    }
    private int role(BaseUnit u){
        UnitType r=u.r();
        if(r==AiUnits.commandCenter())return 10;
        if(z.factory(r) || r==AiUnits.seaFactory())return 8;
        if(z.generator(r))return 7;
        if(Dispatch.isMine(u))return 5;
        if(hitsAir(u))return 4;
        if(z.post(r))return 2;
        return 1;
    }
    private void watch(AiContext c,List<BaseUnit> seen){
        if(now<observed)return;
        observed=now+75;
        var visible=new HashSet<Long>();
        localRisk=0;
        for(var u:seen){
            if(!u.r().isBuildingUnit()){
                if(follow && worker(u) && distance(point(u),z.home)>580){
                    sites.put(u.objectId,new Mark(u.objectId,point(u),now,9,0,Clash.value(u)));
                    visible.add(u.objectId);
                }
                if(u.canAttack() && u.i() && hitsGround(u) && distance(z.home,point(u))<1330)localRisk+=Math.round(Clash.value(u));
                continue;
            }
            int rank=role(u);
            if(rank==10){hqSeen=now;hqCleared=false;}
            sites.put(u.objectId,new Mark(u.objectId,point(u),now,rank,hitsAir(u)?Clash.range(u):0,Clash.value(u)));
            visible.add(u.objectId);
        }
        sites.values().removeIf(s->{
            if(s.rank==9 && now-s.when>1950){
                if(s.id==target)confirmed=true;
                return true;
            }
            if(now-s.when>21000)return true;
            if(!visible.contains(s.id) && z.p.route.visible(c,s.at) && now-s.when>75){
                if(s.rank==10)hqCleared=true;
                if(s.id==target)confirmed=true;
                return true;
            }
            return false;
        });
    }
    private double exposure(PointF from,PointF to){
        double dx=to.x-from.x,dy=to.y-from.y,den=Math.max(1,dx*dx+dy*dy),cost=0;
        for(var m:sites.values())if(m.range>0){
            double t=Math.max(0,Math.min(1,((m.at.x-from.x)*dx+(m.at.y-from.y)*dy)/den));
            double gap=Math.hypot(from.x+t*dx-m.at.x,from.y+t*dy-m.at.y);
            if(gap<m.range+85)cost+=Math.min(3.4,.65+m.cost/4500)*(gap<=m.range?1:.4);
        }
        return cost;
    }
    private Mark choice(AiContext c,PointF src,int count){
        double min=Double.MAX_VALUE;
        Mark best=null;
        for(Mark m:sites.values()){
            if(m.rank<4 && sites.size()>3 || distance(m.at,z.home)<640)continue;
            double shield=exposure(m.at,m.at);
            double v=distance(src,m.at)*.00045+shield*(edge?.83:.33)-m.rank*.98+Math.min(1,(now-m.when)/9500.);
            if(m.rank==10)v-=(!edge || count>45?14:4);
            if(hqCleared && m.rank==8)v-=8;
            if(follow && hqCleared && m.rank==9)v-=22;
            if(follow && hqCleared && m.rank==4)v-=Math.min(6,failed*1.5);
            if(follow && hqCleared && m.rank==8)v-=6;
            if(m.rank==8 && m.cost>=1500)v-=1;
            if(m.rank==7 && m.cost>7500 && edge)v-=2;
            if(v<min){min=v;best=m;}
        }
        return best;
    }
    private void aim(Mark m){
        if(m==null){
            // An occupied public start gives a scout destination only, not a target lock.
            target=-1;role=0;objective=new PointF(z.enemy.x,z.enemy.y);
        }else{target=m.id;role=m.rank;objective=m.at;}
        confirmed=false;
    }
    private void route(PointF from){
        double best=exposure(from,objective)*235+distance(from,objective);
        via=null;
        int flip=(passes%2==0?1:-1);
        for(int sign:new int[]{flip,-flip})for(float d:new float[]{.4f,.73f,1.02f}){
            float away=Math.min(1280,Math.max(360,.29f*z.span));
            var q=offset(new PointF(from.x+(objective.x-from.x)*d,from.y+(objective.y-from.y)*d),0,sign*away);
            double score=distance(from,q)+distance(q,objective)+
                    (exposure(from,q)+exposure(q,objective))*235;
            if(passes%3!=0 && sign==flip && d>.5f)score-=Math.min(900,z.span*.19f);
            if(failed>0 && sign==flip)score-=365;
            if(score<best){via=q;best=score;}
        }
        routeStep=via==null?2:1;
    }
    private boolean strike(OrderableUnit u){return u.i() && u.canAttackSurfaceUnits() && z.airGroup.use(u);}
    private boolean readyNow(OrderableUnit u){
        return u.currentHealth>=u.maxHealth*.62f && (u.r()!=z.missile || u.currentEnergy>=2);
    }
    private void end(String reason,int live){
        if(reason.equals("loss")){failed=Math.min(4,failed+1);retry=now+2250;}
        else{if(reason.equals("reached"))failed=0;retry=now+660;}
        System.out.println("X_END "+z.p.fieldTeam+" "+now+" "+reason+" "+live+" "+started+" "+role);
        wing.clear();first=0;formed=0;objective=null;target=-1;
    }
    private void move(AiContext c,List<OrderableUnit> list,PointF dest,BaseUnit goal,boolean direct,List<BaseUnit> seen){
        var units=new ArrayList<OrderableUnit>();
        var fire=new ArrayList<OrderableUnit>();
        for(var u:list){
            var wp=u.getCurrentWaypoint();
            if(goal!=null && u.canAttackUnitType(goal)){
                if(wp==null || wp.getTargetUnit()!=goal || wp.getCommandType()!=UnitCommandType.attack)fire.add(u);
                continue;
            }
            if(distance(point(u),dest)<113 || !c.canReach(u,dest.x,dest.y))continue;
            if(!direct && u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))continue;
            if(wp==null || wp.getCommandType()!=(direct?UnitCommandType.move:UnitCommandType.attackMove) ||
                 Math.hypot(wp.getTargetX()-dest.x,wp.getTargetY()-dest.y)>115)units.add(u);
        }
        for(int i=0;i<fire.size();i+=40)c.orders().attack(goal,fire.subList(i,Math.min(i+40,fire.size())).toArray(new OrderableUnit[0]));
        for(int i=0;i<units.size();i+=40){
            OrderableUnit[] b=units.subList(i,Math.min(i+40,units.size())).toArray(new OrderableUnit[0]);
            if(direct)c.orders().move(dest.x,dest.y,b);
            else c.orders().attackMove(dest.x,dest.y,b);
        }
    }
    List<OrderableUnit> direct(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!active || !z.mature)return army;
        now=c.tick();
        if(now<42400)return army;
        watch(c,seen);
        var sweep=sectors(c,army,seen);
        if(sweep!=null)return sweep;
        if(wing.isEmpty() && (!z.campaign() || z.airfields<3 || z.airStrike<5 || z.topFabs<3 && z.airStrike<16))return army;
        List<OrderableUnit> free=new ArrayList<>(),attacking=new ArrayList<>(),pool=new ArrayList<>(),airCover=new ArrayList<>();
        int stocked=0,joins=0,forward=0;
        float x=0,y=0;
        for(var u:army){
            if(wing.contains(u.objectId) && strike(u)){
                attacking.add(u);x+=u.posX;y+=u.posY;
                if(via!=null && distance(point(u),via)<480)joins++;
                if(distance(point(u),objective)<560)forward++;
            }else if(strike(u)){
                pool.add(u);
                if(readyNow(u) && distance(point(u),z.home)<1000)stocked++;
            }else if(screen && u.i() && !hitsGround(u) && hitsAir(u) && distance(point(u),z.home)<1600)airCover.add(u);
            else free.add(u);
        }
        boolean alarm=z.p.baseThreat() || localRisk>11500 || z.response.localGround>=4;
        if(!wing.isEmpty() && (now>deadline || attacking.size()*5<started*2 ||
              alarm && localRisk>Math.max(32000,8000+z.airCover*3200) && forward*3<attacking.size())){
            end(now>deadline?"time":attacking.size()*5<started*2?"loss":"threat",attacking.size());
            free.addAll(attacking);attacking.clear();
        }
        if(first==0 && stocked>0)first=now;
        if(wing.isEmpty() && !alarm && now>=retry && stocked>0){
            int desired=Math.min(145,(large?30:12)+Math.min(56,z.topFabs)*(large?2:1)+Math.min(32,z.p.groundedAA()*2)+failed*13);
            if(follow && (depth || hqCleared || failed>0)){
                int posts=0;
                for(Mark m:sites.values())if(m.range>0)posts++;
                int minimum=Math.min(depth?155:115,25+posts*(depth?4:3)+failed*9+z.wing.enemyForce/6200);
                if(hqCleared && posts<3 && failed==0)minimum=18;
                desired=Math.max(desired,minimum);
                if(now-first>16400 && z.cycle.income<190)desired=Math.min(desired,Math.max(27,minimum*2/3));
                if(now-first>29600)desired=Math.min(desired,Math.max(35,minimum*3/4));
                if(now-first>42100)desired=Math.min(desired,26);
            }else{
                if(hqCleared)desired=Math.min(desired,15);
                if(now-first>9400)desired=Math.max(13,desired*2/3);
                if(now-first>16100)desired=Math.min(22,desired);
            }
            if(stocked>=desired){
                Mark chosen=choice(c,z.home,stocked);
                if(chosen==null || chosen.rank<10 && !hqCleared && !edge && now-hqSeen>15000)aim(null);
                else aim(chosen);
                for(var u:pool)if(readyNow(u) && distance(point(u),z.home)<1010 && c.canReach(u,objective.x,objective.y)
                           && wing.size()<Math.min(280,stocked-Math.min(9,stocked/8))){
                    wing.add(u.objectId);attacking.add(u);x+=u.posX;y+=u.posY;
                }
                pool.removeIf(u->wing.contains(u.objectId));
                if(!wing.isEmpty()){
                    started=wing.size();passes++;formed=now;depart=now;
                    deadline=now+Math.min(23500,7900+Math.round(3*z.span));route(z.home);
                    order=0;
                    System.out.println("X_ARC "+z.p.fieldTeam+" "+now+" "+started+" "+role+" "+routeStep+" "+desired);
                }
                first=0;
            }else if(now-first>(follow?47000:18500)){first=0;free.addAll(pool);pool.clear();retry=now+3100;}
        }
        boolean issue=now>=order;
        if(!attacking.isEmpty() && issue){
            int size=attacking.size();
            PointF middle=new PointF(x/size,y/size);
            if(routeStep==1 && (joins*2>=size || now-depart>Math.min(8300,2400+z.span*1.5f)))routeStep=2;
            BaseUnit lock=null;
            if(target>=0)for(var v:seen)if(v.objectId==target)lock=v;
            if(follow && hqCleared && role<9)for(BaseUnit u:seen)
                if(worker(u) && distance(point(u),middle)<710 && sites.containsKey(u.objectId)){
                    aim(sites.get(u.objectId));lock=u;routeStep=2;break;
                }
            if(follow && !hqCleared && role<10 && forward>=2)for(BaseUnit u:seen)
                if(u.r()==AiUnits.commandCenter() && distance(point(u),middle)<820 && sites.containsKey(u.objectId)){
                    aim(sites.get(u.objectId));lock=u;routeStep=2;break;
                }
            if(confirmed || target<0 && (hqSeen>=formed || z.p.route.visible(c,objective) || forward>0)){
                Mark next=choice(c,middle,size);
                if(next!=null){
                    aim(next);routeStep=2;via=null;
                    for(var v:seen)if(v.objectId==target)lock=v;
                    System.out.println("X_TARGET "+z.p.fieldTeam+" "+now+" "+next.rank+" "+size);
                }else if(confirmed || forward*2>size){
                    end("reached",size);free.addAll(attacking);attacking.clear();
                }
            }
            if(!attacking.isEmpty()){
                boolean attack=routeStep==2 || forward*3>=size;
                PointF targetPoint=attack?objective:via;
                if(follow && attack && lock==null && forward>1 && distance(middle,objective)<295){
                    for(BaseUnit v:seen)if(worker(v) && distance(point(v),middle)<555){lock=v;break;}
                }
                if(lock!=null && attack && now>=report){
                    report=now+300;
                    System.out.println("X_DETAIL "+z.p.fieldTeam+" "+now+" "+role+" "+size+" "+forward+" "+Math.round(lock.currentHealth));
                }
                move(c,attacking,targetPoint,attack?lock:null,!attack || forward==0 && distance(targetPoint,middle)>350,seen);
            }
        }
        if(alarm){free.addAll(pool);free.addAll(airCover);}
        else{
            if(issue && !pool.isEmpty()){
                move(c,pool,offset(z.home,205,95),null,false,seen);
            }
            if(!airCover.isEmpty() && issue)move(c,airCover,offset(z.home,290,-75),null,false,seen);
        }
        if(issue)order=now+100;
        return free;
    }
}
