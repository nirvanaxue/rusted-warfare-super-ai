package com.corrodinggames.rts.game.ai.custom.training;

import java.util.*;

/** Cheap event search, not an engine emulator. Only its first action is considered live. */
final class ArenaOpeningSearch {
    enum Action { MINE, FACTORY, TANK, WAIT }
    record View(double cash, int mines, int factories, int armed, double multiplier, double baseIncome,
                boolean threat, int mineCost, int factoryCost, int tankCost, int mineSeconds,
                boolean nearMine, boolean hasBuilder, boolean freeBuilder, boolean freeFactory) {}
    record Decision(Action first, int horizon, int mines, int factories, int tanks, int cash) {}
    private record Node(int time, double cash, int mines, int factories, int army,
                        int mineAt, int factoryAt, int tankAt, double early, Action first) {}
    private static final int HORIZON = 95;

    static Decision solve(View v) {
        var pool = new ArrayList<Node>();
        pool.add(new Node(0, v.cash, v.mines, v.factories, v.armed, 0, 0, 0, 0, null));
        Node best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int depth = 0; depth < 21 && !pool.isEmpty(); depth++) {
            var children = new ArrayList<Node>(pool.size() * 4);
            for (Node n : pool) {
                if (n.first != null) {
                    // The terminal comparison assumes no additional purchases
                    // after this node; do not score cash just because the path
                    // ran a longer sequence of WAIT actions.
                    Node terminal = advance(n, HORIZON, v);
                    double score = score(terminal, v);
                    if (score > bestScore) { bestScore = score; best = n; }
                }
                if (n.time >= HORIZON) continue;
                int time = Math.min(HORIZON, n.time + 5);
                for (int x : new int[]{n.mineAt, n.factoryAt, n.tankAt}) if (x > n.time) time = Math.min(time, x);
                children.add(advance(withAction(n, Action.WAIT), time, v));
                boolean first = n.first == null;
                boolean builder = v.hasBuilder && n.mineAt == 0 && n.factoryAt == 0 && (!first || v.freeBuilder);
                if (builder && n.mines < 6 && v.nearMine && n.cash >= v.mineCost) {
                    children.add(new Node(n.time, n.cash-v.mineCost, n.mines, n.factories, n.army,
                            n.time+v.mineSeconds, 0, n.tankAt, n.early, first ? Action.MINE : n.first));
                }
                if (builder && n.factories < 2 && n.cash >= v.factoryCost) {
                    children.add(new Node(n.time, n.cash-v.factoryCost, n.mines, n.factories, n.army,
                            0, n.time+16, n.tankAt, n.early, first ? Action.FACTORY : n.first));
                }
                if (n.factories > 0 && n.tankAt == 0 && n.cash >= v.tankCost && (!first || v.freeFactory)) {
                    children.add(new Node(n.time, n.cash-v.tankCost, n.mines, n.factories, n.army,
                            n.mineAt, n.factoryAt, n.time+Math.max(4, 10 / n.factories),
                            n.early, first ? Action.TANK : n.first));
                }
            }
            children.sort(Comparator.comparingDouble((Node n) -> score(advance(n,HORIZON,v),v)).reversed());
            var seen = new HashSet<Node>();
            pool.clear();
            for (Node n : children) {
                if (seen.add(n)) pool.add(n);
                if (pool.size() == 35) break;
            }
        }
        if (best == null) return new Decision(Action.WAIT,HORIZON,v.mines,v.factories,v.armed,(int)v.cash);
        Node terminal=advance(best,HORIZON,v);
        return new Decision(best.first,HORIZON,terminal.mines,terminal.factories,terminal.army,(int)terminal.cash);
    }

    private static Node withAction(Node n, Action a) {
        return n.first == null ? new Node(n.time,n.cash,n.mines,n.factories,n.army,
                n.mineAt,n.factoryAt,n.tankAt,n.early,a) : n;
    }

    private static Node advance(Node n, int stop, View v) {
        int t=n.time, mines=n.mines, fac=n.factories, army=n.army, ma=n.mineAt, fa=n.factoryAt, ta=n.tankAt;
        double cash=n.cash, early=n.early;
        while(t < stop) {
            int next=stop;
            for (int x:new int[]{ma,fa,ta}) if(x>t) next=Math.min(next,x);
            cash+=(next-t)*(v.baseIncome+12*mines)*v.multiplier;
            t=next;
            if(ma==t){ mines++; ma=0; }
            if(fa==t){ fac++; fa=0; }
            if(ta==t){ army++; early+=Math.max(0,55-t); ta=0; }
        }
        return new Node(t,cash,mines,fac,army,ma,fa,ta,early,n.first);
    }

    private static double score(Node n, View v) {
        return n.army*(v.threat ? 660 : 500) + n.early*(v.threat ? 14 : 6)
                + n.mines*(v.threat ? 120 : 280) + n.factories*230 + n.cash*.45;
    }
}
