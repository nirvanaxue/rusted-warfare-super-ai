package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.units.OrderableUnit;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.*;

/** Track the actual survivors of a defense; unrelated tower fire cannot satisfy the response test. */
final class Recovery {
    private final int side;
    private final PointF home;
    private final float radius;
    private record Survivor(float start,float damage) {}
    private final Map<Long,Survivor> wave=new HashMap<>();
    private final Set<Long> crossed=new HashSet<>();
    private final Set<Long> fought=new HashSet<>();
    private int pressed=-10000,opened=-1,previous=-10000,firstCross=-1,firstHit=-1;
    private boolean pending;
    Recovery(int side,PointF home,float radius) {
        this.side=side;this.home=home;this.radius=radius;
    }
    private void finish(int now,String cause) {
        System.out.println("RESPONSE "+side+" "+opened+" "+now+" "+cause+" "+wave.size()+" "
                +crossed.size()+" "+fought.size()+" "+firstCross+" "+firstHit);
        wave.clear();crossed.clear();fought.clear();opened=-1;
    }
    void observe(int now,boolean threat,int cover,List<OrderableUnit> force) {
        if(threat){pressed=now;pending=true;}
        if(opened>0) {
            for (var u:force) {
                Survivor member=wave.get(u.objectId);
                if (member==null)continue;
                float r=distance(point(u),home);
                if(r>=member.start+190 && r>radius*.9f) {
                    crossed.add(u.objectId);
                    if (crossed.size()>=2 && firstCross<0)firstCross=now;
                }
                if (crossed.contains(u.objectId) && r>=radius*.9 && u.totalDamageDealt>member.damage+1) {
                    fought.add(u.objectId);
                    if (firstHit<0)firstHit=now;
                }
            }
            if (now-opened>=5400 || threat)finish(now,threat?"renewed":"observed");
        }
        if (threat || !pending || now-pressed<400 || now-previous<1200 || now<5400)return;
        pending=false;
        if (cover<1)return;
        int value=0;
        for(var u:force) if(Counterplay.mobile(u) && u.canAttackSurfaceUnits()
                && distance(point(u),home)<radius && u.currentHealth>.55*u.maxHealth) {
            wave.put(u.objectId,new Survivor(distance(point(u),home),u.totalDamageDealt));
            value+=u.r().c();
        }
        if(wave.size()<2 || value<3500) {
            System.out.println("REBUILD "+side+" "+now+" "+wave.size()+" "+value+" "+cover);
            wave.clear();
            return;
        }
        opened=previous=now;firstCross=firstHit=-1;
        System.out.println("RELEASE "+side+" "+now+" "+wave.size()+" "+value+" "+cover);
    }
}
