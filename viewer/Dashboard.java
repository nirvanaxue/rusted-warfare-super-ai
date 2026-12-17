package io.github.rwx.watch;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import static io.github.rwx.watch.Style.*;
import static io.github.rwx.watch.Stats.*;

final class Dashboard extends JComponent {
    final Viewer v;
    final Player p;
    private int rowY,step,graphY,graphH,metric=VALUE,tab=0,hover=-1,scroll;
    private final int[] overview={ARMY,VALUE,CONTACT,STRIKE,COVER,LAND,AIR,SEA,CASH,INCOME,MINES,FABS,BASE,WORKER,AA};
    private final int[] more={CASH,INCOME,MINES,FABS,TIER,WORKER,TOOLS,BASE,DEFENCE,AA,HQ,HEALTH,READY};
    private final ArrayList<String> kinds=new ArrayList<>();
    private int shown;
    private int chartTick(int x){return Math.clamp((int)Math.round((x-16)*1.0/(getWidth()-32)*p.tape.ticks),0,p.tape.ticks);}
    private int[] sideIds(){
        if(p.stats==null||p.live)return new int[]{p.playerId,-1};
        return new int[]{v.first,v.second};
    }
    private void choose(int screen){
        if(p.live||p.stats==null)return;
        if(p.stats.forces.size()>2){
            var list=new JPopupMenu();
            for(var f:p.stats.forces.values()){
                JMenuItem menu=new JMenuItem((f.id+1)+" 号位 · "+f.caption);
                menu.addActionListener(e->{if(screen==0){if(f.id==v.second)v.second=v.first;v.first=f.id;}
                    else{if(f.id==v.first)v.first=v.second;v.second=f.id;} repaint();});
                list.add(menu);
            }
            list.show(this,screen==0?15:getWidth()/2,58);
        }else{
            int id=screen==0?v.first:v.second;p.post(()->{p.follow=false;p.center(id);});
        }
    }
    Dashboard(Viewer v){
        this.v=v;p=v.p;setBackground(BAR);setOpaque(true);setToolTipText("");
        addMouseWheelListener(e->{if(tab==1){scroll=Math.clamp(scroll+e.getWheelRotation(),0,Math.max(0,kinds.size()-shown));repaint();}});
        MouseAdapter listen=new MouseAdapter(){
            public void mousePressed(MouseEvent e){
                int y=e.getY(),x=e.getX();
                if(y<50){choose(x<getWidth()/2?0:1);return;}
                if(y<88){tab=Math.clamp(3*x/getWidth(),0,2);scroll=0;repaint();return;}
                if(inGraph(y)&&!p.live&&p.line!=null){
                    p.jump(chartTick(x));return;
                }
                if(y>=rowY && step>0 && y<rowY+step*shown){
                    int k=(y-rowY)/step;
                    if(tab==1){
                        if(k+scroll>=kinds.size())return;
                        String unit=kinds.get(k+scroll);int[] ids=sideIds();
                        p.post(()->{
                            if(p.stats==null)return;
                            for(int j=0;j<2;j++){
                                int index=(j+(x>getWidth()*.705?1:0))%2;
                                var team=p.stats.forces.get(ids[index]);
                                if(team==null)continue;
                                var position=team.locate.get(unit);
                                if(position!=null){p.focus(position.x(),position.y());return;}
                            }
                        });
                    }else{metric=(tab==0?overview:more)[k];repaint();}
                }
            }
            public void mouseMoved(MouseEvent e){
                hover=inGraph(e.getY())&&p.tape!=null&&!p.live?e.getX():-1;
                repaint();
            }
            public void mouseExited(MouseEvent e){hover=-1;repaint();}
        };
        addMouseListener(listen);addMouseMotionListener(listen);
    }
    boolean inGraph(int y){return y>=graphY && y<=graphY+graphH;}
    public String getToolTipText(MouseEvent e){
        if(e.getY()<50)return "点选阵营定位基地。多队录像可更换比较对象。";
        if(e.getY()<rowY||step<1)return null;
        if(inGraph(e.getY()))return "单击曲线，跳转到该时刻";
        int k=(e.getY()-rowY)/step;
        if(k>=shown)return null;
        if(tab==1)return "点选数量定位该方部队，滚轮查看更多兵种";
        int i=(tab==0?overview:more)[k];
        return switch(i){
            case CONTACT -> "已有目标、能攻击且在射程内的机动作战部队造价。不能保证命中。";
            case INCOME -> "游戏显示的收入值，包含房间和个人倍率";
            case ARMY -> "已完工的机动作战单位，不计建造者、运输工具和建筑";
            case STRIKE -> "具备对地或水面攻击能力的作战单位造价";
            case COVER -> "可对空但不能对地的机动作战单位造价";
            case HEALTH -> "按当前生命和护盾剩余比例折算的机动部队造价";
            case READY -> "至少还剩一发能量的导弹飞艇";
            case DEFENCE -> "已建成的防御和支援建筑，不计总部";
            default -> "点击切换下方曲线";
        };
    }
    private Color color(int id,Color fallback){
        var st=p.stats;var team=st==null?null:st.forces.get(id);
        if(team==null)return fallback;
        int c=team.color&0xffffff;
        if(c==0xff00||id==0&&c==0x00ff00)return MINT;
        if(c==0xff0000)return RED;
        return switch(id){case 0->MINT;case 1->RED;case 2->new Color(0x88adff);case 3->AMBER;default->fallback;};
    }
    private String value(int n,int idx){return (idx==INCOME?"+":"")+amount(n);}
    protected void paintComponent(Graphics original){
        var g=graphics(original);
        int w=getWidth(),h=getHeight();
        g.setColor(BAR);g.fillRect(0,0,w,h);g.setColor(LINE);g.drawLine(0,0,0,h);
        Stats st=p.stats;Timeline series=p.live?null:p.line;var tape=p.tape;
        if(st==null||tape==null){g.dispose();return;}
        int[] ids=sideIds();var a=st.forces.get(ids[0]);var b=st.forces.get(ids[1]);
        if(a==null){g.dispose();return;}
        Color ca=color(a.id,MINT),cb=color(ids[1],RED);
        if(p.live){
            g.setFont(f(14,true));g.setColor(ca);g.drawString("我方数据   ·   "+(a.id+1)+" 号位",17,31);
        }else{
            for(int j=0;j<2;j++){
                var t=j==0?a:b;
                int start=j*w/2+14;
                g.setColor(j==0?ca:cb);g.fillRoundRect(start,19,8,14,5,5);
                g.setFont(f(13,true));g.drawString(t==null?"—":fit(g,"P"+(t.id+1)+"  "+t.caption,w/2-41),start+15,31);
            }
        }
        String[] tabs={"总览","兵种","经济"};
        g.setColor(BG);g.fillRoundRect(13,50,w-26,34,12,12);
        for(int k=0;k<3;k++){
            int x=13+(w-26)*k/3,ww=(w-26)/3;
            if(k==tab){g.setColor(new Color(0x344658));g.fillRoundRect(x+2,52,ww-3,30,10,10);}
            g.setColor(k==tab?LIGHT:DIM);g.setFont(f(13,k==tab));center(g,tabs[k],x+ww/2,73);
        }
        rowY=96;
        int chartArea=p.live?80:Math.clamp((int)(h*.28),132,204);
        int room=Math.max(236,h-rowY-chartArea-8), rows=tab==1?15:tab==0?overview.length:more.length;
        step=Math.max(16,Math.min(32,room/rows));
        int leftX=(int)(w*.675),rightX=w-17;
        if(p.live)leftX=rightX;
        kinds.clear();
        if(tab==1){
            kinds.addAll(a.mix.keySet());
            if(b!=null)for(String id:b.mix.keySet())if(!a.mix.containsKey(id))kinds.add(id);
            kinds.sort(Comparator.comparingInt((String id)->-a.cost.getOrDefault(id,0)-(b==null?0:b.cost.getOrDefault(id,0))).thenComparing(s->s));
            scroll=Math.clamp(scroll,0,Math.max(0,kinds.size()-rows));
            if(kinds.isEmpty()){g.setColor(DIM);g.setFont(f(13,false));center(g,"暂无作战单位",w/2,rowY+58);}
            shown=Math.min(rows,kinds.size()-scroll);
        }else shown=rows;
        int sample=v.preview();
        for(int k=0;k<shown;k++){
            int y=rowY+k*step;int index=tab==1?-1:(tab==0?overview:more)[k];
            String name=tab==1?kinds.get(k+scroll):NAMES[index];
            if(index==metric&&!p.live){g.setColor(new Color(0x223440));g.fillRoundRect(9,y,w-18,step,7,7);}
            else if((k+1)%4==0){g.setColor(LINE);g.drawLine(15,y+step-1,w-16,y+step-1);}
            int base=y+step/2+5;
            g.setFont(f(step<21?11:13,false));g.setColor(index==metric?LIGHT:DIM);
            g.drawString(fit(g,name,tab==1?w/2-8:w/2-21),17,base);
            for(int col=0;col<2;col++){
                Force team=col==0?a:b;if(team==null)continue;
                int n=tab==1?team.mix.getOrDefault(name,0):team.n[index];
                if(tab!=1 && sample>=0 && series!=null && series.side(team.id)>=0)
                    n=series.numbers[Math.min(sample/Timeline.STEP,series.numbers.length-1)][series.side(team.id)][index];
                String show=tab==1&&n==0?"—":value(n,index);
                g.setFont(digit(show.length()>9||step<21?12:14,true));
                g.setColor(col==0?ca:cb);right(g,show,col==0?leftX:rightX,base);
            }
        }
        if(tab==1 && kinds.size()>shown){
            g.setColor(DIM);g.fillRoundRect(w-7,rowY+step*shown*scroll/kinds.size(),3,Math.max(15,step*shown*shown/kinds.size()),3,3);
        }
        int chartTitle=h-chartArea+6;
        g.setColor(LINE);g.drawLine(15,chartTitle-6,w-15,chartTitle-6);
        g.setFont(f(13,true));g.setColor(LIGHT);
        if(p.live){
            g.drawString("接管录制中  ·  "+Lesson.count()+" 条指令",17,chartTitle+20);
            g.setFont(f(12,false));g.setColor(DIM);g.drawString("实战期间只显示己方信息",17,chartTitle+45);
            g.dispose();return;
        }
        g.drawString(NAMES[metric],17,chartTitle+15);
        g.setFont(f(11,false));g.setColor(DIM);
        right(g,tab==1?"按总造价排序  ·  点数值定位":"点击指标切换曲线",rightX,chartTitle+15);
        graphY=chartTitle+39;graphH=Math.max(46,h-graphY-26);
        if(series==null){center(g,p.indexing.isEmpty()?"正在生成曲线":p.indexing,w/2,graphY+30);g.dispose();return;}
        int high=1;
        int[] columns={series.side(ids[0]),series.side(ids[1])};
        for(var sampleRow:series.numbers)for(int id:columns)if(id>=0)high=Math.max(high,sampleRow[id][metric]);
        g.setColor(DIM);g.setFont(digit(11,false));g.drawString(amount(high),16,graphY-4);
        int end=graphY+graphH;
        for(int j=0;j<3;j++){g.setColor(LINE);int y=graphY+j*graphH/2;g.drawLine(16,y,w-16,y);}
        for(int j=0;j<2;j++){
            if(columns[j]<0)continue;
            g.setStroke(new BasicStroke(1.6f));g.setColor(j==0?ca:cb);
            var path=new java.awt.geom.Path2D.Float();
            for(int k=0;k<series.numbers.length;k++){
                float x=16+(float)k*Timeline.STEP/tape.ticks*(w-32);
                float y=end-(float)series.numbers[k][columns[j]][metric]/high*graphH;
                if(k==0)path.moveTo(x,y);else path.lineTo(x,y);
            }
            g.draw(path);
        }
        int mark=Math.clamp(hover>=0?chartTick(hover):sample>=0?sample:p.tick,0,tape.ticks);
        int xx=16+Math.round((float)mark/tape.ticks*(w-32));
        g.setStroke(new BasicStroke(1));g.setColor(LIGHT);g.drawLine(xx,graphY,xx,end);
        if(hover>=0){
            int col=mark/Timeline.STEP;g.setFont(digit(12,true));
            String label=tape.clockAt(mark,v.training);
            for(int j:columns)if(j>=0)label+="    "+value(series.numbers[col][j][metric],metric);
            g.setColor(BG);g.fillRect(90,graphY-21,w-103,19);g.setColor(LIGHT);right(g,label,rightX,graphY-6);
        }
        g.setColor(DIM);g.setFont(digit(11,false));g.drawString("00:00",16,h-8);right(g,tape.clockAt(tape.ticks,v.training),rightX,h-8);
        g.dispose();
    }
}
