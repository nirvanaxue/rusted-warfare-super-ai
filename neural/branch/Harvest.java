package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.AIController;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.gameFramework.GameEngine;
import com.corrodinggames.rts.gameFramework.network.GameOutputStream;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Training host only. Never give an opponent list or a saved state to the policy. */
public final class Harvest {
    static final int SIDE=Integer.getInteger("harvest.side",0);
    static int next=2700, n,late,previous,bankNext=16000;
    public static void step() throws Exception{
        var g=GameEngine.getInstance(); int t=g.currentTick;
        if(t<next || t%150!=0 || n>=53 || t>112500)return;
        var c=new AiContext((AIController)PlayerTeam.k(SIDE));
        var own=c.ownUnits();
        var seen=c.visibleEnemies();
        long attacking=0;
        for(var u:own)if(Clash.mobile(u) && u.attackTarget!=null && seen.contains(u.attackTarget))attacking++;
        int count=0,contact=0,heavy=0,air=0,harass=0,sky=0,combat=0;
        boolean hq=false;
        for(var u:own){
            if(u.r()==com.corrodinggames.rts.game.ai.custom.util.AiUnits.commandCenter())hq=true;
            if(!Clash.mobile(u))continue;
            count++;
            if(u.getMovementType()==UnitMovementType.WATER)continue;
            boolean close=false;
            for(var v:seen){
                float gap=Clash.sq(u,v);
                if(gap>455*455 || !u.canAttackUnitType(v))continue;
                close=true;
                if(v.canAttack())combat++;
                if(v.i())sky++;
                if(TidePlan.worker(v))harass++;
                if(gap<Math.pow(u.getEngagementRange(v)+95,2))contact++;
            }
            if(close && u.i())air++;
            if(close && (u.unitShieldMax>0 || u.m()>220))heavy++;
        }
        if(!hq)return;
        boolean live=contact>=2 || contact>0 && (harass>0 || heavy>0 || sky>0) || attacking>=2;
        boolean budget=!live && t>=bankNext && t<54000 && count>=3;
        if(!live && !budget)return;
        if(t>68000 && late++>=10)return;
        if(budget)bankNext=t+12000;
        next=t+(budget?600:1350);
        var out=new GameOutputStream();
        g.gameSaver.writeSaveToStream(out);
        var bytes=out.toByteArray();
        Path dest=Path.of("fork-"+t+".gz");
        try(var f=new GZIPOutputStream(Files.newOutputStream(dest))){f.write(bytes);}
        String description=t+" "+SIDE+" "+g.globalSeed+" "+own.size()+" "+seen.size()+" "+count+" "+contact+" "+heavy+" "+air+" "+harass+" "+sky+" "+combat+" "+attacking+" "+(budget?1:0);
        Files.writeString(Path.of("starts.txt"),description+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        n++;previous=t;
    }
}
