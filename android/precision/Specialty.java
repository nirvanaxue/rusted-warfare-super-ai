package com.corrodinggames.rts.game.ai.custom.training;
import com.corrodinggames.rts.game.ai.strategy.AiContext;
import com.corrodinggames.rts.game.ai.custom.util.AiUnits;
import com.corrodinggames.rts.game.units.*;
import io.github.rwx.geometry.PointF;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.CrimsonEconomy.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;
import static com.corrodinggames.rts.game.ai.custom.training.TidePlan.*;

final class Specialty {
    static final int LAND=0,MECH=1,AIR=2,SEA=3;
    static final Map<Integer,Desk> desks=new TreeMap<>();
    static final class Desk {
        final TreeMap<Integer,Specialty> members=new TreeMap<>();
        final Map<Long,Claim> mine=new HashMap<>();
        int next;
        void distribute(int t){
            if(t<next)return;
            next=t+300;
            members.values().removeIf(a->t-a.now>350);
            mine.values().removeIf(a->t>a.until || !members.containsKey(a.owner));
            List<Specialty> order=new ArrayList<>(members.values());
            order.sort(Comparator.comparingDouble(a->-Math.abs(a.geo[13])-.4*a.confidence));
            int[] count=new int[4];boolean naval=false;
            for(var a:order){
                int best=-1;double high=-1e9;
                for(int k=0;k<4;k++){
                    if(k==SEA && (!a.waterTask() || naval && !a.seaAttack))continue;
                    if((k==LAND || k==MECH) && a.geo[14]<.5 && !a.under && a.z.p.islands && !a.localGround)continue;
                    double b=a.bid[k]-(a.shared?(a.style==3?.53:.32):0)*count[k];
                    if(k==a.primary)b+=t<a.locked?.7:.15;
                    if(b>high){high=b;best=k;}
                }
                if(best<0)best=AIR;
                a.assign(best,t);
                count[a.primary]++;naval|=a.primary==SEA;
            }
        }
    }
    record Claim(int owner,int until){}
    final Town z;
    final Formation force;
    final int id;
    final boolean enabled,shared,micro,frugal;
    final int style;
    final boolean ledger,passage;
    int projectAfter,nextSupport;
    boolean rich(){return enabled && style==91 && geo[0]>.56f;}
    boolean project;
    boolean suitable(){
        return rich() && now>=3600 && now<61000 && !under && z.p.incomeCount>=1 &&
            (geo[14]<.5f || z.p.sea.remote>=2 && geo[15]<.85f) && z.p.incomeCount<Math.min(6,z.p.pools.size());
    }
    boolean engineer(AiContext c,List<OrderableUnit> own,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!suitable() || now<projectAfter || z.bank<1400)return false;
        projectAfter=now+240;
        if(z.army<2 && now<6300 || z.response.localAir>=2 || z.response.localGround>=3)return false;
        int crafts=0,allied=0,buildingUp=0;
        for(var u:own)if(u.r()==AiUnits.combatEngineer())crafts++;
        for(var peer:desk.members.values())if(peer!=this && now-peer.now<330 && peer.lines[LAND]){
            allied++;
            if(peer.z.p.incomeCount>=3)buildingUp++;
        }
        int count=desk.members.size();
        boolean surface=geo[5]>.08f && (lines[SEA] || primary==SEA);
        if(!lines[LAND]){
            if(linesHeld>=2 || free.isEmpty() || z.bank<2750 || building(crew,z.land) || lines[SEA] && !lines[AIR])return false;
            if(count>1 && allied>=Math.max(1,(count+1)/2) && (buildingUp>0 || now<14700))return false;
            if(z.bank<4500 && (sky && cover<2 || primary==SEA))return false;
            project=true;
            try{
                if(base.place(c,free,seen,z.home,z.land,510)){
                    projectAfter=now+1440;return true;
                }
            }finally{project=false;}
            return false;
        }
        if(crafts>=(surface || geo[15]>.65f?1:2))return false;
        if(sky && cover<2 && z.bank<5500 && z.airUpgrade<1)return false;
        for(var site:z.sites)if(site.r()==z.land && idle(site)){
            if(site.getUpgradeLevel()<2 && z.bank>=2400 && c.orders().tryUpgrade(site,null))return true;
            if(site.getUpgradeLevel()>=2 && z.bank>=AiUnits.combatEngineer().c()+550 &&
                c.orders().tryProduceUnit(AiUnits.combatEngineer(),site)){
                projectAfter=now+2750;
                return true;
            }
        }
        return false;
    }
    boolean saveGround(){
        if(!rich() || now<4700 || under || sky || z.bank<2650 || geo[14]<.5f || z.channel.picket())return false;
        return (lines[LAND]||lines[MECH]) && z.airStrike>=4 && z.airStrike>=2+volume[LAND]+volume[MECH] &&
          (geo[13]>=-.18f || z.channel.flakBelt || geo[1]<=.21f);
    }
    int vesselAt,shipAt,crewAt;
    void share(){
        if(!ledger || desk==null)return;
        for(var mine:z.sites)if(Dispatch.isMine(mine)){
            PointF found=point(mine);
            for(var q:z.p.pools)if(distance(q,found)<38){
                desk.mine.put(code(q),new Claim(id,now+370));break;
            }
        }
    }
    boolean takenByAlly(PointF at){
        if(!ledger || desk==null)return false;
        Claim lease=desk.mine.get(code(at));
        if(lease!=null && lease.owner!=id && lease.until>now)return true;
        for(var peer:desk.members.values())if(peer.id!=id && now-peer.now<330){
            for(var m:peer.z.sites)if(Dispatch.isMine(m) && distance(point(m),at)<38)return true;
        }
        return false;
    }
    boolean ocean(){
        return passage && geo[14]<.5f && z.p.sea.remote>0 && z.channel.coast && z.p.sea.coastal>=1;
    }
    boolean launch(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        if(!ocean() || now<3350 || under || z.p.incomeCount<1)return false;
        if(z.coast.advance(c,own,seen))return true;
        boolean serving=own.stream().anyMatch(u->u.r()==UnitTypeEnum.builderShip && ready(u));
        if(!lines[SEA] || now<shipAt || z.bank<1050)return false;
        for(var port:z.sites)if(port.r()==AiUnits.seaFactory() && idle(port)){
            boolean clear=primary==SEA || z.p.incomeCount<3 || ships>0;
            if(clear && !serving && now>=vesselAt && z.p.incomeCount<=3 &&
                   z.coast.vacancy(seen) && c.orders().tryProduceUnit(UnitTypeEnum.builderShip,port)){
                vesselAt=now+4300;shipAt=now+240;
                return true;
            }
            if(primary==SEA && (serving || z.p.incomeCount>1) && z.bank>=2050 && ships<Math.min(7,2+income/32)){
                if(port.getUpgradeLevel()<2 && ships>=1 && z.bank>=2900 && c.orders().tryUpgrade(port,null)){shipAt=now+320;return true;}
                var ship=port.getUpgradeLevel()<2?AiUnits.battleShip():sky && ships<3?AiUnits.resolve("heavyAAShip"):
                         z.bank>=5500?AiUnits.resolve("heavyBattleship"):AiUnits.battleShip();
                if(ship!=null && z.bank>=ship.c()+450 && c.orders().tryProduceUnit(ship,port)){
                    shipAt=now+300;return true;
                }
            }
        }
        return false;
    }
    final boolean preflight,customOpen,spare;
    final float[] prior=new float[4];
    float expectedMines,expectedPosts,expectedWorkers;
    boolean profile;
    int earlyPick=-1;
    final boolean logistics,retreat,network,formation;
    final School adviser,cash,moveNet;
    final float[] direction=new float[4],spend=new float[5],riskX=new float[20];
    int prevMine;
    float dodgeFloor;
    final School macro,small;
    final float[] geo=new float[19],features=new float[36],probs=new float[4],bid=new float[4];
    final Map<Long,Integer> cooldown=new HashMap<>();
    final int[] volume=new int[4],busy=new int[4],pending=new int[4];
    final boolean[] lines=new boolean[4];
    final float[] mx=new float[16],my=new float[5];
    Desk desk;
    int now,primary=-1,locked,tryAt,refresh,tech,patrol,team,aux=-1,linesHeld;
    int prevAir=-10000,prevNavy=-10000,prevLand=-10000,pressure,cover,ships,builders,income,third,failures;
    float confidence;
    boolean seaAttack,localGround,under,sky,loaded;
    Specialty(Town t){
        z=t;id=z.p.fieldTeam;force=new Formation(z);
        int mode=MobileBoard.enabled(id)?3:0;
        enabled=mode==1||mode>=3;
        style=MobileBoard.CHOICE;
        ledger=enabled && style>=80;
        passage=enabled && style>=81;
        preflight=enabled && style>=60;
        customOpen=enabled && (style>=50 && style<60 || style==61 || style==62 || style==64);
        spare=enabled && (style>=51 && style<60 || style==62 || style==64);
        logistics=enabled && style>=20;retreat=enabled && (style==21 || style>=23);
        network=enabled && style>=22;formation=enabled && (style==41 || style==43 || style==52 || style==54 || preflight);
        adviser=network?new School("adapt",36,4):null;
        cash=network?new School("budget",36,5):null;
        moveNet=retreat?new School("step",20,5):null;
        dodgeFloor=style==1?.52f:style==2?.37f:.43f;
        if(style>=11)dodgeFloor=.52f;

        micro=mode>=2;shared=enabled&&mode!=4;frugal=style==1;
        if(enabled){
            System.arraycopy(MobileBoard.features(id),0,geo,0,geo.length);
            System.out.println("CT3_ROLE_READY "+id+" "+style+" "+geo[1]+" "+geo[14]);
        }
        macro=enabled?new School("roles",36,4):null;small=micro?new School("micro",16,5):null;
    }
    boolean waterTask(){
        return z.p.sea.seaRatio>.065 && (seaAttack ||
                z.p.sea.remote>0 && z.p.sea.coastal>=2 && geo[15]<.8 ||
                z.p.islands && z.p.sea.coastal>1 && probs[SEA]>.18f);
    }
    void assign(int next,int tick){
        if(next==primary)return;
        if(primary==SEA && !waterTask())locked=0;
        if(primary>=0 && next!=primary && linesHeld>=2 && !lines[next] &&
                (income<125 || z.bank<12500 || z.army<8))return;
        if(primary>=0 && tick<locked && !under)return;
        int prior=primary;
        primary=next;locked=tick+(prior<0?5700:3600);aux=-1;
    }
    int kind(UnitType type){
        if(type==z.land)return LAND;
        if(type==z.mech || type==AiUnits.mechFactoryT2())return MECH;
        if(type==z.hangar)return AIR;
        if(type==AiUnits.seaFactory())return SEA;
        return -1;
    }
    void frame(AiContext c,List<OrderableUnit> own,List<BaseUnit> seen){
        now=c.tick();team=c.team().teamColorId;

        if(!enabled || now<refresh)return;
        refresh=now+100;
        if(z.bank<6100)stockAt=-1;else if(stockAt<0)stockAt=now;
        if(desk==null)desk=shared?desks.computeIfAbsent(team,k->new Desk()):new Desk();
        desk.members.put(id,this);share();
        Arrays.fill(lines,false);Arrays.fill(busy,0);Arrays.fill(volume,0);
        income=ships=builders=cover=pressure=0;
        for(var u:own){
            UnitType r=u.r();int k=kind(r);if(k>=0){lines[k]=true;if(ready(u)&&!idle(u))busy[k]++;}
            if(!ready(u))continue;
            if(r.isBuildingUnit()){income+=Math.round(u.getCreditIncomeRate());continue;}
            if(worker(u)){builders++;continue;}
            if(!u.canAttack())continue;
            if(airborne(u)){volume[AIR]++;if(hitsAir(u))cover++;}
            else if(u.getMovementType()==UnitMovementType.WATER){volume[SEA]++;ships++;}
            else if(r.v().startsWith("mech"))volume[MECH]++;
            else volume[LAND]++;
        }
        for(var v:seen){
            if(v.r()==AiUnits.seaFactory() || v.canAttack() && v.getMovementType()==UnitMovementType.WATER)prevNavy=now;
            if(airborne(v) && v.canAttack())prevAir=now;
            if(hitsGround(v) && !airborne(v) && v.getMovementType()!=UnitMovementType.WATER &&
                    distance(z.home,point(v))<1000)prevLand=now;
            if(hitsGround(v) && distance(z.home,point(v))<570)pressure++;
        }
        sky=now-prevAir<2000;seaAttack=now-prevNavy<2700;localGround=now-prevLand<2200;
        under=pressure>0 || z.p.baseThreat();
        assess(own,seen);
        var intent=z.intent;
        System.arraycopy(geo,0,features,0,geo.length);
        features[19]=Math.min(3,now/36000f);
        Arrays.fill(features,20,36,0);
        for(int b=2;b<6;b++){
            for(int k=0;k<12;k++)features[20+k]+=intent.seq[b*22+k]*(k<4?1f/3:k<8?.5f:k==8?.5f:k==9?.5f:k==10?.5f:1f/3);
            for(int k=0;k<4;k++)features[32+k]+=intent.seq[b*22+16+k]/3;
        }
        for(int k=20;k<36;k++)features[k]=Math.min(2,features[k]);
        macro.predict(features,probs);
        if(network){
            adviser.predict(features,direction);cash.predict(features,spend);
            for(int k=0;k<4;k++)probs[k]=.64f*probs[k]+.36f*direction[k];
        }
        confidence=0;
        for(int k=0;k<4;k++){
            confidence=Math.max(confidence,probs[k]);
            bid[k]=probs[k]+(intent.period>0?.15f*intent.pred[k]:0)+(lines[k]?.06f:0);
        }
        float front=geo[13];
        bid[AIR]-=.42f*front;
        bid[LAND]+=.27f*front;
        bid[MECH]+=.25f*front+(z.channel.wall?.14f:0);
        if(z.channel.flakBelt && !sky)bid[AIR]-=.4f;
        if(shared && desk.members.size()>1 && primary!=AIR && airSupport() && !under)bid[AIR]-=.32f;
        if(style==2 && front>0){bid[LAND]+=.12f;bid[MECH]+=.12f;}
        if(under && localGround){bid[MECH]+=.37f;bid[LAND]+=.27f;}
        if(sky && cover<2)bid[AIR]+=.4f;
        if(waterTask())bid[SEA]+=seaAttack?.63f:z.p.islands?.22f:.04f;
        if(logistics){
            // Redundancy in the rear may be necessary when the opponent can outproduce one cover slot.
            boolean path=geo[14]>.5f;
            if(!path && !localGround && !under){bid[MECH]-=.59f;bid[LAND]-=.75f;}
            if(now<5000 && path && geo[0]>.58f && geo[1]<.25f && geo[3]>.53f)bid[AIR]+=.38f;
            if(path && front>0 && (sky || geo[0]>.58f || z.channel.wall))bid[MECH]+=.19f;
            if(!under && !localGround && z.channel.flakBelt && !sky && path)bid[MECH]+=.26f;
            if(network && primary>=0 && lines[primary] && volume[primary]>1 && !under && !sky)
                bid[primary]+=.10f;
            if(shared && desk.members.size()>1 && now>=1200 && now<11700 && front<-.12f && sky)bid[AIR]+=.34f;
            if(geo[1]<=.21f && path && !seaAttack && geo[15]>.6f)bid[SEA]-=.31f;
        }
        if(customOpen && now<5700 && !under && !sky && !seaAttack){
            float trust=profile?.80f:.30f;
            for(int k=0;k<4;k++){
                if(k==SEA && !waterTask() || k<AIR && geo[14]<.5f)continue;
                bid[k]+=trust*(prior[k]-.25f)+(earlyPick==k?(profile?.43f:.25f):0);
            }
        }
        if(enabled && style>=92 && primary<0 && now>=125 && !under && !sky && !seaAttack && geo[1]<=.21f){
            int first=MobileBoard.first(geo);
            if(first>=0 && first<4 && (first!=SEA||waterTask()) && (first>=AIR || geo[14]>.5f || localGround)){
                bid[first]+=3f;
            }
        }
        if(now>=125)desk.distribute(now);
        if(primary==SEA && !waterTask() && now>=locked)assign(AIR,now);
        if(primary<0)return;
        linesHeld=0;for(boolean l:lines)if(l)linesHeld++;
        aux=-1;
        boolean affordable=z.bank>=(frugal?7200:4700) && income>=(frugal?85:65) && volume[primary]>=2;
        if(under && localGround && primary>=AIR)aux=lines[LAND]?LAND:MECH;
        else if(sky && cover<2 && primary!=AIR && z.airUpgrade==0 && z.bank>=3200 &&
                !airSupport() && (pressure>0 || income>=55))aux=AIR;
        else if(affordable || now>15000 && z.bank>=8500 && volume[primary]<2){
            for(int k=0;k<4;k++)if(k!=primary && (k!=SEA || waterTask() && seaAttack) &&
                    (!(z.p.islands && !localGround) || k>=AIR) && (aux<0 || bid[k]>bid[aux]))aux=k;
        }
        if(logistics && primary>=0 && !under && now>2250 && linesHeld<=1 && z.bank>=2600){
            if(primary!=AIR && (sky || z.p.raid()) && (!airSupport() || z.response.localAir>1))aux=AIR;
            if(primary==AIR && geo[14]>.5 && (z.channel.flakBelt || localGround || z.bank>4800 && now>4100))
                aux=bid[MECH]+(z.channel.wall?.25f:0)>=bid[LAND]?MECH:LAND;
        }
    }
    boolean airSupport(){
        if(desk==null)return false;
        for(var peer:desk.members.values())if(peer!=this && peer.primary==AIR && peer.cover>=2 &&
            now-peer.now<350 && !peer.under)return true;
        return false;
    }
    int lastFight,searchUntil,orderAt,hangarAt,markAt,volumeAt,searchId;
    boolean sweepOrder;
    final Map<Long,Integer> explored=new HashMap<>();
    PointF marker;
    boolean searching(){return enabled && style>=90 && now<searchUntil && !under;}
    void assess(List<OrderableUnit> own,List<BaseUnit> seen){
        if(!enabled || style<90 || now<4000)return;
        if(under){searchUntil=0;lastFight=now;return;}
        int fighting=0,readyWing=0;
        for(var u:own)if(Clash.mobile(u)){
            if(airborne(u) && hitsGround(u))readyWing++;
            var v=u.attackTarget;
            if(v!=null && seen.contains(v) && u.canAttackUnitType(v) && u.isWithinEngagementRange(v))fighting++;
        }
        if(fighting>0)lastFight=now;
        if(fighting>=4){searchUntil=0;return;}
        if(now<27000)return;
        // Disengaged ground columns get a scout first. A functioning air force needs a longer quiet period.
        int quiet=readyWing<3 && z.attack>=10?5700:12600;
        if(seen.stream().anyMatch(v->v.canAttack() && !v.r().isBuildingUnit() && hitsGround(v) && distance(point(v),z.home)<950)){
            lastFight=now;searchUntil=0;return;
        }
        if(z.army>=14 && z.workers>0 && now-lastFight>=quiet && z.p.incomeCount>0 && now>=searchUntil){
            searchUntil=now+7350;marker=null;orderAt=0;
        }
    }
    boolean equip(AiContext c,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(!searching() || now<hangarAt || z.bank<1200 || z.airStrike>=5)return false;
        hangarAt=now+175;
        if(!lines[AIR]){
            if(free.isEmpty() || building(crew,z.hangar) || z.bank<1550)return false;
            if(base.place(c,free,seen,z.home,z.hangar,510)){hangarAt=now+1100;return true;}
            return false;
        }
        for(var pad:z.sites)if(pad.r()==z.hangar && idle(pad)){
            if(pad.getUpgradeLevel()<2 && z.bank>=1700 && c.orders().tryUpgrade(pad,null))return true;
            if(pad.getUpgradeLevel()>=2){
                sweepOrder=true;
                try{
                    if(c.orders().tryProduceUnit(z.strike,pad)){
                        return true;
                    }
                }finally{sweepOrder=false;}
            }
        }
        return false;
    }
    PointF nextPoint(AiContext c,OrderableUnit guide){
        List<PointF> points=new ArrayList<>(z.p.pools);
        points.add(z.enemy);
        if(searchId>=points.size())for(int j=0;j<6;j++)for(int k=0;k<6;k++)points.add(new PointF(z.p.center.x*(j+.5f)/3,z.p.center.y*(k+.5f)/3));
        double min=Double.MAX_VALUE;PointF best=null;
        for(int i=0;i<points.size();i++){
            PointF q=points.get(i);
            if(now<explored.getOrDefault(code(q),0) || z.p.route.visible(c,q) || z.channel.unsafe(point(guide),q,true,30))continue;
            if(!c.canReach(guide,q.x,q.y))continue;
            double value=distance(point(guide),q)+(i>z.p.pools.size()?760:0);
            if(value<min){best=q;min=value;}
        }
        if(best!=null){searchId++;explored.put(code(best),now+9400);}
        else searchId=points.size();
        return best;
    }
    List<OrderableUnit> sweep(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!searching() || army.isEmpty())return army;
        var team=new ArrayList<OrderableUnit>();
        for(var u:army)if(airborne(u) && hitsGround(u) && !worker(u) && u.canExecuteMovementCommands() &&
               Clash.life(u)>.45f && !z.sortie.committed(u.objectId) && team.size()<5)team.add(u);
        if(team.isEmpty())return army;
        var guide=team.get(0);BaseUnit target=null;double priority=-1e8;
        for(var v:seen)if(worker(v)|| Dispatch.isMine(v) || z.factory(v.r())){
            if(!(v instanceof OrderableUnit b) || !guide.canAttackUnitType(b) || z.channel.unsafe(point(guide),point(v),true,45))continue;
            double value=(worker(v)?1750:900)-distance(point(v),point(guide))*.3;
            if(value>priority){priority=value;target=v;}
        }
        if(now>=orderAt){
            if(target!=null){
                orderAt=now+195;marker=null;
                c.orders().attack(target,team.toArray(new OrderableUnit[0]));
            }else if(marker==null || z.p.route.visible(c,marker) || now>=markAt){
                marker=nextPoint(c,guide);
                orderAt=now+140;
                if(marker==null)return army;
                markAt=now+Math.min(3400,460+(int)(distance(point(guide),marker)*1.1));
                c.orders().attackMove(marker.x,marker.y,team.toArray(new OrderableUnit[0]));
            }
        }
        return army.stream().filter(u->!team.contains(u)).toList();
    }
    int flush,stockAt=-1,plantAt,postAt,hireAt;
    boolean openingCover(){
        return logistics && now>=1800 && now<16400 && !under && linesHeld==1 && primary>=0 &&
            (primary==AIR && geo[14]>.5f && (z.channel.flakBelt || localGround || now>4500 && z.bank>=4600)
            || primary!=AIR && (sky || z.p.raid()) && (!airSupport() || z.response.localAir>1));
    }
    boolean investing(){
        if(saveGround())return true;
        if(logistics && now>=1850 && (z.bank>=3100 && openingCover() || z.bank>=3700 && z.army<3 && now>=2900 ||
              z.bank>=4600 && (under || sky || localGround || now>5700) ||
              network && spend[0]>.75f && now>5200 && z.bank>=3050 && income>=48 && z.army<income/7))return true;
        return enabled && style>=10 && now>=5400 && z.bank>=6100 &&
             (z.bank>=11000 || stockAt>=0 && now-stockAt>=480);}
    boolean canRoll(int k){
        if(!investing() || k==SEA || k<0 || k!=primary || now<plantAt)return false;
        int n=0;for(var u:z.sites)if(kind(u.r())==k)n++;
        if(logistics && z.bank<6850 && (z.army<3 || openingCover() || n>=2))return false;
        if(n==0 || busy[k]<n || n>=Math.min(6,2+income/55+(z.bank>=17000?1:0)))return false;
        return k==AIR?(!z.channel.flakBelt||sky||!lines[LAND]&&!lines[MECH]):geo[14]>.5f||under;
    }
    boolean commit(AiContext c,CrimsonEconomy base,List<OrderableUnit> crew,List<OrderableUnit> free,
                   List<OrderableUnit> hubs,List<BaseUnit> seen){
        if(!investing() || primary<0 || now<flush)return false;
        flush=now+90;
        if(spare && now>4300 && now<25500 && z.bank>=4750 && geo[14]>.5f && !under && !free.isEmpty() &&
              now>=plantAt && linesHeld<2 && primary==AIR && !lines[LAND] && !lines[MECH] &&
              (geo[1]<=.21f || geo[13]>-.25f || z.channel.flakBelt || z.airStrike>=5 && z.bank>8200)){
            aux=z.channel.wall || bid[MECH]>.83f*bid[LAND]?MECH:LAND;
            UnitType type=aux==MECH?z.mech:z.land;
            if(!building(crew,type) && base.place(c,free,seen,z.home,type,560)){plantAt=now+1300;return true;}
        }
        if(logistics && now>=hireAt && crew.size()<2 && z.bank>=1400){
            for(var hub:hubs)if(idle(hub) && c.orders().tryProduceUnit(AiUnits.builder(),hub)){hireAt=now+900;return true;}
        }
        if(logistics && openingCover() && !free.isEmpty() && now>=plantAt && aux>=0 && !lines[aux] && aux!=SEA){
            UnitType second=aux==AIR?z.hangar:aux==LAND?z.land:z.mech;
            if(!building(crew,second) && z.bank>=second.c()+1450 && base.place(c,free,seen,z.home,second,530)){
                plantAt=now+1250;
                return true;
            }
        }
        if((!logistics || z.bank>=6100) && now>=hireAt && (crew.size()<2 || free.isEmpty() && crew.size()<Math.min(8,2+income/28))){
            for(var hub:hubs)if(idle(hub) && c.orders().tryProduceUnit(AiUnits.builder(),hub)){
                hireAt=now+1050;return true;
            }
        }
        if(now>=postAt && (under || localGround || sky) && (!logistics || z.bank>=5900 || under || sky && z.aaCount==0 || localGround && z.gunCount==0 && geo[13]>.05f)){
            for(var site:z.posts)if(idle(site) && distance(point(site),z.home)<730){
                var r=site.r();
                UnitType target=sky && r==z.aa?z.aa2:sky && r==z.aa2?z.aa3:localGround && r==z.gun?z.gun2:localGround && r==z.gun2?z.gun3:null;
                if(target!=null && c.orders().tryUpgrade(site,target)){postAt=now+550;return true;}
            }
            UnitType fort=sky && z.aaCount<2?z.aa:localGround && z.gunCount<2?z.gun:null;
            if(fort!=null && !free.isEmpty() && !building(crew,fort) && base.place(c,free,seen,z.home,fort,500)){
                postAt=now+470;return true;
            }
        }
        if(!under && (!logistics || z.bank>=6700 || network && spend[1]>.34f && z.army>=3) && z.oreFirst.spend(c,seen))return true;
        for(int pass=0;pass<2;pass++)for(var u:z.sites){
            int k=kind(u.r());
            boolean preferGround=saveGround() || spare && geo[14]>.5f && primary==AIR && !sky && z.airStrike>=3 &&
                (geo[1]<=.21f || geo[13]>-.25f || z.channel.flakBelt) && volume[AIR]>volume[LAND]+volume[MECH]+2;
            if(k<0 || !idle(u) || (pass==0)!=(preferGround?k<=MECH:k==primary) || Dispatch.busy(u))continue;
            UnitType r=null;
            if(k==LAND || k==MECH){
                if(geo[14]<.5f && !localGround && !under)continue;
                if(k==LAND){
                    if(u.getUpgradeLevel()<2 && c.orders().tryUpgrade(u,null))return true;
                    r=u.getUpgradeLevel()>=2?z.heavy:UnitTypeEnum.tank;
                }else{
                    if(u.r()==z.mech && c.orders().tryUpgrade(u,AiUnits.mechFactoryT2()))return true;
                    r=sky && cover<2 && volume[k]<6?AiUnits.mechMissile():u.r()==z.mech?AiUnits.mechGun():
                      z.channel.wall && volume[k]>=3 && volume[k]%4==3?z.p.laser:AiUnits.mechMinigun();
                }
            }else if(k==AIR){
                if(u.getUpgradeLevel()<2 && c.orders().tryUpgrade(u,null))return true;
                if(u.getUpgradeLevel()<2)continue;
                r=sky && cover<Math.min(12,3+z.p.observedAir())?z.fighter:
                 z.channel.antiAir || (volume[k]>=4 && volume[k]%3==1)?z.missile:z.strike;
                if(k!=primary && !sky && geo[14]>.5f && volume[AIR]>volume[LAND]+volume[MECH]+2)continue;
            }else if(k==SEA && waterTask()){
                if(u.getUpgradeLevel()<2 && ships>=2 && c.orders().tryUpgrade(u,null))return true;
                if((seaAttack || z.p.sea.coastal>0) && ships<6)r=AiUnits.battleShip();
            }
            if(r!=null && r.c()+1250<=z.bank && c.orders().tryProduceUnit(r,u))return true;
        }
        if(now<plantAt || free.isEmpty())return false;
        int k=primary;
        if((k<=MECH && geo[14]<.5f && !localGround || k==SEA && !waterTask()) && !lines[AIR])k=AIR;
        else if(k==AIR && z.channel.flakBelt && geo[14]>.5f && !lines[LAND] && !lines[MECH])k=MECH;
        else if(k==SEA && ships>=2 && !lines[AIR] && !lines[LAND] && !lines[MECH])k=geo[14]>.5f?LAND:AIR;
        if(k==SEA || lines[k] && !canRoll(k))return false;
        UnitType plant=k==AIR?z.hangar:k==MECH?z.mech:z.land;
        if(building(crew,plant) || now<pending[k])return false;
        if(k!=primary && linesHeld<2)aux=k;
        if(base.place(c,free,seen,z.home,plant,580)){
            plantAt=now+1350;return true;
        }
        return false;
    }
    boolean primarySite(UnitType r){
        if(searching() && r==z.hangar && !lines[AIR])return true;
        if(project && r==z.land)return true;
        if(canRoll(kind(r)))return true;
        return enabled && primary>=0 && kind(r)==primary && !lines[primary] && (primary!=SEA || waterTask());
    }
    boolean escort(int n){
        return enabled && primary==AIR && geo[13]<0 && geo[1]>.2f && n<2 && now<10000;
    }
    boolean permit(UnitType r){
        int k=kind(r);if(!enabled || k<0)return true;
        if(!force.funds.site(r))return false;
        if(force.funds.buildingLine && z.groundPlant(r) && now>=pending[k])return true;
        if(k==SEA && !waterTask())return false;
        if(now<pending[k])return false;
        if(project && k==LAND && linesHeld<2)return true;
        if(searching() && k==AIR && !lines[AIR])return true;
        if(k==SEA && primary!=SEA && !seaAttack && !lines[k])return false;
        if(k==SEA && !lines[k] && shared && !seaAttack && desk.members.values().stream().anyMatch(
              q->q!=this && (q.lines[SEA] || q.pending[SEA]>now)))return false;
        if(!lines[k] && linesHeld>=2 && (income<125 || z.bank<12500 || z.army<8))return false;
        if(openingCover() && k==aux && z.bank>=3000 && k!=SEA)return true;
        if(!lines[k] && k!=primary && linesHeld>=1 && !under && income<(frugal?75:55) && z.bank<(frugal?8000:4900))return false;
        if(!lines[k] && linesHeld>=1 && !under && (z.bank<3200 || income<42) && k!=primary)return false;
        if(k==AIR && primary!=AIR && !under && airSupport() && z.bank<10000)return false;
        if(primary<0)return false;
        if(canRoll(k))return true;
        if(k==primary || k==aux){
            if(!lines[k])return true;
            if(k==SEA && z.p.sea.remote>0 && ships>0 && z.bank>4200 && income>55)return true;
            return income>=65 && z.bank>3000 && volume[k]>=3 && k==primary && busy[k]>0;
        }
        if(k==LAND && z.p.islands && now>7600 && z.p.sea.remote>0 && !lines[SEA] && z.bank>5500 && !lines[LAND]
            && desk.members.values().stream().noneMatch(q->q.primary==SEA && q.lines[SEA]))return true;
        return now>24000 && income>=155 && z.bank>=14500 && z.army>=10 && k!=SEA && !lines[k];
    }
    boolean permitOrder(UnitType factory,UnitType r){
        if(!enabled || primary<0 || r==AiUnits.builder() || r==AiUnits.combatEngineer() || r==UnitTypeEnum.builderShip)return true;
        if(force.funds.buildingLine && z.groundPlant(factory))return true;
        if(force.funds.gating(factory,r))return false;
        if(force.lift.manufacture && (r==force.lift.mother || r==force.lift.transport || r==UnitTypeEnum.experimentalHoverTank))return true;
        if(sweepOrder && r==z.strike)return true;
        if(factory==z.hangar && saveGround() && z.bank<7800 && r!=z.fighter)return false;
        int k=kind(factory);
        if(logistics && k==AIR && (sky || z.p.raid()) && r==z.fighter && cover<3)return true;
        if(k==AIR && primary!=AIR && r==z.fighter && cover>=2 && !under && airSupport())return false;
        if(k<0 || k==primary || k==aux || under || sky && r==z.fighter)return true;
        return investing() && k!=SEA && (k==AIR || geo[14]>.5 || localGround) || z.bank>=6000 && income>=90;
    }
    boolean purchase(AiContext c,CrimsonEconomy core,List<OrderableUnit> crew,List<OrderableUnit> free,List<BaseUnit> seen){
        if(equip(c,core,crew,free,seen))return true;
        if(!enabled || primary<0 || now<tryAt || now<500 || z.workers<1 || z.p.incomeCount==0 && now<1650)return false;
        int k=primary;
        UnitType plant=k==LAND?z.land:k==MECH?z.mech:k==AIR?z.hangar:AiUnits.seaFactory();
        if(spare && now>1750 && now<8900 && lines[k] && geo[14]>.5f && now>=postAt &&
                (localGround || sky || profile && expectedPosts>=1.35f && geo[13]>.10f)){
            UnitType fort=sky && z.aaCount==0?z.aa:z.gunCount==0 && (localGround || geo[13]>.1f)?z.gun:null;
            if(fort!=null && z.bank>=1550 && !free.isEmpty() && !building(crew,fort) && z.plots.build(c,free,seen,fort)){
                postAt=now+900;return true;
            }
        }
        if(!lines[k]){
            if(k==SEA || building(crew,plant) || free.isEmpty() || z.bank<plant.c())return false;
            tryAt=now+160;
            if(core.place(c,free,seen,z.home,plant,520))return true;
            if(++failures>=8){locked=0;failures=0;assign(k==AIR?MECH:AIR,now);}
            return false;
        }
        if(now<tech || z.p.incomeCount<2 && now<3800 && !under)return false;
        if(geo[13]>.05 && localGround && !under && z.gunCount<1 && z.bank>1300 &&
                !building(crew,z.gun) && !free.isEmpty() && z.plots.build(c,free,seen,z.gun)){tech=now+250;return true;}
        for(var u:z.sites)if(idle(u) && kind(u.r())==k){
            UnitType r=null;
            if(k==LAND){
                if(logistics && volume[LAND]==0 && now<4700 && z.bank>=900 && u.getUpgradeLevel()==1 &&
                      c.orders().tryProduceUnit(UnitTypeEnum.tank,u)){tech=now+225;return true;}
                if(u.getUpgradeLevel()<2 && z.bank>=2350 && (now>3300 || volume[k]>=2) &&
                        c.orders().tryUpgrade(u,null)){tech=now+260;return true;}
                r=u.getUpgradeLevel()>=2?z.heavy:UnitTypeEnum.tank;
            }else if(k==MECH){
                if(u.r()==z.mech && z.bank>=4200 && c.orders().tryUpgrade(u,AiUnits.mechFactoryT2())){tech=now+300;return true;}
                if(u.r()==z.mech && volume[k]>=2 && !under)return false;
                r=sky && volume[k]<3?AiUnits.mechMissile():u.r()==z.mech?AiUnits.mechGun():AiUnits.mechMinigun();
            }else if(k==AIR){
                if(u.getUpgradeLevel()==1 && z.bank>=1700 && c.orders().tryUpgrade(u,null)){tech=now+200;return true;}
                boolean escort=geo[1]>.2f && geo[13]<0 && cover<2 && now<9400;
                r=u.getUpgradeLevel()==1?z.p.fighter:sky && cover<3 || escort?z.fighter:z.strike;
                if(z.channel.flakBelt && !sky && volume[k]>=3)return false;
            }else return false;
            if(z.bank>=r.c()+(under?0:450) && c.orders().tryProduceUnit(r,u)){
                tech=now+(volume[k]<3?260:750);return true;
            }
        }
        return false;
    }
    long code(PointF q){return Math.round(q.x)*100000L+Math.round(q.y);}
    float mineCost(PointF q){
        if(!enabled || desk==null)return 0;
        if(takenByAlly(q))return 12000;
        var a=desk.mine.get(code(q));if(a!=null && a.owner!=id && a.until>now)return 12000;
        if(z.p.incomeCount==0 || now>12800)return 0;
        float nearest=Float.MAX_VALUE;
        for(var peer:desk.members.values())if(peer!=this)nearest=Math.min(nearest,distance(peer.z.home,q));
        float own=distance(z.home,q);
        if(nearest<490 && nearest+200<own)return 2200;
        if(profile && style>=50 && expectedMines>=2.5f && geo[13]>.05f && own<1280 && z.front(q.x,q.y)>160)return -Math.min(575,own*.57f);
        if(geo[13]>.1 && own<1350 && z.front(q.x,q.y)>280)return -Math.min(510,own*.52f);
        if(geo[13]<-.15 && own>850)return 410;
        return 0;
    }
    void claim(PointF q){
        if(enabled && desk!=null){
            desk.mine.put(code(q),new Claim(id,now+(ledger?Math.min(5800,1250+Math.round(distance(z.home,q)*2.2f)):1650)));
        }
    }
    void receipt(UnitType type,String action){
        if(enabled && action.equals("build") && kind(type)>=0)pending[kind(type)]=now+1500;
    }
    int scan;
    List<OrderableUnit> react(AiContext c,List<OrderableUnit> army,List<BaseUnit> seen){
        if(!micro || now<scan || seen.isEmpty() || army.isEmpty())return army;
        scan=now+65;cooldown.values().removeIf(t->t<=now);
        Set<Long> taken=new HashSet<>();int budget=12;
        for(var u:army){
            if(budget==0)break;
            if(cooldown.containsKey(u.objectId)||!Clash.mobile(u) || u.Q() || worker(u) || z.sortie.committed(u.objectId))continue;
            double dist=430;OrderableUnit nearest=null;int friends=0,foes=0,inReach=0,aimed=0;
            for(var v:seen)if(v instanceof OrderableUnit a && a.transportContainer==null){
                float d=distance(point(u),point(v));
                if(d<540 && a.canAttack() && a.canAttackUnitType(u)){
                    foes++;
                    if(retreat && a.isWithinEngagementRange(u)){inReach++;if(a.attackTarget==u)aimed++;}
                }
                if(d<dist && (u.canAttackUnitType(a) || a.canAttackUnitType(u))){dist=d;nearest=a;}
            }
            if(nearest==null || foes==0 || worker(nearest) || nearest.r().isBuildingUnit())continue;
            var v=nearest;
            if(!v.canAttackUnitType(u) || dist>v.m()+75)continue;
            for(var q:z.p.army)if(q!=u && distance(point(u),point(q))<350)friends++;
            budget--;
            mx[0]=u.currentHealth/u.maxHealth;mx[1]=Math.min(2,u.shield/u.maxHealth);mx[2]=v.currentHealth/v.maxHealth;mx[3]=(float)dist/500;mx[4]=u.m()/400;mx[5]=v.m()/400;
            mx[6]=(float)(dist-u.m())/350;mx[7]=(float)(dist-v.m())/350;mx[8]=Math.min(3,friends/8f);mx[9]=Math.min(3,foes/8f);mx[10]=u.i()?1:0;mx[11]=v.i()?1:0;
            mx[12]=0;mx[13]=u.canAttackUnitType(v)?1:0;mx[14]=1;mx[15]=Math.min(2,now/36000f);
            small.predict(mx,my);
            if(retreat){
                System.arraycopy(mx,0,riskX,0,16);
                riskX[16]=Math.min(3,u.r().c()/2000f);riskX[17]=Math.min(3,v.r().c()/2000f);
                riskX[18]=Math.min(3,aimed/3f);riskX[19]=Math.min(3,inReach/4f);
                moveNet.predict(riskX,my);
            }

            if(style>=11 && enabled && friends>=3 && foes<=friends+2 && Clash.life(u)>.32f && u.canAttackUnitType(v))continue;
            boolean exposed=Clash.life(u)<.5 || foes>friends+2 || u.m()>v.m()+35 && dist<u.m()-60;
            if(u.canAttackUnitType(v) && u.isWithinEngagementRange(v) && !exposed && friends>=1 &&
                    my[0]>.20 && v.currentHealth<.42f*v.maxHealth && u.attackTarget!=v &&
                    (u.attackTarget==null || seen.contains(u.attackTarget) && u.attackTarget.currentHealth>v.currentHealth*1.65f)){
                c.orders().attack(v,u);taken.add(u.objectId);cooldown.put(u.objectId,now+180);
                continue;
            }
            if(u.canAttackUnitType(v) && u.isWithinEngagementRange(v) && u.movementLevels.length>0 &&
                    u.movementLevels[0].rotation<=5 && Clash.life(u)>.40f && foes<=friends+1)continue;
            float limit=dodgeFloor;
            if(retreat){
                if(aimed==0 && inReach<=friends && Clash.life(u)>.31f)continue;
                if(aimed>=2 && friends>=1 && Clash.life(u)<.66f)exposed=true;
                if(aimed>=1 && Clash.life(u)<.48f)limit=.35f;
                if(aimed==0 && !u.isWithinEngagementRange(v) && foes<=friends+2)continue;
            }
            if(!exposed || my[2]+.5*my[3]<limit || v.currentHealth<90 && u.canAttackUnitType(v))continue;
            float dx=(float)((u.posX-v.posX)/Math.max(1,dist)),dy=(float)((u.posY-v.posY)/Math.max(1,dist));
            for(float flank:my[3]>my[2]?new float[]{90,-90,0}:new float[]{0,75,-75}){
                PointF next=new PointF(u.posX+dx*115-dy*flank,u.posY+dy*115+dx*flank);
                if(next.x<25||next.y<25||next.x>=2*z.p.center.x-25||next.y>=2*z.p.center.y-25 ||
                        !c.canReach(u,next.x,next.y) || z.channel.unsafe(next,next,airborne(u),35))continue;
                if(seen.stream().anyMatch(e->e instanceof OrderableUnit a && a.canAttack() && a.canAttackUnitType(u) &&
                    distance(point(e),next)<a.m() && distance(point(e),next)<distance(point(e),point(u))))continue;
                if(retreat && friends>=2 && Clash.life(u)>.28f){
                    boolean covered=false;
                    for(var q:z.p.army)if(q!=u && q.canAttackUnitType(v) && distance(point(q),next)<275){covered=true;break;}
                    if(!covered)continue;
                }
                c.orders().move(next.x,next.y,u);taken.add(u.objectId);cooldown.put(u.objectId,now+(retreat?435:340));
break;
            }
        }
        return taken.isEmpty()?army:army.stream().filter(u->!taken.contains(u.objectId)).toList();
    }
}
