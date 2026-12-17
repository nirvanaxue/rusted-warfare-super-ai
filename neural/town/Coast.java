package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;

/** Joint budget for defended mines, coastal expansion and a first upgraded emplacement.
 * Never reserves for long if the front is collapsing or the intended action is invalid. */
final class Coast {
    final Town z;
    final Channel intel;
    private final boolean enabled;
    private final UnitType boost=AiUnits.resolve("extractorT3_overclocked");
    private final UnitType vessel=UnitTypeEnum.builderShip,capital=AiUnits.resolve("heavyBattleship");
    private final Map<PointF,Integer> avoid=new HashMap<>();
    private final Map<Long,PointF> jobs=new LinkedHashMap<>();
    private final Map<Long,Integer> deadlines=new HashMap<>();
    private record Anchorage(PointF yard,PointF shore,short water){}
    private final Map<PointF,Short> shores=new HashMap<>();
    private final Map<Short,List<Anchorage>> harbors=new HashMap<>();
    private long shipwright=-1;
    private int startYard,checkYard;
    private Anchorage planned;
    private int nextMine,nextPost,nextVessel,nextAir,nextPort,nextTask;
    private int saveStart=-1,rest,shots,ships,heavy,guns,top,gunships,arty,boats,previous,nextShip;
    private OrderableUnit ore,port,second,first;
    private UnitType upgrade;
    private int cost;
    private boolean active,alert,defend,needFort,needPort,siege,flanks;
    Coast(Town z){this.z=z;intel=z.channel;enabled=z.has("seaCoast");}
    void observe(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!enabled)return;
        siege=intel.advanced || intel.nearWall && intel.antiAir && (!intel.aerial() || z.now>16500);
        flanks=intel.coast && (z.p.accessible<z.p.pools.size() || z.p.islands) &&
                (z.p.islands || z.p.sea.remote*4>=z.p.pools.size() || z.now>=19500 || z.now>=9000 && z.p.incomeCount<=1);
        active=intel.contested() || siege && intel.nearWall && !intel.navy();
        if(!active)return;
        top=guns=ships=heavy=boats=gunships=arty=0;
        ore=port=second=first=null;
        cost=Integer.MAX_VALUE;
        double best=1e9;
        for(var u:own){
            var r=u.r();
            if(r==AiUnits.battleShip())ships++;
            if(r==capital)heavy++;
            if(r==vessel)boats++;
            if(r==z.strike)gunships++;
            if(r==AiUnits.mechArtillery())arty++;
            if(!r.isBuildingUnit())continue;
            if(r==AiUnits.seaFactory() && u.getUpgradeLevel()==1 && idle(u))port=u;
            PointF at=point(u);
            float gap=distance(at,z.home);
            if(gap<770){
                if(r==z.gun || r==z.gun2 || r==z.gun3)guns++;
                if(r==z.gun && idle(u))first=u;
                if(r==z.gun2 && idle(u) && u.currentHealth>.75*u.maxHealth){
                    double priority=gap*.37-z.front(u.posX,u.posY);
                    if(priority<best){best=priority;second=u;}
                }
                if(r==z.gun3 && ready(u))top++;
            }
            if((r!=AiUnits.extractorT1() && r!=AiUnits.extractorT2() && r!=AiUnits.extractorT3()) ||
                    !idle(u) || u.currentHealth<.91*u.maxHealth || gap>1900 ||
                    intel.unsafe(at,at,false,115) || MechPlaybook.dangerous(seen,at,275))continue;
            boolean core=gap<550 || z.posts.stream().anyMatch(p->ready(p) && hitsGround(p) && distance(point(p),at)<245);
            int price=r==AiUnits.extractorT1()?1400:r==AiUnits.extractorT2()?4000:8000;
            if(price==8000 && (boost==null || !core) || price==4000 && !core && z.bank<5400)continue;
            if(price<cost || price==cost && gap<distance(point(ore),z.home)){
                cost=price;ore=u;upgrade=price==1400?AiUnits.extractorT2():price==4000?AiUnits.extractorT3():boost;
            }
        }
        if(ships>previous)shots+=ships-previous;
        previous=ships;
        alert=z.response.localAir>=3 || z.response.localGround>=4 || z.p.baseThreat() && z.army<3;
        defend=siege && z.now>9900 || z.now>21900 && intel.coast && (intel.wall || z.attack>=6) ||
                z.response.localGround>=3 && z.now>8100;
        needFort=defend && top<(z.now>33000 && (z.p.incomeCount>=3 || z.fabs>=4)?2:1);
        needPort=intel.coast && port!=null && (z.now>=15400 || z.now>=9600 && (siege || shots>=2));
        jobs.keySet().removeIf(id->own.stream().noneMatch(u->u.objectId==id));
        deadlines.keySet().retainAll(jobs.keySet());
    }
    boolean defer(){
        if(!active)return false;
        return ore!=null && (cost<8000 || z.now>15000) || needFort && (guns<2 || second!=null || first!=null) ||
            needPort || defend && guns<2 || intel.coast && z.p.incomeCount<=1 && boats==0 && z.now<11500;
    }
    boolean allow(UnitType r){
        if(!active)return true;
        if(r==z.p.jet && !intel.jetsUseful() && z.p.jetCount>=(intel.antiAir?2:3))return false;
        if(r==AiUnits.mechArtillery() && (intel.advanced && arty>=1 || arty>=Math.max(2,z.attack/4)))return false;
        if(r==AiUnits.battleShip() && !intel.navy() && (ships>=2 || shots>=2 && intel.advanced || needPort && ships>0))return false;
        if(!intel.aerial() && (r==z.fighter || r==z.p.fighter) && z.airCover>=2)return false;
        return true;
    }
    private boolean ordered(String kind){intel.event(kind,z.bank);saveStart=-1;return true;}
    private boolean save(int price){
        if(alert || z.now<rest || z.bank>=price || !siege && z.army<9 || z.army<3 && z.now<19500)return false;
        if(!siege && (z.now<18000 || z.bank<price*.65 || z.p.incomeCount>=4 && z.army<13))return false;
        if(price>=8000 && !intel.advanced && z.army<5 && z.bank<price*.5f)return false;
        if(saveStart<0)saveStart=z.now;
        if(z.now-saveStart>(price>=8000?7700:2700)){saveStart=-1;rest=z.now+1150;return false;}
        return true;
    }
    private boolean post(AiContext c,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!defend || z.now<nextPost)return false;
        if(first!=null && z.bank>=1000 && c.orders().tryUpgrade(first,z.gun2)){
            nextPost=z.now+130;return ordered("gun2");
        }
        int goal=(z.now>30000 || intel.nearWall && z.now>17500)?3:(z.now>=15000?2:1);
        if(guns<goal && !free.isEmpty() && !building(crew,z.gun) && z.bank>800 &&
                z.plots.build(c,free,seen,z.gun)){nextPost=z.now+690;return ordered("post");}
        return false;
    }
    private boolean outside(PointF q,List<BaseUnit> seen){
        if(distance(q,z.home)<460 || distance(q,z.enemy)<420 || z.now<avoid.getOrDefault(q,0))return false;
        if(intel.unsafe(q,q,false,100) || MechPlaybook.dangerous(seen,q,255))return false;
        for(var m:z.p.mines)if(distance(point(m),q)<50)return false;
        for(var v:seen)if(v.r().isBuildingUnit() && distance(point(v),q)<54)return false;
        return true;
    }
    private PointF approach(AiContext c,OrderableUnit w,PointF q){
        // A ship has to approach the *shore*, not path to the land tile itself.
        PointF best=null;
        double cost=1e9;
        for(int i=0;i<12;i++)for(int r=55;r<=175;r+=40){
            double angle=i*Math.PI/6;
            float x=q.x+(float)Math.cos(angle)*r,y=q.y+(float)Math.sin(angle)*r;
            if(x<0 || y<0 || x>=2*z.p.center.x || y>=2*z.p.center.y || !c.canReach(w,x,y))continue;
            PointF p=new PointF(x,y);
            if(intel.unsafe(p,p,false,60))continue;
            double d=distance(point(w),p)*.35+r;
            if(d<cost){cost=d;best=p;}
        }
        return best;
    }
    private short water(PointF p){
        return AiMapGraph.regionId(p.x,p.y,UnitMovementType.WATER);
    }
    private short coastOf(PointF q){
        return shores.computeIfAbsent(q,key->{
            int largest=180;
            short result=-1;
            for(int i=0;i<16;i++)for(int r=50;r<=170;r+=40){
                double a=i*Math.PI/8;
                float x=key.x+(float)Math.cos(a)*r,y=key.y+(float)Math.sin(a)*r;
                int size=AiMapGraph.regionSize(x,y,UnitMovementType.WATER);
                if(size>largest){largest=size;result=AiMapGraph.regionId(x,y,UnitMovementType.WATER);}
            }
            return result;
        });
    }
    private List<Anchorage> surveyShore(short region){
        List<Anchorage> list=new ArrayList<>();
        var sea=AiMapGraph.of(UnitMovementType.WATER);
        if(sea==null)return list;
        int hx=AiMapGraph.worldToTileX(z.home.x),hy=AiMapGraph.worldToTileY(z.home.y);
        for(int x=Math.max(3,hx-56);x<=Math.min(sea.width()-4,hx+56);x+=2){
            for(int y=Math.max(3,hy-56);y<=Math.min(sea.height()-4,hy+56);y+=2){
                if(!sea.passable(x,y) || !sea.passable(x-1,y) || !sea.passable(x,y-1) ||
                        !sea.passable(x+1,y) || !sea.passable(x,y+1))continue;
                var berth=MechFactoryAssignment.constructionPoint(AiUnits.seaFactory(),
                        AiMapGraph.tileCenterX(x),AiMapGraph.tileCenterY(y));
                if(water(berth)!=region)continue;
                for(int k=0;k<12;k++){
                    double a=k*Math.PI/6;
                    float px=berth.x+(float)Math.cos(a)*85,py=berth.y+(float)Math.sin(a)*85;
                    if(AiMapGraph.sameRegion(z.home.x,z.home.y,px,py,UnitMovementType.LAND)){
                        list.add(new Anchorage(berth,new PointF(px,py),region));break;
                    }
                }
            }
        }
        list.sort(Comparator.comparingDouble(b->distance(b.shore,z.home)));
        return list;
    }
    // There can be two disconnected seas. A builder ship in one cannot claim the other shore.
    private boolean secondSea(AiContext c,List<OrderableUnit> own,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!flanks || z.now<10100 || z.now<checkYard || alert || z.p.nearby>1 ||
                (intel.navy() || intel.aerial()) && z.p.incomeCount>=2 && z.army<9)return false;
        checkYard=z.now+125;
        Set<Short> served=new HashSet<>(),staffed=new HashSet<>(),wanted=new LinkedHashSet<>();
        for(var u:own){
            if(u.r()==AiUnits.seaFactory())served.add(water(point(u)));
            if(u.r()==vessel)staffed.add(water(point(u)));
        }
        if(served.isEmpty())return false;
        for(var q:z.p.pools)if(outside(q,seen) && Math.abs(z.flank(q.x,q.y))>z.span*.28f && coastOf(q)>0)
            wanted.add(coastOf(q));
        if(z.now>=nextVessel && z.bank>=vessel.c())for(var dock:z.sites)if(dock.r()==AiUnits.seaFactory() && idle(dock)){
            short region=water(point(dock));
            if(!staffed.contains(region) && wanted.contains(region) && c.orders().tryProduceUnit(vessel,dock)){
                nextVessel=z.now+1650;return ordered("reliefShip");
            }
        }
        wanted.removeAll(served);
        if(wanted.isEmpty() || served.size()>=2 || building(crew,AiUnits.seaFactory())){planned=null;return false;}
        if(planned!=null && (z.now-startYard>2400 || !wanted.contains(planned.water)))planned=null;
        if(planned==null && z.bank>=850 && !free.isEmpty()){
            for(short region:wanted){
                for(var b:harbors.computeIfAbsent(region,this::surveyShore)){
                    if(intel.unsafe(b.shore,b.shore,false,135) || MechPlaybook.dangerous(seen,b.shore,180) ||
                            z.now<avoid.getOrDefault(b.yard,0))continue;
                    for(var u:free)if(u.r()==AiUnits.builder() && c.canReach(u,b.shore.x,b.shore.y)){
                        shipwright=u.objectId;planned=b;startYard=z.now;break;
                    }
                    if(planned!=null)break;
                }
                if(planned!=null)break;
            }
        }
        if(planned==null)return false;
        var u=crew.stream().filter(w->w.objectId==shipwright).findFirst().orElse(null);
        if(u==null || intel.unsafe(planned.shore,planned.shore,false,80) ||
                u.getCurrentWaypoint()!=null && u.getCurrentWaypoint().getCommandType()!=UnitCommandType.move){
            planned=null;return false;
        }
        var s=planned.shore;
        if(distance(point(u),s)>72){
            c.orders().move(s.x,s.y,u);intel.event("secondShore",1);return true;
        }
        if(z.bank<1000)return false;
        for(var b:harbors.get(planned.water))if(distance(point(u),b.yard)<185 && z.p.route.visible(c,b.yard) &&
                LandNavigation.reachesNear(c,u,b.yard,100) && c.orders().tryBuildBuilding(AiUnits.seaFactory(),b.yard.x,b.yard.y,u)){
            planned=null;checkYard=z.now+900;nextVessel=z.now+1200;return ordered("secondYard");
        }
        avoid.put(planned.yard,z.now+3800);planned=null;
        return false;
    }
    private boolean survey(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        if(!intel.coast || z.now<4200 || z.now<nextTask || z.p.incomeCount>=z.p.pools.size())return false;
        nextTask=z.now+110;
        for(var u:own)if(u.r()==vessel && ready(u)){
            var wp=u.getCurrentWaypoint();
            if(wp!=null && (wp.getCommandType()==UnitCommandType.build || wp.getCommandType()==UnitCommandType.repair))continue;
            long id=u.objectId;
            PointF q=jobs.get(id);
            if(q!=null && (!outside(q,seen) || z.now>=deadlines.getOrDefault(id,0))){
                avoid.put(q,z.now+2900);jobs.remove(id);q=null;
            }
            if(q==null){
                double best=1e9;
                for(var candidate:z.p.pools)if(!jobs.containsValue(candidate) && outside(candidate,seen)){
                    double score=distance(point(u),candidate)-Math.abs(z.flank(candidate.x,candidate.y))*.5+
                        (intel.unsafe(point(u),candidate,false,80)?1050:0);
                    if(score<best && approach(c,u,candidate)!=null){best=score;q=candidate;}
                }
                if(q==null)continue;
                jobs.put(id,q);deadlines.put(id,z.now+3900);
            }
            if(z.p.route.visible(c,q) && distance(point(u),q)<205){
                if(z.bank<700)return false;
                if(c.orders().tryBuildBuilding(AiUnits.extractorT1(),q.x,q.y,u)){
                    avoid.put(q,z.now+1600);jobs.remove(id);return ordered("shoreMine");
                }
                avoid.put(q,z.now+2800);jobs.remove(id);continue;
            }
            if(wp!=null && wp.getCommandType()==UnitCommandType.move && Math.hypot(wp.getTargetX()-q.x,wp.getTargetY()-q.y)<185)continue;
            PointF beach=approach(c,u,q);
            if(beach!=null){c.orders().move(beach.x,beach.y,u);intel.event("shoreMove",Math.round(distance(q,z.home)));}
        }
        return false;
    }
    boolean buy(AiContext c,List<OrderableUnit> own,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!active || z.now<3800)return false;
        if(survey(c,own,seen))return true;
        if(secondSea(c,own,crew,free,seen))return true;
        if(post(c,crew,free,seen))return true;
        if(needPort && z.now>=nextPort && z.bank>=2000 && c.orders().tryUpgrade(port,null)){
            nextPort=z.now+600;return ordered("yard2");
        }
        if(flanks && z.now>=nextVessel && z.now>=(z.p.incomeCount<2?5800:9100) && !alert && z.bank>=vessel.c() &&
                boats<(z.p.pools.size()>=6 && z.now>18700 && z.p.incomeCount<3?2:1) && z.p.pools.stream().anyMatch(q->outside(q,seen))){
            for(var dock:z.sites)if(dock.r()==AiUnits.seaFactory() && idle(dock) &&
                    own.stream().noneMatch(u->u.r()==vessel && water(point(u))==water(point(dock))) &&
                    c.orders().tryProduceUnit(vessel,dock)){
                nextVessel=z.now+2550;return ordered("shipBuilder");
            }
        }
        boolean anchor=needFort && second!=null && (intel.nearWall || z.now>19200 || z.bank>=11000);
        if(anchor && z.bank>=11000 && c.orders().tryUpgrade(second,z.gun3))return ordered("gun3");
        if(ore!=null && z.now>=nextMine && (siege || z.army>=8 || z.now>19700 || cost<=1400 && z.now>7800) && (cost<8000 || guns>=1 || z.now>11500) && z.bank>=cost+(alert?2000:250)){
            if(c.orders().tryUpgrade(ore,upgrade)){nextMine=z.now+360;return ordered("ore"+cost);}
        }
        if(needPort && z.now>8800 && save(2000))return true;
        if(!alert && (z.army>=4 || siege && z.now>=16200)){
            if(anchor && (intel.nearWall && z.now>15500 || cost>=8000) && save(11000))return true;
            if(ore!=null && z.now>6800 && (cost<8000 || guns>=1 || z.now>11500) && save(cost+250))return true;
        }
        if(intel.coast && z.now>=nextShip && z.bank>=6000 && (intel.wall || intel.navy()) && heavy<3){
            for(var dock:z.sites)if(dock.r()==AiUnits.seaFactory() && dock.getUpgradeLevel()>=2 &&
                    idle(dock) && c.orders().tryProduceUnit(capital,dock)){
                nextShip=z.now+1800;return ordered("capital");
            }
        }
        if(z.now>=nextAir && z.now>=8200 && z.bank>=z.strike.c()+150 && !intel.jetsUseful() &&
                (z.p.jetCount>0 || z.now>10900) && gunships<(intel.antiAir?4:7)){
            for(var pad:z.sites)if(pad.r()==z.hangar && idle(pad) && c.orders().tryProduceUnit(z.strike,pad)){
                nextAir=z.now+720;return ordered("gunship");
            }
        }
        return false;
    }
}
