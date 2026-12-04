package com.corrodinggames.rts.game.ai.custom.training;

public final class ArenaOpeningPortfolioTest {
    public static void main(String[] args) {
        var start=new ArenaOpeningPortfolio.View(4000,0,0,0,0,0,700,700,900,350,650,19,
                1,8,true,true,true,false,false,false);
        var a=ArenaOpeningPortfolio.solve(start);
        if(a.first()==ArenaOpeningPortfolio.Action.ARMOR || a.first()==ArenaOpeningPortfolio.Action.INTERCEPTOR)
            throw new AssertionError("planned production without a ready starting factory: "+a);
        if(a.land()==0 || a.air()==0 || a.armor()==0 || a.interceptors()==0)
            throw new AssertionError("healthy start does not budget complementary readiness: "+a);
        var locked=new ArenaOpeningPortfolio.View(50,0,0,0,0,0,700,700,900,350,650,19,
                1,8,false,false,false,false,false,false);
        var b=ArenaOpeningPortfolio.solve(locked);
        if(b.first()!=ArenaOpeningPortfolio.Action.WAIT)
            throw new AssertionError("unavailable executor/credit must not cause a build: "+b);
        var active=new ArenaOpeningPortfolio.View(880,2,1,1,5,0,700,700,900,350,650,20,
                1,8,false,true,false,false,true,false);
        var c=ArenaOpeningPortfolio.solve(active);
        if(c.first()!=ArenaOpeningPortfolio.Action.INTERCEPTOR && c.first()!=ArenaOpeningPortfolio.Action.WAIT)
            throw new AssertionError("first action must use idle air line or wait: "+c);
        System.out.println("three portfolio invariants passed: "+a+" "+b+" "+c);
    }
}
