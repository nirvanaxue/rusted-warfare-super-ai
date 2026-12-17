package io.github.rwx.watch;

import com.corrodinggames.rts.game.GameLogic;
import com.corrodinggames.rts.game.GameTeam;
import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.game.ai.AIController;
import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.game.units.UnitMovementType;
import com.corrodinggames.rts.gameFramework.RecordStatus;
import com.corrodinggames.rts.gameFramework.network.GameInputStream;
import com.corrodinggames.rts.gameFramework.network.GameOutputStream;
import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class Take {
    final Path part,file;
    final int side,sourceTick,startMS,age;
    final String parent;
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    private static int[] active=new int[0];
    static void entered(){
        TreeSet<Integer> seats=new TreeSet<>();
        for(BaseUnit u:BaseUnit.getGlobalUnitList())if(!u.isDead&&u.team!=null&&u.team.teamId>=0&&!u.team.isSpectatorTeamColor())seats.add(u.team.teamId);
        active=seats.stream().mapToInt(i->i).toArray();
    }
    static int[] sides(){return active.clone();}
    static boolean alive(int i){
        PlayerTeam p=PlayerTeam.k(i);
        return p!=null && !p.isTeamWipedOut && !p.isTeamDefeatedTech && !p.isTeamVictory && !p.isTeamDefeated;
    }
    static boolean allowed(){
        int[] a=sides();
        return a.length==2 && alive(a[0]) && alive(a[1]) && PlayerTeam.k(a[0]).c(PlayerTeam.k(a[1]));
    }
    private static PlayerTeam replace(PlayerTeam original,boolean human,int level)throws Exception{
        int i=original.teamId;
        PlayerTeam p=human?new GameTeam(i):new AIController(i);
        p.teamColorId=original.teamColorId;
        p.assignedTeamColorIndex=original.assignedTeamColorIndex;
        p.playerColorOverride=original.playerColorOverride;
        p.credits=(int)original.credits;
        p.fogOfWarData=original.fogOfWarData;
        p.fogOfWarWidth=original.fogOfWarWidth;
        p.fogOfWarHeight=original.fogOfWarHeight;
        p.getCustomResources().a(original.getCustomResources());
        p.teamName=human?"玩家":"赤潮";
        p.isTeamSpectator=!human;
        p.isTeamReady=true;
        if(!human){
            p.isTeamLocked=true;
            p.teamAIDifficultyOverride=level;
            p.teamPingTime=level;
            ((AIController)p).canBuild=false;
        }
        p.refreshTeamColorPaints();
        return p;
    }
    Take(Render render,Path directory,int seat,String hash,String map,int inheritedTicks,int opponent)throws Exception{
        var g=render.getGame();
        if(!allowed() || !g.replayEngine.isReplaying() || g.networkEngine.networkGameActive ||
            Arrays.stream(sides()).noneMatch(i->i==seat))throw new IllegalStateException("只能接管尚未分出胜负的单挑录像");
        if(RecordStatus.errors(g.replayEngine)>0)throw new IllegalStateException("录像校验不一致，无法可靠接管");
        Files.createDirectories(directory);
        side=seat;parent=hash;sourceTick=g.currentTick;startMS=g.gameTimeMillis;
        age=inheritedTicks+sourceTick;
        int seed=g.globalSeed,cap=g.currentUnitCap;
        int[] ids=sides();
        String stem="CT_III_"+(opponent==96?"150":"100")+"_Take_"+DATE.format(LocalDateTime.now())+"_P"+(seat+1)+"_"+map.replaceAll("[^a-zA-Z0-9\u4e00-\u9fff _-]","").strip();
        file=directory.resolve(stem.substring(0,Math.min(stem.length(),102))+".replay");
        part=file.resolveSibling(file.getFileName()+".part");
        if(Files.exists(file)||Files.exists(part))throw new IOException("重名录像");
        g.replayEngine.e();
        g.gameUI.clearSelection();
        g.commandController.clearAllCommands();
        render.getSession().submitPointer(0,0,false,1);
        g.hasWonGame=false;g.hasLostGame=false;g.isGameStarted=false;
        g.networkEngine.singleplayerServer=true;
        g.networkEngine.localPlayerTeam=PlayerTeam.k(seat);
        g.networkEngine.roomSettings.aiDifficulty=opponent;
        g.settingsEngine.aiDifficulty=opponent;
        g.settingsEngine.autosaving=false;
        // Some reconstructed mid-game recordings contain a spectator map with no fog grid.
        // For a line-of-sight room, reconstruct initial visibility from living units only.
        var tile=g.tileMap;
        if(g.networkEngine.roomSettings.fogMode==2){
            boolean rebuild=!tile.fogEnabled || !tile.fogPeriodicMaintenanceEnabled;
            for(int id:ids)rebuild|=PlayerTeam.k(id).fogOfWarData==null;
            if(rebuild){
                tile.fogEnabled=true;tile.fogPeriodicMaintenanceEnabled=true;
                tile.fogRenderActive=g.networkEngine.roomSettings.revealedMap;
                for(Object ref:PlayerTeam.getTeams(true)){
                    PlayerTeam team=(PlayerTeam)ref;
                    team.fogOfWarWidth=tile.tileCountX;team.fogOfWarHeight=tile.tileCountY;
                    team.fogOfWarData=new byte[tile.tileCountX][tile.tileCountY];
                    for(byte[] row:team.fogOfWarData)Arrays.fill(row,(byte)10);
                }
                for(BaseUnit unit:BaseUnit.getGlobalUnitList())if(!unit.isDead&&unit.team!=null&&unit.team.teamId>=0)
                    unit.c(false);
            }
        }
        // Unit references in the game save are team IDs. Changing the two registry entries
        // before writing the snapshot lets the native reader relink every object and order.
        for(int i:ids)replace(PlayerTeam.k(i),i==side,opponent);
        PlayerTeam.refreshTeamInstances();
        g.playerTeam=PlayerTeam.k(seat);
        g.networkEngine.localPlayerTeam=g.playerTeam;
        g.targetZoom=1;
        var out=new GameOutputStream();
        g.gameSaver.writeSaveToStream(out);
        byte[] bytes=out.toByteArray();
        var rules=g.networkEngine.roomSettings.clone();
        RecordStatus.restore(g,bytes);
        g.networkEngine.roomSettings=rules;
        g.networkEngine.singleplayerServer=true;
        g.globalSeed=seed;g.maxUnitCap=cap;g.currentUnitCap=cap;
        g.playerTeam=PlayerTeam.k(seat);g.networkEngine.localPlayerTeam=g.playerTeam;
        if(!(g.playerTeam instanceof GameTeam)||g.currentTick!=0)throw new IOException("接管方未恢复");
        for(int i:ids)if(i!=seat){
            var a=(AIController)PlayerTeam.k(i);
            if(a.getTeamColorId()!=opponent)throw new IOException("赤潮未初始化 "+a.getTeamColorId());
            a.canBuild=false;
        }
        g.pathfindingEngine.a(UnitMovementType.WATER).a((OrderableUnit)null);
        System.setProperty("ct.continuedTick",Integer.toString(age/25*25));
        g.gameSpeed=1f;
        g.isPaused=false;g.isStopped=false;
        g.gameUI.clearSelection();
        g.gameUI.messageManager.clear();
        g.clearInputState();
        g.zoom=1f;g.targetZoom=1f/g.densityZoomScale;
        g.updateCameraSystem();
        BaseUnit home=null;
        for(BaseUnit u:BaseUnit.getGlobalUnitList())if(!u.isDead && u.team==g.playerTeam){
            if(home==null || u.r().isBuildingUnit())home=u;
            if(u.r().v().equals("commandCenter"))break;
        }
        if(home!=null)g.centerViewpoint(home.posX,home.posY);
        g.clampCameraPosition();
        RecordStatus.begin(g.replayEngine,part,bytes,seed,cap,seat,sourceTick,startMS,age,hash,map,opponent);
        Lesson.open(file.resolveSibling(file.getFileName()+".jsonl"),seat,sourceTick,startMS,age,hash,map,opponent);
    }
    Path finish(GameLogic g)throws Exception{
        if(!g.replayEngine.isRecording())throw new IOException("没有可保存的接管录像");
        try {RecordStatus.finish(g.replayEngine,part,file);}finally{Lesson.end();}
        return file;
    }
}
