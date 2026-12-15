package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.actions.ActionId;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;

import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Offline-only opposing player. Reissues a recorded opening from a local TSV.
 * Unit bindings are by birth order and resource position. Enemy attacks require current vision. */
final class ReplayDrill {
    private record Role(String type, int rank, float x, float y) {}
    private final Map<Long,Role> roles = new HashMap<>();
    private final Map<String,List<Long>> births = new HashMap<>();
    private final List<String[]> commands = new ArrayList<>();
    private final List<PointF> pools;
    private final PointF home;
    private final int turn;
    private final float refX,refY;
    private int index, sent, lastBirth;
    private boolean reported;

    ReplayDrill(PointF home, List<PointF> pools) {
        this.home=home;
        this.pools=pools;
        try {
            List<String> lines=Files.readAllLines(Path.of(System.getProperty("tide.drill")));
            String[] origin=lines.remove(0).split("\\t");
            refX=Float.parseFloat(origin[0]); refY=Float.parseFloat(origin[1]);
            turn=Math.hypot(refX-home.x,refY-home.y)<120 ? 1 : -1;
            for (String line:lines) {
                String[] row=line.split("\\t",-1);
                if (row[0].equals("role")) {
                    roles.put(Long.parseLong(row[1]),new Role(familyName(row[2]),Integer.parseInt(row[3]),
                            Float.parseFloat(row[4]),Float.parseFloat(row[5])));
                } else commands.add(row);
            }
        } catch (Exception ex) { throw new IllegalArgumentException(ex); }
    }

    private String family(BaseUnit u) { return familyName(u.r().v()); }
    private static String familyName(String v) {
        if (v.startsWith("c_turret_")) return "c_turret_t1";
        if (v.startsWith("c_antiAirTurret")) return "c_antiAirTurret";
        if (v.startsWith("extractor")) return "extractor";
        if (v.startsWith("mechFactory")) return "mechFactory";
        return v;
    }
    private PointF point(float x,float y) {
        if (turn==1) return new PointF(x,y);
        if (Math.hypot(x-refX,y-refY)<400) return new PointF(home.x-(x-refX),home.y-(y-refY));
        var m=GameEngine.getInstance().tileMap;
        return new PointF(m.getWorldWidth()-x,m.getWorldHeight()-y);
    }
    private static double d(BaseUnit u,PointF p) {return Math.hypot(u.posX-p.x,u.posY-p.y);}
    private BaseUnit target(List<? extends BaseUnit> present,long k,boolean friendly) {
        Role r=roles.get(k);
        if (r==null) return null;
        PointF dest=point(r.x,r.y);
        if (!friendly || r.type.equals("extractor") || r.type.contains("turret") || r.type.contains("antiAir")) {
            return present.stream().filter(u->family(u).equals(r.type))
                    .filter(u->!friendly || d(u,dest)<(r.type.equals("extractor")?36:42))
                    .min(Comparator.comparingDouble(u->d(u,dest))).orElse(null);
        }
        List<Long> ids=births.getOrDefault(r.type,List.of());
        if (r.rank>=ids.size()) return null;
        return present.stream().filter(u->u.objectId==ids.get(r.rank)).findFirst().orElse(null);
    }

    void step(AiContext c) {
        if (index==commands.size()) {
            if (!reported) System.out.printf("DRILL_COMPLETE team=%d orders=%d sent=%d%n",c.team().teamId,index,sent);
            reported=true;
            return;
        }
        int t=c.tick();
        if (t-lastBirth<12 && Integer.parseInt(commands.get(index)[0])>t) return;
        List<OrderableUnit> own=c.ownUnits();
        lastBirth=t;
        for (OrderableUnit u:own) {
            List<Long> ids=births.computeIfAbsent(family(u),_k->new ArrayList<>());
            if (!ids.contains(u.objectId)) ids.add(u.objectId);
        }
        while (index<commands.size() && Integer.parseInt(commands.get(index)[0])<=t) {
            String[] row=commands.get(index++);
            var units=Arrays.stream(row[1].split(",")).map(s->target(own,Long.parseLong(s),true))
                    .filter(u->u instanceof OrderableUnit && !u.canNotBeGivenOrdersByPlayer())
                    .map(u->(OrderableUnit)u).toArray(OrderableUnit[]::new);
            if (units.length==0) continue;
            PointF dest=point(Float.parseFloat(row[3]),Float.parseFloat(row[4]));
            long id=Long.parseLong(row[5]);
            switch (row[2]) {
                case "move": c.orders().move(dest.x,dest.y,units);break;
                case "attackMove": c.orders().attackMove(dest.x,dest.y,units);break;
                case "build": {
                    var type=AiUnits.resolve(row[6]);
                    if (type==null) continue;
                    PointF build=type==AiUnits.extractorT1()?pools.stream()
                            .min(Comparator.comparingDouble(q->MechPlaybook.distance(q,dest))).orElse(dest):dest;
                    var issue=c.command(units);
                    issue.isQueued=row.length>8 && row[8].equals("1");
                    issue.isInstantCommand=row.length>9 && row[9].equals("1");
                    issue.setBuildTarget(build.x,build.y,type,1);break;
                }
                case "loadInto": {
                    BaseUnit transport=target(own,id,true);
                    if (transport==null) continue;
                    var passengers=Arrays.stream(units).filter(u -> u!=transport).toArray(OrderableUnit[]::new);
                    if (passengers.length==0) continue;
                    c.command(passengers).setLoadIntoTarget(transport);break;
                }
                case "patrol": {
                    var issue=c.command(units);
                    issue.isQueued=row.length>8 && row[8].equals("1");
                    issue.setPatrolTarget(dest.x,dest.y);break;
                }
                case "attack": {
                    BaseUnit enemy=target(c.visibleEnemies(),id,false);
                    if (enemy==null) continue;
                    c.orders().attack(enemy,units);break;
                }
                case "repair": case "guard": {
                    BaseUnit ally=target(own,id,true);
                    if (ally==null) continue;
                    if (row[2].equals("guard")) c.command(units).setGuardTarget(ally);
                    else c.orders().repair(ally,units);
                    break;
                }
                case "rally": c.command(units).setRallyPoint(dest); break;
                case "action": {
                    if (row[6].equals("-1")) continue;
                    var command=c.command(units);
                    command.stopCurrentAction=row[7].equals("1");
                    command.setActionId(ActionId.intern(row[6]));break;
                }
                default:continue;
            }
            sent++;
            if (!row[2].equals("move")) System.out.printf("DRILL tick=%d order=%s item=%s%n",t,row[2],row[6]);
        }
    }
}
