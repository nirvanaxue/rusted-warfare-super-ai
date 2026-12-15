package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.RefCrimsonEconomy.*;

/** Lab-only opponent using normal orders, friendly assets and its own sightings. */
final class FortressDrill {
    private int check;
    boolean opening(AiContext c, RefTidePlan p, RefCrimsonEconomy build,
                    List<OrderableUnit> own,List<BaseUnit> seen,List<OrderableUnit> workers,
                    List<OrderableUnit> free,List<OrderableUnit> mines,List<OrderableUnit> hubs) {
        int t=c.tick();
        if (p.islands || t>=28500 || p.baseThreat() && t>6500) return false;
        if (workers.size()<4 && make(c,hubs,AiUnits.builder())) return true;
        if (t>=check && !free.isEmpty()) {
            check=t+80;
            List<PointF> sites=new ArrayList<>();
            for (OrderableUnit m:mines) sites.add(point(m));
            sites.sort(Comparator.comparingDouble(q->distance(q,p.center)));
            sites.add(p.home);
            for (PointF q:sites) {
                if (free.stream().noneMatch(u->distance(q,point(u))<345)) continue;
                boolean air=own.stream().anyMatch(u->u.r().isBuildingUnit() && RefTidePlan.hitsAir(u) && distance(q,point(u))<200);
                boolean ground=own.stream().anyMatch(u->u.r().isBuildingUnit() && RefTidePlan.hitsGround(u) && distance(q,point(u))<195);
                if (!air && build.defend(c,own,workers,free,seen,q,true)) return true;
                if (!ground && build.defend(c,own,workers,free,seen,q,false)) return true;
            }
        }
        if (build.upgrade(c,mines,AiUnits.extractorT1(),AiUnits.extractorT2())) return true;
        if (build.upgrade(c,own,AiUnits.antiAirTurret(),AiUnits.antiAirTurretT2())) return true;
        if (build.upgrade(c,own,AiUnits.turretT1(),AiUnits.turretT2Gun())) return true;
        if (build.upgrade(c,mines,AiUnits.extractorT2(),AiUnits.extractorT3())) return true;
        if (t>8500 && build.upgrade(c,own,AiUnits.turretT2Gun(),AiUnits.turretT3Gun())) return true;
        if (t>11500 && !free.isEmpty() && c.credits()>3000) {
            if (AiUnits.count(own,AiUnits.repairBay())==0 && !building(workers,AiUnits.repairBay())
                    && build.place(c,free,seen,p.home,AiUnits.repairBay(),620)) return true;
            if (AiUnits.count(own,AiUnits.fabricatorT1())<5 && !building(workers,AiUnits.fabricatorT1())
                    && build.place(c,free,seen,p.home,AiUnits.fabricatorT1(),620)) return true;
        }
        if (t>10000 && build.upgrade(c,mines,AiUnits.extractorT3(),AiUnits.extractorT3Overclocked())) return true;
        if (t>15500 && !free.isEmpty() && AiUnits.count(own,AiUnits.airFactory())<4
                && !building(workers,AiUnits.airFactory()) && build.place(c,free,seen,p.home,AiUnits.airFactory(),550)) return true;
        return t<21000 && !p.crisis;
    }
}
