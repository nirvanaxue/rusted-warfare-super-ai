package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.AIController;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.gameFramework.GameEngine;
import com.corrodinggames.rts.gameFramework.network.GameInputStream;
import io.github.rwx.geometry.PointF;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Research host only. A fresh native load for every branch and every control repeat.
 * Observation for the controller is formed inside its own orders callback. The
 * scoring ledger is private to this host and cannot serve a target to the actor. */
public final class ForkDriver {
    private static final int seat=Integer.getInteger("rwai.secondSeat",1);
    private static final int side=Integer.getInteger("harvest.side",0);
    private static final int other=side==0?seat:0;
    private static int age,action;
    private static GameEngine g;
    private static long fingerprint(){
        long hash=0x63dd0b0ffL;
        for(int n:new int[]{side,other}){
            var a=PlayerTeam.k(n);
            hash=hash*31+Double.doubleToLongBits(a.credits);
            hash=hash*31+Arrays.deepHashCode(a.fogOfWarData);
        }
        for(var u:BaseUnit.getGlobalUnitList()){
            if(u.isDead || u.team==null || u.team.teamId<0)continue;
            hash=hash*31+u.objectId;hash=hash*31+u.team.teamId;hash=hash*31+u.r().v().hashCode();
            for(float x:new float[]{u.posX,u.posY,u.currentHealth,u.shield,u.currentEnergy,u.buildProgress})
                hash=hash*31+Float.floatToIntBits(x);
            if(u.movementLevels!=null)for(var q:u.movementLevels)if(q!=null){
                hash=hash*31+Float.floatToIntBits(q.targetX);
                hash=hash*31+Float.floatToIntBits(q.rotation);
                hash=hash*31+Float.floatToIntBits(q.speed);
            }
            if(u instanceof OrderableUnit o){
                hash=hash*31+o.getWaypointCount();
                for(int i=0;i<o.getWaypointCount();i++){
                    var order=o.getWaypointAt(i);
                    hash=hash*31+order.getCommandType().ordinal();
                    hash=hash*31+Float.floatToIntBits(order.getTargetX());
                    hash=hash*31+Float.floatToIntBits(order.getTargetY());
                }
            }
        }
        return hash;
    }
    private static void restore(byte[] bytes,int seed) throws Exception{
        var rules=g.networkEngine.roomSettings.clone();
        g.commandController.clearAllCommands();
        g.hasLostGame=g.hasWonGame=false;
        g.isGameStarted=false;
        g.gameUI.clearSelection();
        g.networkEngine.singleplayerServer=true;
        PlayerTeam.resetTeamRegistry();
        for(int n:new int[]{0,seat}){
            var ai=new AIController(n);
            ai.teamAIDifficultyOverride=91;ai.teamPingTime=91;
            ai.teamColorId=n==0?0:1;ai.isTeamReady=true;
        }
        PlayerTeam.refreshTeamInstances();
        g.playerTeam=PlayerTeam.k(0);
        g.networkEngine.localPlayerTeam=g.playerTeam;
        if(!g.gameSaver.readSaveFromStream(new GameInputStream(bytes),false,false,false))throw new IOException("load");
        g.networkEngine.roomSettings=rules;
        g.networkEngine.singleplayerServer=true;
        g.globalSeed=seed;g.playerTeam=PlayerTeam.k(0);g.networkEngine.localPlayerTeam=g.playerTeam;
        g.gameSpeed=1;g.isPaused=false;g.isStopped=false;
        g.hasLostGame=false;g.hasWonGame=false;
        if(g.currentTick!=0 || !g.tileMap.fogEnabled || rules.fogMode!=2 || rules.incomeMultiplier!=2.5f)
            throw new IOException("bad room "+g.currentTick+" "+g.tileMap.fogEnabled+" "+rules.fogMode);
        for(int n:new int[]{side,other}){
            var a=(AIController)PlayerTeam.k(n);
            if(a.fogOfWarData==null || a.getTeamColorId()!=91 || a.getSpectatorEnergyFactor()!=1f)throw new IOException("bad team "+n);
            a.canBuild=false;
        }
        g.commandController.clearAllCommands();
        g.pathfindingEngine.a(UnitMovementType.WATER).a((OrderableUnit)null);
        g.clearInputState();
    }
    private static String features;
    private static int legal,orders,at;
    private static long before;
    private static final List<BaseUnit> friends=new ArrayList<>(),foes=new ArrayList<>();
    private static float engaged,own0,enemy0,foeFired,ownKills,enemyKills;
    static void observe(int now,float[] x,int mask,List<OrderableUnit> mine,List<OrderableUnit> theirs){
        if(features!=null)return;
        features=Arrays.toString(x);legal=mask;at=now;
        friends.addAll(mine);foes.addAll(theirs);
        own0=value(friends,false);enemy0=value(foes,false);
        before=fingerprint();
    }
    private static float value(List<BaseUnit> army,boolean aliveOnly){
        float score=0;
        for(var u:army)if(!u.isDead && u.currentHealth>0){
            float life=Clash.life(u);
            float worth=Math.max(100,u.r().c());
            if(u.r().isBuildingUnit())worth*=Math.max(.15f,u.buildProgress);
            if(TidePlan.worker(u))worth*=1.28f;
            if(u.r()==com.corrodinggames.rts.game.ai.custom.util.AiUnits.commandCenter())worth*=2f;
            score+=worth*(aliveOnly?1f:.30f+.70f*life);
        }
        return score;
    }
    private static void tally(){
        for(var u:friends)if(!u.isDead && u instanceof OrderableUnit a && a.attackTarget!=null &&
                a.canAttackUnitType(a.attackTarget) && a.isWithinEngagementRange(a.attackTarget))engaged+=Math.max(100,u.r().c())*.5f;
    }
    private static String readout(){
        double own=0,enemy=0;
        for(var u:BaseUnit.getGlobalUnitList())if(!u.isDead && u.team!=null && u.team.teamId>=0 &&
            (u.r().isBuildingUnit() || u instanceof OrderableUnit o && Clash.mobile(o))){
            double value=Math.max(0,u.r().c())*u.buildProgress*(.3+.7*Clash.life(u));
            if(u.team.teamId==side)own+=value;else if(u.team.teamId==other)enemy+=value;
        }
        return Arrays.toString(new int[]{Math.round(own0-value(friends,false)),Math.round(enemy0-value(foes,false)),
             Math.round(value(friends,true)),Math.round(value(foes,true)),Math.round(engaged),
             (int)own,(int)enemy,(int)PlayerTeam.k(side).credits,(int)PlayerTeam.k(other).credits});
    }
    static int forced(){return action;}
    static void sent(){orders++;}
    public static void run(GameEngine engine,Runnable step)throws Exception{
        g=engine;
        int seed=g.globalSeed;
        var list=Files.readAllLines(Path.of("requests.txt"));
        try(var out=new PrintWriter(new BufferedWriter(new FileWriter("fork.tsv")))){
            for(String s:list){
                String[] pairs=s.split(" ");
                age=Integer.parseInt(pairs[0]);
                System.setProperty("town.offset",Integer.toString(age));
                byte[] data;
                try(var zip=new GZIPInputStream(Files.newInputStream(Path.of(System.getProperty("fork.dir"),"fork-"+age+".gz")))){
                    data=zip.readAllBytes();
                }
                int mask=-1;
                for(int j=1;j<pairs.length;j++){
                    int choice=Integer.parseInt(pairs[j]);
                    if(choice>0 && (mask&(1<<choice))==0)continue;
                    action=choice;at=orders=legal=0;before=0;features=null;friends.clear();foes.clear();
                    engaged=own0=enemy0=0;
                    restore(data,seed);
                    // The stock game exposes solved paths immediately without recording.
                    // The recorder enables the same delayed path handoff as full games.
                    g.replayEngine.d("fork-"+age+"-"+j+".replay");
                    if(!g.replayEngine.isRecording())throw new IOException("native recording unavailable");
                    long start=fingerprint();
                    String initial=readout(),shortTerm="[]";
                    int end=Integer.getInteger("fork.limit",1800);
                    int loops=0;
                    while(g.currentTick<end+25 && loops++<end*3){
                        int prev=g.currentTick;step.run();
                        if(g.currentTick==prev)continue;
                        if(Boolean.getBoolean("fork.trace") && g.currentTick%5==0){
                            StringBuilder key=new StringBuilder();
                            for(var q:BaseUnit.getGlobalUnitList())if(!q.isDead && q.team!=null && q.team.teamId>=0){
                                key.append(' ').append(q.objectId).append(':').append(q.posX).append(':').append(q.posY)
                                   .append(':').append(q.currentHealth).append(':').append(q.buildProgress)
                                   .append(':').append(q.shield).append(':').append(q.movementLevels[0].targetX)
                                   .append(':').append(q.movementLevels[0].rotation);
                            }
                            System.out.println("TRACE "+age+" "+j+" "+g.currentTick+" "+fingerprint()+" "+g.gameTimeMillis+" "+g.networkEngine.nextUnitId+key);
                        }
                        if(g.currentTick==50 && features==null)break;
                        if(g.currentTick%30==25 && features!=null)tally();
                        if(g.currentTick==925)shortTerm=readout();
                        if(g.hasWonGame || g.hasLostGame || PlayerTeam.k(side).isTeamDefeated || PlayerTeam.k(other).isTeamDefeated)break;
                    }
                    g.replayEngine.e();
                    if(features==null){out.println(age+"\tSKIP\t"+choice+"\t"+g.currentTick);out.flush();break;}
                    if(j==1)mask=legal;
                    out.println(age+"\t"+choice+"\t"+start+"\t"+before+"\t"+at+"\t"+legal+"\t"+orders+"\t"+features+"\t"+initial+"\t"+
                        shortTerm+"\t"+readout()+"\t"+fingerprint()+"\t"+g.currentTick);
                    out.flush();
                }
            }
        }
    }
}
