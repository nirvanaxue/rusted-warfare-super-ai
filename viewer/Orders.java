package io.github.rwx.watch;
import java.util.List;
import java.util.*;
import java.util.regex.*;
import java.nio.file.*;
import java.io.*;
import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import static io.github.rwx.watch.Style.*;

/** Local sidecar is optional. Replays keep working if it has not been copied. */
final class Orders {
    record Entry(int tick,String text,float x,float y){
        public String toString(){return text;}
    }
    static final Map<String,String> names=Map.ofEntries(
        Map.entry("move","移动"),Map.entry("attackMove","攻击移动"),Map.entry("attack","攻击"),Map.entry("patrol","巡逻"),
        Map.entry("build","建造"),Map.entry("repair","维修 / 协建"),Map.entry("reclaim","回收"),Map.entry("guard","守卫"),
        Map.entry("follow","跟随"),Map.entry("loadInto","装载"),Map.entry("unload","卸载"),Map.entry("builder","建造者"),
        Map.entry("builderShip","建造船"),Map.entry("c_turret_t1","炮塔"),Map.entry("c_antiAirTurret","防空塔"),
        Map.entry("landFactory","陆军工厂"),Map.entry("airFactory","空军工厂"),Map.entry("seaFactory","海军基地"),
        Map.entry("extractorT1","资源采集器"),Map.entry("fabricatorT1","资源制造仪"),Map.entry("mechFactory","机甲工厂"));
    static String word(String code){return names.getOrDefault(code,Stats.types.getOrDefault(code,code));}
    static final Pattern PAIR=Pattern.compile("\"([a-z_]+)\":(\"[^\"]*\"|\\[[^\\]]*\\]|[^,}]+)");
    static List<Entry> read(Tape t,boolean training){
        var entries=new ArrayList<Entry>();if(t==null||t.seat<0)return entries;
        Path file=t.path.resolveSibling(t.path.getFileName()+".jsonl");
        if(!Files.isRegularFile(file))return entries;
        try(var in=Files.newBufferedReader(file)){
            String header=in.readLine();
            if(header==null||!header.contains("\"parent_sha256\":\""+t.parent+"\""))return entries;
            for(String line;(line=in.readLine())!=null;){
                var m=PAIR.matcher(line);var bits=new HashMap<String,String>();
                while(m.find())bits.put(m.group(1),m.group(2).replace("\"",""));
                if(!bits.containsKey("tick"))continue;
                int n=Integer.parseInt(bits.get("tick"));
                if(n<0||n>t.ticks)continue;
                String act=bits.getOrDefault("action","-1");
                String what=word(bits.getOrDefault("order",bits.getOrDefault("stop","false").equals("true")?"停止":"调整命令"));
                if(bits.containsKey("build"))what+="  "+word(bits.get("build"));
                else if(!act.equals("-1"))what=act.startsWith("u_")?"生产  "+word(act.substring(2)):"操作  "+word(act);
                String ids=bits.getOrDefault("units","[]");
                String qty=ids.equals("[]")?"":"     "+ids.split(",").length+" 个单位";
                float x=Float.parseFloat(bits.getOrDefault("x","NaN")),y=Float.parseFloat(bits.getOrDefault("y","NaN"));
                entries.add(new Entry(n,"   "+t.clockAt(n,training)+"     "+what+qty+"     第 "+n+" 帧",x,y));
            }
        }catch(Exception bad){Player.log(bad);}
        return entries;
    }
    static void show(Viewer v){
        var p=v.p;var tape=p.tape;var entries=read(tape,v.training);
        if(entries.isEmpty()){v.notifyUser("没有找到操作记录。请保留与录像同名的 .jsonl 文件。");return;}
        p.running=false;
        var dialog=new JDialog(v,"我的操作",true);
        var pane=box(BAR,new BorderLayout(0,10));pane.setBorder(new EmptyBorder(16,16,16,16));
        pane.add(label("选择指令，跳到执行前 2 秒   ·   "+entries.size()+" 条记录",LIGHT,14,true),BorderLayout.NORTH);
        var list=new JList<>(entries.toArray(Entry[]::new));list.setFixedCellHeight(33);list.setBackground(BG);list.setSelectionBackground(new Color(0x31536b));list.setSelectionForeground(LIGHT);
        int pick=0;
        for(int i=0;i<entries.size();i++)if(entries.get(i).tick<=p.tick)pick=i;
        list.setSelectedIndex(pick);list.ensureIndexIsVisible(pick);
        Runnable go=()->{
            Entry e=list.getSelectedValue();if(e==null)return;dialog.dispose();
            p.jump(e.tick-120);
            if(Float.isFinite(e.x)&&Float.isFinite(e.y)&&e.x+e.y>0)p.post(()->p.focus(e.x,e.y));
            v.battle.requestFocusInWindow();
        };
        list.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)go.run();}});
        pane.add(new JScrollPane(list));
        var button=new Chip("定位到这条指令",go).highlight();dialog.getRootPane().setDefaultButton(button);
        pane.add(button,BorderLayout.SOUTH);dialog.setContentPane(pane);
        dialog.getRootPane().registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setSize(560,Math.min(590,v.getHeight()-60));dialog.setLocationRelativeTo(v);dialog.setVisible(true);
    }
}
