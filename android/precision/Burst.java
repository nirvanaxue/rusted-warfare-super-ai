package com.corrodinggames.rts.game.ai.custom.training;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

final class Burst{
    final Formation f;
    int check,decay;
    static final Map<Integer,Orders> net=new TreeMap<>();
    static final class Orders{
        int tick=-1;
        Map<Long,Float> damage=new HashMap<>();
        void now(int t){if(tick!=t){tick=t;damage.clear();}}
    }
    final Map<Long,Integer> cool=new HashMap<>();
    Burst(Formation f){this.f=f;}
    void finish(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        int now=c.tick();
        if(!f.has(512) || seen.isEmpty() || army.isEmpty() || now<check || f.z.job.under)return;
        check=now+90;
        if(decay<now){cool.values().removeIf(t->t<=now);decay=now+800;}
        var board=net.computeIfAbsent(c.team().teamColorId,k->new Orders());board.now(now);
        List<OrderableUnit> users=new ArrayList<>();
        for(var u:army)if(f.ok(u) && !f.lift.owns(u)&&!cool.containsKey(u.objectId) &&
             u.currentHealth>.32f*u.maxHealth && !(u.r()==f.gun && f.back.getOrDefault(u.objectId,0)>=now))users.add(u);
        for(int j=0;j<5 && !users.isEmpty();j++){
            OrderableUnit winner=null;float high=0,need=0;
            var reserve=new ArrayList<OrderableUnit>();
            for(var e:seen)if(e instanceof OrderableUnit v && !v.isDead && v.transportContainer==null){
                boolean worker=worker(v);
                float hp=v.currentHealth+v.shield;
                float allocation=board.damage.getOrDefault(v.objectId,0f);
                if(allocation>=hp*1.14f)continue;
                int n=0,already=0;float volley=0;
                for(var u:users){
                    if(Formation.gap(u,v)>u.m()+65 || !u.canAttackUnitType(v)||!u.isWithinEngagementRange(v))continue;
                    if(u.r()==f.gun && v.r()==f.mammoth && Formation.gap(u,v)<v.getEngagementRange(u)+12)continue;
                    if(u.attackTarget==v)already++;
                    n++;volley+=shot(u);
                }
                if(n==0 || (!worker && (n<4 || hp-allocation>volley*2)))continue;
                if(!worker && n<3 && !(n==2 && hp<volley && v.r().c()>=1500))continue;
                if(v.r()==AiUnits.commandCenter() && (n<8 || hp>volley*2))continue;
                float score=f.worth(v)+120*Math.min(10,n)+Math.min(5,already)*225+
                     (hp-allocation<volley?1150:0)+(allocation>0?430:0)+(worker && v.getCurrentWaypoint()!=null?2100:0);
                if(score>high){winner=v;high=score;need=hp*1.18f-allocation;}
            }
            if(winner==null)return;
            final var pick=winner;
            users.sort(Comparator.comparingDouble(u->u.attackTarget==pick?-1000:Formation.gap(u,pick)));
            float assigned=0;int redirected=0;
            for(var u:users){
                if(!u.canAttackUnitType(pick)||!u.isWithinEngagementRange(pick))continue;
                if(u.r()==f.gun && pick.r()==f.mammoth && Formation.gap(u,pick)<pick.getEngagementRange(u)+12)continue;
                if(u.attackTarget!=pick && u.attackTarget!=null && seen.contains(u.attackTarget) &&
                    u.isWithinEngagementRange(u.attackTarget) && u.attackTarget.currentHealth<=85 && !worker(pick))continue;
                reserve.add(u);assigned+=shot(u);cool.put(u.objectId,now+140);
                if(u.attackTarget!=pick){
                    c.command(u).setAttackTarget(pick);
                }
                if(assigned>=need && reserve.size()>=2 || worker(pick) && reserve.size()>=4)break;
            }
            if(reserve.isEmpty())break;
            board.damage.merge(pick.objectId,assigned,Float::sum);

            users.removeAll(reserve);
        }
    }
    float shot(OrderableUnit u){return u.r()==f.gun?125f:u.r()==f.z.heavy?65f:Math.max(38,Math.min(185f,Clash.power(u)*.048f));}
}
