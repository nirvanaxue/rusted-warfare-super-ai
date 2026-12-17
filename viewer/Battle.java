package io.github.rwx.watch;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static io.github.rwx.watch.Style.*;

final class Battle extends JComponent {
    final Viewer v;final Player p;
    final Rectangle radar=new Rectangle(),auto=new Rectangle(),overview=new Rectangle(),stats=new Rectangle();
    boolean mini=false,drag=false;int btn,x,y;
    Battle(Viewer v){
        this.v=v;p=v.p;setFocusable(true);setFocusTraversalKeysEnabled(false);
        addComponentListener(new ComponentAdapter(){public void componentResized(ComponentEvent e){p.resetViewSize(getWidth(),getHeight());}});
        MouseAdapter events=new MouseAdapter(){
            public void mousePressed(MouseEvent e){
                requestFocusInWindow();int a=e.getX(),b=e.getY();
                if(p.busy||p.transferring)return;
                if(p.live){
                    if(!p.running||p.saving)return;
                    btn=e.getButton()==3?2:e.getButton()==2?3:1;
                    p.pointer(nx(a),ny(b),true,btn);
                    return;
                }
                if(auto.contains(a,b)){p.post(()->{if(p.follow)p.follow=false;else p.followNow();});return;}
                if(overview.contains(a,b)){p.post(p::overview);return;}
                if(stats.contains(a,b)){v.showData();return;}
                if(radar.contains(a,b)){mini=true;mapAt(a,b);return;}
                if(e.getClickCount()>=2){p.post(()->p.zoom(a,b,-2));return;}
                x=a;y=b;drag=true;setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            }
            public void mouseReleased(MouseEvent e){
                if(p.live&&btn>0){
                    p.pointer(nx(e.getX()),ny(e.getY()),false,btn);
                }
                drag=mini=false;btn=0;setCursor(Cursor.getDefaultCursor());
            }
            public void mouseDragged(MouseEvent e){
                int a=e.getX(),b=e.getY();
                if(p.live){if(btn>0)p.motion(nx(a),ny(b));return;}
                if(mini){mapAt(a,b);return;}
                if(drag){int dx=x-a,dy=y-b;x=a;y=b;p.post(()->p.pan(dx,dy));}
            }
            public void mouseMoved(MouseEvent e){
                int a=e.getX(),b=e.getY();
                if(p.live){p.motion(nx(a),ny(b));return;}
                boolean point=radar.contains(a,b)||auto.contains(a,b)||overview.contains(a,b)||stats.contains(a,b);
                setCursor(Cursor.getPredefinedCursor(point?Cursor.HAND_CURSOR:Cursor.DEFAULT_CURSOR));
            }
            public void mouseWheelMoved(MouseWheelEvent e){
                int a=e.getX(),b=e.getY();double q=e.getPreciseWheelRotation();
                if(p.live){
                    if(p.running){
                        p.motion(nx(a),ny(b));
                        p.controls.offer(r->r.getSession().submitMouseWheel((int)Math.round(-120*q)));
                    }
                    return;
                }
                p.post(()->p.zoom(a,b,q));
            }
        };
        addMouseWheelListener(events);addMouseListener(events);addMouseMotionListener(events);
        addFocusListener(new FocusAdapter(){public void focusLost(FocusEvent e){
            if(p.live && btn>0){btn=0;p.clearLiveInput();}
        }});
    }
    private float nx(int pixel){return Math.clamp((float)pixel/Math.max(1,getWidth()),0f,.99999f);}
    private float ny(int pixel){return Math.clamp((float)pixel/Math.max(1,getHeight()),0f,.99999f);}
    void clearGesture(){
        btn=0;drag=false;mini=false;setCursor(Cursor.getDefaultCursor());
    }
    void mapAt(int x,int y){
        var s=p.stats;if(s==null)return;
        float px=(x-radar.x)*s.w/radar.width,py=(y-radar.y)*s.h/radar.height;
        p.post(()->p.focus(px,py));
    }
    private void pill(Graphics2D g,Rectangle r,String text,boolean hot,int x,int y){
        g.setFont(f(12,true));int w=g.getFontMetrics().stringWidth(text)+26;
        r.setBounds(x,y,w,31);g.setColor(hot?MINT:new Color(0xE1111c29,true));g.fillRoundRect(x,y,w,31,10,10);
        g.setColor(hot?BG:LIGHT);center(g,text,x+w/2,y+20);
    }
    protected void paintComponent(Graphics gg){
        Graphics2D g=graphics(gg);int w=getWidth(),h=getHeight();
        g.setColor(new Color(0x080d13));g.fillRect(0,0,w,h);
        BufferedImage image=p.acquireFrame();
        try{
            if(image!=null&&!p.busy)g.drawImage(image,0,0,w,h,null);
        }finally{p.releaseFrame();}
        Stats s=p.stats;Tape t=p.tape;
        if(!p.live&&s!=null&&t!=null&&!p.busy){
            pill(g,auto,p.follow?"跟随交战 · 开":"跟随交战",p.follow,15,14);
            pill(g,overview,"全图",false,auto.x+auto.width+6,14);
            pill(g,stats,v.side.isVisible()?"收起数据":"显示数据",false,overview.x+overview.width+6,14);
            int ww=Math.min(192,w/4),hh=(int)(ww*s.h/s.w);
            if(hh>h*.30){hh=(int)(h*.30);ww=(int)(hh*s.w/s.h);}
            int x=w-ww-15,y=h-hh-15;
            radar.setBounds(x,y,ww,hh);
            g.setColor(new Color(8,16,25,215));g.fillRoundRect(x-5,y-5,ww+10,hh+10,10,10);
            g.setClip(x,y,ww,hh);
            if(p.terrain!=null)g.drawImage(p.terrain,x,y,ww,hh,null);
            for(var u:s.dots){
                int a=x+(int)(u.x()/s.w*ww),b=y+(int)(u.y()/s.h*hh);
                int d=u.type()==3?6:u.type()==2?3:2;
                g.setColor(u.firing()?Color.WHITE:u.seat()==0?MINT:u.seat()==1?RED:new Color(s.forces.get(u.seat()).color));
                g.fillRect(a-d/2,b-d/2,d,d);
            }
            if(p.scale>0){
                g.setColor(new Color(250,252,255,205));g.setStroke(new BasicStroke(1f));
                g.drawRect(x+Math.round(p.left*ww/s.w),y+Math.round(p.top*hh/s.h),
                    Math.round(w*ww/s.w/p.scale),Math.round(h*hh/s.h/p.scale));
            }
            g.setClip(null);
            if(!p.running&&p.target<0&&!p.playingDrag){
                g.setFont(f(12,false));String hint=p.tick>=t.ticks?"回放已结束   空格重播":"拖动画面平移   ·   滚轮缩放   ·   空格播放";
                int span=g.getFontMetrics().stringWidth(hint)+20;
                if(span<radar.x-24){g.setColor(new Color(9,17,27,204));g.fillRoundRect(15,h-42,span,28,8,8);
                    g.setColor(LIGHT);g.drawString(hint,25,h-23);}
            }
        }
        if(p.live&&!p.running&&!p.saving)shade(g,"对局已暂停","点击顶部「继续」或按 Pause 键");
        if(p.busy||p.transferring||p.saving||p.picture==null){
            shade(g,p.status.isEmpty()?"赤潮 · 回放":p.status,p.problem.isEmpty()?"":p.problem);
        }else if(!p.live&&t!=null&&(p.target>=0||p.playingDrag)){
            int q=v.preview();if(q<0)q=p.tick;
            String target=t.clockAt(q,v.training);
            String hint=p.playingDrag?"松开鼠标跳到这里":"已推演至 "+t.clockAt(p.tick,v.training)+"    Esc 停在当前时刻";
            shade(g,(p.playingDrag?"预览   ":"定位到   ")+target,hint);
        }
        if(v.toast!=null&&System.nanoTime()<v.toastUntil){
            g.setFont(f(14,true));String msg=fit(g,v.toast,w-68);
            int len=g.getFontMetrics().stringWidth(msg)+34;
            g.setColor(new Color(11,24,38,236));g.fillRoundRect((w-len)/2,h-91,len,39,12,12);g.setColor(LIGHT);
            center(g,msg,w/2,h-66);
        }
        g.dispose();
    }
    void shade(Graphics2D g,String title,String text){
        int w=getWidth(),h=getHeight();
        g.setColor(new Color(8,15,25,150));g.fillRect(0,0,w,h);
        g.setFont(f(23,true));g.setColor(LIGHT);center(g,title,w/2,h/2-4);
        g.setFont(f(14,false));g.setColor(MINT);center(g,text,w/2,h/2+26);
    }
}

final class Seek extends JComponent {
    final Viewer v;final Player p;
    int drag=-1,hover=-1;
    Seek(Viewer v){
        this.v=v;p=v.p;setPreferredSize(new Dimension(20,49));setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        var mouse=new MouseAdapter(){
            public void mousePressed(MouseEvent e){
                if(!ok())return;
                drag=at(e.getX());p.playingDrag=true;repaint();
            }
            public void mouseDragged(MouseEvent e){if(drag>=0&&ok()){drag=at(e.getX());repaint();}}
            public void mouseReleased(MouseEvent e){if(drag>=0&&ok())p.jump(at(e.getX()));drag=-1;p.playingDrag=false;v.battle.requestFocusInWindow();repaint();}
            public void mouseMoved(MouseEvent e){if(ok()){hover=at(e.getX());repaint();}}
            public void mouseExited(MouseEvent e){hover=-1;repaint();}
        };
        addMouseListener(mouse);addMouseMotionListener(mouse);
    }
    boolean ok(){return p.tape!=null&&!p.busy&&!p.live&&!p.transferring;}
    int at(int x){
        return Math.clamp((int)Math.round((x-20)*1.0/(getWidth()-40)*p.tape.ticks),0,p.tape.ticks);
    }
    public void paintComponent(Graphics gg){
        var g=graphics(gg);int w=getWidth(),r=w-20,n=w-40;
        g.setColor(LINE);g.drawLine(0,0,w,0);
        Tape t=p.tape;
        if(p.live){g.dispose();return;}
        if(t==null){g.dispose();return;}
        int value=v.preview();if(value<0)value=p.tick;
        int x=20+Math.round((float)value/t.ticks*n);
        g.setColor(new Color(0x374655));g.fillRoundRect(20,17,n,6,6,6);
        g.setColor(ACCENT);g.fillRoundRect(20,17,Math.max(0,x-20),6,6,6);
        g.setFont(digit(11,false));g.setColor(DIM);
        int div=w<1120?6:8;
        for(int i=0;i<=div;i++){
            int h=20+n*i/div;g.drawLine(h,26,h,28);
            String l=t.clockAt((int)((long)t.ticks*i/div),v.training);
            if(i==0)g.drawString(l,h,42);else if(i==div)right(g,l,r,42);else center(g,l,h,42);
        }
        String extra="";int cursor=drag>=0?drag:hover;
        for(var e:t.markers.entrySet()){
            int j=20+Math.round((float)e.getKey()/t.ticks*n);
            g.setColor(AMBER);g.fillPolygon(new int[]{j-4,j+4,j},new int[]{7,7,14},3);
            if(cursor>=0&&Math.abs(cursor-e.getKey())*1.0/t.ticks*n<9)extra="  "+e.getValue();
        }
        g.setColor(LIGHT);g.fillOval(x-7,13,14,14);
        g.setColor(ACCENT);g.fillOval(x-4,16,8,8);
        if(cursor>=0){
            int u=20+Math.round((float)cursor/t.ticks*n);
            g.setFont(f(12,true));String text=t.clockAt(cursor,v.training)+extra;
            int a=g.getFontMetrics().stringWidth(text)+18;u=Math.clamp(u,12+a/2,w-12-a/2);
            g.setColor(new Color(0x455465));g.fillRoundRect(u-a/2,24,a,24,8,8);g.setColor(LIGHT);center(g,text,u,41);
        }
        g.dispose();
    }
}
