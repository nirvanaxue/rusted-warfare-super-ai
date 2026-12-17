package io.github.rwx.watch;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.RecordStatus;
import com.corrodinggames.rts.game.PlayerTeam;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
public class TakeTest {
 public static void main(String[] args) {
   try {
    var r=new Render();
    var g=r.getGame();
    int t=Integer.parseInt(args[1]);
    int side=Integer.parseInt(args[2]);
    r.load(new File(args[0]));
    Take.entered();
    while(g.currentTick<t)r.advance();
    System.out.println("BEFORE "+g.currentTick+" "+g.gameTimeMillis+" "+g.replayEngine.f()+" "+PlayerTeam.k(0).credits+" "+PlayerTeam.k(1).credits+" "+g.networkEngine.roomSettings.incomeMultiplier);
    var take=new Take(r,Path.of("trial"),side,"testing","TEST",0,Integer.getInteger("mode",95));
    System.out.println("AFTER "+g.currentTick+" "+g.gameTimeMillis+" "+g.replayEngine.f()+" "+PlayerTeam.k(0).credits+" "+PlayerTeam.k(1).credits+" "+g.networkEngine.roomSettings.incomeMultiplier+" "+g.playerTeam.teamId+" "+g.tileMap.fogEnabled);
    var image=new BufferedImage(1120,660,BufferedImage.TYPE_INT_ARGB_PRE);
    int clicks=0;long checksum=0;int last=0;
    int total=Integer.getInteger("total",4200);
    for(int n=0;n<total;n++){
      if(n==28 || n==34){
        for(BaseUnit u: BaseUnit.getGlobalUnitList())if(!u.isDead && u.team==g.playerTeam && u.r().v().equals("commandCenter")){
            float x=(u.posX-g.viewpointX)*g.zoom,y=(u.posY-g.viewpointY)*g.zoom;
            System.out.println("TAPAT "+x+" "+y+" "+g.zoom);
            r.getSession().submitPointer(x,y,n==28,1);break;
        }
      }
      if(n==150 || n==155)r.getSession().submitPointer(1064f,335f,n==150,1);
      if(n%350==0){
          for(BaseUnit u:BaseUnit.getGlobalUnitList())if(!u.isDead&&u.team==g.playerTeam&&u instanceof OrderableUnit a && a.canExecuteMovementCommands()){
            var cmd=g.commandController.createCommandForTeam(g.playerTeam);
            cmd.addUnitToCommand(a);cmd.setMoveTarget(g.tileMap.getWorldWidth()*.5f,g.tileMap.getWorldHeight()*.5f);clicks++;break;
          }
      }
      r.liveStep(1120,660);
      if(n<240 || n%50==0)r.render(image,0,0,1,1,true);
      if(n==60 || n==178 || n==600)ImageIO.write(image,"png",new File("live-"+n+".png"));
      if(g.currentTick==last && n>5)Thread.sleep(1);
      last=g.currentTick;
    }
    checksum=g.replayEngine.f();int count=g.replayEngine.getRecordedCommandCount();
    var out=take.finish(g);
    System.out.println("SAVED "+out+" orders="+count+" clicks="+clicks+" tick="+last+" hash="+checksum);
    r.load(out.toFile());
    int now=g.currentTick;
    while(g.currentTick<last && !RecordStatus.ended(g.replayEngine))r.advance();
    System.out.println("PROOF start="+now+" tick="+g.currentTick+" hash="+g.replayEngine.f()+" errors="+RecordStatus.errors(g.replayEngine)+" cmds="+g.replayEngine.lastCommandTick);
    if(checksum!=g.replayEngine.f()||RecordStatus.errors(g.replayEngine)>0||count<=clicks)throw new Exception("test failed");
    System.exit(0);
   }catch(Throwable t){t.printStackTrace();System.exit(1);}
 }
}
