package io.github.rwx.watch;
import com.corrodinggames.rts.game.GameLogic;
import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import java.awt.Color;
import java.util.*;

final class Stats {
    static final int ARMY=0,VALUE=1,CASH=2,INCOME=3,LAND=4,AIR=5,SEA=6,STRIKE=7,COVER=8,CONTACT=9,WORKER=10,
        MINES=11,FABS=12,BASE=13,DEFENCE=14,HQ=15,HEALTH=16,AA=17,READY=18,TIER=19,TOOLS=20;
    static final String[] NAMES={"作战单位","兵力总造价","资金余额","收入","地面部队","空中部队","海上部队","对地造价","纯防空造价","正在接敌造价",
        "建造者","资源采集器","资源制造仪","生产工厂","防御设施","指挥中心","剩余耐久折价","防空塔","带弹飞艇","三级制造仪","施工中"};
    static final int F=NAMES.length;
    final int tick;
    final float w,h;
    final Map<Integer,Force> forces=new LinkedHashMap<>();
    final ArrayList<Dot> dots=new ArrayList<>();
    record Dot(float x,float y,int seat,int type,boolean firing) {}
    record Aim(float x,float y){}
    static final Map<String,String> types=Map.ofEntries(
        Map.entry("heavyTank","重型坦克"),Map.entry("tank","坦克"),Map.entry("artillery","自行火炮"),Map.entry("hoverTank","悬浮坦克"),
        Map.entry("mechMinigun","机枪机甲"),Map.entry("mechLaser","激光机甲"),Map.entry("mechMissile","防空机甲"),
        Map.entry("mechFlame","喷火机甲"),Map.entry("mechHeavyMissile","重型导弹机甲"),Map.entry("mechArtillery","火炮机甲"),
        Map.entry("mechGun","基础机甲"),Map.entry("mechLightning","特斯拉机甲"),Map.entry("amphibiousJet","两栖战机"),
        Map.entry("amphibiousJet_underwater","两栖战机 · 水下"),Map.entry("heavyInterceptor","重型拦截机"),Map.entry("c_interceptor","拦截机"),
        Map.entry("interceptor","拦截机"),Map.entry("missileAirship","导弹飞艇"),Map.entry("bomber","轰炸机"),Map.entry("gunShip","武装直升机"),
        Map.entry("lightGunship","轻型武装直升机"),Map.entry("helicopter","直升机"),Map.entry("airShip","飞艇"),Map.entry("fireBee","火蜂"),
        Map.entry("heavyHoverTank","重型悬浮坦克"),Map.entry("aaBeamGunship","防空光束机"),Map.entry("battleShip","战列舰"),
        Map.entry("heavyBattleship","重型战舰"),Map.entry("heavyAAShip","重型防空舰"),Map.entry("missileShip","导弹舰"),
        Map.entry("heavySub","重型潜艇"),Map.entry("lightSub","轻型潜艇"),Map.entry("nautilusSubmarine","鹦鹉螺潜艇"),
        Map.entry("nautilusSubmarineLand","鹦鹉螺 · 陆地"),Map.entry("scout","侦察车"),Map.entry("ladybug","瓢虫"),
        Map.entry("experimentalHoverTank","实验型悬浮坦克"),Map.entry("experimentalTank","实验型坦克"),
        Map.entry("mammothTank","猛犸坦克"),Map.entry("laserTank","激光坦克"),Map.entry("plasmaTank","等离子坦克"),
        Map.entry("gunBoat","炮艇"),Map.entry("attackSubmarine","潜艇"),Map.entry("corvette","轻巡洋舰"));
    static class Force {
        final int id;
        final int[] n=new int[F];
        final int color;
        final String caption;
        final Map<String,Integer> mix=new TreeMap<>(),cost=new TreeMap<>();
        final Map<String,Aim> locate=new TreeMap<>();
        float x=Float.NaN,y;
        Force(PlayerTeam p, Tape tape){
            id=p.teamId;
            color=p.getTeamColorArgb();
            String s=p.teamName;
            caption=tape.focus>=0?tape.name(id):s==null||s.isBlank()?tape.name(id):
                    s.contains("Crimson") || s.contains("赤潮")?"赤潮":s.equals("Player")?"玩家":s;
            n[CASH]=(int)Math.floor(p.credits);
            n[INCOME]=p.getScaledIncomeRate();
        }
    }
    final Aim combat;
    Stats(GameLogic g,Tape tape,boolean live){
        tick=g.currentTick;
        w=g.tileMap.getWorldWidth();h=g.tileMap.getWorldHeight();
        for(int seat:Take.sides()){
            PlayerTeam q=PlayerTeam.k(seat);
            if(q!=null && (!live||q==g.playerTeam))forces.put(q.teamId,new Force(q,tape));
        }
        var active=new HashMap<Long,float[]>();
        for(BaseUnit u:BaseUnit.getGlobalUnitList()){
            if(u.isDead || u.team==null || !(u instanceof OrderableUnit a))continue;
            Force p=forces.get(u.team.teamId);
            if(p==null)continue;
            int[] n=p.n;String id=u.r().v();
            boolean b=u.r().isBuildingUnit();
            boolean hq=u.r()==AiUnits.commandCenter();
            boolean worker=u.r()==AiUnits.builder() || u.r()==AiUnits.combatEngineer() || u.r().l()&&!b&&!u.canAttack();
            if(Float.isNaN(p.x)||hq||b&&n[HQ]==0&&id.equals("landFactory")){p.x=u.posX;p.y=u.posY;}
            if(u.buildProgress<1f){
                n[TOOLS]++;
                if(b)dots.add(new Dot(u.posX,u.posY,p.id,1,false));
                continue;
            }
            boolean firing=a.attackTarget!=null && !a.attackTarget.isDead && a.canAttackUnitType(a.attackTarget)
                    && a.isWithinEngagementRange(a.attackTarget);
            if(u.transportContainer==null)dots.add(new Dot(u.posX,u.posY,p.id,hq?3:b?2:worker?1:0,firing));
            if(firing && !live){
                float xx=(u.posX+a.attackTarget.posX)*.5f,yy=(u.posY+a.attackTarget.posY)*.5f;
                long key=(long)(xx/440)*65536+(long)(yy/440);
                var hotspot=active.computeIfAbsent(key,k->new float[3]);
                hotspot[0]+=xx;hotspot[1]+=yy;hotspot[2]++;
            }
            if(b){
                if(hq)n[HQ]++;
                if(id.contains("extractor")||u.r().p())n[MINES]++;
                if(id.contains("fabricator")){n[FABS]++;if(u.r()==AiUnits.fabricatorT3())n[TIER]++;}
                if(id.toLowerCase(Locale.ROOT).contains("factory"))n[BASE]++;
                if(!hq && (u.canAttack() || id.equals("laserDefence") || id.equals("repairbay")))n[DEFENCE]++;
                if(!hq && a.canAttack() && a.canAttackFlyingUnits())n[AA]++;
                continue;
            }
            if(worker){n[WORKER]++;continue;}
            if(!u.canAttack()||!a.canExecuteMovementCommands())continue;
            int price=Math.max(0,u.r().c());
            n[ARMY]++;n[VALUE]+=price;
            n[HEALTH]+=Math.round(price*Math.clamp((u.currentHealth+u.shield)/Math.max(1f,u.maxHealth+u.unitShieldMax),0f,1f));
            if(u.i())n[AIR]++;else if(u.getMovementType()==UnitMovementType.WATER||u.Q())n[SEA]++;else n[LAND]++;
            if(a.canAttackSurfaceUnits())n[STRIKE]+=price;
            else if(a.canAttackFlyingUnits())n[COVER]+=price;
            if(firing)n[CONTACT]+=price;
            if(id.equals("missileAirship")&&u.currentEnergy>=1)n[READY]++;
            String s=types.getOrDefault(id,id);
            p.mix.merge(s,1,Integer::sum);
            p.cost.merge(s,price,Integer::sum);
            if(u.transportContainer==null && (firing || !p.locate.containsKey(s)))p.locate.put(s,new Aim(u.posX,u.posY));
        }
        float highest=0;Aim at=null;
        for(var cell:active.values())if(cell[2]>highest){
            highest=cell[2];at=new Aim(cell[0]/highest,cell[1]/highest);
        }
        combat=at;
    }
}
