package io.github.rwx.watch;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.util.*;
import java.util.function.*;

public class Check {
    static Viewer ui;
    static Player p;
    static Path out;
    static void say(String value)throws Exception{
        Files.writeString(out.resolve("check.log"),value+"\n", StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    static void waitFor(String what,BooleanSupplier ready,int seconds)throws Exception{
        for(int i=0;i<seconds*20;i++) {if(ready.getAsBoolean())return;Thread.sleep(50);}
        throw new Exception("failed "+what+" "+p.status+" "+p.tick+" "+p.live+" "+p.problem+" "+ui.toast);
    }
    static void edt(Runnable r)throws Exception{SwingUtilities.invokeAndWait(r);}
    static void frame(String name)throws Exception{
        Thread.sleep(325);
        edt(()->{
            try{
                var panel=ui.getContentPane();
                var image=new BufferedImage(panel.getWidth(),panel.getHeight(),BufferedImage.TYPE_INT_RGB);
                panel.printAll(image.createGraphics());
                ImageIO.write(image,"png",out.resolve(name+".png").toFile());
            }catch(Exception ex){throw new RuntimeException(ex);}
        });
        say(name+" tick="+p.tick+" running="+p.running+" live="+p.live+" checksumErrors="+p.errors);
    }
    static void mouse(Component c,int id,int x,int y,int button){
        c.dispatchEvent(new MouseEvent(c,id,System.currentTimeMillis(),button==1&&id==MouseEvent.MOUSE_PRESSED?MouseEvent.BUTTON1_DOWN_MASK:0,x,y,1,false,button));
    }
    static void click(int x,int y,int btn)throws Exception{
        edt(()->mouse(ui.battle,MouseEvent.MOUSE_PRESSED,x,y,btn));Thread.sleep(110);
        edt(()->mouse(ui.battle,MouseEvent.MOUSE_RELEASED,x,y,btn));Thread.sleep(180);
    }
    public static void main(String[]args)throws Exception{
        out=Path.of(args[0]);Files.createDirectories(out);
        try {
            Style.folders();Style.install();
            var path=Path.of(args[1]);
            edt(()->ui=new Viewer(path));p=ui.p;
            waitFor("boot",()->!p.busy&&p.picture!=null,30);
            frame("boot");
            if(args.length>2 && args[2].equals("view")){
                edt(()->{ui.setSize(1040,670);ui.validate();});Thread.sleep(450);frame("small");
                edt(()->{ui.training=true;ui.clock.setText("05:20");ui.timeJump();});
                waitFor("jump",()->p.tick==19200&&p.target==-1,35);frame("leap");
                System.exit(0);
            }
            edt(()->{ui.clock.setText("01:00");ui.timeJump();});
            waitFor("typed jump",()->p.tick==3750&&p.target<0,15);frame("jump");
            edt(()->{p.speed(8);ui.pause();});Thread.sleep(1150);edt(()->ui.pause());frame("speed");
            if(p.tick<=3800)throw new Exception("no progress");
            edt(()->{ui.clock.setText("00:20");ui.timeJump();});
            waitFor("rewind",()->p.tick==1250&&p.target<0,15);frame("reverse");
            edt(()->{mouse(ui.seek,MouseEvent.MOUSE_PRESSED,95,21,1);mouse(ui.seek,MouseEvent.MOUSE_RELEASED,161,19,1);});
            waitFor("scrub",()->p.tick==ui.seek.at(161)&&p.target<0,35);frame("scrub");
            if(p.errors!=0)throw new Exception("source out of sync");
            edt(()->p.playFromHere(0,95));
            waitFor("handover",()->p.live&&!p.transferring&&p.tick>=15,25);
            frame("live");
            var s=p.stats.forces.get(0);
            int hx=Math.round((s.x-p.left)*p.scale),hy=Math.round((s.y-p.top)*p.scale);
            say("Home "+hx+" "+hy);
            click(hx,hy,1);frame("selected");
            int center=ui.battle.getWidth()-Math.round(58f*ui.battle.getWidth()/p.picture.getWidth());
            int row=(int)((Math.min(p.picture.getHeight()/2.5,250)+80)*ui.battle.getHeight()/p.picture.getHeight());
            click(center,row,1);frame("ordered");
            click(hx+156,hy+88,3);
            edt(()->p.speed(4));Thread.sleep(7500);
            frame("played");int count=Lesson.count();
            say("human orders="+count);
            if(!p.live)throw new Exception("live stopped");
            edt(()->p.finish(false));
            waitFor("recording",()->!p.live&&p.saved!=null&&p.tape!=null&&p.tape.seat==0&&!p.busy,40);
            frame("saved");
            int end=p.tape.ticks;p.jump(end);
            waitFor("end",()->p.tick==end&&p.target<0,40);
            waitFor("index",()->p.line!=null,40);
            frame("again");
            if(p.errors!=0 || p.line.errors!=0 || count<1 || p.tape.commands<count || p.tape.parentTick!=ui.seek.at(161)&&p.tape.parentTick<=1250)
                throw new Exception("invalid replay, user actions or checksum");
            p.line.export(p.tape,out.resolve("export.csv"));
            if(Orders.read(p.tape,false).size()!=count)throw new Exception("Missing human commands");
            var fork=p.tape;edt(()->ui.returnToOriginal(fork));
            waitFor("parent",()->p.tape!=null&&p.tape.sha.equals(fork.parent)&&p.tick==fork.parentTick&&p.target<0,45);
            frame("parent");
            if(p.errors>0 || !p.allowed)throw new Exception("Parent no longer controllable");
            say("PASS "+p.saved+" commands="+fork.commands+" source="+fork.parentTick);
            System.exit(0);
        }catch(Throwable ex){
            ex.printStackTrace();say(ex.toString());System.exit(1);
        }
    }
}
