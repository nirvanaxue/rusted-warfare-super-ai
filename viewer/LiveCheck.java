package io.github.rwx.watch;

import java.awt.event.*;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import com.corrodinggames.rts.gameFramework.GameEngine;

/** Isolated full-window takeover test, including the formerly intercepted input regions. */
public final class LiveCheck extends Check {
    static long now(){return System.nanoTime();}
    static int selected(){return GameEngine.getInstance().gameUI.getSelectedUnitCount();}
    static void trace(String what)throws Exception{
        var e=GameEngine.getInstance();
        say(what+" tick="+p.tick+" run="+p.running+" selected="+selected()+" inputs="+Lesson.count()
           +" engineSpeed="+e.gameSpeed+" nativeMenu="+e.gameUI.isDraggingSelection+" remaining="+p.controls.size());
    }
    static void bench(int seconds)throws Exception{
        long start=now();int n=p.tick,frames=0;
        long old=p.frameId,last=start;
        var times=new ArrayList<Double>();
        while(now()-start<seconds*1_000_000_000L){
            long f=p.frameId;
            if(f!=old){
                long t=now();times.add((t-last)/1e6);old=f;frames++;last=t;
            }
            Thread.sleep(1);
        }
        double elapsed=(now()-start)/1e9;
        Collections.sort(times);
        say(String.format(Locale.ROOT,"bench %.2f s  %.1f ticks/s  %.1f frames/s  median=%.2f p95=%.2f worst=%.2f",
            elapsed,(p.tick-n)/elapsed,frames/elapsed,frames>0?times.get(frames/2):0,frames>0?times.get((int)(frames*.95)):0,frames>0?times.getLast():0));
    }
    static void drag(int x,int y,int ex,int ey,int hold)throws Exception{
        edt(()->mouse(ui.battle,MouseEvent.MOUSE_PRESSED,x,y,1));
        for(int i=1;i<=15;i++){
            int px=x+(ex-x)*i/15,py=y+(ey-y)*i/15;
            if(hold>0)Thread.sleep(hold);
            edt(()->ui.battle.dispatchEvent(new MouseEvent(ui.battle,MouseEvent.MOUSE_DRAGGED,
                    System.currentTimeMillis(),MouseEvent.BUTTON1_DOWN_MASK,px,py,0,false,MouseEvent.NOBUTTON)));
        }
        edt(()->mouse(ui.battle,MouseEvent.MOUSE_RELEASED,ex,ey,1));Thread.sleep(350);
    }
    static void key(int k,boolean down)throws Exception{
        edt(()->ui.matchKey(k,KeyEvent.KEY_LOCATION_STANDARD,down));Thread.sleep(100);
    }
    static void runningClick(int x,int y)throws Exception{
        int t=p.tick;
        click(x,y,1);trace("left at "+x+" "+y);
        if(!p.running||GameEngine.getInstance().gameUI.isDraggingSelection||p.tick<=t)throw new Exception("click stopped play");
    }
    static void test(boolean baseline,int seat)throws Exception{
        waitFor("boot",()->!p.busy&&p.picture!=null&&p.allowed,40);
        String size=System.getProperty("size");
        if(size!=null){String[] wh=size.split("x");edt(()->{ui.setSize(Integer.parseInt(wh[0]),Integer.parseInt(wh[1]));ui.validate();});Thread.sleep(300);}
        edt(()->p.playFromHere(seat,95));
        waitFor("start",()->p.live&&p.tick>15,30);
        if(size==null)frame("take");
        trace("initial");
        bench(5);
        if(size!=null){
            say("width="+ui.battle.getWidth()+" height="+ui.battle.getHeight());
            if(baseline){edt(()->p.finish(false));waitFor("save",()->p.tape!=null && p.tape.seat>=0,30);return;}
        }
        int x=Math.round((p.stats.forces.get(seat).x-p.left)*p.scale);
        int y=Math.round((p.stats.forces.get(seat).y-p.top)*p.scale);
        int bw=ui.battle.getWidth(),bh=ui.battle.getHeight();
        double sx=bw/(double)p.picture.getWidth(),sy=bh/(double)p.picture.getHeight();
        if(!baseline){
            runningClick(70,72);runningClick(24,25);
            edt(()->ui.pauseMatch.doClick(0));Thread.sleep(150);
            int paused=p.tick;
            click(x,y,1);
            if(p.running||paused!=p.tick)throw new Exception("left resumed");
            edt(()->ui.pauseMatch.doClick(0));Thread.sleep(120);
        }
        edt(()->{var e=new WindowEvent(ui,WindowEvent.WINDOW_DEACTIVATED);for(var w:ui.getWindowListeners())w.windowDeactivated(e);});
        Thread.sleep(120);
        trace("window deactivated");
        click(x,y,1);trace("headquarters");
        if(!baseline&&(!p.running || selected()!=1))throw new Exception("first click lost");
        if(size==null)frame("hq");
        if(!baseline){
            key(KeyEvent.VK_SPACE,true);key(KeyEvent.VK_SPACE,false);trace("space");
            if(!p.running||selected()!=0)throw new Exception("space did not deselect");
        }
        if(selected()==0)click(x,y,1);
        int cx=(int)(bw-60*sx);
        int cy=(int)((Math.min(p.picture.getHeight()/2.5,250)+80)*sy);
        click(cx,cy,1);trace("production");
        if(size==null)frame("production");
        if(!baseline&&Lesson.count()==0)throw new Exception("production missing");
        drag((int)(82*sx),(int)(100*sy),bw-(int)(280*sx),bh-(int)(80*sy),16);
        trace("box");if(size==null)frame("box");
        if(!baseline&&selected()<2)throw new Exception("box missing");
        int group=selected();
        key(KeyEvent.VK_CONTROL,true);key(KeyEvent.VK_1,true);
        key(KeyEvent.VK_1,false);key(KeyEvent.VK_CONTROL,false);
        key(KeyEvent.VK_ESCAPE,true);key(KeyEvent.VK_ESCAPE,false);trace("escape");
        if(selected()!=0||GameEngine.getInstance().gameUI.isDraggingSelection)throw new Exception("escape");
        key(KeyEvent.VK_1,true);key(KeyEvent.VK_1,false);trace("group");
        if(selected()!=group)throw new Exception("group mismatch");
        int before=Lesson.count();
        click(bw/2,(int)(190*sy),3);
        trace("right");if(size==null)frame("right");
        if(!baseline&&Lesson.count()<=before)throw new Exception("right click missing");
        edt(()->{
            for(int i=0;i<1200;i++)p.motion((i%900+80)/(float)bw,150f/bh);
            mouse(ui.battle,MouseEvent.MOUSE_PRESSED,bw/2,(int)(210*sy),3);
            mouse(ui.battle,MouseEvent.MOUSE_RELEASED,bw/2,(int)(210*sy),3);
        });
        waitFor("quick click",()->Lesson.count()>before+1,2);trace("quick click");
        int end=p.tick;
        edt(()->p.finish(false));
        waitFor("finish",()->!p.live&&p.saved!=null&&p.tape!=null&&p.tape.seat==seat&&!p.busy,45);
        Tape branch=p.tape;
        p.jump(branch.ticks);
        waitFor("replay",()->p.tick==branch.ticks&&p.target<0,45);
        waitFor("index",()->p.line!=null,40);
        say("recorded="+branch.commands+" user="+Orders.read(branch,false).size()+" tick="+end+" errors="+p.errors+" index="+p.line.errors);
        if(p.errors!=0||p.line.errors!=0)throw new Exception("branch drift");
        String orders=Files.readString(Path.of(p.saved+".jsonl"));
        if(!orders.contains("\"action\":\"u_builder\"")||!orders.contains("\"order\":\"move\""))
            throw new Exception("wrong commands");
    }
    public static void main(String[]args)throws Exception{
        out=Path.of(args[0]);Files.createDirectories(out);
        try {
            Style.folders();Style.install();edt(()->ui=new Viewer(Path.of(args[1])));p=ui.p;
            test(args[2].equals("baseline"),Integer.parseInt(args[3]));say("COMPLETE");System.exit(0);
        }catch(Throwable t){say(t.toString());t.printStackTrace();System.exit(1);}
    }
}
