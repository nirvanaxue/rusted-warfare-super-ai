package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import java.io.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

public final class WaveCoordinator {
    // One fresh native JVM per match. No registry of opponents or nonparticipating allies.
    private static final Map<Integer,Radio> channels=new TreeMap<>();
    private static final Map<Integer,WaveCoordinator> owners=new HashMap<>();
    static final class Net {
        final float[] threshold=new float[4],bias=new float[64],offset=new float[12];
        final float[][] first=new float[64][132],second=new float[12][64];
        Net(){
            try(var f=new DataInputStream(new BufferedInputStream(MobilePolicy.open("intent")))){
                if(f.readInt()!=181201)throw new IOException("model");
                read(f,threshold);for(var r:first)read(f,r);read(f,bias);
                for(var r:second)read(f,r);read(f,offset);
                if(f.read()!=-1)throw new IOException("extra bytes");
            }catch(IOException err){throw new IllegalStateException(err);}
        }
        static void read(DataInputStream f,float[] a)throws IOException{
            for(int i=0;i<a.length;i++)if(!Float.isFinite(a[i]=f.readFloat()))throw new IOException("invalid");
        }
        float[] score(float[] x){
            var y=offset.clone();
            for(int i=0;i<64;i++){
                float a=bias[i];for(int j=0;j<132;j++)a+=first[i][j]*x[j];
                if(a>0)for(int k=0;k<12;k++)y[k]+=a*second[k][i];
            }
            for(int start:new int[]{0,4,6,8,10}){
                int end=start==0?4:start+2;double sum=0;
                for(int k=start;k<end;k++)sum+=Math.exp(y[k]);
                for(int k=start;k<end;k++)y[k]=(float)(Math.exp(y[k])/sum);
            }
            return y;
        }
    }
    static void reset() {
        channels.clear();
        owners.clear();
    }

    private int reportAt;
    private record Report(int tick,int team,int strength,int close,boolean alert,PointF home,PointF target,
                          int sight,float urgency,float together,int period,float[] counts){}
    private record Offer(int tick,Map<Long,Integer> available){}
    private static final class Radio {
        final Map<Integer,Offer> offers=new TreeMap<>();
        long grid(PointF pt){return 100000L*Math.round(pt.x/64f)+Math.round(pt.y/64f);}
        int strengthAt(int seat,PointF pt,int tick){
            Offer last=offers.get(seat);
            return last==null || tick-last.tick>300?0:last.available.getOrDefault(grid(pt),0);
        }
        boolean checkPaths;
        int announced;
        final TreeMap<Integer,Report> peers=new TreeMap<>();
        final Map<Integer,Map<Integer,float[]>> history=new HashMap<>();
        int leader=-1,check,until,launch,rest,help=-1,helper=-1;
        boolean fighters;
        final Map<Integer,Integer> ack=new TreeMap<>();
        boolean approved,coordinated;
        int retry;
        void confirm(int now){
            if(approved || objective==null || help>=0 || now<launch)return;
            int total=0,participants=0;
            for(var e:ack.entrySet()){
                Report r=peers.get(e.getKey());
                if(r!=null && !r.alert && now-r.tick<300 && e.getValue()>=3){
                    total+=e.getValue();participants++;
                }
            }
            approved=participants>=2 && total>=10;
            if(coordinated && !approved && retry==0 && participants>0 && total>=5 && now<launch+160){
                retry++;launch=now+270;until=launch+210;rest=until+2100;return;
            }
            if(!approved){objective=null;rest=now+470;until=0;}
        }
        PointF objective;
        void decide(int now,int team){
            if(now<check)return;check=now+150;
            peers.values().removeIf(r->now-r.tick>300);
            if(peers.isEmpty())return;
            if(leader!=peers.firstKey()){
                leader=peers.firstKey();
            }
            if(peers.size()<2){objective=null;return;}
            coordinated=owners.get(leader).z.job.formation;
            checkPaths=owners.get(leader).z.job.preflight;
            Report threat=null,choice=null;double high=-1e9;
            int ready=0,total=0;float intent=0;
            for(var r:peers.values()){
                if(r.team!=team)throw new IllegalStateException("team leak");
                if(r.alert && (threat==null || r.strength<threat.strength))threat=r;
                int available=coordinated?Math.max(0,r.close-1):r.close;
                if(available>=(coordinated?3:4))ready++;
                total+=available;intent+=r.together;
                if(r.target==null || now-r.sight>1600)continue;
                double value=r.urgency-.3*(now-r.sight);
                for(var p:peers.values())value-=distance(p.home,r.target)*.17/peers.size();
                if(coordinated){
                    int support=0;
                    for(var p:peers.values())if(p.close>=4 && !p.alert && distance(p.home,r.target)<2450)support++;
                    value+=Math.min(3,support)*160;
                }
                if(checkPaths){
                    int count=0,people=0;
                    for(var entry:peers.entrySet())if(!entry.getValue().alert){
                        int units=strengthAt(entry.getKey(),r.target,now);
                        if(units>=3){count+=units;people++;}
                    }
                    if(count<10 || people<2)continue;
                    value+=Math.min(count,25)*17+people*145;
                }
                if(value>high){choice=r;high=value;}
            }
            if(threat!=null){
                int seat=threat.team;
                boolean enhanced=owners.get(leader).z.job.enabled;
                if(enhanced){
                    for(var entry:peers.entrySet())if(entry.getValue()==threat)seat=entry.getKey();
                    var attacked=owners.get(seat);
                    fighters=attacked.airDanger;
                    double cost=Double.POSITIVE_INFINITY;
                    helper=-1;
                    for(var entry:peers.entrySet()){
                        var friend=owners.get(entry.getKey());
                        var state=entry.getValue();
                        if(entry.getKey()==seat || state.alert || friend.z.job.under)continue;
                        double gap=distance(state.home,threat.home);
                        int available=fighters?friend.z.job.cover:state.strength;
                        if(available<2)continue;
                        double score=gap-(friend.z.job.primary==2?330:0)-Math.min(10,available)*36;
                        if(score<cost){cost=score;helper=entry.getKey();}
                    }
                }
                objective=enhanced && owners.get(seat).contact!=null?owners.get(seat).contact:threat.home;
                help=seat;launch=now;until=now+660;return;
            }
            if(now<until || now<rest || now<6000)return;
            help=-1;objective=null;
            if(choice==null || total<10 || ready<2)return;
            approved=false;retry=0;ack.clear();
            objective=choice.target;
            announced=now;
            launch=now+(checkPaths?395:coordinated?(intent>=1?670:995):(intent>=1?450:825));until=launch+(coordinated?215:150);rest=until+2600;
        }
    }
    final Town z;final int id,mode; final Net net;
    private Radio radio;
    int period=0,now,dispatch,observed=-9999,preference=-1,holdUntil,recover,nextLog;
    int lastCall=-1,releaseAt;
    final Set<Long> assigned=new HashSet<>();
    boolean lastAid;
    int lockUntil,nextPurchase;
    int packetTick=-1;
    final Map<String,Set<Long>> packets=new HashMap<>();
    boolean reinforce(AiContext c){
        if(mode==0 || now<7200 || now<nextPurchase || preference<0 || !switching ||
                z.p.baseThreat() || z.workers<2 || z.bank<2600 || z.response.localAir>=3)return false;
        nextPurchase=now+450;
        UnitType type=null;
        for(var u:z.sites){
            if(!CrimsonEconomy.idle(u))continue;
            if(preference==0 && u.r()==z.land && u.getUpgradeLevel()>=2 && !z.p.islands)type=z.heavy;
            else if(preference==1 && u.r()==AiUnits.mechFactoryT2() && !z.p.islands)
                type=z.channel.aerial() && z.airCover<2?AiUnits.mechMissile():AiUnits.mechMinigun();
            else if(preference==2 && u.r()==z.hangar && u.getUpgradeLevel()>=2)
                type=z.channel.aerial()?z.fighter:z.strike;
            else if(preference==3 && u.r()==AiUnits.seaFactory() && (z.channel.navy() || z.p.islands))
                type=u.getUpgradeLevel()>1 && z.bank>8500?AiUnits.heavyBattleship():AiUnits.battleShip();
            else continue;
            if(type!=null && z.bank>=type.c()+1200 && c.orders().tryProduceUnit(type,u)){
                nextPurchase=now+1450;
                return true;
            }
        }
        return false;
    }
    PointF goal,contact;boolean airDanger;float priority;
    float[] raw=new float[14],seq=new float[132],pred=new float[12],published=new float[6];
    boolean switching,prepare,attack,join;
    WaveCoordinator(Town t){
        z=t;id=t.p.fieldTeam;mode=MobileBoard.enabled(id)?2:0;
        net=mode==0?null:new Net();
        if(mode>0)owners.put(id,this);
    }
    public static void order(AiContext c,OrderableUnit[] units,boolean attack,String dest){
        int size=units.length;
        WaveCoordinator s=owners.get(c.team().teamId);if(s==null)return;
        if(s.packetTick!=c.tick()){s.packets.clear();s.packetTick=c.tick();}
        var packet=s.packets.computeIfAbsent((attack?"A":"M")+dest,k->new HashSet<>());
        if(packet.isEmpty() && attack)s.raw[11]++;
        for(var u:units)if(u.team==c.team())packet.add(u.objectId);
        size=packet.size();
        if(attack)s.raw[12]=Math.max(s.raw[12],size);
        else if(size>=6)s.raw[13]=Math.max(s.raw[13],size);
    }
    void record(UnitType r,String event){
        if(mode==0 || r==null)return;
        String k=r.v().toLowerCase(Locale.ROOT);
        if(event.equals("build")){
            if(r==z.land)raw[4]++;else if(r==z.mech)raw[5]++;else if(r==z.hangar)raw[6]++;
            else if(r==AiUnits.seaFactory())raw[7]++;else if(z.generator(r)||k.startsWith("extractor"))raw[8]++;
            else if(k.contains("turret")||k.contains("defence"))raw[9]++;
        }else if(event.equals("upgrade") && k.startsWith("extractor"))raw[8]++;
        else if(event.equals("train")){
            if(k.contains("builder") || k.contains("engineer"))raw[10]++;
            else if(k.startsWith("mech"))raw[1]++;
            else if(k.contains("tank") || k.contains("artillery") || k.equals("scout") || k.equals("hovercraft"))raw[0]++;
            else if(k.endsWith("ship") && !k.contains("gunship") && !k.contains("airship") && !k.equals("dropship") || k.contains("submarine") || k.endsWith("sub") || k.endsWith("boat"))raw[3]++;
            else raw[2]++;
        }
    }
    void step(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        if(mode==0)return;
        now=c.tick();int team=c.team().teamColorId;
        if(mode==2)radio=channels.computeIfAbsent(team,k->new Radio());
        if(now/900>period){
            System.arraycopy(seq,22,seq,0,110);
            Arrays.fill(seq,110,132,0);
            int[] scales={6,6,6,6,2,2,2,2,5,4,4,6,16,16};
            for(int k=0;k<14;k++)seq[110+k]=Math.min(2,raw[k]/scales[k]);
            seq[124]=com.corrodinggames.rts.gameFramework.GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier/3f;
            seq[125]=Math.min(3,(period+1)/40f);
            published=new float[]{raw[0],raw[1],raw[2],raw[3],raw[11],raw[12]};
            if(radio!=null){
                radio.history.keySet().removeIf(k->k<period-2);
                radio.history.computeIfAbsent(period,k->new TreeMap<>()).put(id,published);
                int peers=0;
                for(var e:radio.history.getOrDefault(period-1,Collections.emptyMap()).entrySet()){
                    if(e.getKey()==id)continue;
                    peers++;
                    for(int k=0;k<6;k++)seq[126+k]+=e.getValue()[k];
                }
                for(int k=0;k<6;k++)seq[126+k]=Math.min(2,seq[126+k]/Math.max(1,peers)/(k==5?16:6));
            }
            Arrays.fill(raw,0);period=now/900;pred=net.score(seq);
            preference=0;for(int k=1;k<4;k++)if(pred[k]>pred[preference])preference=k;
            switching=pred[5]>=net.threshold[0];prepare=pred[7]>=net.threshold[1];attack=pred[9]>=net.threshold[2];join=pred[11]>=net.threshold[3];
        }
        if(now<reportAt)return;
        reportAt=now+150;
        int strength=0,close=0;
        for(var u:own)if(eligible(u)){
            strength++;if(distance(z.home,point(u))<1450)close++;
        }
        float best=-1000;PointF target=null;boolean alert=false;
        airDanger=false;contact=null;
        for(var v:seen){
            float d=distance(point(v),z.home);
            if(d<550 && hitsGround(v) && ready(v)){
                alert=true;
                if(contact==null || airborne(v)){airDanger=airborne(v);contact=point(v);}
            }
            if(!v.r().isBuildingUnit() || d<500)continue;
            float score=(z.factory(v.r())?900:Dispatch.isMine(v)?800:v.r()==AiUnits.commandCenter()?520:320)-d*.08f;
            if(score>best){best=score;target=point(v);}
        }
        if(target!=null){goal=target;observed=now;priority=best;}
        else if(goal!=null && z.p.route.visible(c,goal))goal=null;
        if(radio!=null){
            radio.peers.put(id,new Report(now,team,strength,close,alert,z.home,goal,observed,priority,join?1:0,period-1,published));
            radio.decide(now,team);
        }
        if(!alert && now>5400 && now>=recover && (prepare || attack || strength>=9 && close>=6 || z.channel.wall && close>=5) && close>=4 && close<16){
            holdUntil=now+600+Math.round(1150*pred[7]);recover=now+3200;
        }
        if(alert)holdUntil=0;
    }
    int lastBid=-5000;
    void offer(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!z.job.preflight || radio==null || now-lastBid<145 || radio.peers.size()<2)return;
        lastBid=now;
        if(now+200<releaseAt || now<lockUntil || now<radio.rest || now<radio.until)return;
        Map<Long,Integer> counts=new HashMap<>();
        int sent=0;
        for(var p:radio.peers.values()){
            if(p.target==null || now-p.sight>1600 || now-p.tick>300)continue;
            long at=radio.grid(p.target);if(counts.containsKey(at))continue;
            int n=0;
            for(var u:army){
                if(!eligible(u) || distance(point(u),z.home)>1600 ||
                     u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))continue;
                if(airborne(u) && z.channel.unsafe(point(u),p.target,true,25))continue;
                if(!LandNavigation.reachesNear(c,u,p.target,130))continue;
                n++;if(n>=18)break;
            }
            counts.put(at,Math.max(0,n-1));if(n>=4)sent++;
        }
        radio.offers.put(id,new Offer(now,counts));
    }
    PointF stage(PointF target){
        if(!z.job.formation || target==null)return new PointF(z.home.x+z.fx*280,z.home.y+z.fy*280);
        float d=Math.max(1,distance(z.home,target));
        float distance=Math.min(800,Math.min(d*.41f,Math.max(90,d-650)));
        return new PointF(z.home.x+(target.x-z.home.x)*distance/d,z.home.y+(target.y-z.home.y)*distance/d);
    }
    boolean eligible(OrderableUnit u){
        return ready(u) && !worker(u) && !u.r().isBuildingUnit() && u.canExecuteMovementCommands() && hitsGround(u)
                && u.currentHealth>.55f*u.maxHealth && u.getMovementType()!=UnitMovementType.WATER;
    }
    UnitType factory(UnitType base,int plants,int vehicles){
        if(mode==0 || plants==0 || vehicles==0 || now<7000 || preference<0 || !switching && pred[preference]<.55f)return base;
        UnitType pick=preference==0?z.land:preference==1?z.mech:base;
        return pick;
    }
    List<OrderableUnit> direct(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(mode==0 || now<3000 || z.p.baseThreat() || z.response.localGround>=3 || z.response.localAir>=2)return army;
        offer(c,army,seen);
        if(radio!=null)radio.confirm(now);
        if(now<lockUntil && !assigned.isEmpty() && !(radio!=null && radio.help>=0 && now<radio.until && (!z.job.enabled || radio.helper==id && now>=releaseAt && !lastAid)))return army.stream().filter(u->!assigned.contains(u.objectId) ||
                u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget)).toList();
        boolean call=radio!=null && radio.objective!=null && radio.until>now;
        boolean assist=call && radio.help>=0;
        if(call && !assist && now<radio.launch){
            radio.ack.remove(id);
            if(z.job.preflight && radio.strengthAt(id,radio.objective,radio.announced)<3)return army;
        }
        if(call && !assist && now>=radio.launch && (!radio.approved || !radio.ack.containsKey(id)))return army;
        if(assist && (radio.help==id || z.job.enabled && radio.helper!=id))return army;
        PointF target=call?radio.objective:goal;
        if(!call && (target==null || now-observed>1800) && releaseAt<=now)target=null;
        boolean hold=call?now<radio.launch:holdUntil>now;
        var group=new ArrayList<OrderableUnit>();
        int keep=2;
        boolean intercept=assist && z.job.enabled && radio.fighters;
        for(var u:army)if((intercept?ready(u)&&hitsAir(u)&&u.currentHealth>u.maxHealth*.45f:eligible(u)) && distance(point(u),z.home)<(call?1600:1250) &&
                !(u.attackTarget!=null && seen.contains(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))){
            if(keep-->(call?1:0))continue;
            if(airborne(u) && !hold && target!=null && z.channel.unsafe(point(u),target,true,25))continue;
            group.add(u);
        }
        int minimum=assist && z.job.enabled?2:3;
        if(group.size()<minimum)return army;
        if(!call && group.size()>=16){hold=false;holdUntil=0;}
        int goalSize=Math.max(9,16-Math.round(8*pred[9]));
        if(!hold && !call && (!(attack || prepare || group.size()>=goalSize) || target==null || group.size()<9))return army;
        if(!hold && target==null)return army;
        if(!hold && now<releaseAt && !assist)return army;
        PointF dest=hold?stage(call?target:null):target;
        if(hold && call && z.job.formation && z.channel.unsafe(dest,dest,false,85))dest=stage(null);
        List<OrderableUnit> selected=new ArrayList<>();
        for(var u:group){
            if(call && !assist && z.job.formation){
                if(!LandNavigation.reachesNear(c,u,target,130))continue;
                if(airborne(u) && z.channel.unsafe(point(u),target,true,25))continue;
            }
            if(assist && selected.size()>=Math.min(8,group.size()/2+1))break;
            if(!(z.job.preflight && call && hold) && !c.canReach(u,dest.x,dest.y) && (hold || !LandNavigation.reachesNear(c,u,dest,130)))continue;
            if(hold && (!z.job.preflight || !call) && z.channel.unsafe(dest,dest,airborne(u),85))continue;
            selected.add(u);
        }
        if(selected.size()<minimum || !hold && !call && selected.size()<9)return army;
        if(hold){
            if(call && now>=releaseAt){
                int able=0;
                for(var u:selected)if(LandNavigation.reachesNear(c,u,target,130) &&
                        (!airborne(u)||!z.channel.unsafe(point(u),target,true,25)))able++;
                if(able>=3)radio.ack.put(id,able);
            }
            if(now>=dispatch){dispatch=now+150;
                final var meeting=dest;
                var batch=selected.stream().filter(u->distance(point(u),meeting)>145 &&
                      (!z.job.preflight || c.canReach(u,meeting.x,meeting.y) && !z.channel.unsafe(point(u),meeting,airborne(u),85))).toArray(OrderableUnit[]::new);
                if(batch.length>0)c.orders().move(dest.x,dest.y,batch);}
            return army.stream().filter(u->!selected.contains(u)).toList();
        }
        if(assist && now<releaseAt || !assist && call && lastCall==radio.launch)return army;
        lastAid=assist;lastCall=call?radio.launch:-1;releaseAt=now+(assist?510:1500);
        assigned.clear();for(var u:selected)assigned.add(u.objectId);lockUntil=now+(z.job.enabled?Math.min(2350,550+(int)distance(z.home,dest)):(assist?350:700));
        if(z.job.formation && !assist && call)lockUntil=now+Math.min(3540,900+(int)(1.28f*distance(z.home,dest)));
        c.orders().attackMove(dest.x,dest.y,selected.toArray(new OrderableUnit[0]));
        return army.stream().filter(u->!selected.contains(u)).toList();
    }
}
