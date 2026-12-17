package io.github.rwx.watch;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.util.Locale;

class Style {
    static final Color BG=new Color(0x0c1119),BAR=new Color(0x121b25),PANEL=new Color(0x16212d),
        FILL=new Color(0x202e3d),LINE=new Color(0x2a3948),LIGHT=new Color(0xf0f4f8),DIM=new Color(0x9badbf),
        MINT=new Color(0x65e3ba),RED=new Color(0xff826e),AMBER=new Color(0xf1c779),ACCENT=new Color(0xff725c);
    static Font f(int size,boolean bold){return new Font("Microsoft YaHei UI",bold?Font.BOLD:Font.PLAIN,size);}
    static Font digit(int size,boolean bold){return new Font("Segoe UI",bold?Font.BOLD:Font.PLAIN,size);}
    static String amount(int v){return String.format(Locale.US,"%,d",v);}
    static String fit(Graphics2D g,String text,int width){
        FontMetrics m=g.getFontMetrics();if(m.stringWidth(text)<=width)return text;
        while(text.length()>1&&m.stringWidth(text+"…")>width)text=text.substring(0,text.length()-1);
        return text+"…";
    }
    static void right(Graphics2D g,String txt,int x,int y){g.drawString(txt,x-g.getFontMetrics().stringWidth(txt),y);}
    static void center(Graphics2D g,String txt,int x,int y){g.drawString(txt,x-g.getFontMetrics().stringWidth(txt)/2,y);}
    static Graphics2D graphics(Graphics original){
        var g=(Graphics2D)original.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        return g;
    }
    static BufferedImage logo(int size){
        var out=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        var g=graphics(out.getGraphics());g.scale(size/64d,size/64d);
        g.setColor(new Color(0x1b2937));g.fillRoundRect(0,0,64,64,18,18);
        g.setColor(ACCENT);
        g.fillPolygon(new int[]{8,23,38,25},new int[]{46,14,14,46},4);
        g.setColor(LIGHT);g.fillPolygon(new int[]{32,32,55},new int[]{24,50,37},3);g.dispose();return out;
    }
    static JPanel box(Color c,LayoutManager layout){JPanel p=new JPanel(layout);p.setBackground(c);return p;}
    static JLabel label(String s,Color c,int size,boolean bold){
        JLabel l=new JLabel(s);l.setForeground(c);l.setFont(f(size,bold));return l;
    }
    static JButton btn(String s,Runnable fn){return new Chip(s,fn);}
    static class Chip extends JButton {
        Color base=FILL;
        boolean solid;
        Chip(String s,Runnable fn){
            super(s);
            setOpaque(false);setBorder(new EmptyBorder(7,13,7,13));
            setForeground(LIGHT);setFont(f(13,true));setFocusable(false);
            setContentAreaFilled(false);setFocusPainted(false);setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addActionListener(e->fn.run());
        }
        Chip highlight(){solid=true;base=ACCENT;setForeground(BG);return this;}
        public void paintComponent(Graphics gg){
            var g=graphics(gg);var m=getModel();
            g.setColor(!isEnabled()?new Color(0x19222d):m.isPressed()?base.darker():m.isRollover()?base.brighter():base);
            g.fillRoundRect(0,0,getWidth(),getHeight(),12,12);
            g.setColor(isEnabled()?getForeground():new Color(0x788797));
            g.setFont(getFont());var fm=g.getFontMetrics();
            center(g,getText(),getWidth()/2,(getHeight()+fm.getAscent()-fm.getDescent())/2);g.dispose();
        }
    }
    static void install(){
        try{UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());}catch(Exception ignored){}
        for(String key:new String[]{"Label","Button","OptionPane","ComboBox","Panel","MenuItem","PopupMenu","List","TextField","CheckBox","ScrollPane","ScrollBar","TabbedPane","ToggleButton","RadioButton","ToolTip"}){
            UIManager.put(key+".font",f(14,false));UIManager.put(key+".background",PANEL);UIManager.put(key+".foreground",LIGHT);
        }
        UIManager.put("OptionPane.messageForeground",LIGHT);UIManager.put("TextField.caretForeground",LIGHT);
        UIManager.put("ComboBox.selectionBackground",new Color(0x38516a));UIManager.put("ComboBox.selectionForeground",LIGHT);
        UIManager.put("Button.select",FILL);UIManager.put("ScrollBar.thumb",LINE);UIManager.put("ScrollBar.width",10);
        UIManager.put("ToolTip.background",new Color(0x2b3f55));UIManager.put("ToolTip.foreground",LIGHT);
        UIManager.put("OptionPane.okButtonText","确定");UIManager.put("OptionPane.cancelButtonText","取消");
        UIManager.put("OptionPane.yesButtonText","是");UIManager.put("OptionPane.noButtonText","否");
        ToolTipManager.sharedInstance().setInitialDelay(350);
    }
    static void folders()throws Exception{
        for(var dir:new java.nio.file.Path[]{Tape.DATA,Tape.TAKES,Tape.EXPORT,Tape.CACHE,Tape.LIBRARY})java.nio.file.Files.createDirectories(dir);
    }
}
