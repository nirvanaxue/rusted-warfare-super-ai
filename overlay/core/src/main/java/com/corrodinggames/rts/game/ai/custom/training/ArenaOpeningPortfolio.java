package com.corrodinggames.rts.game.ai.custom.training;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;

/** Receding-horizon search over two queues and one builder, not a game simulator. */
final class ArenaOpeningPortfolio {
    enum Action { MINE, LAND, AIR, ARMOR, INTERCEPTOR, WAIT }
    record View(double cash, int mines, int land, int air, int armor, int interceptors,
                int mineCost, int landCost, int airCost, int tankCost, int fighterCost,
                int mineSeconds, double roomMultiplier, double baseIncome, boolean nearMine,
                boolean hasBuilder, boolean freeBuilder, boolean freeLand, boolean freeAir, boolean pressured) {}
    record Decision(Action first, int horizon, int mines, int land, int air, int armor, int interceptors) {}
    private record State(int t,double money,int mines,int land,int air,int armor,int fighters,
                         int buildAt,Action building,int tankAt,int fighterAt,double early,Action first) {}
    private static final int HORIZON=92;
    private static final int WIDTH=24;
    private static final int SINGLE_LINE_LIMIT=2;

    static Decision solve(View v) {
        var wave=new ArrayList<State>();
        wave.add(new State(0,v.cash,v.mines,v.land,v.air,v.armor,v.interceptors,0,null,0,0,0,null));
        State best=null;
        double high=Double.NEGATIVE_INFINITY;
        for(int step=0;step<18&&!wave.isEmpty();step++) {
            var children=new ArrayList<State>(wave.size()*6);
            for(State s:wave) {
                if(s.first!=null) {
                    State end=advance(s,HORIZON,v);
                    double score=value(end,v);
                    if(score>high) {high=score;best=end;}
                }
                if(s.t>=HORIZON) continue;
                int next=Math.min(HORIZON,s.t+6);
                for(int tick:new int[]{s.buildAt,s.tankAt,s.fighterAt}) if(tick>s.t) next=Math.min(next,tick);
                children.add(advance(changed(s,Action.WAIT,0,0),next,v));
                boolean first=s.first==null;
                if(v.hasBuilder&&s.buildAt==0&&(!first||v.freeBuilder)) {
                    if(v.nearMine&&s.mines<5&&s.money>=v.mineCost)
                        children.add(changed(s,Action.MINE,v.mineCost,s.t+v.mineSeconds));
                    if(s.land<SINGLE_LINE_LIMIT&&s.money>=v.landCost)
                        children.add(changed(s,Action.LAND,v.landCost,s.t+18));
                    if(s.air<1&&s.money>=v.airCost)
                        children.add(changed(s,Action.AIR,v.airCost,s.t+23));
                }
                if(s.land>0&&s.tankAt==0&&(!first||v.freeLand)&&s.money>=v.tankCost)
                    children.add(changed(s,Action.ARMOR,v.tankCost,s.t+Math.max(5,11/s.land)));
                if(s.air>0&&s.fighterAt==0&&(!first||v.freeAir)&&s.money>=v.fighterCost)
                    children.add(changed(s,Action.INTERCEPTOR,v.fighterCost,s.t+15));
            }
            // Prune against a progress-aware estimate so a long factory action
            // can survive until a later legal interceptor action. The final
            // score above still credits completed units only.
            children.sort(Comparator.comparingDouble((State s)->rank(s,v)).reversed());
            var seen=new HashSet<State>();
            wave.clear();
            for(State q:children) {
                if(seen.add(q)) wave.add(q);
                if(wave.size()==WIDTH) break;
            }
        }
        if(best==null) return new Decision(Action.WAIT,HORIZON,v.mines,v.land,v.air,v.armor,v.interceptors);
        return new Decision(best.first,HORIZON,best.mines,best.land,best.air,best.armor,best.fighters);
    }

    private static State changed(State s,Action action,int cost,int end) {
        Action building=s.building;
        int b=s.buildAt,g=s.tankAt,f=s.fighterAt;
        switch(action) {
            case MINE, LAND, AIR -> { b=end;building=action; }
            case ARMOR -> g=end;
            case INTERCEPTOR -> f=end;
            default -> {}
        }
        return new State(s.t,s.money-cost,s.mines,s.land,s.air,s.armor,s.fighters,b,building,g,f,
                s.early,s.first==null?action:s.first);
    }

    private static State advance(State s,int stop,View v) {
        if(s.t>=stop) return s;
        int t=s.t,m=s.mines,l=s.land,a=s.air,g=s.armor,f=s.fighters,b=s.buildAt,gAt=s.tankAt,fAt=s.fighterAt;
        Action job=s.building;
        double cash=s.money,early=s.early;
        while(t<stop) {
            int next=stop;
            for(int tick:new int[]{b,gAt,fAt}) if(tick>t) next=Math.min(next,tick);
            cash+=(next-t)*(v.baseIncome+12*m)*v.roomMultiplier;
            t=next;
            if(b==t) {
                switch(job) {
                    case MINE -> m++;
                    case LAND -> l++;
                    case AIR -> a++;
                    default -> {}
                }
                b=0;job=null;
            }
            if(gAt==t) { g++;gAt=0;early+=Math.max(0,52-t); }
            if(fAt==t) { f++;fAt=0;early+=Math.max(0,72-t)*0.7; }
        }
        return new State(t,cash,m,l,a,g,f,b,job,gAt,fAt,early,s.first);
    }

    private static double rank(State s, View v) {
        double score=value(advance(s,HORIZON,v),v);
        if(s.fighters<2 && (s.air>0 || s.building==Action.AIR)) {
            int ready=s.air>0?s.t:s.buildAt;
            double pipeline=Math.max(0,Math.min(1,(HORIZON-ready-15)/25.0));
            score+=pipeline*420*(2-s.fighters);
        }
        return score;
    }

    private static double value(State s, View v) {
        // Give credit only when a complementary force is ready, not merely
        // for aircraft factories. The small screen is insurance, not a
        // prediction of the enemy identity, hidden production or actual DPS.
        double complement=Math.min(1,Math.min(s.armor/4.0,s.fighters/2.0));
        double breadth=v.pressured?740:940;
        return s.armor*(v.pressured?510:425)
                + Math.min(3,s.fighters)*265 + Math.max(0,s.fighters-3)*110
                + complement*breadth + s.early*(v.pressured?10:6)
                + s.mines*(v.pressured?170:265) + s.land*210 + s.air*45 + .36*s.money;
    }
}
