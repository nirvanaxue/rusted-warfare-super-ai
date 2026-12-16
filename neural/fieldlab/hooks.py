"""Training-only hooks. The baseline path must continue to produce byte-identical command streams."""


def inject(out,change,*,mobile=False):
    strategy=out/'TrainingStrategy.java'
    if not mobile:
        change(strategy,'if (context.tick()>=peaceTicks) referenceForce.update(context,own.stream()',
               'if (context.tick()>=peaceTicks && !DuelPractice.defending(context,own,seen,home)) referenceForce.update(context,own.stream()')
    change(strategy,'dispatch=Dispatch.open(team,home,pools,center);',
           'dispatch=Dispatch.open(team,home,pools,center);\n            if(dispatch!=null)dispatch.pulse=pulse;')
    change(strategy,'private Budget ledger;', 'private final BattlePulse pulse=new BattlePulse();'+('' if mobile else '\n    private Budget ledger;'))
    change(strategy,'public void onEconomy(AiContext context, float elapsedFrames) {\n        List<OrderableUnit> own = context.ownUnits();',
           '''public void onEconomy(AiContext context, float elapsedFrames) {
        List<OrderableUnit> own = context.ownUnits();
        if (home!=null) pulse.record(context,own,home);''')
    econ=out/'CrimsonEconomy.java'
    change(out/'AiOrders.java','|| !context.canPlaceBuilding(type, x, y)) return false;',
           '|| !context.canPlaceBuilding(type, x, y) || !Dispatch.checkOrigin(context,type,x,y)) return false;')
    change(econ,'private static boolean free(OrderableUnit u) {',
           'private static boolean free(OrderableUnit u) {\n        if(Dispatch.busy(u))return false;')
    change(econ,'    private final ExpansionPolicy<Site> expansion;', '''    private final ExpansionPolicy<Site> expansion;
    private final WorkPlan projects;

    boolean assigned(OrderableUnit w) {
        return industry.fleet.assigned(w) || sites.stream().anyMatch(s -> s.worker==w.objectId);
    }
    boolean reserved(long id) {return sites.stream().anyMatch(s->s.worker==id);}
    void release(OrderableUnit w) {
        for (Site s:sites) if (s.worker==w.objectId) s.worker=-1;
    }
    boolean claimable(PointF at,int now) {
        for (Site s:sites) if(s.at==at) return s.retry<=now && !s.occupied && s.worker<0;
        return false;
    }
    boolean claim(AiContext c,OrderableUnit w,PointF q,List<BaseUnit> seen) {
        if(!claimable(q,c.tick()) || assigned(w)) return false;
        PointF approach=MechPlaybook.reachableNear(c,w,q,seen,75f);
        if(approach==null || paths.sampledRoute(w,approach,c.tick()).stream()
                .anyMatch(p->danger(seen,p,70))) return false;
        for (Site s:sites) if(s.at==q) {
            s.worker=w.objectId;
            s.expires=c.tick()+1500+Math.round(distance(point(w),approach)*2.3f);
            if (paths.visible(c,q) && distance(point(w),q)<245
                    && c.orders().tryBuildBuilding(AiUnits.extractorT1(),q.x,q.y,w)) return true;
            paths.march(c,List.of(w),approach,false);
            return true;
        }
        return false;
    }''')
    change(econ,'        industry = plan == null ? null : new TideIndustry(plan, this);',
           '''        industry = plan == null ? null : new TideIndustry(plan, this);
        projects = plan==null ? null : WorkPlan.create(this,plan,team);''')
    change(econ,'            plan.observe(c, own, seen, mines);',
        '''            plan.observe(c, own, seen, mines);
            if (projects!=null && projects.visit(c,workers,own,seen)) return;''')
    change(out/'TideIndustry.java','        boolean alert=p.baseThreat();','''        boolean alert=p.baseThreat();
        if (WorkPlan.reserve(c)) {
            if (!available.isEmpty()) base.assist(c,available,own,seen);
            return;
        }''')
    change(out/'TidePlan.java','    final String style;', '    final int fieldTeam;\n    final String style;')
    change(out/'TidePlan.java','        this.home = home;', '        fieldTeam=team;\n        this.home = home;')
    change(out/'TidePlan.java','    int airCount;', '    int reformUntil;\n    int nextReform;\n    int actualContact;\n    float[] risk;\n    int airCount;')
    change(out/'TideIndustry.java','        boolean airDanger=p.raid() || p.recentAirLoss>=2 && p.observedAir()>=2;',
        '''        boolean airDanger=p.raid() || p.recentAirLoss>=2 && p.observedAir()>=2;
        if (p.reformUntil>t && t>=p.nextReform && !alert && !airDanger && cash>2400 && net<3) {
            boolean ranged=p.groundedAA()>1 || p.towerCount>1 || p.armor();
            boolean ordered=false;
            if (!island && advanced && (ranged || p.front==0))
                ordered=make(c,plants,ranged?p.laser:AiUnits.mechMinigun());
            if(!ordered && hasAir && p.groundedAA()<3) ordered=make(c,hangars,p.jet);
            if(!ordered && hasAir && cash>3600) ordered=make(c,hangars,ship);
            if(!ordered && !hasAir) ordered=upgradeHangar(c,hangars);
            if(!ordered && hangars.isEmpty() && !building(workers,AiUnits.airFactory()))
                ordered=site(c,available,seen,AiUnits.airFactory());
            p.nextReform=t+(ordered?550:125);
            if(ordered) {
                System.out.println("REFORM "+p.fieldTeam+" "+t);
                return;
            }
        }''')
    force=out/'CrimsonForce.java'
    change(force,'    private final TidePlan plan;', '    private final AirTasks airTasks;\n    private final TidePlan plan;')
    change(force,'        this.plan = plan;', '        airTasks=plan==null?null:new AirTasks(plan,plan.fieldTeam);\n        this.plan = plan;')
    change(force,'        List<OrderableUnit> ground = army.stream().filter(MechPlaybookCombat::surface).toList();',
           '''        if(airTasks!=null) army=airTasks.filter(c,army,seen);
        List<OrderableUnit> ground = army.stream().filter(MechPlaybookCombat::surface).toList();''')
    change(force,'    private final AirTasks airTasks;', '    private final Counterplay response;\n    private final AirTasks airTasks;')
    change(force,'        airTasks=plan==null?null:new AirTasks(plan,plan.fieldTeam);',
        '''        response=plan==null?null:new Counterplay(plan);
        airTasks=plan==null?null:new AirTasks(plan,plan.fieldTeam);''')
    change(force,'        if(airTasks!=null) army=airTasks.filter(c,army,seen);',
        '''        if(airTasks!=null) army=airTasks.filter(c,army,seen);
        if(response!=null) army=response.direct(c,army,seen);
        if(DuelPractice.reserveTest(c,army,home))return;''')
    change(out/'TideFleet.java','filter(u->u.getMovementType()==WATER).count();',
           'filter(u->u.getMovementType()==WATER && u.r()!=AiUnits.amphibiousJet()).count();')
