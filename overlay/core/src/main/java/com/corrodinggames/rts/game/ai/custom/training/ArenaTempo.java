package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;

import java.util.Comparator;
import java.util.List;

/** Convert contact into an action only when a locally coherent ground group is ready. */
final class ArenaTempo {
    private final float hx,hy;
    private int next;
    private boolean holding;

    ArenaTempo(float hx,float hy){this.hx=hx;this.hy=hy;}

    static double distance(BaseUnit a,BaseUnit b){
        return Math.hypot(a.posX-b.posX,a.posY-b.posY);
    }
    static double healthValue(BaseUnit u){
        return Math.max(150,u.r().c()) * (.25+.75*Math.max(0,u.currentHealth/Math.max(1,u.maxHealth)));
    }

    boolean delayApproach(AiContext c,List<OrderableUnit> units,List<BaseUnit> enemies) {
        if(units.isEmpty() || c.tick()>18600) return false;
        var contact=enemies.stream().filter(BaseUnit::canAttack)
                .min(Comparator.comparingDouble(e->Math.hypot(e.posX-hx,e.posY-hy))).orElse(null);
        // Home reaction uses the same normal defense as the control policy.
        if(contact!=null && Math.hypot(contact.posX-hx,contact.posY-hy)<430) { holding=false;return false; }
        var front=contact==null?
                units.stream().max(Comparator.comparingDouble(u->Math.hypot(u.posX-hx,u.posY-hy))).orElseThrow()
                : units.stream().min(Comparator.comparingDouble(u->distance(u,contact))).orElseThrow();
        double local=units.stream().filter(u->distance(u,front)<390).mapToDouble(ArenaTempo::healthValue).sum();
        double total=units.stream().mapToDouble(ArenaTempo::healthValue).sum();
        double risk=contact==null?0:enemies.stream().filter(u->u.canAttack() && distance(u,contact)<460)
                .mapToDouble(ArenaTempo::healthValue).sum();

        double readiness=local - Math.max(1600, risk*.9) - Math.max(0,total-local)*.45;
        // Hysteresis avoids switching rally/push every cadence near the same boundary.
        holding = readiness < (holding ? 340 : -160);
        if(!holding)return false;
        if(c.tick()<next)return true;
        next=c.tick()+240;
        var anchor=units.stream().filter(u->distance(u,front)<660)
                .min(Comparator.comparingDouble(u->Math.hypot(u.posX-hx,u.posY-hy))).orElse(front);
        for(var u:units) if(distance(u,anchor)>105 && c.canReach(u,anchor.posX,anchor.posY))
            c.orders().attackMove(anchor.posX,anchor.posY,u);
        System.out.printf("RWAI_TEMPO team=%d tick=%d local=%.0f total=%.0f risk=%.0f%n",
                c.team().teamId,c.tick(),local,total,risk);
        return true;
    }
}
