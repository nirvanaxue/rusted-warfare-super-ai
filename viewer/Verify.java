package io.github.rwx.watch;
import com.corrodinggames.rts.gameFramework.RecordStatus;
import com.corrodinggames.rts.game.PlayerTeam;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

public class Verify {
 public static void main(String[] args) throws Exception {
   try {
    Render r=new Render();
    var g=r.getGame();
    int slot=0;
    for(String name:args){
      File f=new File(name);
      long time=System.nanoTime();
      r.load(f);
      double w=g.tileMap.getWorldWidth(),h=g.tileMap.getWorldHeight();
      long frames=0;
      System.out.println("LOADOK "+f+" "+g.currentTick+" "+g.currentMapPath+" "+w+" "+h+" cap:"+g.maxUnitCap+" "+PlayerTeam.k(1).getEconomyMultiplier()+" "+PlayerTeam.k(1).getSpectatorEnergyFactor()+" "+g.globalSeed);
      int snapshots=Integer.getInteger("rate",30000);
      int next=0;
      BufferedImage image=new BufferedImage(1056,648,BufferedImage.TYPE_INT_ARGB_PRE);
      while(!RecordStatus.ended(g.replayEngine) && frames<2000000){
        if(g.currentTick>=next){
            float scale=(float)Math.min(image.getWidth()/w,image.getHeight()/h);
            for(int j=0;j<7;j++)r.render(image,(float)(w*.5),(float)(h*.5),scale,1f);
            ImageIO.write(image,"png",new File("view-"+slot+"-"+next+".png"));
            System.out.println("SAMPLE "+g.currentTick+" "+(System.nanoTime()-time)/1e9+" "+g.replayEngine.f()+" "+RecordStatus.errors(g.replayEngine));
            next+=snapshots;
        }
        r.advance();
        frames++;
      }
      System.out.println("VERIFY "+(++slot)+" "+g.currentTick+" "+g.replayEngine.f()+" errors="+RecordStatus.errors(g.replayEngine)+" frames="+frames+" sec="+(System.nanoTime()-time)/1e9);
    }
   }catch(Throwable e){e.printStackTrace();System.exit(1);}
   System.exit(0);
 }
}
