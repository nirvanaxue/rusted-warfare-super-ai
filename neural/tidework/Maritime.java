package com.corrodinggames.rts.game.ai.custom.training;
import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.units.UnitMovementType.*;

/** One per player. Public terrain at start, own units and this team's sight thereafter. */
final class Maritime {
    record Site(PointF q,int id,short region,boolean remote,int coast,int other,float depth,float rival) {}
    record Run(long unit,int time,Site site) {}
    final PointF home,center,rival;
    final List<Site> sites=new ArrayList<>();
    final int team;
    final short base;
    int remote,coastal,away,now,water,shore,baseMines,ships,upgraded,engineers,yards,seenShips;
    int active,arrivals;
    float seaRatio;
    final String config;
    final Map<Long,Run> runs=new LinkedHashMap<>();
    final Set<Long> landed=new HashSet<>(),commissioned=new HashSet<>();
    final Map<Integer,Integer> secured=new LinkedHashMap<>();
    final boolean track;

    static short region(PointF q) {
        short id=AiMapGraph.regionId(q.x,q.y,LAND);
        if(id>0)return id;
        for(int[] a:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            id=AiMapGraph.regionId(q.x+20*a[0],q.y+20*a[1],LAND);
            if(id>0)return id;
        }
        return -1;
    }
    static int waterAccess(PointF q) {
        int best=0;
        for(int k=0;k<12;k++) {
            double a=Math.PI*k/6;
            for(int r=2;r<=12;r+=2) {
                float x=q.x+20*r*(float)Math.cos(a),y=q.y+20*r*(float)Math.sin(a);
                int area=AiMapGraph.regionSize(x,y,WATER);
                if(area>=420){best=Math.max(best,area);break;}
            }
        }
        return best;
    }
    Maritime(int team,PointF home,PointF center,List<PointF> pools) {
        this.team=team; this.home=home;this.center=center;
        config=System.getProperty("field.mode."+team,"off");
        track=!config.equals("off");
        var map=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().tileMap;
        rival=map.crimsonPreview.publicRival(team,Integer.getInteger("ct3.rival."+team,-1),home);
        base=region(home);
        if(!track)return;
        AiMapGraph ocean=AiMapGraph.of(WATER);
        int count=0;
        if(ocean!=null)for(int x=1;x<ocean.width();x+=3)for(int y=1;y<ocean.height();y+=3) {
            count++;
            if(ocean.passable(x,y))water++;
        }
        seaRatio=water/(float)Math.max(1,count);
        shore=waterAccess(home);
        for(PointF q:pools){
            short area=region(q);
            int co=waterAccess(q);
            boolean off=base>0 && area>0 && area!=base;
            int near=0;
            for(PointF m:pools)if(q!=m && distance(m,q)<470 && region(m)==area)near++;
            sites.add(new Site(q,sites.size(),area,off,co,near,distance(q,home),rival==null?0:distance(q,rival)));
            if(off)remote++;
            if(co>0)coastal++;
        }
        System.out.println("SEA_MAP "+team+" "+sites.size()+" "+remote+" "+coastal+" "+seaRatio+" "+shore+" "+(rival==null?-1:distance(home,rival)));
    }
    Site site(PointF q) {
        for(var x:sites)if(q==x.q || distance(q,x.q)<34)return x;
        return null;
    }
    void dispatch(AiContext c,OrderableUnit unit,PointF q) {
        if(!track || unit.r()!=AiUnits.combatEngineer())return;
        Site a=site(q);
        if(a==null || !a.remote)return;
        long who=unit.objectId;
        cancel(c,who,"retask");
        runs.put(who,new Run(who,c.tick(),a));
        System.out.println("SEA_TRIP "+c.tick()+" "+who+" "+a.id+" "+Math.round(distance(point(unit),a.q))+" "+a.other);
    }
    void cancel(AiContext c,long id,String reason){
        Run r=runs.remove(id);
        if(r!=null && !reason.equals("started"))choice.cooldown.put(r.site.id,c.tick()+4200);
        if(r!=null)System.out.println("SEA_STOP "+c.tick()+" "+id+" "+r.site.id+" "+reason);
        landed.remove(id);
    }
    void collect(AiContext c,TidePlan p,List<OrderableUnit> own,List<BaseUnit> seen) {
        if(!track)return;
        now=c.tick();
        if((now-25)%150!=0 && runs.isEmpty())return;
        for(var r:new ArrayList<>(runs.values())){
            OrderableUnit e=null;
            for(var u:own)if(u.objectId==r.unit){e=u;break;}
            if(e==null){cancel(c,r.unit,"lost");continue;}
            if(distance(point(e),r.site.q)<165 && landed.add(r.unit)){
                arrivals++;System.out.println("SEA_NEAR "+now+" "+r.unit+" "+r.site.id);
            }
            for(var m:p.mines)if(distance(point(m),r.site.q)<38) {
                cancel(c,r.unit,"started");break;
            }
        }
        if((now-25)%150!=0)return;
        away=baseMines=ships=upgraded=engineers=yards=seenShips=0;
        Set<Integer> held=new HashSet<>();
        for(var u:own) {
            if(!ready(u))continue;
            if(Dispatch.isMine(u)) {
                Site s=site(point(u));
                if(s!=null && s.remote) {
                    away++;held.add(s.id);
                    if(!secured.containsKey(s.id)){
                        secured.put(s.id,now);
                        System.out.println("SEA_GAIN "+now+" "+s.id);
                    }
                } else baseMines++;
                if(u.r()!=AiUnits.extractorT1())upgraded++;
            }
            if(u.r()==AiUnits.combatEngineer())engineers++;
            if(u.r()==AiUnits.seaFactory())yards++;
            if(u.getMovementType()==WATER && u.r()!=p.jet && u.canAttack()) {
                ships++;
                if(commissioned.add(u.objectId))System.out.println("SEA_SHIP "+now+" "+u.r().v()+" "+u.objectId);
            }
        }
        for(var id:new ArrayList<>(secured.keySet()))if(!held.contains(id))
            System.out.println("SEA_LOST "+now+" "+id+" "+(now-secured.remove(id)));
        for(var u:seen)if(u.getMovementType()==WATER && u.r()!=p.jet && u.canAttack())seenShips++;
        System.out.println("SEA_E "+now+" "+baseMines+" "+away+" "+upgraded+" "+engineers+" "+yards+" "+ships+" "+seenShips);
    }
}
