"""Matched 90 second production options on real pre-existing save states. Not an AI sensor."""
from __future__ import annotations
from .fork import *
from .series import ROOT,A
from ..fieldstats import load_batch
import statistics as st

SOURCE='B3'
KEY='E1'
ARMS=['keep','protect','light','delay']
FIELDS='lost foe_lost support enemies firing value red bank redbank income army strike heavy cover firingnow mines hq industry foeincome foearmy foestrike'.split()
def inject(stage):
    path=stage/'ForkDriver.java'
    change(path,'    private static int age,action;', '''    private static int age,action;
    private static final String original=System.getProperty("field.mode."+side);
    static void see(AiContext c, List<OrderableUnit> own){
        if(c.team().teamId!=side || features!=null)return;
        var y=own.stream().filter(Clash::mobile).toList();
        var x=new float[]{(float)c.credits(),y.size(),(float)c.tick()};
        observe(c.tick(),x,15,y,List.of());
    }
    static String economy(){
        StringBuilder b=new StringBuilder();
        for(int n:new int[]{side,other}){
            int income=0,army=0,strike=0,heavy=0,cover=0,fire=0,mines=0,home=0,plants=0;
            for(var u:new AiContext((AIController)PlayerTeam.k(n)).ownUnits()){
                if(!TidePlan.ready(u))continue;
                var type=u.r().v();
                if(u.r().isBuildingUnit()){
                    income+=Math.round(u.getCreditIncomeRate());
                    if(Dispatch.isMine(u))mines++;
                    if(type.equals("commandCenter"))home++;
                    else if(Clash.focus(u))plants++;
                }
                if(!Clash.mobile(u))continue;
                int cost=Math.round(Clash.value(u));army+=cost;
                if(TidePlan.hitsGround(u) && u.getMovementType()!=UnitMovementType.WATER)strike+=cost;
                if(!TidePlan.hitsGround(u))cover+=cost;
                if(type.equals("mechLaser") || type.equals("mechMinigun") || type.equals("heavyTank"))heavy+=cost;
                if(u.attackTarget!=null && u.canAttackUnitType(u.attackTarget) && u.isWithinEngagementRange(u.attackTarget))fire+=cost;
            }
            b.append(", ").append(income).append(", ").append(army).append(", ").append(strike);
            if(n==side)b.append(", ").append(heavy).append(", ").append(cover).append(", ").append(fire).append(", ").append(mines).append(", ").append(home).append(", ").append(plants);
        }
        return b.toString();
    }''')
    change(path,'                    restore(data,seed);','''                    System.setProperty("field.mode."+side,original+(switch(choice){
                        case 1->"+seaFoundryWindow";case 2->"+seaDepthLine";case 3->"+seaPhase";default->"";}));
                    restore(data,seed);''')
    change(path,'(int)PlayerTeam.k(other).credits});','(int)PlayerTeam.k(other).credits}).replace("]",economy()+"]");')
    change(path,'if(g.currentTick==925)shortTerm=readout();','if(g.currentTick==2725)shortTerm=readout();')
    change(stage/'TrainingStrategy.java','            crimson.update(context, own, visible);',
        '            ForkDriver.see(context,own);\n            crimson.update(context, own, visible);')
def select(source,limit):
    base=ROOT/source
    jobs=arena.read(base/'plan.json')['rooms']
    out=[]
    for i,job in enumerate(jobs):
        if job['layout'] and job['layout']['terrain']!='land':continue
        if job['layout'] is None and job['map']not in [3,4,12,20,22,45,17,24,6,11,2]:continue
        name=f'room{i:03d}'
        src=arena.read(base/name/'done.json')
        assert src['verified']
        times=[int(t)for t,v in src['points'].items()if 16200<=int(t)<=51400 and v[0][5]>=3]
        planned=[]
        for goal in [19600,32700,44700][:limit]:
            cand=[t for t in times if abs(t-goal)<5600]
            if cand:
                t=min(cand,key=lambda x:abs(goal-x))
                actions=[1,2,3];random.Random(400+t+i).shuffle(actions)
                planned.append([t,0,*actions,0])
        if planned:out.append(dict(source=source,room=name,family=job['map'] if not job['layout']else job['layout']['family'],cases=planned))
    return out
def go(name,workers,short=False):
    base=ROOT/name
    jobs=select('stocks',3)+select('districts',2)
    if short:jobs=jobs[:2]
    put(base/'plan.json',dict(code=sha(ROOT/('sim'+KEY)/'build.json'),moves=ARMS,horizon=5400,jobs=jobs))
    start=time.monotonic();counter=Counter()
    with ThreadPoolExecutor(max_workers=workers)as p:
        tasks=[p.submit(room,base/(j['source']+j['room']),ROOT/j['source']/j['room'],KEY,j['cases'],5400)for j in jobs]
        for k,f in enumerate(as_completed(tasks),1):
            counter.update(f.result()['counts'])
            q=dict(done=k,total=len(jobs),elapsed=round(time.monotonic()-start,2),**counter)
            arena.write(base/'status.json',q)
            if k%5==0 or k==len(jobs):print(q,flush=True)
def result(name,partial=False):
    root=ROOT/name
    plan=arena.read(root/'plan.json')
    rows=[]
    for job in plan['jobs']:
        src=root/(job['source']+job['room'])
        if partial and not (src/'complete.json').exists():continue
        if sha(src/'fork.tsv')!=arena.read(src/'complete.json')['sha']:raise ValueError('branch changed')
        lines=[v.split('\t')for v in (src/'fork.tsv').read_text().splitlines()]
        for t,*_ in job['cases']:
            sample=[u for u in lines if int(u[0])==t]
            if any(len(s)!=13 for s in sample) or sample[0]!=sample[-1] or any(q[2:6]+q[7:9]!=sample[0][2:6]+sample[0][7:9] for q in sample):continue
            measurements={ARMS[int(r[1])]:dict(zip(FIELDS,json.loads(r[10]),strict=True))for r in sample}
            assert len(measurements)==len(ARMS)
            rows.append(dict(family=job['family'],tick=t,start=dict(zip(FIELDS,json.loads(sample[0][8]),strict=True)),arms=measurements))
    changes={}
    for policy in ARMS[1:]:
        diffs=[]
        for r in rows:
            a,b0=r['arms'][policy],r['arms']['keep']
            delta={k:a[k]-b0[k]for k in FIELDS}
            delta['relative']=delta['value']-delta['red']+delta['bank']-delta['redbank']
            diffs.append(delta)
        if not diffs:continue
        agg={k:round(st.mean(r[k]for r in diffs),2)for k in ('strike','army','income','heavy','foearmy','relative','firingnow','hq')}
        changes[policy]=dict(n=len(rows),changed=sum(any(v!=0 for v in r.values())for r in diffs),
             up=sum(r['strike']>0 for r in diffs),down=sum(r['strike']<0 for r in diffs),mean=agg)
        print(policy,changes[policy])
    if not partial:arena.write(root/'analysis.json',dict(rows=rows,changes=changes))
if __name__=='__main__':
    if sys.argv[1]=='build':build(KEY)
    elif sys.argv[1]=='analyze':result(sys.argv[2],len(sys.argv)>3)
    else:go(sys.argv[1],int(sys.argv[2]),len(sys.argv)>3)
