"""Developer alternatives are compiled separately from the locked Sea evaluation."""
def apply(out, change, m, econ, industry, force):
    change(m,'    final int team;', '    final int team;\n    final Contest contest=new Contest();')
    change(econ,'            plan.sea.collect(c,plan,own,seen);',
        '''            plan.sea.collect(c,plan,own,seen);
            if(plan.sea.config.contains("seaStand"))plan.sea.contest.frame(own);''')
    change(econ,'            if (w == null || s.occupied || ambush || now > s.expires) {',
        '''            if (w!=null && plan!=null && s.occupied && !ambush && now<=s.expires
                    && plan.sea.contest.dispute(c,plan,w,s.at,seen)){
                s.worker=-1;
                s.retry=now+900;
                return true;
            }
            if (w == null || s.occupied || ambush || now > s.expires) {''')
    change(econ,'        if (expansion != null) expansion.reset();',
        '''        if (plan!=null && (plan.sea.config.contains("seaSplit") || plan.sea.config.contains("seaSafe"))){
            plan.sea.contest.clear();
            for(Site outstanding:sites)if(outstanding.worker>=0)plan.sea.contest.outstanding(outstanding.at);
        }
        if (expansion != null) expansion.reset();''')

    change(econ,'                if(plan!=null && w.r()==AiUnits.combatEngineer())cost+=plan.sea.choice.route(plan,w,s.at,seen);',
        """                if(plan!=null)cost+=plan.sea.contest.race(plan,w,s.at,claims,mines.size(),secured)
                        +plan.sea.contest.separate(plan,s.at,w,mines.size());
                if(plan!=null && w.r()==AiUnits.combatEngineer())cost+=plan.sea.choice.route(plan,w,s.at,seen);""")
    work=out/'WorkPlan.java'
    change(work,'    int now, lastPurchase,', '    boolean rushSite;\n    int now, lastPurchase,')
    change(work,'        generate(c,d,workers,own,seen);',
        '''        generate(c,d,workers,own,seen);
        Job dispute=best.get(TOWER);
        rushSite=mode.contains("seaReact") && dispute!=null && now<5700 && p.incomeCount<=1 &&
                !p.baseThreat() && c.credits()>=1100 && seen.stream().anyMatch(e->
                    (worker(e) || Dispatch.isMine(e) && e.buildProgress<1f) && distance(point(e),dispute.at)<162);
        ''')
    change(work,'        if (choice==0 && mode.contains("seaFront")',
        '''        if (choice==0 && rushSite && best.containsKey(TOWER)) {
            Dispatch.report("SEA_REACT "+now+" "+best.get(TOWER).id);
            choice=TOWER;
        }
        if (choice==0 && mode.contains("seaFront")''')
    change(m,'    final int team;', '    final int team;\n    final Operations ops=new Operations();')
    change(m,'        choice.frame(c,p,own,seen);',
           '        choice.frame(c,p,own,seen);\n        ops.effects(now,own,p.jet);')
    change(industry,'        int screen=AiUnits.count(own,AiUnits.mechMissile());',
        '''        if(p.sea.ops.crew(c,p,own,seen,available,hubs,builders,base))return;
        int screen=AiUnits.count(own,AiUnits.mechMissile());''')
    change(force,'        if(airTasks!=null) army=airTasks.filter(c,army,seen);',
        '''        if(plan!=null && plan.sea.track)army=plan.sea.ops.engage(c,plan,army,seen);
        if(airTasks!=null) army=airTasks.filter(c,army,seen);''')
    change(work,'        if (choice==0 && rushSite',
        '''        if (choice==0 && mode.contains("seaAlert") && p.observedAir()>=3 && p.strikeCount>0
                && p.interceptors<=p.observedAir() && (p.incomeCount>=2 || p.raid())) {
            int action=best.containsKey(AA2)?AA2:best.containsKey(AA)?AA:0;
            if(action>0){
                choice=action;
                Dispatch.report("SEA_ALERT "+now+" "+action+" "+p.observedAir());
            }
        }
        if (choice==0 && rushSite''')
    air=out/'AirTasks.java'
    change(air,'        dive=modes.contains("dive");',
        '''        dive=modes.contains("dive") || modes.contains("seaDip");''')
    change(air,'            if(cold || !AmphibiousJet.z.canAfford(jet,false))return false;',
        '''            if(plan.sea.config.contains("seaDip") &&
                   (chasers==0 || objective==null && jet.currentHealth>jet.maxHealth*.54f ||
                    plan.baseThreat() || plan.sea.waterAccess(here)<420))return false;
            if(cold || !AmphibiousJet.z.canAfford(jet,false))return false;''')
    if out.parent.name=='sea_peak':late(out,change)
    if out.parent.name=='sea_harvest':
        path=out/'TideFleet.java'
        change(path,'        if (ships>=need) return false;',
            '''        if (p.sea.config.contains("seaIsland") && p.islands && made<=3 && p.sea.away==0
                 && !p.dockUnderPressure() && p.sea.seenShips==0 && ships>0 && now<20000 && c.credits()<6500) {
             if(now%300==25)System.out.println("SEA_SAVE "+now+" "+ships);
             return false;
        }
        if (ships>=need) return false;''')
        change(industry,'        if (invest(c,mines,seen,net)) return;',
            '''        if (p.sea.config.contains("seaBridge") && p.sea.remote>0 && p.sea.away==0 &&
                    p.incomeCount>=1 && p.incomeCount<=3 && !p.baseThreat() && !p.raid() &&
                    p.sea.ships>=1 && p.sea.seenShips==0 && t>5500 && t<19200 &&
                    AiUnits.count(own,AiUnits.combatEngineer())==0) {
                var near=available.stream().filter(w->!fleet.assigned(w)).toList();
                if(shoreEconomy(c,own,near,workers,seen,1)) {
                    System.out.println("SEA_BRIDGE "+t+" "+p.sea.ships);return;
                }
                if (cash<3500 && t%2300<1700 && own.stream().anyMatch(u->u.r()==AiUnits.landFactory() && idle(u)))return;
        }
        if (invest(c,mines,seen,net)) return;''')
    if out.parent.name=='sea_channel':
        change(out/'TideFleet.java','        if(fast && !p.islands && seaSize<620)fast=false;',
             '''        if(fast && !p.islands && seaSize<620) {
            // survey has already rejected small bodies of water with no access to offshore income.
            fast=p.sea.config.contains("seaChannel") && seaSize>=420 && p.sea.coastal>=2;
        }''')
    if out.parent.name=='sea_inland' or out.parent.name.startswith("town_"):
        change(m,'    final int team;', '''    final int team;
    private int surplus=-1;
    boolean expansionReady(AiContext c,TidePlan p) {
        if(!config.contains("seaStable") || remote>0 || coastal>0 || seaRatio>=.065f)return true;
        if(c.credits()<12000 || p.baseThreat() || p.raid())surplus=-1;
        else if(surplus<0)surplus=now;
        return surplus>=0 && now-surplus>=3600;
    }''')
        change(m,'        now=c.tick();','        now=c.tick();\n        expansionReady(c,p);')
        change(out/'Capital.java','        int t=c.tick();',
               '        int t=c.tick();\n        if(!p.sea.expansionReady(c,p))return false;')
        change(out/'Conversion.java','        if (now<48025)return false;',
               '        if (now<48025 || !m.expansionReady(c,p))return false;')


def late(out,change):
    path=out/'Conversion.java'
    change(path,'    private int commitment;', '''    private int commitment;
    private int expandAt, workerAt,backlog;
    private boolean grow(AiContext c,TidePlan p,List<OrderableUnit> own,List<OrderableUnit> crew,
                         List<OrderableUnit> free,List<BaseUnit> seen,CrimsonEconomy econ,int plants) {
        int now=c.tick();
        if (c.credits()<58000 || plants>=22 || p.raid() || p.baseThreat() || now<expandAt)return false;
        if (backlog==0)backlog=now;
        if (now-backlog<1100)return false;
        expandAt=now+190;
        int active=0;
        for(var w:crew) {
            var order=w.getCurrentWaypoint();
            if(order!=null && order.getCommandType()==UnitCommandType.build && order.getBuildUnitType()==lab)active++;
        }
        int demand=c.credits()>=160000?4:2;
        if(active>=demand)return false;
        for(var w:free){
            if(w.r()!=AiUnits.builder() || econ.assigned(w) || dangerous(seen,point(w),260))continue;
            for(int step=0;step<18;step++) {
                double a=step*Math.PI/9;
                float r=step%3==0?60:step%3==1?210:310;
                PointF q=new PointF(w.posX+r*(float)Math.cos(a),w.posY+r*(float)Math.sin(a));
                if(!p.route.visible(c,q) || !c.canReach(w,q.x,q.y))continue;
                if(econ.place(c,List.of(w),seen,q,lab,380)){
                    System.out.println("SEA_EXTRA "+now+" "+active+" "+plants);return true;
                }
            }
        }
        if(now>=workerAt && crew.size()<4+active*2+p.incomeCount+plants/2 &&
                make(c,own.stream().filter(u->u.r()==AiUnits.commandCenter()).toList(),AiUnits.builder())) {
            workerAt=now+950;
            System.out.println("SEA_EXPAND_CREW "+now+" "+crew.size());return true;
        }
        return false;
    }''')
    change(path,'        if (now<48025)return false;', '''        if (now<48025)return false;
        if(c.credits()<52000 || p.baseThreat())backlog=0;''')
    change(path,'        int cap=c.credits()>75000?18:c.credits()>32000?9:5;',
         '''        int cap=c.credits()>75000?18:c.credits()>32000?9:5;
        if (m.config.contains("seaBurst") && grow(c,p,own,crew,available,seen,econ,factories.size()))return true;''')
    change(path,'        if (group.size()<(mass?24:lift?14:9)+Math.min(15,5*unsuccessful))return;',
        '''        int minimum=mass?24:lift?14:9;
        if (mass && m.config.contains("seaWindow") && !p.raid() && p.interceptors>=8 &&
                p.incomeCount>=4 && p.observedAir()<p.interceptors) {
            minimum=Math.clamp(15+p.groundedAA()*2,15,26);
        }
        if (group.size()<minimum+Math.min(15,5*unsuccessful))return;''')
