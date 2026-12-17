package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Local exchange features. The only enemy inputs are objects currently in the team's view. */
final class Clash {
    static final int DIM=36;
    final float[] x=new float[DIM];
    final List<OrderableUnit> friends=new ArrayList<>(),foes=new ArrayList<>();
    final PointF contact;
    int immediate,targets;
    float support,risk;
    static boolean mobile(OrderableUnit u){
        return ready(u) && !u.r().isBuildingUnit() && u.canAttack() && u.canExecuteMovementCommands() && !worker(u);
    }
    static float range(BaseUnit v){return v instanceof OrderableUnit a && v.canAttack()?a.m():0;}
    static float life(BaseUnit v){
        return Math.max(0,Math.min(1,(v.currentHealth+v.shield)/Math.max(1,v.maxHealth+v.unitShieldMax)));
    }
    static float value(BaseUnit v){
        return Math.max(100,v.r().c())*(.18f+.82f*life(v));
    }
    static boolean focus(BaseUnit v){
        return v.r()==AiUnits.commandCenter() || v.r()==AiUnits.landFactory() || v.r()==AiUnits.airFactory()
                || v.r()==AiUnits.mechFactory() || v.r()==AiUnits.seaFactory();
    }
    static float power(OrderableUnit u) {
        if(!u.canAttack() || !ready(u))return 0;
        float hp=u.currentHealth+u.shield;
        float ammo=u.r()==AiUnits.resolve("missileAirship") && u.currentEnergy<1?.38f:1f;
        return (float)Math.sqrt(Math.max(50,u.r().c())*Math.min(5000,hp+50))
                *(.62f+Math.min(450,u.m())/500f)*ammo;
    }
    static float sq(BaseUnit a,BaseUnit b){float dx=a.posX-b.posX,dy=a.posY-b.posY;return dx*dx+dy*dy;}
    static BaseUnit center(List<OrderableUnit> own,List<BaseUnit> seen,PointF home,PointF skip){
        BaseUnit near=null;
        double best=Double.MAX_VALUE;
        for(var v:seen){
            if(skip!=null && distance(point(v),skip)<850)continue;
            if(!ready(v) && !v.r().isBuildingUnit())continue;
            double r=900*900;
            for(var u:own)if(mobile(u)){
                r=Math.min(r,sq(u,v));
                if(r<90*90)break;
            }
            if(r>590*590)continue;
            double score=Math.sqrt(r)-(v.canAttack()?75:0)-(focus(v)?64:0)
                    -(distance(home,point(v))<720?55:0);
            if(score<best){best=score;near=v;}
        }
        return near;
    }
    Clash(List<OrderableUnit> own,List<BaseUnit> seen,PointF home,BaseUnit at){
        contact=point(at);
        for(var u:own)if(ready(u) && (mobile(u) || u.r().isBuildingUnit() && u.canAttack())
                && sq(u,at)<=555*555)friends.add(u);
        for(var u:seen)if(u instanceof OrderableUnit a && sq(u,at)<=455*455 &&
                (u.r().isBuildingUnit() || u.canAttack() || worker(u)))foes.add(a);
        support=encode(friends,foes,0);risk=encode(foes,friends,15);
        x[30]=Math.min(3,distance(contact,home)/1050);
        x[31]=at.r().isBuildingUnit()?1:0;
        x[32]=focus(at)?1:0;
        x[33]=(support-risk)/(support+risk+400);
        x[34]=(x[4]-x[19])/(.1f+x[4]+x[19]);
        x[35]=(x[2]-x[17])/(.1f+x[2]+x[17]);
    }
    private float encode(List<OrderableUnit> units,List<OrderableUnit> other,int k){
        float total=0;
        for(var u:units){
            float cost=value(u);
            x[k]+=1f/8;
            x[k+1]+=cost/8500;
            x[k+2]+=(u.currentHealth+u.shield)/5200f;
            if(!ready(u)||!u.canAttack())continue;
            float mass=power(u);
            boolean reached=false,can=false,close=false;
            for(var v:other)if(u.canAttackUnitType(v)){
                can=true;
                float gap=sq(u,v),r=u.getEngagementRange(v);
                if(gap<r*r){reached=true;break;}
                if(gap<(r+155)*(r+155))close=true;
            }
            if(can){
                float adjusted=mass*(reached?1.0f:close?.83f:u.r().isBuildingUnit()?.1f:.55f);
                total+=adjusted;
                x[k+3]+=adjusted/6700;
                if(reached){
                    x[k+4]+=mass/4800;
                    if(k==0)immediate++;else targets++;
                }
                x[k+5]=Math.max(x[k+5],range(u)/320f);
            }
            if(u.i())x[k+6]+=cost/6400;
            if(u.Q())x[k+7]+=cost/3000;
            if(hitsGround(u))x[k+8]+=mass/6500;
            if(hitsAir(u))x[k+9]+=mass/6500;
            if(u.r().isBuildingUnit())x[k+10]+=mass/4200;
            if(u.shield>0)x[k+11]+=u.shield/1600;
            if(u.currentHealth<.6f*u.maxHealth)x[k+12]+=1f/4;
            if(u.m()>=230)x[k+13]+=mass/4800;
            if(u.r()==AiUnits.heavyTank() || u.r()==AiUnits.mechMinigun() || u.r()==AiUnits.amphibiousJet())x[k+14]+=cost/5500;
        }
        for(int j=k;j<k+15;j++)x[j]=Math.min(4,x[j]);
        return total;
    }
}
