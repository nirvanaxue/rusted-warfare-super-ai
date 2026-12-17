package io.github.rwx.headless;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.io.*;
import java.nio.file.*;
import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.game.ai.AIController;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.GameEngine;
import com.corrodinggames.rts.gameFramework.network.*;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;

/** Seed generator for controlled practice only. No changes to weapon definitions,
 * movement, production prices, fog rules or the two controllers. */
final class DrillSeed {
    static byte[] state(GameEngine g)throws Exception{
        var out=new GameOutputStream();
        g.gameSaver.writeSaveToStream(out);
        return out.toByteArray();
    }
    static void write(GameEngine g)throws Exception{
        int seed=g.globalSeed;
        var rules=g.networkEngine.roomSettings.clone();
        byte[] start=state(g);
        for(String s:Files.readAllLines(Path.of("cases"))){
            String[] cells=s.split(" ");
            PlayerTeam.resetTeamRegistry();
            for(int k=0;k<2;k++){
                var t=new AIController(k);t.teamAIDifficultyOverride=91;t.teamPingTime=91;
                t.teamColorId=k;t.isTeamReady=true;
            }
            PlayerTeam.refreshTeamInstances();
            g.networkEngine.localPlayerTeam=g.playerTeam=PlayerTeam.k(0);
            if(!g.gameSaver.readSaveFromStream(new GameInputStream(start),false,false,false))throw new IOException("room");
            g.networkEngine.roomSettings=rules.clone();
            g.globalSeed=seed;
            for(int i=1;i<cells.length;i++){
                String[] row=cells[i].split(",");
                var type=AiUnits.resolve(row[1]);
                if(type==null)throw new IOException("not in rules "+row[1]);
                BaseUnit u=type.a();
                u.posX=Float.parseFloat(row[2]);u.posY=Float.parseFloat(row[3]);
                u.setUnitTeam(PlayerTeam.k(Integer.parseInt(row[0])));
                u.buildProgress=u.paidBuildProgress=1f;
                if(u instanceof OrderableUnit a){
                    a.br();
                    if(a.bI())g.pathfindingEngine.a(a);
                }
                u.currentHealth=u.maxHealth*Float.parseFloat(row[4]);
                u.shield=u.unitShieldMax*Float.parseFloat(row[5]);
                PlayerTeam.c(u);
            }
            for(var u:BaseUnit.getGlobalUnitList())if(!u.isDead && u.team!=null && u.team.teamId>=0)u.c(false);
            if(!g.tileMap.fogEnabled || g.currentTick!=0)throw new IOException("fog");
            try(var out=new GZIPOutputStream(Files.newOutputStream(Path.of("fork-"+cells[0]+".gz")))){out.write(state(g));}
        }
        System.out.println("B_SCENES_OK");
    }
}
