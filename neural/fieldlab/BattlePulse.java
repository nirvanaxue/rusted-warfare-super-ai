package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** Per-side own-unit counters. Pairing two sides is an offline evaluation operation only. */
final class BattlePulse {
    private static final float[] SCALE={20,15,10,16,8,40000,8,6,6,4,10,10,6,14,8,2000,2000,5,4,3000,60000,8000};
    final float[] features=new float[22];
    int observed=-1;
    private record Last(float x,float y,float hp,int damaged,float dealt,float forward) {}
    private final Map<Long,Last> prior=new HashMap<>();
    private int lastSample=-600;
    void record(AiContext c,List<OrderableUnit> own,PointF home) {
        if (c.tick()-lastSample<300)return;
        lastSample=c.tick();
        int ready=0,ground=0,air=0,sea=0,fire=0,turrets=0,mines=0,workers=0,remote=0,building=0;
        int contact=0,moving=0,pushing=0,idle=0,attacking=0;
        double power=0,total=0,taken=0,dealt=0,range=0;
        var lost=new HashSet<>(prior.keySet());
        for (var u:own) {
            long id=u.objectId;
            lost.remove(id);
            var last=prior.get(id);
            float hp=u.currentHealth+u.shield;
            float d=distance(point(u),home);
            if (last!=null) {
                taken+=Math.max(0,last.hp-hp);
                dealt+=Math.max(0,u.totalDamageDealt-last.dealt);
                if(u.bs>0 && u.bs>last.damaged)contact++;
            }
            prior.put(id,new Last(u.posX,u.posY,hp,u.bs,u.totalDamageDealt,d));
            total+=u.r().c()*u.buildProgress;
            if(u.buildProgress<1) {building++;continue;}
            if(Dispatch.isMine(u))mines++;
            if(u.r()==AiUnits.builder() || u.r()==AiUnits.combatEngineer())workers++;
            if(u.r().isBuildingUnit()) {
                if(u.canAttack() && u.r()!=AiUnits.commandCenter())turrets++;
                continue;
            }
            if(!u.canAttack() || !u.canExecuteMovementCommands() || u.r()==AiUnits.combatEngineer())continue;
            ready++;
            power+=u.r().c();
            if(u.canAttackSurfaceUnits())fire++;
            if(u.getMovementType()==UnitMovementType.AIR)air++;
            else if(u.getMovementType()==UnitMovementType.WATER)sea++;
            else ground++;
            if(d>=650)remote++;
            var order=u.getCurrentWaypoint();
            if(order==null)idle++;
            else if(order.getCommandType()==UnitCommandType.attack || order.getCommandType()==UnitCommandType.attackMove)attacking++;
            if(last!=null) {
                double moved=Math.hypot(last.x-u.posX,last.y-u.posY);
                if(moved>65)moving++;
                if(d>last.forward+65 && d>470 && u.canAttackSurfaceUnits())pushing++;
                range+=moved;
            }
        }
        for(long id:lost)prior.remove(id);
        double[] values={ready,fire,ground,air,sea,Math.round(power),mines,workers,turrets,building,idle,moving,
                   pushing,remote,attacking,Math.round(taken),Math.round(dealt),contact,lost.size(),Math.round(range),
                   Math.round(total),Math.round(c.credits())};
        for (int i=0;i<values.length;i++)features[i]=(float)Math.max(0,Math.min(4,values[i]/SCALE[i]));
        observed=c.tick();
        // First valid row is frame 25, then 300-frame intervals (five game seconds).
        System.out.println("PULSE "+c.team().teamId+" "+c.tick()+" "+ready+" "+fire+" "+ground+" "+air+" "+sea+" "
            +Math.round(power)+" "+mines+" "+workers+" "+turrets+" "+building+" "+idle+" "+moving+" "+pushing+" "
            +remote+" "+attacking+" "+Math.round(taken)+" "+Math.round(dealt)+" "+contact+" "+lost.size()+" "
            +Math.round(range)+" "+Math.round(total)+" "+Math.round(c.credits()));
    }
}
