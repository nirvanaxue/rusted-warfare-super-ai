"""Optional strategy families. Never rewrite the match opponent or its economy."""
def install_experts(out,change):
    m=out/'Maritime.java'
    change(m,'    final int team;', '''    final int team;
    final FleetChoice choice;
    final Capital capital=new Capital();
    final Conversion conversion=new Conversion();''')
    change(m,'        base=region(home);','''        base=region(home);
        choice=new FleetChoice(this);''')

    change(m,'        now=c.tick();','''        now=c.tick();
        choice.frame(c,p,own,seen);''')
    change(m,'        System.out.println("SEA_E "',
        '''        if(choice.prediction!=null)choice.prediction.step();
        System.out.println("SEA_E "''')
    path=out/'TideFleet.java'
    change(path,'        if (now<1950 || !p.islands && !p.navalPressure() && work==null && lastDockCount==0 && now<6800) return false;',
        '''        boolean fast=p.sea.choice.navy(p);
        if (now<(fast?1225:1950) || !fast && !p.islands && !p.navalPressure() && work==null && lastDockCount==0 && now<6800) return false;''')
    change(path,'        if (coast.isEmpty() || (!openWater && !p.islands && !p.navalPressure() && work==null',
        '''        if(coast.isEmpty()) return false;
        if(fast && !p.islands && seaSize<620)fast=false;
        if (!fast && (!openWater && !p.islands && !p.navalPressure() && work==null''')
    change(path,'        if (work==null && !pressured && now<13500 &&','        if (!fast && work==null && !pressured && now<13500 &&')
    change(path,'        int limit=made>=6 && c.credits()>7000', '''        if(fast && !p.baseThreat() && !p.dockUnderPressure() && (made>=2 || made==1 && now>3350)
           && (made>=3 || !reinforce) && (p.incomeCount>=3 || c.credits()>=1250 || pressured))start=true;
        int limit=made>=6 && c.credits()>7000''')
    change(path,'        if (shortOnWorkers || reinforce && c.credits()<4800) return false;',
           '        if (!fast && (shortOnWorkers || reinforce && c.credits()<4800)) return false;')
    change(path,'        if (p.islands && made==1 && !foothold && !pressured && now<14500) return false;',
           '        if (!fast && p.islands && made==1 && !foothold && !pressured && now<14500) return false;')
    change(path,'        if (ships>=need) return false;', '''        if(fast)need=Math.max(need,made>=4?4:2);
        if (ships>=need) return false;''')
    change(path,'            if (novice && ships==0 && !subSeen', '''            if(fast && !subSeen && ships<(made>=4?3:2) && now<17800 && !reinforce
                    && make(c,yard,AiUnits.battleShip())){lastLaunch=now;return true;}
            if (novice && ships==0 && !subSeen''')
    industry=out/'TideIndustry.java'
    change(industry,'        if (invest(c,mines,seen,net)) return;', '''        if (p.sea.conversion.fund(c,p,own,workers,available,seen,base)) return;
        if (p.sea.capital.update(c,p,own,workers,available,seen,base)) return;
        if (p.sea.choice.seed(c,p,own,workers,available,seen,base)) return;
        if (invest(c,mines,seen,net)) return;''')
    econ=out/'CrimsonEconomy.java'
    change(econ,'                if (expansion != null) {\n                    int neighbors = 0;',
        '''                if(plan!=null && w.r()==AiUnits.combatEngineer())cost+=plan.sea.choice.route(plan,w,s.at,seen);
                if (expansion != null) {
                    int neighbors = 0;''')
    change(econ,'            if (order != null && order.getCommandType() == UnitCommandType.build) continue;',
       '''            if (plan!=null && w.r()==AiUnits.combatEngineer())plan.sea.choice.protect(plan,w,s.at);
            if (order != null && order.getCommandType() == UnitCommandType.build) continue;''')
    force=out/'CrimsonForce.java'
    change(out/'WorkPlan.java','int choice=actor==null ? choose():actor.step(d,estimate,bits);',
       '''int choice=actor==null ? choose():actor.step(d,estimate,bits);
        if (choice==0 && mode.contains("seaFront") && !p.baseThreat()) {
            int alt=0;
            if(best.containsKey(TOWER) && now<16700 && best.get(TOWER).score>2.06)alt=TOWER;
            else if(best.containsKey(HELP) && now<6700 && best.get(HELP).score>.80)alt=HELP;
            else if(best.containsKey(AA2) && p.observedAir()>=3 && p.strikeCount>0)alt=AA2;
            if(alt!=0) {choice=alt;Dispatch.report("SEA_OVERRIDE "+now+" "+choice);}
        }''')
    change(force,'        if(airTasks!=null) army=airTasks.filter(c,army,seen);',
        '''        if(plan!=null && plan.sea.track)army=plan.sea.conversion.advance(c,plan,army,seen);
        if(plan!=null && plan.sea.track)army=plan.sea.choice.support(c,plan,army,seen);
        if(airTasks!=null) army=airTasks.filter(c,army,seen);''')
    if out.parent.name in ("sea_flow","sea_replica"):return
    from .variants import apply
    apply(out, change, m, econ, industry, force)
