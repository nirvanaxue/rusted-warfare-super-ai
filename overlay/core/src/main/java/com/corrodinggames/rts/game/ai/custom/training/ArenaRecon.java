package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One scout claims high-information waypoints while the rest follow the normal cohort. */
final class ArenaRecon {
    private final float hx,hy;
    private final List<PointF> marks=new ArrayList<>();
    private final int[] visited;
    private OrderableUnit scout;
    private int next;
    private PointF active;

    ArenaRecon(float hx,float hy) {
        this.hx=hx;this.hy=hy;
        var tile=GameEngine.getInstance().tileMap;
        for(int x=1;x<=5;x++) for(int y=1;y<=5;y++)
            marks.add(new PointF(tile.getWorldWidth()*x/6f,tile.getWorldHeight()*y/6f));
        visited=new int[marks.size()];
        java.util.Arrays.fill(visited,-12000);
    }

    private static double dist(float x,float y,float a,float b){return Math.hypot(x-a,y-b);}

    List<OrderableUnit> assign(AiContext c,List<OrderableUnit> units,List<BaseUnit> enemy) {
        boolean atHome=enemy.stream().anyMatch(e->e.canAttack() && dist(e.posX,e.posY,hx,hy)<460);
        if (atHome || units.size()<5) { scout=null;active=null;return units; }
        if(scout==null || scout.isDead || !units.contains(scout)) {
            scout=units.stream().filter(u->u.currentHealth>.62*u.maxHealth)
                    .max(Comparator.comparingDouble(u->u.getMoveSpeed()-.0002*u.r().c())).orElse(null);
            next=c.tick(); active=null;
        }
        if(scout==null)return units;
        for(int i=0;i<marks.size();i++) {
            final var p=marks.get(i);
            if(units.stream().anyMatch(u->dist(u.posX,u.posY,p.x,p.y)<140)) visited[i]=c.tick();
        }
        if(c.tick()>=next) {
            next=c.tick()+280;
            PointF best=null;double highest=Double.NEGATIVE_INFINITY;
            for(int i=0;i<marks.size();i++) {
                final var p=marks.get(i);
                double travel=dist(scout.posX,scout.posY,p.x,p.y);
                if(travel<140||travel>1400||!c.canReach(scout,p.x,p.y))continue;
                double threat=enemy.stream().filter(e->e.canAttack()).mapToDouble(e->
                        Math.max(0,1-dist(e.posX,e.posY,p.x,p.y)/380)).sum();
                double age=Math.min(9600,c.tick()-visited[i])/88.0;
                double support=units.stream().filter(u->u!=scout)
                        .mapToDouble(u->dist(u.posX,u.posY,p.x,p.y)).min().orElse(1400);
                double score=age-travel/23-Math.max(0,support-280)/18-threat*82;
                if(p==active)score+=8;
                if(score>highest){highest=score;best=p;}
            }
            if(best!=null) {
                active=best;
                c.orders().move(best.x,best.y,scout);
                System.out.printf("RWAI_RECON team=%d tick=%d unit=%d x=%.0f y=%.0f%n",
                        c.team().teamId,c.tick(),scout.objectId,best.x,best.y);
            }
        }
        if(active==null)return units;
        final var detached=scout;
        return units.stream().filter(u->u!=detached).toList();
    }
}
