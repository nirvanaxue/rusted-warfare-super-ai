"""Integrate the frozen reduced-intervention controller with the generated mobile engine."""
from pathlib import Path
import shutil


def install(out, change):
    for java in (Path(__file__).parent / 'precision').glob('*.java'):
        shutil.copyfile(java, out / java.name)
    change(out/'MapPreview.java', '    public void clear() {', """    private int generation;

    int generation() { return generation; }

    PointF seat(int id) {
        Site site=labels.get(id);
        return site==null || ambiguous.contains(id) ? null : new PointF(site.x,site.y);
    }

    List<PointF> publicMines() {
        List<PointF> result=new ArrayList<>();
        for(Site site:resources) result.add(new PointF(site.x,site.y));
        return result;
    }

    public void clear() {
        generation++;""")
    change(out/'Town.java','    final Sortie sortiePlan;', '    final Sortie sortiePlan;\n    final WaveCoordinator intent;')
    change(out/'Town.java','        sortiePlan=new Sortie(this);','        sortiePlan=new Sortie(this);\n        intent=new WaveCoordinator(this);')
    change(out/'Town.java','        sortiePlan.observe(own,seen);','        sortiePlan.observe(own,seen);\n        intent.step(c,own,seen);')
    change(out/'Dispatch.java','        int kind=d.label(actor,type,event);','        if(d.city!=null)d.city.intent.record(type==null?actor.r():type,event);\n        int kind=d.label(actor,type,event);')
    change(out/'CrimsonForce.java','        if(plan!=null && plan.sea.track)army=plan.town.reserve.concentrate(c,army,seen);','        if(plan!=null && plan.sea.track)army=plan.town.intent.direct(c,army,seen);\n        if(plan!=null && plan.sea.track)army=plan.town.reserve.concentrate(c,army,seen);')
    change(out/'Sortie.java','        UnitType type=plants==0?z.mech:vehicles==0?z.land:plants<=vehicles?z.mech:z.land;','        UnitType type=z.intent.factory(plants==0?z.mech:vehicles==0?z.land:plants<=vehicles?z.mech:z.land,plants,vehicles);')
    for q,att in [('context.command(units).setMoveTarget(x, y);','false'),('context.command(units).setAttackMoveTarget(x, y);','true'),('context.command(units).setAttackTarget(target);','true')]:
     change(out/'AiOrders.java',q,q+' com.corrodinggames.rts.game.ai.custom.training.WaveCoordinator.order(context,units,'+att+','+('Long.toString(target.objectId)' if 'AttackTarget' in q else 'Math.round(x/80f)+","+Math.round(y/80f)')+');')
    change(out/'Town.java','        if(sortiePlan.buy(c,economy,crew,free,seen))return true;', '        if(intent.reinforce(c))return true;\n        if(sortiePlan.buy(c,economy,crew,free,seen))return true;')
    town=out/'Town.java'
    change(town,'    final WaveCoordinator intent;', '    final WaveCoordinator intent;\n    final Specialty job;')
    change(town,'        intent=new WaveCoordinator(this);','        MobileBoard.enter();\n        intent=new WaveCoordinator(this);\n        job=new Specialty(this);')
    change(town,'        intent.step(c,own,seen);','        intent.step(c,own,seen);\n        job.frame(c,own,seen);')
    change(town,'        if(!p.sea.track || now<2100)return false;', '''        if(!p.sea.track)return false;
        if(job.purchase(c,economy,crew,free,seen))return true;
        if(now<2100)return false;''')
    change(out/'Dispatch.java','        if(d.city!=null && (!d.city.sortiePlan.site(type) || !d.city.channel.site(type,x,y) ||','''        if(d.city!=null && (!d.city.job.permit(type) ||
                (!d.city.sortiePlan.site(type) && !d.city.job.primarySite(type)) || !d.city.channel.site(type,x,y) ||''')
    change(out/'Dispatch.java','        if(d.city!=null)d.city.intent.record(type==null?actor.r():type,event);','''        if(d.city!=null){d.city.intent.record(type==null?actor.r():type,event);
            d.city.job.receipt(type,event);}''')
    change(out/'Dispatch.java','    public static boolean allow(AiContext c,UnitType type) {','''    public static boolean approved(AiContext c,UnitType type,OrderableUnit factory){
        Dispatch d=LOCAL.get();
        return d==null || d.city==null || d.team!=c.team().teamId || d.city.job.permitOrder(factory.r(),type);
    }
    public static boolean allow(AiContext c,UnitType type) {''')
    change(out/'AiOrders.java','        type=Dispatch.production(context,type,factory);','''        type=Dispatch.production(context,type,factory);
        if(type!=null && !Dispatch.approved(context,type,factory))return false;''')
    change(out/'CrimsonForce.java','        if(plan!=null && plan.sea.track)army=plan.town.maneuver.apply(c,army,seen);','''        if(plan!=null && plan.sea.track)army=plan.town.job.react(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.maneuver.apply(c,army,seen);''')
    change(out/'Sortie.java','        if(r==z.fighter && heavy>=cover() && !z.p.raid())return false;', '''        if(r==z.fighter && heavy>=cover() && !z.p.raid() && !z.job.escort(heavy))return false;''')
    change(out/'Sortie.java','            if(heavy<cover() && (sky>0 || heavy==0))return z.fighter;','''            if(z.job.escort(heavy))return z.fighter;
            if(heavy<cover() && (sky>0 || heavy==0))return z.fighter;''')
    change(out/'TideIndustry.java','        if (fleet.update(c,own,workers,available,seen)) return;', '''        if ((!p.town.job.enabled || p.town.job.permit(AiUnits.seaFactory()) || p.town.job.lines[3])
                && fleet.update(c,own,workers,available,seen)) return;''')
    change(out/'CrimsonEconomy.java','                double cost = d + .26 * depth + (secured ? -160 : 0);','''                double cost = d + .26 * depth + (secured ? -160 : 0);
                if(plan!=null && plan.town.job.enabled){
                    float adjust=plan.town.job.mineCost(s.at);
                    if(adjust>10000)continue;
                    cost+=adjust;
                }''')
    change(out/'CrimsonEconomy.java','        if(plan!=null)plan.sea.dispatch(c,lead,best.at);','''        if(plan!=null){plan.town.job.claim(best.at);plan.sea.dispatch(c,lead,best.at);}''')
    change(out/'CrimsonEconomy.java','            if (projects!=null && projects.visit(c,workers,own,seen)) return;', '''            if(plan.town.job.investing() && plan.town.job.commit(c,this,workers,
                   workers.stream().filter(CrimsonEconomy::free).filter(w->!assigned(w)).toList(),hubs,seen))return;
            if (projects!=null && projects.visit(c,workers,own,seen)) return;''')
    change(out/'CrimsonEconomy.java','            if(plan.town.job.investing() && plan.town.job.commit', '''            if(plan.town.job.force.funds.hold(c,own,seen))return;
            if(plan.town.job.force.lift.finance(c,this,own,workers,workers.stream().filter(CrimsonEconomy::free).filter(w->!assigned(w)).toList(),seen))return;
            if(plan.town.job.force.funds.allocate(c,this,workers,workers.stream().filter(CrimsonEconomy::free).filter(w->!assigned(w)).toList(),seen))return;
            if(plan.town.job.engineer(c,own,this,workers,workers.stream().filter(CrimsonEconomy::free).filter(w->!assigned(w)).toList(),seen))return;
            if(plan.town.job.launch(c,own,seen))return;
            if(plan.town.job.investing() && plan.town.job.commit''')
    change(out/'CrimsonEconomy.java','            if (s.worker < 0) continue;', '''            if(plan!=null && plan.town.job.takenByAlly(s.at)){
                if(s.worker>=0){plan.sea.cancel(c,s.worker,"ally");s.worker=-1;}
                s.retry=now+260;continue;
            }
            if (s.worker < 0) continue;''')
    change(out/'CrimsonEconomy.java','        if(!claimable(q,c.tick()) || assigned(w)) return false;', '''        if(!claimable(q,c.tick()) || assigned(w) || plan!=null && plan.town.job.takenByAlly(q)) return false;''')
    change(out/'Coast.java','    private boolean outside(PointF q,List<BaseUnit> seen){','''    boolean advance(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        return enabled && survey(c,own,seen);
    }
    boolean vacancy(List<BaseUnit> seen){
        return z.p.pools.stream().anyMatch(q->outside(q,seen));
    }
    private boolean outside(PointF q,List<BaseUnit> seen){
        if(z.job.takenByAlly(q))return false;''')
    change(out/'Coast.java','                jobs.put(id,q);deadlines.put(id,z.now+3900);','''                int budget=z.job.passage?Math.min(7800,1800+(int)(2.35f*distance(point(u),q))):3900;
                jobs.put(id,q);deadlines.put(id,z.now+budget);
                if(z.job.ledger && z.job.desk!=null){
                    z.job.desk.mine.put(z.job.code(q),new Specialty.Claim(z.job.id,z.now+budget));
                    System.out.println("ROLE_ISLAND "+z.job.id+" "+z.now+" "+(int)q.x+" "+(int)q.y);
                }''')
    change(out/'CrimsonForce.java','        if(plan!=null && plan.sea.track)army=plan.town.duel.act(c,army,seen);','''        if(plan!=null && plan.sea.track)army=plan.town.job.sweep(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.duel.act(c,army,seen);''')
    change(out/'Dispatch.java','        return d.city.sortiePlan.replace(type,factory);','''        if(d.city.job.sweepOrder && type==d.city.strike)return type;
        return d.city.sortiePlan.replace(type,factory);''')
    change(out/'Dispatch.java','        if(!d.city.sortiePlan.allow(type))return false;','''        if(d.city.job.sweepOrder && type==d.city.strike)return true;
        if(!d.city.sortiePlan.allow(type))return false;''')
    change(out/'CrimsonEconomy.java','            plan.town.frame(c,own,seen);','''            plan.town.frame(c,own,seen);
            plan.town.job.force.funds.snapshot(c,own);
            plan.town.job.force.lift.act(c,own,seen);''')
    change(out/'CrimsonForce.java','        if(plan!=null && plan.sea.track)army=plan.town.job.sweep','''        if(plan!=null && plan.sea.track)army=plan.town.job.force.field(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.job.sweep''')
    change(out/'Dispatch.java','        if(!d.city.sortiePlan.allow(type))return false;', '''        var lift=d.city.job.force.lift;
        if(lift.manufacture && (type==lift.mother || type==lift.transport || type==UnitTypeEnum.experimentalHoverTank))return true;
        if(!d.city.sortiePlan.allow(type))return false;''')
    change(out/'CrimsonForce.java','            directArmy(c,army,seen);','''            directArmy(c,army,seen);
            if(plan.sea.track)plan.town.job.force.burst.finish(c,army,seen);''')
