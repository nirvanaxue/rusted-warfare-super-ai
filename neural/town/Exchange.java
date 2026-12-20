package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;

/**
 * Bounded local counterfactual. Simulates approach, focused volleys, return fire and
 * egress in plain data. Never advances the engine, issues orders or accesses replay state.
 * Unknown cooldowns start ready. All monetary values for disruption are policy estimates.
 */
final class Exchange {
    enum Choice { PRESS, FORM, LEAVE }
    record Result(boolean kill,int when,int lost,int cost,int remaining,int utility) {}
    record Decision(Choice choice,Result now,Result together,Result leave,int count){}
    private record Key(long target,int kind){}
    private record Cached(int until,int condition,Decision value){}
    private static final int LIMIT=20, THREATS=12, STEP=10, END=1320;
    private final Town z;
    final boolean enabled;
    private final Map<Key,Cached> memo=new HashMap<>();
    private final Map<Key,Integer> logAfter=new HashMap<>();
    private int refresh,calculations;
    private List<BaseUnit> contacts=List.of();
    private List<OrderableUnit> own=List.of();
    Exchange(Town t){z=t;enabled=t.has("seaForecast");}
    void update(List<BaseUnit> seen){
        if(!enabled)return;
        contacts=seen;own=z.p.army;calculations=0;
        if(z.now>=refresh){
            refresh=z.now+360;
            memo.values().removeIf(v->v.until<z.now);
            logAfter.values().removeIf(t->t<z.now);
        }
    }
    static int kind(OrderableUnit u){
        return airborne(u)?1:u.getMovementType()==UnitMovementType.WATER?2:0;
    }
    private static final class Body {
        float x,y,hp,shield,start,dx,dy,range,speed,damage,period,first,shot,distance,ammo;
        int cost,rounds;
        long id;
        boolean participating,stationary;
        void reset(){
            hp=start;distance=0;shot=first;rounds=0;
        }
    }
    // Combine linked barrels into an equivalent volley. Use native damage, warmup
    // and reload, not purchase price as a proxy for damage.
    private Body body(OrderableUnit u,BaseUnit victim,boolean friendly){
        Body b=new Body();b.id=u.objectId;
        b.x=u.posX;b.y=u.posY;b.cost=Math.max(100,u.r().c());
        b.shield=Math.max(0,u.shield);b.start=Math.max(1,u.currentHealth+b.shield);
        b.stationary=u.r().isBuildingUnit();
        b.speed=b.stationary?0:Math.max(.1f,u.getMoveSpeed()*.84f);
        b.range=u.getEngagementRange(victim);
        b.ammo=u.r()==z.missile?Math.max(0,(int)u.currentEnergy):999;
        float perTick=0,delay=Float.POSITIVE_INFINITY;
        int n=Math.min(u.getTechLevel(),u.movementLevels.length);
        for(int i=0;i<n;i++){
            float shot=u.q(i),period=u.b(i);
            if(!(shot>0) || !(period>0) || period>9000)continue;
            float charge=Math.max(0,u.e(i));
            float reload=friendly?Math.max(0,u.movementLevels[i].rotation):0;
            if(u.r()==z.p.jet && victim.r().isBuildingUnit())shot*=.5f;
            if(u.r()==z.p.laser)period=Math.max(period,50);
            if(u.r()==AiUnits.mechMinigun())period=Math.max(15,period-12);
            if(u.r()==z.missile)period=Math.max(period,70);
            if(u.r()==AiUnits.mechFlame())shot*=.8f;
            b.damage+=shot;perTick+=shot/Math.max(5,period);
            delay=Math.min(delay,Math.max(charge,reload));
        }
        if(b.damage==0 && u.canAttack()){
            // Some native weapon types expose only the projectile fired in-game.
            b.damage=45;perTick=.65f;delay=30;
        }
        b.first=Math.min(250,delay);
        b.period=Math.max(5,b.damage/Math.max(.01f,perTick));
        return b;
    }
    private static final class Combat {
        final Body[] allies=new Body[LIMIT],foes=new Body[THREATS];
        int n,m,close,worth,horizon,repairs,hold;
        long target;
        float x,y,hp,max;
        boolean building;
    }
    private int disruption(BaseUnit v,boolean air){
        float cost=Math.max(100,v.r().c());
        PointF at=point(v);
        if(worker(v)){
            boolean isolated=!z.channel.supplied(at) && distance(at,z.enemy)>425;
            int workers=0,assets=0;
            for(var p:contacts)if(distance(at,point(p))<320){
                if(worker(p))workers++;
                if(p.r().isBuildingUnit())assets++;
            }
            boolean mine=false;
            for(var q:z.p.pools)if(distance(q,at)<230){mine=true;break;}
            if(isolated && (mine || assets>0)){
                // Replacement travel, lost mining time and inability to extend the line.
                cost+=Math.min(2200,distance(at,z.enemy)*1.4);
                cost+=workers<=1?2300:workers==2?1450:420;
                if(z.now<18000 && workers<=2)cost+=1050;
            }else if(z.sortiePlan.working(v))cost+=950;
        }else if(v.r()==AiUnits.commandCenter()){
            cost+=12000;
        }else{
            if(hitsAir(v) && air)cost+=1350;
            if(v instanceof FactoryQueueInterface q && !q.dy() && (v.r()==z.aa || v.r()==z.aa2))
                cost+=v.r()==z.aa2?6900:950;
            if(Dispatch.isMine(v))cost+=1350;
            if(z.factory(v.r()) || v.r()==AiUnits.seaFactory())cost+=2100;
        }
        return Math.round(cost);
    }
    private Combat prepare(BaseUnit v,OrderableUnit lead,List<OrderableUnit> group){
        Combat s=new Combat();s.target=v.objectId;s.x=v.posX;s.y=v.posY;
        s.hp=Math.max(1,v.currentHealth+v.shield);s.max=Math.max(s.hp,v.maxHealth+v.shield);
        s.building=v.r().isBuildingUnit();s.worth=disruption(v,airborne(lead));
        s.horizon=worker(v)?640:END;
        for(var u:group){
            Body b=body(u,v,true);
            if(b.ammo<1 || b.damage<=0)continue;
            float d=(float)Math.max(1,Math.hypot(b.x-s.x,b.y-s.y));
            b.dx=(s.x-b.x)/d;b.dy=(s.y-b.y)/d;
            b.range=Math.max(0,b.range-7);
            float travel=Math.max(0,d-b.range)/Math.max(.1f,b.speed);
            boolean interrupt=(v.r()==z.aa || v.r()==z.aa2) &&
                    (v.buildProgress<1 || v instanceof FactoryQueueInterface q && !q.dy());
            b.participating=travel<=(worker(v)?530:interrupt?510:285) || u==lead;
            if(b.participating)s.close++;
            else s.hold=Math.max(s.hold,Math.min(300,(int)travel-200));
            s.allies[s.n++]=b;
            if(s.n==(worker(v)?(v.currentHealth>400?5:3):LIMIT))break;
        }
        for(var enemy:contacts){
            if(s.building && worker(enemy) && Clash.sq(enemy,v)<150*150)s.repairs++;
            if(s.m>=THREATS || !(enemy instanceof OrderableUnit u) || !u.canAttack() ||
                    !u.canAttackUnitType(lead) || !ready(u) || Clash.sq(v,u)>840*840)continue;
            var b=body(u,lead,false);
            if(b.damage<=0 || b.ammo<1)continue;
            // Mobile defenders can close a short gap while our front moves in.
            if(!b.stationary)b.range+=Math.min(105,70*b.speed);
            s.foes[s.m++]=b;
        }
        for(var f:z.channel.forts.values()){
            if(s.m>=THREATS)break;
            if(f.tick()==z.now || !(airborne(lead)?f.antiAir():f.ground()) ||
                    Math.hypot(s.x-f.at().x,s.y-f.at().y)>820)continue;
            Body b=new Body();b.id=-1;b.x=f.at().x;b.y=f.at().y;b.range=f.reach();
            b.damage=f.hq()?70:f.top()?(airborne(lead)?350:115):90;
            b.period=f.top()&&!airborne(lead)?30:70;b.ammo=999;s.foes[s.m++]=b;
        }
        return s;
    }
    // mode 0 advances with the current group, 1 waits for the second rank,
    // 2 withdraws immediately. Each run starts from the same snapshots.
    private Result play(Combat s,int mode){
        float hp=s.hp;
        int kill=-1,loss=0,lost=0;
        int horizon=mode==2?260:s.horizon;
        for(int i=0;i<s.n;i++)s.allies[i].reset();
        for(int j=0;j<s.m;j++)s.foes[j].reset();
        for(int t=0;t<=horizon;t+=STEP){
            boolean back=kill>=0 || mode==2;
            float damage=0;
            for(int i=0;i<s.n;i++){
                Body b=s.allies[i];
                if(b.hp<=0)continue;
                float dist=(s.x-b.x)*b.dx+(s.y-b.y)*b.dy-b.distance;
                float delta=STEP*b.speed;
                if(back || !b.participating && mode!=1){
                    b.distance-=delta;
                    continue;
                }
                if(mode==1 && t<s.hold && b.participating && dist>b.range)continue;
                if(dist>b.range){
                    b.distance+=Math.min(delta,dist-b.range);
                    continue;
                }
                b.shot-=STEP;
                if(b.shot<=0 && b.rounds<b.ammo){
                    damage+=b.damage;b.shot+=b.period;b.rounds++;
                }
            }
            for(int j=0;j<s.m;j++){
                Body f=s.foes[j];
                if(kill>=0 && f.id==s.target)continue;
                f.shot-=STEP;
                if(f.shot>0 || f.rounds>=f.ammo)continue;
                Body victim=null;double best=Double.MAX_VALUE;
                for(int i=0;i<s.n;i++){
                    Body b=s.allies[i];if(b.hp<=0)continue;
                    float dx=b.x+b.dx*b.distance-f.x,dy=b.y+b.dy*b.distance-f.y;
                    double d=dx*dx+dy*dy;
                    if(d>f.range*f.range)continue;
                    double rank=d*(.75+.25*b.hp/b.start);
                    if(rank<best){best=rank;victim=b;}
                }
                if(victim==null){f.shot=0;continue;}
                victim.hp-=f.damage;
                if(victim.hp<=0){loss+=victim.cost;lost++;}
                f.shot+=f.period;f.rounds++;
            }
            if(!back){
                hp-=damage;
                if(hp<=0){kill=t;horizon=t+200;}
                else if(s.repairs>0)hp=Math.min(s.max,hp+Math.min(3,s.repairs)*STEP*.23f);
            }
            if(lost==s.n)break;
        }
        for(int i=0;i<s.n;i++){
            Body b=s.allies[i];if(b.hp<=0)continue;
            loss+=Math.round(.22f*b.cost*Math.max(0,b.start-b.hp-b.shield)/b.start);
        }
        int gain=kill>=0?s.worth:0;
        return new Result(kill>=0,kill,lost,loss,Math.max(0,Math.round(hp)),gain-loss-(mode==1?s.hold:0));
    }
    Decision evaluate(BaseUnit v,OrderableUnit lead){
        if(!enabled || !contacts.contains(v) || !lead.canAttackUnitType(v))return null;
        int kind=kind(lead);
        Key key=new Key(v.objectId,kind);
        int condition=(int)((v.currentHealth+v.shield)/150)+contacts.size()*1000;
        Cached cached=memo.get(key);
        if(cached!=null && z.now<cached.until && cached.condition==condition)return cached.value;
        if(calculations>=6)return null;
        calculations++;
        List<OrderableUnit> group=new ArrayList<>();
        for(var u:own)if(kind(u)==kind && hitsGround(u) && u.canAttackUnitType(v) && !worker(u) &&
                (u==lead || Clash.sq(u,v)<920*920 && (airborne(u) ||
                 Clash.sq(u,v)<Math.pow(u.getEngagementRange(v)+165,2))))group.add(u);
        group.sort(Comparator.comparingDouble(u->Clash.sq(u,v)));
        Combat s=prepare(v,lead,group);
        if(s.n==0)return null;
        Result now=play(s,0),leave=play(s,2);
        Result together=s.n>s.close?play(s,1):now;
        boolean finish=now.kill && now.utility>=leave.utility;
        boolean wait=together.kill && together.utility>leave.utility && (!finish ||
                together.utility>now.utility+Math.max(800,s.worth/5));
        Choice choice=wait?Choice.FORM:finish?Choice.PRESS:Choice.LEAVE;
        var decision=new Decision(choice,now,together,leave,s.close);
        memo.put(key,new Cached(z.now+75,condition,decision));
        if(z.now>=logAfter.getOrDefault(key,0)){
            logAfter.put(key,z.now+360);
            System.out.println("B_SIM "+z.p.fieldTeam+" "+z.now+" "+v.r().v()+" "+choice+" "+s.close+" "+s.n+
                " "+now.when+" "+now.lost+" "+now.utility+" "+together.utility+" "+leave.utility);
        }
        return decision;
    }
}
