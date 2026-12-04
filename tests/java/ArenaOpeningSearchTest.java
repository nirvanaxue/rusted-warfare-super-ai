package com.corrodinggames.rts.game.ai.custom.training;

public class ArenaOpeningSearchTest {
    public static void main(String[] args) {
        var absent = new ArenaOpeningSearch.View(4000, 0, 0, 0, 1, 27,
                false, 700, 700, 450, 20, true, false, false, false);
        var p=ArenaOpeningSearch.solve(absent);
        if (p.first()!=ArenaOpeningSearch.Action.WAIT || p.factories()!=0 || p.mines()!=0)
            throw new AssertionError("a missing builder cannot build anything: " + p);
        var onlyProduction = new ArenaOpeningSearch.View(4000, 0, 1, 0, 1, 27,
                true, 700, 700, 450, 20, false, false, false, true);
        var production=ArenaOpeningSearch.solve(onlyProduction);
        if (production.first()!=ArenaOpeningSearch.Action.TANK || production.tanks()<1)
            throw new AssertionError("should produce when under contact and construction is unavailable: "+production);
        var seeMine=new ArenaOpeningSearch.View(4000,0,0,0,2.5,27,false,
                700,700,450,20,true,true,true,false);
        var solved=ArenaOpeningSearch.solve(seeMine);
        if (solved.first()==ArenaOpeningSearch.Action.TANK || solved.tanks()<0 || solved.cash()<0)
            throw new AssertionError("first order must be legal without a factory: "+solved);
        System.out.println("ArenaOpeningSearch: legality and deterministic empty-state cases passed: " + solved);
    }
}
