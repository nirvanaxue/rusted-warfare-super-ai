"""Isolated training and mobile hooks for the next strategy."""
from pathlib import Path
import shutil


def capacity(folder,count):
    if shutil.disk_usage(folder).free<20*2**30+count*5*2**20:raise RuntimeError('Storage review required')


def install(out,change,*,mobile=False):
    for java in Path(__file__).parent.glob('*.java'):shutil.copyfile(java,out/java.name)
    plan=out/'TidePlan.java'
    change(plan,'    final int fieldTeam;', '    final int fieldTeam;\n    final Town town;')
    change(plan,'        shortList=!islands', '        town=new Town(this);\n        shortList=!islands')
    econ=out/'CrimsonEconomy.java'
    change(econ,'            plan.sea.collect(c,plan,own,seen);',
           '            plan.sea.collect(c,plan,own,seen);\n            plan.town.frame(c,own,seen);')
    change(econ,'            if (projects!=null && projects.visit(c,workers,own,seen)) return;',
           '''            if(plan.town.channel.recover(c,this,own))return;
            if (projects!=null && projects.visit(c,workers,own,seen)) return;''')
    change(econ,'        List<OrderableUnit> local = new ArrayList<>(available);',
           '''        if(plan!=null && plan.town.plots.takes(type))return plan.town.plots.build(c,available,seen,type);
        List<OrderableUnit> local = new ArrayList<>(available);''')
    change(out/'WorkPlan.java','    private static boolean canPlace(', '    static boolean canPlace(')
    change(out/'TideIndustry.java','        if (WorkPlan.reserve(c)) {',
           '''        if(p.town.decide(c,base,own,workers,available,hubs,seen))return;
        if (WorkPlan.reserve(c)) {''')
    dispatch=out/'Dispatch.java'
    change(dispatch,'    WorkPlan planner;','    WorkPlan planner;\n    Town city;')
    change(dispatch,'        if(d==null || !d.layout || d.team!=c.team().teamId || type.p() || type==AiUnits.extractorT1()) return true;',
           '''        if(d==null || d.team!=c.team().teamId)return true;
        if(d.city!=null && (!d.city.sortiePlan.site(type) || !d.city.channel.site(type,x,y) ||
                !d.city.plots.district(type,x,y)))return false;
        if(type.p() || type==AiUnits.extractorT1())return true;
        if(d.city!=null && !d.city.mature && d.city.generator(type) &&
                (d.city.front(x,y)>380 || Math.hypot(x-d.city.home.x,y-d.city.home.y)>1000))return false;
        if(d.city!=null && d.city.checked() && (d.city.post(type) || d.city.generator(type) || d.city.factory(type)))
            return d.city.plots.allowed(c,type,x,y);
        if(!d.layout)return true;''')
    change(dispatch,'        int kind=d.label(actor,type,event);',
           '''        if(d.city!=null && d.city.checked() && event.equals("build") &&
                (d.city.post(type) || d.city.generator(type) || d.city.factory(type)))d.city.plots.start(actor,type,x,y);
        int kind=d.label(actor,type,event);''')
    change(dispatch,'    static boolean busy(OrderableUnit u) {',
           '''    public static boolean deferGenerator(AiContext c,UnitType type) {
        Dispatch d=LOCAL.get();
        return d!=null && d.team==c.team().teamId && d.city!=null && d.city.generator(type) &&
                (d.city.coast.defer() || d.city.oreFirst.defer(c));
    }
    public static UnitType production(AiContext c,UnitType type,OrderableUnit factory){
        Dispatch d=LOCAL.get();
        if(d==null || d.team!=c.team().teamId || d.city==null || type==null || factory==null)return type;
        return d.city.sortiePlan.replace(type,factory);
    }
    public static boolean allow(AiContext c,UnitType type) {
        Dispatch d=LOCAL.get();
        if(d==null || d.team!=c.team().teamId || d.city==null)return true;
        if(!d.city.sortiePlan.allow(type))return false;
        if(!d.city.coast.allow(type))return false;
        if(!d.city.workshop.allow(type))return false;
        if(!d.city.field.allow(type))return false;
        if(!d.city.balance.allow(type))return false;
        if(!d.city.perimeter.allow(type))return false;
        if(!d.city.tempo.allow(type))return false;
        if(d.city.wing.engaged){
            if(!d.city.wing.allow(type))return false;
            if(type==d.city.missile || type==d.city.wing.bomber)return true;
        }
        if(!d.city.mature)return true;
        return d.city.response.allow(type) && d.city.cycle.allow(type)
                && ((!d.city.response.main() && d.city.response.delayed) || d.city.industry.allow(type));
    }
    static boolean busy(OrderableUnit u) {''')
    change(out/'AiOrders.java','        if (action.usesActionTarget()) {',
           '''        if (Dispatch.deferGenerator(context,type))return false;
        if (action.usesActionTarget()) {''')
    change(out/'AiOrders.java','        if (!AiUpgrades.canIssue(unit, action)) return false;',
           '''        if (!AiUpgrades.canIssue(unit, action)) return false;
        if (Dispatch.deferGenerator(context,unit.r()))return false;''')
    change(out/'AiOrders.java','    public boolean tryQueueUnit(UnitType type, OrderableUnit factory) {',
           '''    public boolean tryQueueUnit(UnitType type, OrderableUnit factory) {
        type=Dispatch.production(context,type,factory);
        if(type!=null && !Dispatch.allow(context,type))return false;''')
    change(out/'AiOrders.java','        context.command(units).setAttackTarget(target);',
           '''        if(Dispatch.intercept(context,target,units))return;
        context.command(units).setAttackTarget(target);''')
    change(dispatch,'    public static UnitType production(AiContext c,UnitType type,OrderableUnit factory){',
           '''    public static boolean intercept(AiContext c,BaseUnit target,OrderableUnit[] units){
        return Sortie.intercept(c,target,units);
    }
    public static UnitType production(AiContext c,UnitType type,OrderableUnit factory){''')
    change(out/'CrimsonForce.java','    void update(AiContext c, List<OrderableUnit> army, List<BaseUnit> seen) {',
           '''    void update(AiContext c, List<OrderableUnit> army, List<BaseUnit> seen) {
        if(plan==null || !plan.town.sortiePlan.enabled){directArmy(c,army,seen);return;}
        try{
            Sortie.ACTIVE.set(plan.town.sortiePlan);
            directArmy(c,army,seen);
        }finally{Sortie.ACTIVE.remove();}
    }
    private void directArmy(AiContext c, List<OrderableUnit> army, List<BaseUnit> seen) {''')
    change(out/'CrimsonForce.java','        if(plan!=null && plan.sea.track)army=plan.sea.conversion.advance(c,plan,army,seen);',
           '''        if(plan!=null && plan.sea.track)army=plan.town.duel.act(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.channel.direct(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.reserve.concentrate(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.maneuver.apply(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.trail.direct(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.response.screen(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.airGuard.cover(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.field.counter(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.perimeter.cover(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.cleanup.assign(c,army,seen);
        if(plan!=null && plan.sea.track && plan.town.contact.active())army=plan.town.contact.assign(c,army,c.ownUnits(),seen);
        if(plan!=null && plan.sea.track && plan.town.sortie.active)army=plan.town.sortie.direct(c,army,seen);
        if(plan!=null && plan.sea.track && plan.town.mature)army=plan.town.airGroup.run(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.town.reserve.manage(c,army,seen);
        if(plan!=null && plan.sea.track)army=plan.sea.conversion.advance(c,plan,army,seen);''')
    flight=out/'TideFlight.java'
    change(flight,'        if (!airborne(u) && previous.containsKey(u.objectId)',
           '''        if (p.town.has("seaSmooth") && airborne(u) && now>12600 && !p.baseThreat()
                && previous.containsKey(u.objectId) && distance(dest,previous.get(u.objectId))<160
                && now<until+125 && u.currentHealth>.7*u.maxHealth)return;
        if (!airborne(u) && previous.containsKey(u.objectId)''')
    if not mobile:
        if out.parent.name.startswith('town_roomX'):
            shutil.copyfile(Path(__file__).parent.parent/'advance'/'Review.java',out/'Review.java')
            change(out/'TrainingStrategy.java','        if (home!=null) pulse.record(context,own,home);',
                '''        if (home!=null) pulse.record(context,own,home);
        if ((context.tick()-Integer.getInteger("town.offset",0))%300==25 && home!=null)
            Review.record(context,own,context.visibleEnemies(),home);''')
        if out.parent.name=='town_roomRescue':
            from .experiments import attach
            attach(out,change)
        from ..field import b
        context=out/'AiContext.java'
        shutil.copyfile(b.HOME/'core/src/main/java/com/corrodinggames/rts/game/ai/strategy/AiContext.java',context)
        change(context,'    public int tick() { return GameEngine.getInstance().currentTick; }',
               '''    private static final int STAGE=Integer.getInteger("town.offset",0);
    public int tick() { return STAGE+GameEngine.getInstance().currentTick; }''')
        change(out/'CrossingNet.java','if (m.now!=25+steps*150)',
               'if (m.now!=Integer.getInteger("town.offset",0)+25+steps*150)')
        change(out/'FleetChoice.java','if(m.now==950){',
               'if(m.now==950 || Integer.getInteger("town.offset",0)>0 && m.now==25+Integer.getInteger("town.offset",0)){')
        for java in (Path(__file__).parent/'fixtures').glob('*.java'):shutil.copyfile(java,out/java.name)
        change(plan,'    final Town town;', '    final Town town;\n    final RecordedStyle lesson;')
        change(plan,'        town=new Town(this);','''        town=new Town(this);
        lesson=town.has("seaSpar")?new RecordedStyle(town):null;''')
        change(econ,'            plan.town.frame(c,own,seen);',
            '''            plan.town.frame(c,own,seen);
            if(plan.lesson!=null){plan.lesson.run(c,own,workers,seen);return;}''')
        change(out/'CrimsonForce.java','        if(plan!=null && plan.sea.track)army=plan.town.reserve.manage(c,army,seen);',
            '''        if(plan!=null && plan.lesson!=null)return;
        if(plan!=null && plan.sea.track)army=plan.town.reserve.manage(c,army,seen);''')
