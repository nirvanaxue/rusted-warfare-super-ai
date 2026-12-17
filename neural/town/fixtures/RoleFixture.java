package io.github.rwx.headless;
import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.gameFramework.GameEngine;
import com.corrodinggames.rts.gameFramework.network.GameOutputStream;
import com.corrodinggames.rts.gameFramework.network.GameInputStream;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import java.io.*;
import java.util.*;

/** Local-only room option for reproducing the 5000/5000 start. Runs before native recording. */
public final class RoleFixture {
    public static final RoleFixture INSTANCE=new RoleFixture();
    public void prepare(String key,GameEngine game,PlayerTeam a,PlayerTeam b) {
        if(key.equals("recorded-stage")){
            if(game.currentTick!=0 || a.teamId!=0 || b.teamId!=1)throw new IllegalArgumentException("Expected recorded seats");
            restore(game,a,b);
            return;
        }
        if(!key.equals("both-5000") || game.currentTick!=0 || a==b || a.credits!=4000 || b.credits!=4000)
            throw new IllegalArgumentException("Unexpected training room");
        game.networkEngine.roomSettings.startingCredits=4;
        a.credits=5000;
        b.credits=5000;
    }
    private static void restore(GameEngine game,PlayerTeam a,PlayerTeam b){
        Map<Integer,BaseUnit> builders=new HashMap<>(),bases=new HashMap<>();
        for(BaseUnit u:BaseUnit.getGlobalUnitList())if(!u.isDead && (u.team==a || u.team==b)){
            if(u.r()==AiUnits.commandCenter())bases.put(u.team.teamId,u);
            else if(u.r()==AiUnits.builder())builders.put(u.team.teamId,u);
            else throw new IllegalArgumentException("Unexpected starting unit "+u.r().v());
        }
        try(var f=new BufferedReader(new FileReader(System.getProperty("town.source")))){
            var first=f.readLine().split(" ");
            if(Integer.parseInt(first[0])!=Integer.getInteger("town.offset"))throw new IOException("time");
            a.credits=Double.parseDouble(first[1]);b.credits=Double.parseDouble(first[2]);
            int n=0,partial=0;
            for(String line;(line=f.readLine())!=null;){
                String[] row=line.split(" ");
                int slot=Integer.parseInt(row[0]);PlayerTeam team=slot==0?a:b;
                UnitType type=AiUnits.resolve(row[1]);
                if(type==null)throw new IllegalArgumentException("Unknown unit "+row[1]);
                BaseUnit u=type==AiUnits.commandCenter()?bases.remove(slot):type==AiUnits.builder()?builders.remove(slot):null;
                boolean add=u==null;
                if(add)u=type.a();
                float x=Float.parseFloat(row[2]),y=Float.parseFloat(row[3]);
                if(type==AiUnits.commandCenter() && (add || Math.hypot(x-u.posX,y-u.posY)>30))
                    throw new IllegalArgumentException("map or seat mismatch");
                u.posX=x;u.posY=y;
                u.buildProgress=Float.parseFloat(row[5]);u.paidBuildProgress=u.buildProgress;
                if(add)u.setUnitTeam(team);
                if(add && u instanceof OrderableUnit movable) {
                    int tier=Integer.parseInt(row[4]);
                    if(tier>movable.getUpgradeLevel() && (type==AiUnits.landFactory() || type==AiUnits.airFactory() ||
                         type==AiUnits.seaFactory() || type==AiUnits.laserDefence()))movable.a(tier);
                    movable.br();
                    if (movable.bI())game.pathfindingEngine.a(movable);
                }
                if(add)PlayerTeam.c(u);
                float old=Float.parseFloat(row[8]);
                u.currentHealth=Math.min(1,Float.parseFloat(row[6])/Math.max(1f,old))*u.maxHealth;
                u.shield=Float.parseFloat(row[7]);
                // Optional visible AA upgrade for interruption drills. Its cost was already
                // paid in the supplied balance. Restore only that action and its progress.
                if(row.length>9 && row[9].startsWith("aa=")){
                    if(type!=AiUnits.antiAirTurretT2() || !(u instanceof OrderableUnit tower) ||
                        !(tower instanceof com.corrodinggames.rts.game.units.buildings.FactoryQueueInterface queue))
                        throw new IOException("invalid AA stage");
                    float progress=Float.parseFloat(row[9].substring(3));
                    if(!(progress>=0 && progress<1))throw new IOException("upgrade progress");
                    var action=com.corrodinggames.rts.game.ai.custom.util.AiUpgrades.findUpgradeAction(
                            tower,AiUnits.resolve("c_antiAirTurretT3"));
                    if(action==null)throw new IOException("missing upgrade");
                    double balance=team.credits;
                    team.credits+=action.getCostAmount();
                    tower.performUnitAction(action,false);
                    team.credits=balance;
                    if(queue.dx().size()!=1)throw new IOException("upgrade rejected");
                    var item=(com.corrodinggames.rts.game.units.buildings.Projectile)queue.dx().get(0);
                    item.m=progress;
                }
                n++;if(u.buildProgress<1)partial++;
            }
            if(!bases.isEmpty() || !builders.isEmpty())throw new IllegalStateException("Missing original starters");
            // Start in the same deserialized state as the verifier. Snapshots can contain hundreds
            // of existing buildings and moving units. Rebuild collision and team caches in both runs.
            int seed=game.globalSeed;
            var state=new GameOutputStream();
            game.gameSaver.writeSaveToStream(state);
            if(!game.gameSaver.readSaveFromStream(new GameInputStream(state.toByteArray()),true,true,true))
                throw new IllegalStateException("cannot normalize starting position");
            game.globalSeed=seed;
            if(first.length==5){
                game.tileMap.fogEnabled=true;
                game.tileMap.fogPeriodicMaintenanceEnabled=true;
                for(int side=0;side<2;side++){
                    var grid=first[3+side].split(",");
                    int x=game.tileMap.tileCountX,y=game.tileMap.tileCountY;
                    if(Integer.parseInt(grid[0])!=x || Integer.parseInt(grid[1])!=y)
                        throw new IOException("wrong visibility dimensions");
                    var team=PlayerTeam.k(side);
                    team.fogOfWarWidth=x;team.fogOfWarHeight=y;
                    team.fogOfWarData=new byte[x][y];
                    byte[] bytes=Base64.getDecoder().decode(grid[2]);
                    try(var stream=new DataInputStream(new java.util.zip.InflaterInputStream(new ByteArrayInputStream(bytes)))){
                        for(var col:team.fogOfWarData)stream.readFully(col);
                        if(stream.read()!=-1)throw new IOException("visibility overflow");
                    }
                }
            }
            game.pathfindingEngine.a(UnitMovementType.WATER).a((OrderableUnit)null);
            if(PlayerTeam.k(0)==null || PlayerTeam.k(1)==null || game.currentTick!=0)throw new IllegalStateException("incomplete restore");
            System.out.println("RECREATED_STATE "+first[0]+" "+n+" "+partial);
        }catch(IOException e){throw new IllegalStateException(e);}
    }
}
