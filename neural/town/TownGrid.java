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

/** The layout follows the public starting direction and actual connected buildable space. */
final class TownGrid {
    final Town z;
    record Plot(PointF q,float depth,float flank,float d){}
    record Pending(PointF q,int until){}
    final Map<UnitType,List<Plot>> lots=new HashMap<>();
    final Map<UnitType,Integer> tried=new HashMap<>();
    final List<Pending> held=new ArrayList<>();
    final boolean horizontal;
    final boolean districts;
    final PlacementRanker model;
    int failures;
    TownGrid(Town z){
        this.z=z;horizontal=Math.abs(z.fx)>Math.abs(z.fy);
        districts=z.has("seaDistricts");
        model=z.has("seaTutor")?new PlacementRanker(z):null;
    }
    record Ticket(PointF q,UnitType type,long worker,int placed){}
    final List<Ticket> open=new ArrayList<>();
    final List<Pending> blocked=new ArrayList<>();
    void start(OrderableUnit u,UnitType type,float x,float y){
        open.add(new Ticket(new PointF(x,y),type,u.objectId,z.now));
    }
    void begin(int tick,List<OrderableUnit> own){
        held.removeIf(e->tick>=e.until);
        if(!z.permit)return;
        blocked.removeIf(e->tick>=e.until);
        for(var it=open.iterator();it.hasNext();){
            var v=it.next();
            OrderableUnit owner=null;
            boolean match=false;
            for(var u:own){
                if(u.objectId==v.worker)owner=u;
                if(u.r()==v.type && distance(v.q,point(u))<30){match=true;break;}
            }
            if(match){it.remove();continue;}
            int age=tick-v.placed;
            if(age<175)continue;
            var cmd=owner==null?null:owner.getCurrentWaypoint();
            if(age<4200 && cmd!=null && cmd.getCommandType()==UnitCommandType.build && cmd.getBuildUnitType()==v.type)continue;
            blocked.add(new Pending(v.q,tick+5700));
            System.out.println("TOWN_ABORT "+z.p.fieldTeam+" "+tick+" "+v.type.v()+" "+age);
            it.remove();
        }
    }
    boolean allowed(AiContext c,UnitType type,float x,float y){
        for(var a:open)if(Math.abs(a.q.x-x)<37 && Math.abs(a.q.y-y)<37)return false;
        for(var a:blocked)if(Math.abs(a.q.x-x)<31 && Math.abs(a.q.y-y)<31)return false;
        var model=BaseUnit.findTurretPosition(type);
        if(model==null)return false;
        float sx=x-model.getTileOffsetX()+1,sy=y-model.getTileOffsetY()+1;
        return sx>=0 && sy>=0 && z.p.route.visible(c,new PointF(sx,sy)) && c.canPlaceBuilding(type,sx,sy);
    }
    static boolean same(UnitType r,UnitType s,Town z){
        return r==s || z.generator(r) && z.generator(s) || z.groundPlant(r) && z.groundPlant(s);
    }
    boolean takes(UnitType r) {
        if(districts && (z.generator(r) || r==z.hangar && z.airfields>0 ||
                z.groundPlant(r) && z.barracks>0))return true;
        if(!z.mature)return false;
        if(z.ward){
            if(z.generator(r))return true;
            if(r==z.lab || !z.factory(r))return false;
            return z.now>=22500 || z.airfields>=6 || z.barracks>=4;
        }
        if(z.response.delayed && !z.response.main())return z.generator(r);
        if(z.civic)return z.generator(r) || z.factory(r) && z.now>=16500 && (r!=z.lab || z.artisans<3);
        return z.grid && (z.generator(r) || r==z.lab || z.factory(r) && z.now>=(z.careful?9800:4600) &&
                (r==z.hangar?z.airfields>0:z.barracks>0));
    }
    static int line(int i,int pitch,int batch) {
        return i*pitch+(i/batch)*40;
    }
    private List<Plot> plan(UnitType r){
        List<Plot> out=new ArrayList<>();
        boolean factory=z.groundPlant(r);
        boolean air=r==z.hangar, fab=z.generator(r),large=r==z.lab;
        boolean block=air || fab;
        int lateral=large?(z.civic?100:140):factory?100:block?60:60;
        int longitudinal=large?140:factory?140:block?60:60;
        var map=GameEngine.getInstance().tileMap;
        double biasX=0,biasY=0;
        if(air || factory)for(var u:z.sites)if(u.r()==r && distance(point(u),z.home)<340){
            biasX=(u.posX-z.home.x)%60;
            biasY=(u.posY-z.home.y)%60;
            break;
        }
        for(int i=-17;i<=17;i++)for(int j=-16;j<=16;j++){
            int x=horizontal?line(i,longitudinal,4):line(i,lateral,6);
            int y=horizontal?line(j,lateral,6):line(j,longitudinal,4);
            float wx=z.home.x+x+(float)biasX,wy=z.home.y+y+(float)biasY;
            if(wx<=34 || wy<=34 || wx>map.getWorldWidth()-34 || wy>map.getWorldHeight()-34)continue;
            PointF q=MechFactoryAssignment.constructionPoint(r,wx,wy);
            float depth=z.front(q.x,q.y),flank=z.flank(q.x,q.y),d=distance(q,z.home);
            if(d<111 || d>(fab?995:large?1050:factory?680:block?1000:820))continue;
            if(fab && depth>Math.min(z.careful || z.civic?380:320,.14*z.span))continue;
            if(air && depth>Math.min(440,.18*z.span))continue;
            if(large && depth>Math.min(z.civic?710:400,.20*z.span))continue;
            if(factory && (depth< -260 || depth>560))continue;
            if(block && Math.abs(flank)<55 && depth> -160)continue;
            if(z.p.pools.stream().anyMatch(m->distance(q,m)<(factory?110:block?90:65)))continue;
            if((block || large || factory) && !z.civic && z.p.sea.base>0 && Maritime.region(q)!=z.p.sea.base)continue;
            out.add(new Plot(q,depth,flank,d));
        }
        out.sort(Comparator.comparingDouble(Plot::d));
        return out;
    }
    private float cost(UnitType r,Plot lot,List<BaseUnit> seen){
        PointF q=lot.q;
        boolean fab=z.generator(r),air=r==z.hangar,plant=z.groundPlant(r);
        boolean post=z.post(r);
        boolean aa=r==z.aa, support=r==z.repair || r==z.screen;
        boolean large=r==z.lab;
        float same=1200,other=1200,protectedBy=1200,nearPlant=1200;
        int rows=0;
        for(var a:held)if(distance(q,a.q)<65)return Float.POSITIVE_INFINITY;
        for(var a:blocked)if(distance(q,a.q)<42)return Float.POSITIVE_INFINITY;
        for(var u:z.sites){
            float dx=Math.abs(u.posX-q.x),dy=Math.abs(u.posY-q.y);
            if(Math.max(dx,dy)<(large || u.r()==z.lab?90:post?40:60))return Float.POSITIVE_INFINITY;
            if(dx>520 || dy>520)continue;
            float d=(float)Math.sqrt(dx*dx+dy*dy);
            if(same(r,u.r(),z)){
                if((dx<3 || dy<3) && d<180)rows++;
                same=Math.min(same,d);
            }else other=Math.min(other,d);
            if(z.post(u.r()))protectedBy=Math.min(protectedBy,d);
            if(z.generator(u.r()) || z.factory(u.r()))nearPlant=Math.min(nearPlant,d);
            // Keep the southern door and the first turn of a land production queue clear.
            if((z.groundPlant(u.r()) && q.y>u.posY || plant && u.posY>q.y) && dx<70 && dy<125)return Float.POSITIVE_INFINITY;
        }
        float score=0;
        if(post){
            float perimeter=Math.min(535,Math.min(.33f*z.span,235+z.towers*26));
            float depth=perimeter-(support?125:aa?70:0);
            float side=z.posts.size()%2==0?-1:1;
            float width=Math.min((aa?160:95)+60*(z.posts.size()/3),520);
            score=Math.abs(lot.depth-depth)*.89f+Math.abs(lot.flank-side*width)*.43f+
                    Math.max(0,lot.d-580)*.9f+Math.min(260,nearPlant)*.14f;
            if(z.posts.size()<5)score+=Math.max(0,lot.d-345)*.95f;
            if(z.now-z.warning<=2900){
                float dx=z.sx-q.x,dy=z.sy-q.y;
                score+=.25f*(float)Math.sqrt(dx*dx+dy*dy);
            }
            if(same<(support?160:125))score+=190;
            if(other<70)score+=42;
            if(lot.depth< -95)score+=260;
            if(aa && z.aaCount>1 && nearPlant<200 && same>210)score-=140;
            if(aa)score+=z.airGuard.ring(lot.depth,lot.flank,lot.d);
        }else{
            float bias=fab?1:-1;
            float depth=fab?-180:air?-45:large?75:220;
            float spread=fab?230:air?265:large?420:115;
            score=.65f*Math.abs(lot.depth-depth)+.31f*Math.abs(lot.flank-bias*spread)+.22f*lot.d;
            if(fab)score+=Math.max(0,lot.depth-135)*1.6f;
            if(!plant)score+=Math.min(protectedBy,470)*.12f;
            if(same<=180)score-=155;
            if(same<=85)score-=125;
            score-=83*Math.min(3,rows);
            if(other<85)score+=85;
        }
        if(model!=null){
            float preference=model.choose(r,lot);
            score-=(post?18f:36f)*Math.max(-9,Math.min(9,preference));
        }
        if(districts && !post && !large){
            // Reuse the first viable row of each kind. Keep the exit lane of a ground factory clear.
            float spacing=plant?150:air?100:85;
            if(same<1200){
                score+=Math.max(0,same-spacing)*2.9f;
                score-=Math.min(2,rows)*145;
                if(same<=spacing+25 && rows>0)score-=160;
            }
            for(var u:z.sites)if((air || fab || plant) && !same(r,u.r(),z) &&
                    (z.generator(u.r()) || z.factory(u.r()))){
                float separation=distance(q,point(u));
                if(separation<145)score+=(145-separation)*3.5f;
            }
            if(fab)score+=Math.max(0,lot.depth-40)*2.8f;
            if(air || fab)score+=Math.max(0,lot.d-490)*2;
        }
        return score;
    }
    boolean district(UnitType r,float x,float y){
        if(!districts || !(z.generator(r) || r==z.hangar || z.groundPlant(r)))return true;
        float depth=z.front(x,y);
        double d=Math.hypot(x-z.home.x,y-z.home.y);
        if(z.generator(r) && (depth>Math.min(170,z.span*.09) || d>860))return false;
        if(r==z.hangar && (depth>300 || d>720))return false;
        if(z.groundPlant(r) && d>650)return false;
        // Protect both the factory door and the tile beyond it, including during the opening.
        for(var u:z.sites)if((z.groundPlant(u.r()) && y>u.posY || z.groundPlant(r) && u.posY>y)
                && Math.abs(x-u.posX)<65 && Math.abs(y-u.posY)<123)return false;
        return true;
    }
    record Proposal(PointF q,OrderableUnit worker,float score){}
    boolean build(AiContext c,List<OrderableUnit> crew,List<BaseUnit> seen,UnitType type){
        int now=c.tick();
        if(type==null || c.credits()<type.c() || crew.isEmpty() || now<tried.getOrDefault(type,0))return false;
        List<OrderableUnit> workers=new ArrayList<>();
        for(var w:crew)if(distance(point(w),z.home)<1150 && (w.r()==AiUnits.builder() || w.r()==AiUnits.combatEngineer()) &&
                !MechPlaybook.dangerous(seen,point(w),95) && w.findActionForUnitType(type,true)!=null)workers.add(w);
        if(workers.isEmpty())return false;
        tried.put(type,now+100);
        var choices=lots.computeIfAbsent(type,this::plan);
        List<Proposal> picks=new ArrayList<>();
        for(var lot:choices){
            PointF q=lot.q;
            if(!z.p.route.visible(c,q))continue;
            float d=980;
            OrderableUnit best=null;
            for(var w:workers){
                float gap=distance(q,point(w));
                if(gap<d){d=gap;best=w;}
            }
            if(best==null || z.civic && d>690 && !z.post(type) && z.bank<16500)continue;
            float base=cost(type,lot,seen);
            if(Float.isFinite(base))picks.add(new Proposal(q,best,base+d*(z.post(type)?.52f:.29f)));
        }
        picks.sort(Comparator.comparingDouble(Proposal::score));
        int tested=0;
        for(var x:picks){
            if(++tested>85)break;
            PointF q=x.q;
            if(MechPlaybook.dangerous(seen,q,z.post(type)?12:240))continue;
            if(!WorkPlan.canPlace(c,x.worker,type,q))continue;
            if(c.orders().tryBuildBuilding(type,q.x,q.y,x.worker)){
                held.add(new Pending(q,now+1800));tried.put(type,now+190);
                System.out.println("TOWN_PLOT "+z.p.fieldTeam+" "+now+" "+type.v()+" "+Math.round(q.x)+" "+Math.round(q.y));
                return true;
            }
        }
        failures++;
        return false;
    }
}
