package io.github.rwx.watch;

import java.nio.file.*;
import java.awt.*;
import java.awt.event.*;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.event.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.List;
import static io.github.rwx.watch.Style.*;

final class Library extends JDialog {
    record Clip(Path path,String label,String desc,String length){}
    final Viewer v;
    final List<Clip> source=new ArrayList<>();
    final DefaultListModel<Clip> model=new DefaultListModel<>();
    final JList<Clip> list=new JList<>(model);
    final JTextField filter=new JTextField();
    final JLabel footer=label("",DIM,12,false);
    boolean resumed;
    Library(Viewer owner){
        super(owner,"赤潮 · 录像库",true);v=owner;
        resumed=v.p.running;v.p.running=false;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel body=box(BAR,new BorderLayout(0,12));body.setBorder(new EmptyBorder(16,19,16,19));setContentPane(body);
        var top=box(BAR,new BorderLayout(0,12));var head=box(BAR,new BorderLayout());
        var tabs=box(BAR,new FlowLayout(FlowLayout.LEFT,8,0));
        Chip examples=new Chip("精彩对局",()->load(false)),mine=new Chip("我的接管",()->load(true));
        tabs.add(examples);tabs.add(mine);head.add(tabs);
        var from=btn("本地文件",()->{dispose();v.open();});head.add(from,BorderLayout.EAST);
        top.add(head,BorderLayout.NORTH);
        var row=box(BAR,new BorderLayout(11,0));
        row.add(label("查找",DIM,13,false),BorderLayout.WEST);filter.setBorder(new EmptyBorder(7,8,7,8));row.add(filter);
        top.add(row);body.add(top,BorderLayout.NORTH);
        filter.getDocument().addDocumentListener(new DocumentListener(){
            public void changedUpdate(DocumentEvent e){apply();}
            public void insertUpdate(DocumentEvent e){apply();}
            public void removeUpdate(DocumentEvent e){apply();}
        });
        filter.addActionListener(e->choose());
        list.setBackground(BG);list.setFixedCellHeight(66);list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((l,q,i,selected,focus)->{
            var c=selected?new Color(0x283f4b):i%2==0?PANEL:BAR;
            JPanel p=box(c,new BorderLayout(8,0));p.setBorder(new EmptyBorder(9,15,9,15));
            var info=box(c,new GridLayout(2,1));info.add(label(q.label,selected?MINT:LIGHT,14,true));
            info.add(label(q.desc,DIM,12,false));p.add(info);p.add(label(q.length,LIGHT,13,true),BorderLayout.EAST);
            return p;
        });
        list.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){if(e.getClickCount()==2)choose();}});
        list.addKeyListener(new KeyAdapter(){public void keyPressed(KeyEvent e){if(e.getKeyCode()==KeyEvent.VK_ENTER)choose();}});
        var scroll=new JScrollPane(list);scroll.setBorder(BorderFactory.createLineBorder(LINE));
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        body.add(scroll);
        var down=box(BAR,new BorderLayout());down.add(footer);
        var buttons=box(BAR,new FlowLayout(FlowLayout.RIGHT,6,0));
        buttons.add(btn("接管录像文件夹",()->{try{Desktop.getDesktop().open(Tape.TAKES.toFile());}catch(Exception err){v.notifyUser(err.getMessage());}}));
        buttons.add(new Chip("载入录像",this::choose).highlight());
        down.add(buttons,BorderLayout.EAST);body.add(down,BorderLayout.SOUTH);
        getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        load(v.p.tape!=null&&v.p.tape.seat>=0);
        setSize(630,Math.min(650,v.getHeight()-15));setLocationRelativeTo(v);
        setVisible(true);
        if(resumed)v.p.running=true;
        v.battle.requestFocusInWindow();
    }
    void load(boolean saved){
        source.clear();
        try(var stream=Files.list(saved?Tape.TAKES:Tape.LIBRARY)){
            var paths=stream.filter(n->n.toString().toLowerCase(Locale.ROOT).endsWith(".replay"))
                .sorted(saved?Comparator.<Path>reverseOrder():Comparator.naturalOrder()).toList();
            for(Path file:paths){
                try{
                    int[] q=Tape.footer(file);String[] a=Tape.meta(file);
                    String label=a.length>1?a[0]:Tape.shortName(file);
                    String desc=a.length>1?a[1]:"本地录像";
                    if(saved){
                        String[] s=label.split("_",9);
                        if(s.length>=9){
                            String day=s[4],hm=s[5];
                            label=s[8]+"   ·   "+s[7];
                            desc=day.substring(0,4)+"/"+day.substring(4,6)+"/"+day.substring(6,8)+"   "+hm.substring(0,2)+":"+hm.substring(2,4)+":"+hm.substring(4);
                        }
                    }
                    source.add(new Clip(file,label,desc+"   /   "+amount(q[2])+" 条指令",Tape.clock((long)(q[0]*(v.training?1/60.0:.016)))));
                }catch(Exception ignored){}
            }
        }catch(Exception ex){v.notifyUser(ex.getMessage());}
        setTitle(saved?"赤潮 · 我的接管":"赤潮 · 精彩对局");filter.setText("");apply();
    }
    void apply(){
        model.clear();String match=filter.getText().strip().toLowerCase(Locale.ROOT);
        for(var q:source)if((q.label+" "+q.desc+" "+q.path.getFileName()).toLowerCase(Locale.ROOT).contains(match))model.addElement(q);
        if(!model.isEmpty())list.setSelectedIndex(0);
        footer.setText(model.isEmpty()?"暂无录像，先选择一场对局接管":"共 "+model.size()+" 场   ·   双击进入");
    }
    void choose(){
        Clip q=list.getSelectedValue();if(q==null)return;
        resumed=false;dispose();v.p.open(q.path);v.battle.requestFocusInWindow();
    }
}
