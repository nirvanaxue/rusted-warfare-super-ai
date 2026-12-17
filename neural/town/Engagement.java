package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.air.AmphibiousJet;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

/** Candidate orders for a single engagement. Each decision sees only friendly units
 * and current sightings. Target references live only for this callback. */
final class Engagement {
    static final int FOCUS=1, RELAY=2, RANGE=3, COVER=4, INTERDICT=5, DIVE=6, DIM=68;
    static final int SIZE=7;
    final List<OrderableUnit> squad=new ArrayList<>();
    final Clash battle;
    final float[] x;
    final Town z;
    final PointF contact;
    int mask=1;
    boolean legal(int action){return (mask&(1<<action))!=0;}

    static float gap(BaseUnit a,BaseUnit b){return (float)Math.sqrt(Clash.sq(a,b));}
    static boolean usable(Town z,OrderableUnit u){
        return Clash.mobile(u) && u.transportContainer==null && !u.canNotBeGivenOrdersByPlayer() &&
              u.getMovementType()!=UnitMovementType.WATER && !z.sortie.committed(u.objectId) &&
              !u.Q();
    }
    static boolean missile(Town z,OrderableUnit u){return u.r()==z.missile;}
    static boolean guard(OrderableUnit u){return u.i() && hitsAir(u) && !hitsGround(u);}
    static boolean bruiser(OrderableUnit u){
        return u.r()==AiUnits.mechMinigun() || u.r()==AiUnits.heavyTank() || u.r()==AiUnits.mechFlame();
    }
    static Engagement sample(Town z,List<OrderableUnit> army,List<BaseUnit> seen,AiContext c){
        if(army.isEmpty() || seen.isEmpty() || army.size()>175 || seen.size()>145)return null;
        BaseUnit lead=null;
        float high=-100000;
        for(var v:seen){
            if(!(v instanceof OrderableUnit) || v.transportContainer!=null || v.isDead ||
                !(v.canAttack() || worker(v) || v.r().isBuildingUnit()))continue;
            int count=0,in=0; float nearest=9999;
            for(var u:army){
                float d=Clash.sq(u,v);
                if(d>445*445 || !usable(z,u) || !u.canAttackUnitType(v))continue;
                float r=u.getEngagementRange(v);
                if(d>(r+180)*(r+180))continue;
                count++;
                if(d<r*r)in++;
                nearest=Math.min(nearest,(float)Math.sqrt(d)-r);
            }
            if(count==0 || in==0 && nearest>140)continue;
            float h=Math.min(in,4)*90+Math.min(count,5)*42-nearest*.44f+
                    (worker(v)?104:Clash.focus(v)?75:v.canAttack()?60:0) + (distance(z.home,point(v))<640?45:0);
            if(h>high){lead=v;high=h;}
        }
        if(lead==null)return null;
        var e=new Engagement(z,c.ownUnits(),army,seen,lead);
        return e.squad.isEmpty()||e.squad.size()>25||e.battle.foes.size()>40||e.mask==1?null:e;
    }
    private Engagement(Town town,List<OrderableUnit> own,List<OrderableUnit> live,List<BaseUnit> seen,BaseUnit at){
        z=town;contact=point(at);battle=new Clash(own,seen,z.home,at);
        x=Arrays.copyOf(battle.x,DIM);
        int shields=0,guards=0,combined=0,tagged=0,support=0,air=0,ground=0,shooters=0,pressured=0;
        int guns=0,tanks=0,standoff=0,shallow=0,amph=0,canGun=0;
        float lowest=1,total=0,lowShield=1,largest=0,attackers=0,rangeGap=0;
        boolean aa=false,across=false,inWater=false;
        for(var v:battle.foes){
            if(worker(v))x[56]+=.25f;
            if(v.r().isBuildingUnit() && !ready(v))x[57]+=.25f;
            if(v.i())air++;
            if(!v.i() && !v.r().isBuildingUnit())ground++;
            if(v.r().isBuildingUnit() && hitsAir(v))aa=true;
            if(v.r()==z.shock || v.r()==z.shock2)x[61]=1;
            if(v.r().isBuildingUnit() && Clash.focus(v))x[62]=1;
            if(guard(v))x[63]+=.25f;
            if(v.canAttackSubmergedUnits() && v.canAttack())x[64]=1;
            if(bruiser(v))x[65]+=.25f;
            if(v.r()==z.missile)x[66]+=.25f;
            if(v.r()==AiUnits.mechArtillery() || v.r()==AiUnits.resolve("c_turret_t1_artillery"))x[67]=1;
        }
        for(var u:live){
            if(!usable(z,u) || distance(point(u),contact)>510)continue;
            boolean hit=false,near=false,reach=false;int beenHit=0;
            for(var v:battle.foes){
                float d=gap(u,v);
                if(v.canAttack() && v.canAttackUnitType(u) && v.isWithinEngagementRange(u) && v.attackTarget==u)beenHit++;
                if(!u.canAttackUnitType(v))continue;
                float r=u.getEngagementRange(v);
                if(d>r+195)continue;
                near=true;
                hit|=d<=r;
                if(worker(v) || v.r().isBuildingUnit() && !ready(v))tagged++;
                float diff=r-v.getEngagementRange(u);
                if(v.canAttack() && v.canAttackUnitType(u) && diff>=28 && d<r+45){
                    reach=true;rangeGap=Math.max(rangeGap,diff);
                }
            }
            if(!near)continue;
            squad.add(u);
            float life=Clash.life(u);
            lowest=Math.min(lowest,life);total+=life;
            if(u.unitShieldMax>1){
                shields++;
                lowShield=Math.min(lowShield,u.shield/u.unitShieldMax);
            }
            if(beenHit>0){pressured++;attackers+=beenHit;}
            largest=Math.max(largest,beenHit);
            if(guard(u))guards++;
            if(u.i() && hitsGround(u))combined++;
            if(u.r()==AiUnits.mechMinigun())guns++;
            if(u.r()==z.heavy)tanks++;
            if(hit)shooters++;
            if(reach)standoff++;
            if(!u.i() && u.m()>=200)canGun++;
            if(u instanceof AmphibiousJet jet){
                amph++;
                if(jet.isOverWater())inWater=true;
            }
            if(missile(z,u) && u.currentEnergy<1)shallow++;
            if(u.r()==AiUnits.mechArtillery())support++;
        }
        int n=squad.size();
        if(n==0)return;
        x[36]=n/8f;x[37]=lowest;x[38]=total/n;x[39]=shields/(float)n;x[40]=lowShield;
        x[41]=pressured/(float)n;x[42]=attackers/6f;x[43]=largest/4f;x[44]=shooters/(float)n;
        x[45]=guns/4f;x[46]=tanks/5f;x[47]=guards/5f;x[48]=combined/5f;x[49]=amph/4f;
        x[50]=inWater?1:0;x[51]=shallow/3f;x[52]=standoff/4f;x[53]=rangeGap/180;
        x[54]=support/3f;x[55]=canGun/4f;x[58]=air/5f;x[59]=ground/6f;x[60]=aa?1:0;
        for(int i=36;i<DIM;i++)x[i]=Math.min(4,x[i]);
        mask|=1<<FOCUS;
        if(n>=2 && (pressured>0 || lowest<.91f || shallow>0))mask|=1<<RELAY;
        if(standoff>0 || support>0 || n>=3 && (tanks>0 || guns>0 || canGun>0))mask|=1<<RANGE;
        if(guards>0 && air>0 || n>=2 && air>0 && combined>0 && battle.x[9]>0)mask|=1<<COVER;
        if(tagged>0)mask|=1<<INTERDICT;
        if(inWater && x[64]==0 && (air>0 || aa || battle.x[22]>0))mask|=1<<DIVE;
    }
}
