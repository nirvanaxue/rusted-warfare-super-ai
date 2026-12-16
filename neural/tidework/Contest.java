package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;

import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** Small local alternatives for contested mineral fields. Executed before giving up a claim. */
final class Contest {
    private int next;
    private List<OrderableUnit> owned=List.of();
    private final List<PointF> prior=new ArrayList<>();

    void frame(List<OrderableUnit> own){owned=own;}
    void clear(){prior.clear();}
    void outstanding(PointF q){prior.add(q);}

    double race(TidePlan p,OrderableUnit w,PointF q,int claims,int mines,boolean secured) {
        Maritime m=p.sea;
        boolean hedge=m.config.contains("seaClaim"),dispute=m.config.contains("seaRace");
        if(!hedge && !dispute || p.islands || m.rival==null || m.now<175 || m.now>5750 ||
              w.r()!=AiUnits.builder() || secured || p.baseThreat())return 0;
        var s=m.site(q);
        if(s==null || s.remote() || s.depth()<520)return 0;
        double margin=s.depth()-s.rival();
        double cost=0;
        if(hedge && margin>48 && (mines<2 || p.remoteFields)) {
            // Our first crew may contest the centre. Avoid betting the next crew on the same race.
            cost+=1050+Math.min(650,margin);
        }
        if(dispute && !p.cluster) {
            if (margin<-260)cost-=Math.min(620,-margin*.75);
            else if(margin>120)cost+=Math.min(margin*1.25,920);
            if (mines==0 && claims>0 && s.other()>0 && margin>0) cost+=700;
        }
        return cost;
    }
    double separate(TidePlan p,PointF q,OrderableUnit u,int mines) {
        Maritime m=p.sea;
        if (m.config.contains("seaSafe") && m.rival!=null && !p.islands && mines==0 && prior.isEmpty()
                  && u.r()==AiUnits.builder() && m.now<4500 && distance(q,p.home)>520) {
            double edge=distance(q,m.rival)-distance(q,p.home);
            return edge<150 ? 1550+Math.min(300,150-edge) : -350;
        }
        if (!m.config.contains("seaSplit") || m.now>5400 || m.rival==null || p.islands ||
                u.r()!=AiUnits.builder() || mines>1 || prior.isEmpty())return 0;
        // There is no insurance value in a second site contested by the same visible worker.
        double margin=distance(q,m.rival)-distance(q,p.home);
        for(PointF a:prior){
            if(distance(a,p.home)<520 || distance(a,m.rival)>distance(a,p.home)+280)continue;
            if(distance(a,q)<470)return 2050;
            if(margin>340)return -480;
            if(margin<0)return 400;
        }
        return 0;
    }

    boolean dispute(AiContext c,TidePlan p,OrderableUnit w,PointF q,List<BaseUnit> seen) {
        int t=c.tick();
        if (!p.sea.config.contains("seaStand") || t<next || t>9000 || p.baseThreat() ||
                w.r()!=AiUnits.builder() || c.credits()<1100 || !p.route.visible(c,q))return false;
        PointF a=point(w);
        System.out.println("SEA_DISPUTE "+t+" "+Math.round(distance(q,a))+" "
                +seen.stream().anyMatch(e->TidePlan.worker(e) && distance(point(e),q)<177));
        if(distance(q,a)>256 || MechPlaybook.dangerous(seen,a,20) ||
                !seen.stream().anyMatch(e->Dispatch.isMine(e) && distance(point(e),q)<38) ||
                seen.stream().noneMatch(e->TidePlan.worker(e) && distance(point(e),q)<177) ||
                owned.stream().anyMatch(u->u.r().isBuildingUnit() && TidePlan.hitsGround(u) && distance(point(u),q)<166))return false;
        UnitType tower=AiUnits.turretT1();
        var wp=w.getCurrentWaypoint();
        if (tower==null || wp!=null && wp.getCommandType()==UnitCommandType.build && wp.getBuildUnitType()!=AiUnits.extractorT1())
            return false;
        double aim=Math.atan2(q.y-a.y,q.x-a.x);
        float reach=Math.clamp(distance(a,q)-95f,40f,139f);
        for(int i=0;i<16;i++){
            double angle=aim+(i%2==0?1:-1)*((i+1)/2)*.38;
            PointF tile=MechFactoryAssignment.constructionPoint(tower,a.x+reach*(float)Math.cos(angle),
                                                                     a.y+reach*(float)Math.sin(angle));
            if(distance(q,tile)>148 || distance(a,tile)>157 || !p.route.visible(c,tile)
                  || !c.canReach(w,tile.x,tile.y) || MechPlaybook.dangerous(seen,tile,10) ||
                  p.pools.stream().anyMatch(site->distance(site,tile)<52))continue;
            if (c.orders().tryBuildBuilding(tower,tile.x,tile.y,w)){
                next=t+2100;
                System.out.println("SEA_STAND "+t+" "+Math.round(q.x)+" "+Math.round(q.y)+" "+Math.round(tile.x)+" "+Math.round(tile.y));
                return true;
            }
        }
        return false;
    }
}
