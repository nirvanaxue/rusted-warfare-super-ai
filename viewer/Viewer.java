package io.github.rwx.watch;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.awt.datatransfer.DataFlavor;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import static io.github.rwx.watch.Style.*;

public final class Viewer extends JFrame {
    final Player p;
    final Dashboard side;
    final Battle battle;
    final Seek seek;
    final JLabel title=label("正在加载",LIGHT,15,true),sub=label(" ",DIM,11,false),length=label(" / 00:00",DIM,14,false);
    final JTextField clock=new JTextField(7);
    final JButton library,open,play,take,back,next,speed,bookmarks,timer,output;
    final JPanel controls;
    final JButton pauseMatch,matchSpeed,showPanel,matchFull;
    private boolean inMatch,previousPanel;
    int first=0,second=1;
    boolean training=false,full=false,closing=false,ownTimer=false;
    String toast;
    long toastUntil;
    Tape current;
    final javax.swing.Timer pulse;
    final Set<Integer> pressed=new HashSet<>();
    final Map<String,Path> known=new java.util.concurrent.ConcurrentHashMap<>();
    long lastInfo=0;
    long previousFrame;
    static final double[] speeds={.25,.5,1,1.5,2,4,8,16,32,64};
    static final String help="""
        观看录像
        空格 播放或暂停    ← / → 前后 10 秒    Shift 加方向键 前后 1 分钟
        点击时间或按 Ctrl + G 输入分钟和秒，也可以输入总秒数或时分秒。
        拖动时间轴，或点击数据曲线定位。后退会从开局快速推演。
        游戏计时与手机界面一致。点「游戏计时」可切换到 60 帧训练计时。
        左键拖动画面、滚轮缩放、小地图定位，1 / 2 定位两边基地。
        F 跟随交战    M 全图    [ / ] 调速    Tab 数据栏    F11 全屏
        Ctrl + O 打开 .replay，也可拖入窗口。双击录像库条目打开。

        接管单挑对局
        先暂停并选择时间，再点「从这里接管」。选择要操作的队伍和赤潮收入。
        另一方会重新启用最新赤潮，不能预知未来。已有交战和队列按快照恢复。
        左键选择、拖动框选、右键下令、中键拖动画面。空格取消选择，方向键移动视角。
        接管后由游戏处理快捷键。点顶部「暂停」或按 Pause 暂停，点「数据」查看己方。
        点击「结束并保存」，或等对局结算。新录像保存在「接管录像」文件夹。
        接管录像本身能单独播放，也含来源标识。旁边的 .jsonl 保存你发出的指令。
        在接管录像中点「关键时刻」可按指令回看。录像与数据只保存在本机。
        """;
    Viewer(Path initial){
        super("赤潮  ·  回放");
        setIconImage(logo(64));
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        p=new Player(this::notifyUser);
        battle=new Battle(this);side=new Dashboard(this);seek=new Seek(this);
        var root=box(BG,new BorderLayout());setContentPane(root);
        var top=box(BAR,new BorderLayout(10,0));top.setBorder(new EmptyBorder(9,15,9,14));
        var brand=label(" 赤潮",LIGHT,19,true);brand.setIcon(new ImageIcon(logo(37)));
        var info=box(BAR,new GridLayout(2,1,0,1));info.add(title);info.add(sub);
        var left=box(BAR,new BorderLayout(15,0));left.add(brand,BorderLayout.WEST);
        library=btn("录像库",this::library);left.add(library);top.add(left,BorderLayout.WEST);top.add(info);
        var actions=box(BAR,new FlowLayout(FlowLayout.RIGHT,7,3));
        open=btn("打开录像",this::open);output=btn("导出数据",this::export);
        take=new Chip("从这里接管",this::takeOver).highlight();
        var about=btn("帮助",()->dialog("操作说明",help));
        pauseMatch=btn("暂停",this::pause);
        matchSpeed=btn("1×  ∨",this::speedMenu);
        matchSpeed.setPreferredSize(new Dimension(82,33));
        showPanel=btn("数据",this::showData);
        matchFull=btn("全屏",this::fullScreen);
        for(var b:List.of(pauseMatch,matchSpeed,showPanel,matchFull)){b.setVisible(false);actions.add(b);}
        actions.add(open);actions.add(output);actions.add(take);actions.add(about);top.add(actions,BorderLayout.EAST);
        root.add(top,BorderLayout.NORTH);
        var center=box(BG,new BorderLayout());center.add(battle);
        side.setPreferredSize(new Dimension(337,500));center.add(side,BorderLayout.EAST);root.add(center);
        controls=box(BAR,new BorderLayout());controls.add(seek,BorderLayout.NORTH);
        var rail=box(BAR,new BorderLayout(0,0));rail.setBorder(new EmptyBorder(0,10,8,9));
        var transport=box(BAR,new FlowLayout(FlowLayout.LEFT,7,4));
        back=btn("−10 秒",()->skip(-10));next=btn("+10 秒",()->skip(10));
        play=new Chip("播放",this::pause).highlight();play.setPreferredSize(new Dimension(78,34));
        play.setToolTipText("空格键");
        clock.setFont(digit(15,true));clock.setForeground(LIGHT);clock.setBackground(BG);clock.setCaretColor(MINT);
        clock.setColumns(6);clock.setHorizontalAlignment(JTextField.CENTER);
        clock.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE),new EmptyBorder(5,2,5,2)));
        clock.setToolTipText("输入 12:30、1:02:15 或总秒数，再按 Enter");
        clock.addActionListener(e->timeJump());
        clock.addFocusListener(new FocusAdapter(){
            public void focusGained(FocusEvent e){SwingUtilities.invokeLater(()->clock.selectAll());}
            public void focusLost(FocusEvent e){ownTimer=false;}
        });
        clock.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),"exit");
        clock.getActionMap().put("exit",new AbstractAction(){public void actionPerformed(ActionEvent e){battle.requestFocusInWindow();}});
        for(var c:List.of(back,play,next,clock,length))transport.add(c);
        timer=btn("游戏计时",()->{training=!training;timerText();battle.requestFocusInWindow();});
        transport.add(timer);rail.add(transport,BorderLayout.WEST);
        var options=box(BAR,new FlowLayout(FlowLayout.RIGHT,6,4));
        bookmarks=btn("关键时刻",this::markers);
        speed=btn("1×  ∨",this::speedMenu);speed.setPreferredSize(new Dimension(84,33));
        options.add(bookmarks);options.add(btn("−",()->speedStep(-1)));options.add(speed);options.add(btn("+",()->speedStep(1)));
        options.add(btn("全屏",this::fullScreen));rail.add(options,BorderLayout.EAST);
        controls.add(rail);root.add(controls,BorderLayout.SOUTH);
        setMinimumSize(new Dimension(1020,660));
        var max=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(max.width-24,1510),Math.min(max.height-25,930));
        setLocationRelativeTo(null);
        if(Boolean.getBoolean("ct.test")){setSize(1410,878);setLocation(-10000,-10000);}
        addWindowListener(new WindowAdapter(){
            public void windowClosing(WindowEvent e){closeWindow();}
            public void windowDeactivated(WindowEvent e){if(p.live)releaseKeys();}
        });
        setTransferHandler(new TransferHandler(){
            public boolean canImport(TransferSupport e){return !p.live && !p.transferring && e.isDataFlavorSupported(DataFlavor.javaFileListFlavor);}
            public boolean importData(TransferSupport e){
                if(!canImport(e))return false;
                try{
                    for(Object f:(List<?>)e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor)){
                        if(f instanceof File q && q.getName().toLowerCase(Locale.ROOT).endsWith(".replay")){
                            p.open(q.toPath());battle.requestFocusInWindow();return true;
                        }
                    }
                }catch(Exception ex){notifyUser(ex.getMessage());}
                return false;
            }
        });
        keys();
        pulse=new javax.swing.Timer(16,e->refresh());pulse.setCoalesce(true);pulse.start();
        setVisible(true);battle.requestFocusInWindow();
        if(initial!=null)p.open(initial);
        Thread thread=new Thread(p,"赤潮·战场");thread.setDaemon(true);thread.start();
        if(initial==null)SwingUtilities.invokeLater(this::library);
    }
    int preview(){return seek.drag>=0?seek.drag:p.target;}
    void timerText(){
        timer.setText(training?"训练计时":"游戏计时");
        notifyUser(training?"训练计时   每 60 帧为 1 秒":"游戏计时   与手机 HUD 对齐");
    }
    void refresh(){
        if(closing)return;
        boolean live=p.live;
        if(live!=inMatch){
            inMatch=live;
            if(live)previousPanel=side.isVisible();
            side.setVisible(!live&&previousPanel);
            controls.setVisible(!live);
            for(var b:List.of(library,open,output))b.setVisible(!live);
            for(var b:List.of(pauseMatch,matchSpeed,showPanel,matchFull))b.setVisible(live);
            pressed.clear();battle.clearGesture();seek.drag=-1;seek.hover=-1;
            battle.requestFocusInWindow();getContentPane().validate();
            if(live)p.post(()->p.center(p.playerId));
        }
        long now=System.nanoTime();
        if(p.frameId!=previousFrame||p.target>=0||now-lastInfo>100_000_000L){
            previousFrame=p.frameId;battle.repaint();
        }
        if(now-lastInfo<80_000_000L&&p.tape==current)return;
        lastInfo=now;
        Tape t=p.tape;
        if(t!=current){
            current=t;
            if(t!=null){
                known.put(t.sha,t.path);
                title.setText(t.title);title.setToolTipText(t.path.getFileName().toString());
                setTitle("赤潮  ·  "+t.title);
                if(p.stats!=null){
                    int[] ids=p.stats.forces.keySet().stream().mapToInt(Integer::intValue).toArray();
                    first=ids.length>0?ids[0]:0;second=ids.length>1?ids[1]:-1;
                }
                battle.requestFocusInWindow();
            }
        }
        int frame=preview()>=0?preview():p.tick;
        boolean ready=t!=null&&!p.busy&&!p.saving&&!p.transferring;
        if(t!=null && !live&&!clock.isFocusOwner()){
            String value=t.clockAt(frame,training);
            if(!value.equals(clock.getText()))clock.setText(value);
        }
        clock.setEnabled(ready&&!live);
        length.setText(t==null?"":live?" 已接管":" / "+t.clockAt(t.ticks,training));
        play.setText(p.running?"暂停":t!=null&&!live&&p.tick>=t.ticks?"重播":"播放");
        play.setEnabled(ready);
        library.setEnabled(!live&&!p.transferring&&!p.saving);open.setEnabled(library.isEnabled());
        next.setEnabled(ready&&!live);back.setEnabled(next.isEnabled());
        output.setEnabled(ready&&!live&&p.line!=null);bookmarks.setEnabled(ready&&!live);
        take.setText(live?"结束并保存":"从这里接管");
        pauseMatch.setText(p.running?"暂停":"继续");
        showPanel.setText(side.isVisible()?"收起数据":"数据");
        matchFull.setText(full?"退出全屏":"全屏");
        take.setEnabled(ready&&(live||p.allowed&&preview()<0));
        speed.setText(mult(p.rate)+"  ∨");
        if(live)matchSpeed.setText(speed.getText());
        if(t!=null){
            boolean drift=p.errors>0||p.line!=null&&p.line.errors>0;
            String line=live?"接管中   "+t.clockAt(p.tick,false)+"   ·   "+(p.playerId+1)+" 号位   /   录制 "+Lesson.count()+" 条操作"
                  :drift?"回放校验不一致，已停用接管。请检查地图和版本。":
                  p.map+"   /   "+t.tag+(p.indexing.isBlank()?"":"   /   "+p.indexing);
            sub.setText(line);sub.setForeground(live||drift?RED:DIM);
            if(!live&&p.line==null)output.setToolTipText("正在计算数据，完成后可导出 CSV");
            else output.setToolTipText(live?"请先结束接管":"导出双方经济与兵力时间表");
        }
        if(side.isVisible())side.repaint();
        if(!live)seek.repaint();
        if(p.busy||p.transferring||p.saving||!p.running)battle.repaint();
    }
    void notifyUser(String message){
        if(!SwingUtilities.isEventDispatchThread()){SwingUtilities.invokeLater(()->notifyUser(message));return;}
        toast=message;toastUntil=System.nanoTime()+5_800_000_000L;
        if(closing&&!p.stop){closing=false;setEnabled(true);dialog("保存未完成",message);}
        battle.repaint();
    }
    void dialog(String name,String body){
        JOptionPane.showMessageDialog(this,body,name,JOptionPane.PLAIN_MESSAGE);
        battle.requestFocusInWindow();
    }
    void pause(){if(p.live){pressed.clear();battle.clearGesture();}p.toggle();battle.requestFocusInWindow();}
    void timeJump(){
        if(p.tape==null||p.live)return;
        try{
            int seconds=Tape.parse(clock.getText());
            if(seconds>Math.ceil(p.tape.seconds(p.tape.ticks,training)))throw new IllegalArgumentException();
            p.jump(p.tape.frames(seconds,training));battle.requestFocusInWindow();
        }catch(Exception ex){notifyUser("请在录像时长内输入时间，例如 05:30");clock.selectAll();}
    }
    void skip(int seconds){
        var t=p.tape;
        if(t==null||p.live)return;
        int dest=p.request.get()>=0?p.request.get():p.target>=0?p.target:p.tick;
        p.jump(t.frames(t.seconds(dest,training)+seconds,training));battle.requestFocusInWindow();
    }
    void speedStep(int dir){
        double s=p.rate;int i=0;
        while(i<speeds.length-1&&speeds[i]<s)i++;
        p.speed(speeds[Math.clamp(i+dir,0,speeds.length-1)]);
        battle.requestFocusInWindow();
    }
    static String mult(double n){return (n==(int)n?String.valueOf((int)n):String.valueOf(n))+"×";}
    void speedMenu(){
        var menu=new JPopupMenu();
        for(double s:speeds){
            if(p.live&&s>4)break;
            var option=new JMenuItem("    "+mult(s)+(p.rate==s?"   •":"      "));
            option.addActionListener(e->{p.speed(s);battle.requestFocusInWindow();});
            menu.add(option);
        }
        if(p.live)menu.show(matchSpeed,0,matchSpeed.getHeight());
        else menu.show(speed,0,-menu.getPreferredSize().height);
    }
    void markers(){
        Tape t=p.tape;if(t==null||p.live)return;
        var menu=new JPopupMenu();
        SortedMap<Integer,String> times=new TreeMap<>(t.markers);times.put(0,t.seat>=0?"开始接管":"开局");
        if(t.seat>=0){
            var commands=new JMenuItem("  我的操作记录…");
            commands.addActionListener(e->Orders.show(this));menu.add(commands);
            var source=new JMenuItem("  回到原局的接管点");
            source.addActionListener(e->returnToOriginal(t));menu.add(source);menu.addSeparator();
        }
        if(p.line!=null){
            int id=p.line.side(t.focus>=0?t.focus:first);
            if(id>=0){
                int peak=0,attack=0;boolean found=false;
                for(int i=0;i<p.line.numbers.length;i++){
                    int[] n=p.line.numbers[i][id];
                    if(!found&&n[Stats.CONTACT]>0){times.putIfAbsent(i*Timeline.STEP,"首次接敌");found=true;}
                    if(n[Stats.VALUE]>p.line.numbers[peak][id][Stats.VALUE])peak=i;
                    if(n[Stats.CONTACT]>p.line.numbers[attack][id][Stats.CONTACT])attack=i;
                }
                times.putIfAbsent(peak*Timeline.STEP,"兵力造价峰值");
                times.putIfAbsent(attack*Timeline.STEP,"接敌规模峰值");
            }
        }
        times.putIfAbsent(Math.max(0,t.ticks-1200),"终局前");
        times.forEach((n,name)->{
            var item=new JMenuItem("  "+t.clockAt(n,training)+"     "+name+"  ");
            item.addActionListener(e->{p.jump(n);battle.requestFocusInWindow();});menu.add(item);
        });
        menu.show(bookmarks,0,-menu.getPreferredSize().height);
    }
    void returnToOriginal(Tape t){
        p.running=false;
        Thread.startVirtualThread(()->{
            try{
                var source=known.get(t.parent);
                if(source==null||!Files.isRegularFile(source)||!Tape.sha256(source).equals(t.parent)){
                    source=null;
                    for(Path dir:List.of(Tape.LIBRARY,Tape.TAKES)){
                        try(var stream=Files.list(dir)){
                            for(Path file:stream.filter(v->v.toString().endsWith(".replay")).toList())
                                if(Tape.sha256(file).equals(t.parent)){source=file;break;}
                        }
                        if(source!=null)break;
                    }
                }
                if(source==null){notifyUser("请先打开原录像，再切回接管录像。");return;}
                Path found=source;
                SwingUtilities.invokeLater(()->{if(p.tape!=t||p.live)return;p.open(found);p.post(()->{
                    if(p.tape!=null&&p.tape.sha.equals(t.parent))p.jump(t.parentTick);
                });});
            }catch(Exception ex){notifyUser(ex.getMessage());}
        });
    }
    void open(){
        if(p.live)return;
        boolean resume=p.running;p.running=false;
        var picker=new FileDialog(this,"打开铁锈战争录像",FileDialog.LOAD);
        if(Files.isDirectory(Path.of("D:/文件")))picker.setDirectory("D:/文件");
        picker.setFile("*.replay");picker.setVisible(true);
        if(picker.getFile()!=null)p.open(Path.of(picker.getDirectory(),picker.getFile()));
        else p.running=resume;
        picker.dispose();battle.requestFocusInWindow();
    }
    void library(){ if(!p.live)new Library(this); }
    void export(){
        if(p.live||p.line==null||p.exporting)return;
        Timeline snapshot=p.line;Tape t=p.tape;
        Path dest=Tape.EXPORT.resolve(Tape.shortName(t.path)+"_"+System.currentTimeMillis()+".csv");
        p.exporting=true;
        Thread.startVirtualThread(()->{
            try{
                snapshot.export(t,dest);
                notifyUser("已导出到「数据导出」文件夹");
                Desktop.getDesktop().open(Tape.EXPORT.toFile());
            }catch(Exception e){notifyUser("导出异常："+e.getMessage());}
            finally{p.exporting=false;}
        });
        battle.requestFocusInWindow();
    }
    void takeOver(){
        if(p.live){
            boolean active=p.running;
            p.running=false;releaseKeys();
            if(JOptionPane.showConfirmDialog(this,"结束接管并打开刚录制的对局？\n原录像不会改变。","保存接管录像",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)p.finish(false);
            else {p.running=active;battle.requestFocusInWindow();}
            return;
        }
        if(!take.isEnabled()||p.tape==null||p.stats==null)return;
        p.running=false;
        var warriors=new ArrayList<>(p.stats.forces.values());
        if(warriors.size()!=2)return;
        JPanel area=box(PANEL,new GridLayout(0,1,0,7));
        area.add(label("从 "+p.tape.clockAt(p.tick,training)+" 开始接管",LIGHT,17,true));
        var player=new JComboBox<String>();
        for(var q:warriors)player.addItem("操作  P"+(q.id+1)+"    "+q.caption+"    "+q.n[Stats.ARMY]+" 兵    $"+amount(q.n[Stats.CASH]));
        area.add(player);
        var rate=new JComboBox<>(new String[]{"对手  ·  赤潮（同经济）","对手  ·  赤潮（1.5×）"});
        if(p.tape.difficulty==96||p.tape.path.getFileName().toString().contains("_150_"))rate.setSelectedIndex(1);
        area.add(rate);
        area.add(label("另一方从此刻重新决策。原录像保留，本局自动另存。",DIM,13,false));
        area.add(label("接管期间只能查看己方数据。结束后可再次接管。",DIM,13,false));
        int code=JOptionPane.showOptionDialog(this,area,"从这里接管",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE,
                null,new Object[]{"开始接管","取消"},"开始接管");
        if(code==0)p.playFromHere(warriors.get(player.getSelectedIndex()).id,rate.getSelectedIndex()==0?95:96);
        battle.requestFocusInWindow();
    }
    void closeWindow(){
        if(closing)return;
        if(p.transferring||p.saving){notifyUser("请等待录像保存完成");return;}
        if(p.live){
            boolean active=p.running;
            p.running=false;releaseKeys();
            if(JOptionPane.showConfirmDialog(this,"保存本次接管录像并退出？","退出",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION){
                p.running=active;battle.requestFocusInWindow();return;
            }
        }
        if(p.problem.length()>0)System.exit(0);
        closing=true;setTitle("正在保存并退出…");setEnabled(false);p.finish(true);
    }
    void showData(){side.setVisible(!side.isVisible());revalidate();battle.requestFocusInWindow();}
    Rectangle savedBounds;int savedState;
    void fullScreen(){
        full=!full;
        if(full){savedBounds=getBounds();savedState=getExtendedState();}
        dispose();setUndecorated(full);setExtendedState(Frame.NORMAL);
        if(full)setBounds(getGraphicsConfiguration().getBounds());else setBounds(savedBounds);
        setVisible(true);if(!full)setExtendedState(savedState);battle.requestFocusInWindow();
    }
    void releaseKeys(){
        pressed.clear();battle.clearGesture();p.clearLiveInput();
    }
    boolean matchKey(int k,int loc,boolean down){
        if(!down){
            if(pressed.remove(k)&&k!=KeyEvent.VK_PAUSE)p.key(k,loc,false);
            return true;
        }
        if(k==KeyEvent.VK_PAUSE){
            if(pressed.add(k)){battle.clearGesture();p.toggle();}
            return true;
        }
        if(!p.running)return true;
        if(pressed.add(k))p.key(k,loc,true);
        return true;
    }
    void keys(){
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e->{
            if(!isActive()||!isEnabled()||e.getID()==KeyEvent.KEY_TYPED)return false;
            if(!p.live&&clock.isFocusOwner())return false;
            if(MenuSelectionManager.defaultManager().getSelectedPath().length>0)return false;
            int k=e.getKeyCode(),loc=e.getKeyLocation();
            boolean down=e.getID()==KeyEvent.KEY_PRESSED;
            if(p.live)return matchKey(k,loc,down);
            if(!down)return false;
            if(k==KeyEvent.VK_F11){fullScreen();return true;}
            if(k==KeyEvent.VK_TAB){showData();return true;}
            if(k==KeyEvent.VK_SPACE){pause();return true;}
            if(k==KeyEvent.VK_ESCAPE){
                if(full)fullScreen();else p.cancelSeek();return true;
            }
            if(e.isControlDown()&&k==KeyEvent.VK_O){open();return true;}
            if(e.isControlDown()&&k==KeyEvent.VK_G){clock.requestFocusInWindow();return true;}
            switch(k){
                case KeyEvent.VK_LEFT -> skip(e.isShiftDown()?-60:-10);
                case KeyEvent.VK_RIGHT -> skip(e.isShiftDown()?60:10);
                case KeyEvent.VK_HOME -> p.jump(0);
                case KeyEvent.VK_END -> {if(p.tape!=null)p.jump(p.tape.ticks);}
                case KeyEvent.VK_OPEN_BRACKET,KeyEvent.VK_MINUS -> speedStep(-1);
                case KeyEvent.VK_CLOSE_BRACKET,KeyEvent.VK_EQUALS -> speedStep(1);
                case KeyEvent.VK_1,KeyEvent.VK_2 -> p.post(()->{p.follow=false;p.center(k==KeyEvent.VK_1?first:second);});
                case KeyEvent.VK_F -> p.post(p::followNow);
                case KeyEvent.VK_M -> p.post(p::overview);
                case KeyEvent.VK_W,KeyEvent.VK_S,KeyEvent.VK_A,KeyEvent.VK_D ->
                    p.post(()->p.pan(k==KeyEvent.VK_A?-75:k==KeyEvent.VK_D?75:0,k==KeyEvent.VK_W?-75:k==KeyEvent.VK_S?75:0));
                default -> {return false;}
            }
            return true;
        });
    }
    static Path initial(String[] args){
        if(args.length>0&&!args[0].startsWith("--"))return Path.of(args[0]);
        try(var files=Files.list(Tape.LIBRARY)){return files.filter(s->s.toString().endsWith(".replay")).sorted().findFirst().orElse(null);}
        catch(IOException ignored){return null;}
    }
    public static void main(String[] args)throws Exception{
        folders();install();
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));
        Thread.setDefaultUncaughtExceptionHandler((t,err)->Player.log(err));
        SwingUtilities.invokeLater(()->new Viewer(initial(args)));
    }
}
