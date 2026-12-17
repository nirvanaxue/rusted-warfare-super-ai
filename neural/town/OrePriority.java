package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;

/** Prefer a safe mine over the next generator expense. A denied proposal is
 * not recorded as construction. On the next tick recheck the mine and budget. */
final class OrePriority {
    private final Town z;
    private final boolean enabled;
    private int until,backoff,next,checked=-1;
    private boolean offered;
    OrePriority(Town town){z=town;enabled=z.has("seaOreFirst");}
    private boolean safe(){
        return enabled && z.now>=2250 && z.now>=backoff && !z.p.baseThreat() &&
            z.response.localAir<2 && z.response.localGround<3 && !z.workshop.hot() &&
            z.now>=z.perimeter.payUntil;
    }
    private OrderableUnit best(List<BaseUnit> seen,int tier){
        var type=tier==1?AiUnits.extractorT1():AiUnits.extractorT2();
        float limit=tier==1?1140:850;
        OrderableUnit pick=null;
        for(var u:z.sites)if(u.r()==type && idle(u) && u.currentHealth>.94f*u.maxHealth){
            float gap=distance(point(u),z.home);
            if(gap>=limit || z.p.covered(point(u),170) || MechPlaybook.dangerous(seen,point(u),310))continue;
            boolean guarded=gap<470;
            if(!guarded)for(var p:z.posts)if(p.canAttack() && TidePlan.ready(p) && distance(point(u),point(p))<255){guarded=true;break;}
            if(!guarded && (tier==2 || z.pressure>=3 || z.flyers>0))continue;
            limit=gap;pick=u;
        }
        return pick;
    }
    boolean defer(AiContext c){
        if(!safe())return false;
        if(checked==z.now)return offered;
        checked=z.now;
        var seen=c.visibleEnemies();
        offered=best(seen,1)!=null || z.bank>=2800 && best(seen,2)!=null;
        if(offered && until<=z.now){
            until=z.now+500;
            System.out.println("B_DEFER "+z.p.fieldTeam+" "+z.now+" "+z.bank);
        }
        return offered;
    }
    boolean spend(AiContext c,List<BaseUnit> seen){
        if(!safe()){until=0;return false;}
        boolean displaced=until>0;
        if(displaced && z.now>=until){until=0;backoff=z.now+450;return false;}
        if(!displaced && (z.now<next || z.now<7200 || z.bank<2400 || z.attack<3 ||
            z.p.incomeCount<2 || z.fabs==0 && z.bank<7200))return false;
        next=z.now+100;
        for(int tier=1;tier<=2;tier++){
            int price=tier==1?1400:4000;
            int buffer=displaced?350:(tier==1?900:1900);
            if(!displaced && z.bank<price+buffer)continue;
            var mine=best(seen,tier);
            if(mine==null)continue;
            if(z.bank<price+buffer){
                // Never freeze spending on emergency units. Let other controllers act.
                return false;
            }
            if(c.orders().tryUpgrade(mine,tier==1?AiUnits.extractorT2():AiUnits.extractorT3())){
                System.out.println("B_ORE "+z.p.fieldTeam+" "+z.now+" "+tier+" "+z.bank+" "+(displaced?1:0));
                until=0;next=z.now+(tier==1?420:870);return true;
            }
        }
        if(displaced){until=0;backoff=z.now+375;}
        return false;
    }
}
