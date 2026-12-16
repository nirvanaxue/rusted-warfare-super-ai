package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.*;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.make;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.idle;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.building;

/** Development-only opponent. Uses a private, time-binned construction agenda, never replayed units or money. */
final class RecordedStyle {
    private final Town z;
    private final boolean shelter;
    private final List<Slot> slots=new ArrayList<>();
    private final Set<Long> busy=new HashSet<>();
    private int assault,post,finishWar,issued,search,allIn;
    private final Map<Long,Integer> moveAfter=new HashMap<>();
    private final class Slot {
        int due,code,until,attempt,retry;
        long actor=-1;
        PointF at;
        UnitType order;
        Slot(int t,int k,PointF q,String label){
            due=t;code=k;at=q;
            order=switch(k){
                case -2 -> AiUnits.extractorT1();
                case 0 -> z.fab;
                case 1 -> z.hangar;
                case 2 -> label.startsWith("mech")?z.mech:z.land;
                case 3 -> z.lab;
                case 4 -> z.aa;
                case 5 -> label.contains("lightning")?z.shock:z.gun;
                case 6 -> label.equals("repairbay")?z.repair:z.screen;
                default -> null;};
        }
        boolean occupied(){
            for(var u:z.sites)if(Math.abs(u.posX-at.x)<32 && Math.abs(u.posY-at.y)<32)return true;
            return false;
        }
        boolean progress(AiContext c,List<OrderableUnit> crew,List<BaseUnit> seen) {
            int t=c.tick();
            if(order==null || t<due || t<retry)return false;
            if(occupied()){release();retry=t+120;return false;}
            OrderableUnit w=null;
            if(actor>=0) {
                for(var u:crew)if(u.objectId==actor){w=u;break;}
                if(w==null || t>=until){release();retry=t+240;return false;}
                var current=w.getCurrentWaypoint();
                if(current!=null && current.getCommandType()==UnitCommandType.build)return false;
            }
            if(w==null){
                if(c.credits()<order.c())return false;
                double closest=Double.MAX_VALUE;
                for(var u:crew){
                    double d=distance(point(u),at);
                    if(!Dispatch.bare(u) || busy.contains(u.objectId) || d>=closest ||
                        u.findActionForUnitType(order,true)==null || !LandNavigation.reachesNear(c,u,at,140)) continue;
                    closest=d;w=u;
                }
                if(w==null){retry=t+135;return false;}
                actor=w.objectId;busy.add(actor);until=t+2200+(int)(closest*2.1);
            }
            PointF here=point(w);
            if(distance(here,at)>172 || !z.p.route.visible(c,at)){
                if(moveAfter.getOrDefault(w.objectId,0)>t)return false;
                var q=MechPlaybook.reachableNear(c,w,at,List.of(),95);
                if(q==null){release();retry=t+610;}
                else {c.orders().move(q.x,q.y,w);moveAfter.put(w.objectId,t+490);}
                return false;
            }
            if(c.credits()<order.c())return false;
            for(int i=0;i<(code==-2?1:13);i++) {
                double a=i*Math.PI/3;
                float reach=i==0?0:i<=6?67:115;
                PointF q=code==-2?at:MechFactoryAssignment.constructionPoint(order,at.x+reach*(float)Math.cos(a),at.y+reach*(float)Math.sin(a));
                if(!z.p.route.visible(c,q) || code!=-2 && !WorkPlan.canPlace(c,w,order,q))continue;
                if(c.orders().tryBuildBuilding(order,q.x,q.y,w)){
                    at=q;issued++;retry=t+125;return true;
                }
            }
            retry=t+650;attempt++;release();
            return false;
        }
        void release(){if(actor>=0)busy.remove(actor);actor=-1;}
    }
    RecordedStyle(Town z) {
        this.z=z;
        try(var f=new java.io.BufferedReader(new java.io.FileReader(System.getProperty("field.net.lesson")))){
            int[] a=Arrays.stream(f.readLine().split(" ")).mapToInt(Integer::parseInt).toArray();
            float vx=a[2]-a[0],vy=a[3]-a[1];
            float span=(float)Math.hypot(vx,vy);
            if(Math.abs(z.span-span)>95)throw new IllegalArgumentException("wrong drill map");
            float cos=(vx*z.fx+vy*z.fy)/span,sin=(vx*z.fy-vy*z.fx)/span;
            shelter=a[4]==1;
            for(String l;(l=f.readLine())!=null;){
                String[] pieces=l.split(" ");
                float x=Integer.parseInt(pieces[2])-a[0],y=Integer.parseInt(pieces[3])-a[1];
                var q=new PointF(z.home.x+x*cos-y*sin,z.home.y+x*sin+y*cos);
                int k=Integer.parseInt(pieces[1]);
                if(k==-2){
                    PointF raw=q;
                    q=z.p.pools.stream().min(Comparator.comparingDouble(m->distance(raw,m))).orElse(null);
                    if(q==null || distance(q,raw)>640)continue;
                }
                slots.add(new Slot(Integer.parseInt(pieces[0])*60,k,q,pieces[4]));
            }
            System.out.println("LESSON_START "+z.p.fieldTeam+" "+shelter+" "+slots.size());
        }catch(java.io.IOException e){throw new IllegalStateException(e);}
    }
    void run(AiContext c,List<OrderableUnit> own,List<OrderableUnit> workers,List<BaseUnit> seen) {
        int t=z.now;
        if(t>=post){
            post=t+3600;
            System.out.println("LESSON_STEP "+z.p.fieldTeam+" "+t+" "+issued+" "+z.towers+" "+z.fabs+" "+z.army);
        }
        if(t>=assault){attack(c,own,seen);assault=t+255;}
        for(var u:z.sites)if(u.r()==AiUnits.commandCenter() && z.workers<(shelter?4:3) && idle(u)
              && make(c,List.of(u),AiUnits.builder()))return;
        if(t>760)for(var u:z.sites)if(idle(u) && Dispatch.isMine(u)){
            UnitType to=u.r()==AiUnits.extractorT1()?AiUnits.extractorT2():
                        u.r()==AiUnits.extractorT2() && t>(shelter?9200:2350)?AiUnits.extractorT3():
                        u.r()==AiUnits.extractorT3() && t>17000?AiUnits.extractorT3Overclocked():null;
            if(to!=null && c.orders().tryUpgrade(u,to))return;
        }
        if(c.credits()>400 && t>=search) {
            search=t+50;
            for(var slot:slots)if(slot.progress(c,workers,seen))return;
        }
        if(t>3700)for(var u:z.sites)if(idle(u)){
            UnitType r=u.r();
            UnitType to=r==z.aa && t>4600?z.aa2:r==z.aa2 && t>17900?z.aa3:
                        r==z.gun && t>6800?z.gun2:r==z.gun2 && t>17000?z.gun3:
                        r==z.shock?z.shock2:r==z.fab?z.fab2:r==z.fab2?z.fab3:
                        r==z.mech?AiUnits.mechFactoryT2():null;
            if(to!=null && c.orders().tryUpgrade(u,to))return;
            if((r==z.hangar || r==z.land) && u.getUpgradeLevel()<2 && c.orders().tryUpgrade(u,null))return;
        }
        if(!shelter){
            for(var u:z.sites)if(idle(u)){
                if(u.r()==z.mech && make(c,List.of(u),AiUnits.mechMissile()))return;
                if(u.r()==AiUnits.mechFactoryT2() && z.armor<4 && make(c,List.of(u),AiUnits.mechMinigun()))return;
                if(u.r()==z.land && u.getUpgradeLevel()>=2 && make(c,List.of(u),z.heavy))return;
                if(u.r()==z.hangar && u.getUpgradeLevel()>=2 && make(c,List.of(u),
                        z.airCover<Math.max(3,z.airStrike/2)?z.fighter:z.strike))return;
            }
        }else if(t>55000 && c.credits()>2800) {
            for(var u:z.sites)if(idle(u) && u.r()==z.hangar && u.getUpgradeLevel()>1)
                if(make(c,List.of(u),z.missile))return;
        }
        if(t%125==0)for(var w:workers)if(Dispatch.bare(w) && !busy.contains(w.objectId)){
            for(var u:z.sites)if((!ready(u) || u.currentHealth<u.maxHealth*.75) && distance(point(w),point(u))<540 &&
                        w.canRepairTarget(u) && LandNavigation.reachesNear(c,w,point(u),95)){
                c.orders().repair(u,w);return;
            }
        }
    }
    void attack(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        var soldiers=own.stream().filter(u->!u.r().isBuildingUnit() && u.canExecuteMovementCommands() && u.canAttack() &&
                ready(u) && !worker(u)).toList();
        if(soldiers.isEmpty())return;
        if(soldiers.size()>=(shelter?88:Math.min(48,9+z.now/2800)) && z.now>finishWar) {
            allIn=z.now+6400;finishWar=z.now+8700;
        }
        for(var u:soldiers){
            BaseUnit target=seen.stream().filter(t->u.canAttackUnitType(t) && distance(point(t),point(u))<380)
              .min(Comparator.comparingDouble(t->distance(point(t),point(u))-(worker(t)?170:0))).orElse(null);
            if(target!=null){c.orders().attack(target,u);continue;}
            if(z.now<allIn){
                PointF q=MechPlaybook.reachableNear(c,u,z.enemy,List.of(),215);
                if(q!=null)c.orders().attackMove(q.x,q.y,u);
            }else if(distance(point(u),z.home)>740)c.orders().attackMove(z.home.x,z.home.y,u);
        }
    }
}
