package io.github.rwx.watch;

import com.corrodinggames.rts.game.GameLogic;
import com.corrodinggames.rts.gameFramework.RecordStatus;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/** All mutable engine state stays on this one thread. UI receives immutable numeric snapshots. */
final class Player implements Runnable {
    final ConcurrentLinkedQueue<Runnable> jobs=new ConcurrentLinkedQueue<>();
    final ConcurrentLinkedQueue<Consumer<Render>> controls=new ConcurrentLinkedQueue<>();
    final AtomicInteger request=new AtomicInteger(-1);
    final AtomicBoolean redraw=new AtomicBoolean();
    final Consumer<String> report;
    final ExecutorService analysis=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"曲线");t.setDaemon(true);return t;});
    volatile Tape tape;
    volatile Timeline line;
    volatile Stats stats;
    volatile BufferedImage picture;
    volatile BufferedImage terrain;
    volatile int width=1050,height=600,tick,errors,target=-1;
    volatile boolean live,running,allowed,busy,stop,playingDrag,exporting;
    volatile String status="正在启动引擎",map="",problem="",indexing="";
    volatile int playerId=-1;
    volatile double rate=1;
    volatile boolean follow=true;
    volatile int startClock;
    volatile Process child;
    volatile float left,top,scale;
    volatile Path saved;
    volatile boolean saving;
    private Render engine;
    private GameLogic g;
    private float x,y,z;
    private BufferedImage back,displaying,spare;
    volatile long frameId;
    // A large Swing blit must never hold the simulation lock. Reserve its
    // buffer until the EDT is done, taking the third buffer only if needed.
    synchronized BufferedImage acquireFrame(){return displaying=picture;}
    synchronized void releaseFrame(){displaying=null;}
    private int settle;
    private Take take;
    private int lastStats=-1;
    private long stamp;
    private double elapsed;
    private boolean seeking;
    private float aimX,aimY;
    private boolean directed;
    // A move can replace a move, but must never cross a press/release barrier.
    // Coordinates are normalized at the window, then scaled to the current render target.
    static final class Motion implements Consumer<Render>{
        float x,y; boolean pending=true;
        final Player owner;
        Motion(Player p){owner=p;}
        public void accept(Render r){
            synchronized(owner.controls){
                pending=false;
                r.getSession().movePointer(x*owner.surfaceWidth(),y*owner.surfaceHeight());
            }
        }
    }
    private Motion motion;
    private volatile boolean resetInput;
    private static final int PIXELS=1_350_000;
    private int surfaceWidth(){return surfaceDimension(width,height,true);}
    private int surfaceHeight(){return surfaceDimension(width,height,false);}
    private int surfaceDimension(int w,int h,boolean horizontal){
        int dim=horizontal?w:h;
        if(!live || (long)w*h<=PIXELS)return dim;
        return Math.max(1,(int)Math.round(dim*Math.sqrt(PIXELS/((double)w*h))));
    }
    void motion(float nx,float ny){
        if(!live||!running||saving)return;
        synchronized(controls){
            boolean fresh=motion==null||!motion.pending;
            if(fresh)motion=new Motion(this);
            motion.x=nx;motion.y=ny;
            if(fresh)controls.offer(motion);
        }
    }
    void pointer(float nx,float ny,boolean down,int button){
        if(!live||!running||saving)return;
        synchronized(controls){
            motion=null;
            controls.offer(r->r.getSession().submitPointer(nx*surfaceWidth(),ny*surfaceHeight(),down,button));
        }
    }
    void key(int key,int loc,boolean down){
        if(!live||!running||saving)return;
        synchronized(controls){motion=null;controls.offer(r->r.key(key,loc,down));}
    }
    void clearLiveInput(){
        synchronized(controls){
            controls.clear();motion=null;
            resetInput=true;
        }
    }
    private void clearEvents(){
        synchronized(controls){controls.clear();motion=null;resetInput=false;}
    }
    private int lastViewed;
    private long lastCamera;
    volatile boolean transferring;

    Player(Consumer<String> report){this.report=report;}
    void post(Runnable r){jobs.add(r);}
    void wake(){redraw.set(true);}
    void open(Path path){
        if(live||transferring)return;
        post(()->{
            if(live)return;
            try{change(new Tape(path));}catch(Exception e){fail(e);}
        });
    }
    static void log(Throwable e){
        try(var out=new PrintStream(Files.newOutputStream(Tape.DATA.resolve("故障记录.log"),StandardOpenOption.CREATE,StandardOpenOption.APPEND))){
            out.println(java.time.LocalDateTime.now());e.printStackTrace(out);
        }catch(IOException ignored){}
    }
    void fail(Throwable e){
        log(e);busy=false;running=false;target=-1;seeking=false;
        report.accept(e.getMessage()==null?"操作未完成，详见故障记录。":e.getMessage());
    }
    private void change(Tape next)throws Exception{
        busy=true;status="载入战场";running=false;playingDrag=false;request.set(-1);target=-1;seeking=false;
        problem="";stats=null;line=null;allowed=false;live=false;clearEvents();tape=null;
        if(child!=null && child.isAlive())child.destroy();
        engine.load(next.path.toFile());
        Take.entered();
        var land=g.tileMap;
        var tileImage=new BufferedImage(land.tileCountX,land.tileCountY,BufferedImage.TYPE_INT_RGB);
        for(int ix=0;ix<land.tileCountX;ix++)for(int iy=0;iy<land.tileCountY;iy++){
            var u=land.getTileAt(ix,iy);
            int paint=u==null?0x242f36:u.isWater?0x1c4665:u.isCliff||u.isLava||u.hasLargeObject?0x353945:0x475550;
            tileImage.setRGB(ix,iy,paint);
        }
        terrain=tileImage;
        map=Tape.clean(g.currentMapPath);
        stats=new Stats(g,next,false);
        if(stats.forces.isEmpty())throw new IOException("录像没有可查看的阵营。");
        tick=g.currentTick;errors=0;elapsed=0;lastStats=tick;
        tape=next;line=Timeline.get(next);
        if(line==null)index(next);
        else indexing=line.errors==0?"":"该录像存在校验差异";
        follow=true;directed=false;lastViewed=tick;playerId=-1;startClock=g.gameTimeMillis;
        int id=next.focus;
        if(!stats.forces.containsKey(id))id=stats.forces.keySet().iterator().next();
        center(id);
        allowed=Take.allowed() && (line==null||line.errors==0);
        settle=7;status="";busy=false;stamp=System.nanoTime();wake();
    }
    private void index(Tape t){
        indexing="计算全局曲线";
        analysis.submit(()->{
            if(tape!=t||stop)return;
            try{
                Path root=Tape.DATA.resolve("indexer");Files.createDirectories(root);
                if(!Files.exists(root.resolve("preferences.toml")))Files.copy(Tape.DATA.resolve("preferences.toml"),root.resolve("preferences.toml"));
                var cmd=List.of(Path.of(System.getProperty("java.home"),"bin","javaw.exe").toString(),
                      "-Xmx1500m","-XX:ActiveProcessorCount=3","-Dfile.encoding=UTF-8","--enable-native-access=ALL-UNNAMED",
                      "--sun-misc-unsafe-memory-access=allow","-Dct.cache="+t.cache().getParent(),"-Dct.home="+Tape.HOME,
                      "-Dlaunch.dir="+root,"-Drwx.assetsDir="+System.getProperty("rwx.assetsDir"),"-cp",System.getProperty("java.class.path"),
                      Timeline.class.getName(),t.path.toString());
                Process p=new ProcessBuilder(cmd).directory(root.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                child=p;if(tape!=t||stop)p.destroy();
                int exit=p.waitFor();Timeline series=Timeline.get(t);
                post(()->{if(tape==t){
                    line=series;indexing=series==null?"曲线未生成，可继续播放":series.errors>0?"录像校验有差异":"";
                    if(series==null&&exit!=0)report.accept("这份录像的曲线未能生成。");
                }});
            }catch(Throwable e){log(e);if(tape==t)indexing="曲线不可用";}
        });
    }
    void toggle(){
        if(tape==null||busy||transferring)return;
        if(live){
            if(running){running=false;clearLiveInput();}
            else{running=true;wake();}
            return;
        }
        if(!live && tick>=tape.ticks && !running)jump(0);
        running=!running;
    }
    void jump(int q){
        Tape t=tape;if(t==null||live||busy||transferring)return;
        request.set(Math.clamp(q,0,t.ticks));
    }
    void cancelSeek(){if(target>=0)request.set(-2);}
    void speed(double s){rate=Math.max(.25,Math.min(live?4:64,s));}
    void center(int id){
        if(stats==null)return;
        var p=stats.forces.get(id);
        if(p==null || !Float.isFinite(p.x))return;
        if(live){
            if(id!=playerId)return;
            g.centerViewpoint(p.x,p.y);g.clampCameraPosition();
        }else{x=p.x;y=p.y;z=Math.max(.52f,Math.min(1.35f,width/1000f));}
        directed=false;settle=6;wake();
    }
    void focus(float px,float py){
        if(live){g.centerViewpoint(px,py);g.clampCameraPosition();}
        else{x=px;y=py;follow=false;directed=false;}
        settle=4;wake();
    }
    void overview(){
        if(stats==null||live)return;
        follow=false;directed=false;x=stats.w/2;y=stats.h/2;
        z=Math.min(width/stats.w,height/stats.h);settle=8;wake();
    }
    void pan(float dx,float dy){
        if(stats==null)return;
        if(live){g.setViewpoint(g.viewpointX+dx/g.zoom,g.viewpointY+dy/g.zoom);g.clampCameraPosition();}
        else focus(g.viewpointX+(width*.5f+dx)/g.zoom,g.viewpointY+(height*.5f+dy)/g.zoom);
        wake();
    }
    void zoom(float mx,float my,double amount){
        if(stats==null)return;
        if(live){engine.getSession().submitMouseWheel((int)Math.round(-120*amount));return;}
        float before=g.zoom;
        float minScale=Math.min(.35f,Math.min(width/stats.w,height/stats.h));
        z=(float)Math.clamp(before*Math.pow(1.22,-amount),minScale,3.75);
        x=g.viewpointX+mx/before+(width*.5f-mx)/z;
        y=g.viewpointY+my/before+(height*.5f-my)/z;
        directed=false;follow=false;settle=7;wake();
    }
    void followNow(){
        if(live||stats==null)return;
        follow=true;directed=false;lastCamera=0;
        if(z<.45f)z=.78f;
        direct(true);settle=5;wake();
    }
    private void direct(boolean immediate){
        if(!follow||live||stats==null)return;
        if(stats.combat!=null){
            var a=stats.combat;
            if(immediate||!directed||tick-lastViewed>220||Math.hypot(a.x()-aimX,a.y()-aimY)<width*.38/z){
                aimX=a.x();aimY=a.y();lastViewed=tick;directed=true;
            }
        }
        long now=System.nanoTime();
        if(directed){
            float k=immediate?1f:(float)Math.min(.22,Math.max(.04,(now-lastCamera)*4e-9));
            x+=k*(aimX-x);y+=k*(aimY-y);
        }
        lastCamera=now;
    }
    void playFromHere(int side,int code){
        if(!allowed || tape==null || live || target>=0 || transferring||request.get()!=-1)return;
        running=false;transferring=true;status="正在建立独立对局";
        post(()->{
            try{
                if(tick>=tape.ticks-2||!Take.allowed())throw new IOException("这场对局已经结束。");
                take=new Take(engine,Tape.TAKES,side,tape.sha,map,tape.inherited,code);
                playerId=side;allowed=false;tick=g.currentTick;lastStats=-1;rate=1;startClock=g.gameTimeMillis;
                follow=false;directed=false;playingDrag=false;clearEvents();
                stats=new Stats(g,tape,true);live=true;running=true;elapsed=0;stamp=System.nanoTime();settle=6;
                status="";wake();report.accept("接管成功   已开始录制，结束时自动保存");
            }catch(Exception e){
                int position=tick;Tape old=tape;
                try {change(old);}catch(Exception ignored){}
                request.set(position);fail(e);
            }finally{transferring=false;}
        });
    }
    void finish(boolean close){running=false;post(()->end(close));}
    private void end(boolean close){
        if(saving)return;
        saving=true;
        try {
            if(take!=null){
                status="保存接管录像";
                Path output=take.finish(g);
                saved=output;live=false;take=null;
                int commands=Lesson.count();boolean ok=!Lesson.failed();
                if(!close)change(new Tape(output));
                report.accept("已保存接管录像"+(ok?"   记录 "+commands+" 条玩家指令":"   指令附表写入失败"));
            }
            if(close)stop=true;
        }catch(Exception e){
            live=false;take=null;status="";
            fail(new IOException("保存异常，请检查接管录像目录。"+e.getMessage(),e));
        }finally{saving=false;}
    }
    void resetViewSize(int w,int h){
        if(w<200 || h<120)return;
        if(width==w && height==h)return;
        width=w;height=h;settle=6;wake();
    }
    private void paint(){
        int vw=width,vh=height;
        int w=surfaceDimension(vw,vh,true),h=surfaceDimension(vw,vh,false);
        if(back==null||back.getWidth()!=w||back.getHeight()!=h)back=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB_PRE);
        float min=Math.min(.33f,Math.min(w/stats.w,h/stats.h));
        z=Math.clamp(z,min,3.75f);
        engine.render(back,x,y,z,running?1f:0f,live);
        left=g.viewpointX;top=g.viewpointY;scale=g.zoom*vw/w;
        synchronized(this){
            var old=picture;picture=back;
            if(old!=null&&old==displaying){back=spare;spare=old;}
            else back=old;
            frameId++;
        }
    }
    private void work()throws Exception{
        var r=jobs.poll();if(r!=null){r.run();return;}
        if(tape==null){LockSupport.parkNanos(8_000_000);return;}
        int q=request.getAndSet(-1);
        if(q!=-1&&!live){
            if(q==-2){target=-1;seeking=false;status="";running=false;}
            else {
                target=q;seeking=true;
                if(q<g.currentTick){
                    status="回到录像起点";engine.load(tape.path.toFile());Take.entered();tick=g.currentTick;
                    lastStats=-1;errors=0;
                }
            }
            stamp=System.nanoTime();elapsed=0;wake();
        }
        if(seeking){
            long limit=System.nanoTime()+40_000_000;
            while(g.currentTick<target && !RecordStatus.ended(g.replayEngine)){
                engine.advance();
                if((g.currentTick&63)==0 && System.nanoTime()>=limit)break;
            }
            tick=g.currentTick;errors=RecordStatus.errors(g.replayEngine);
            if(tick<target && !RecordStatus.ended(g.replayEngine)){status="正在快进";return;}
            if(tick<target-1)throw new IOException("录像提前结束，无法到达所选时间。");
            target=-1;status="";seeking=false;lastStats=-1;lastViewed=-10000;directed=false;
            stats=new Stats(g,tape,false);direct(true);
            settle=6;stamp=System.nanoTime();elapsed=0;wake();
        }
        long now=System.nanoTime();
        double seconds=Math.clamp((now-stamp)*1e-9,0,.25);
        stamp=now;
        boolean animate=running&&(live||!playingDrag);
        if(live&&resetInput){
            synchronized(controls){resetInput=false;}
            engine.resetKeys();
        }
        elapsed=animate?Math.min(128,elapsed+seconds*60*rate):0;
        int count=(int)elapsed;
        if(count==0 && !redraw.getAndSet(false) && settle<=0){
            LockSupport.parkNanos(animate?1_600_000:9_000_000);return;
        }
        if(animate && count>0){
            long deadline=System.nanoTime()+28_000_000;
            for(int j=0;j<count;j++){
                if(!live){
                    if(g.currentTick>=tape.ticks || RecordStatus.ended(g.replayEngine)){running=false;break;}
                    engine.advance();
                }else{
                    // Render input edges separately so even a quick tap reaches the native HUD.
                    var input=controls.poll();
                    if(input!=null)input.accept(engine);
                    engine.liveStep(surfaceWidth(),surfaceHeight());
                    if(g.hasWonGame||g.hasLostGame||g.playerTeam.isTeamDefeated||g.playerTeam.isTeamWipedOut||g.playerTeam.isTeamVictory||g.playerTeam.isTeamDefeatedTech){
                        running=false;end(false);return;
                    }
                    if(input!=null){
                        elapsed=Math.min(6,elapsed-1);
                        // Never drop simulation time just because the mouse is moving.
                        if(!(input instanceof Motion)||!controls.isEmpty()||System.nanoTime()>deadline)break;
                        continue;
                    }
                }
                elapsed--;
                if(System.nanoTime()>deadline)break;
            }
            tick=g.currentTick;
            if(!live && (tick>=tape.ticks || RecordStatus.ended(g.replayEngine)))running=false;
        }
        errors=RecordStatus.errors(g.replayEngine);
        if(lastStats<0 || Math.abs(tick-lastStats)>=(live?9:5) || !running || stats==null){
            stats=new Stats(g,tape,live);lastStats=tick;
            allowed=!live && tick<tape.ticks-2 && Take.allowed() && errors==0 && (line==null||line.errors==0);
        }
        if(!live)direct(false);
        paint();
        if(settle>0)settle--;
        if(!running)LockSupport.parkNanos(9_000_000);
    }
    public void run(){
        try {
            engine=new Render();g=engine.getGame();status="";stamp=System.nanoTime();
            while(!stop){
                try{work();}catch(Throwable t){
                    seeking=false;settle=0;clearEvents();redraw.set(false);
                    if(live){log(t);end(false);}
                    fail(t);
                    LockSupport.parkNanos(80_000_000);
                }
            }
        }catch(Throwable ex){problem="游戏引擎启动失败，请检查程序文件。";fail(ex);}
        finally{
            if(child!=null)child.destroy();
            analysis.shutdownNow();
            if(take!=null)try{take.finish(g);}catch(Throwable t){log(t);}
            if(stop)System.exit(0);
        }
    }
}
