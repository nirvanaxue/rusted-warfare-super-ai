"""Build the Android runtime without training-only teachers, replay readers or sampled policies."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import tempfile

from neural.fieldlab.hooks import inject
from neural.tidework.hooks import install


def change(path, before, after):
    text=path.read_text('utf8')
    if text.count(before)!=1:
        raise ValueError((path,before,text.count(before)))
    path.write_text(text.replace(before,after),'utf8',newline='\n')


def assemble(root,source,core,java):
    folder=root/'android/models'
    manifest=json.loads((folder/'manifest.json').read_text('utf8'))
    policy=(root/'android/MobilePolicy.java').read_text('utf8').replace('@ARM@',manifest['arm'])
    expected={'net0','look0','seaM0'}
    if 'seaTutor' in manifest['arm']:expected.add('urban')
    if 'seaJudge' in manifest['arm']:expected.add('clash')
    if set(manifest['arm'].split('+')) & {'seaManeuver','seaFrontline','seaMeasured','seaTeamplay'}:expected.add('moves')
    if manifest['choice']!=739:raise ValueError('Unexpected controller')
    expected.update(('intent','roles','micro','adapt','budget','step','duel','push'))
    if set(manifest['models'])!=expected or {f.stem for f in folder.glob('*.bin')}!=expected:
        raise ValueError('Unexpected deployment manifest')
    policy=policy.replace('"@NAMES@"',','.join(json.dumps(k)for k in sorted(expected)))
    policy=policy.replace('0/*@COUNT@*/',str(len(expected)))
    policy=policy.replace('/*@RANK@*/','\n                    '.join(
        'case "'+name+'" -> "@'+name+'@";' for name in sorted(expected-{'net0','seaM0','look0'})))
    for key,digest in manifest['models'].items():
        if hashlib.sha256((folder/(key+'.bin')).read_bytes()).hexdigest()!=digest:
            raise ValueError('Incorrect model '+key)
        policy=policy.replace('@'+key+'@',digest)
    with tempfile.TemporaryDirectory(dir=root/'.local') as tmp:
        if not re.fullmatch('town_roomXB?[0-9]+',manifest['build']):
            raise ValueError('Unknown deployment build')
        out=Path(tmp)/manifest['build']/'lab'
        out.mkdir(parents=True)
        for where in (source,root/'neural/fieldlab'):
            for f in where.glob('*.java'):
                if f.stem not in ('OfflineActor','DuelPractice'):
                    shutil.copyfile(f,out/f.name)
        path=out/'AiOrders.java'
        shutil.copyfile(core/java/'strategy'/path.name,path)
        change(path,'import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;',
            'import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;\nimport com.corrodinggames.rts.game.ai.custom.training.Dispatch;')
        for instruction,record in [
            ('context.command(factory).setActionId(action.getQueueId());','factory,type,"train",0,0'),
            ('context.command(unit).setActionId(action.getQueueId());','unit,null,"upgrade",0,0'),
            ('context.command(builder).setBuildTarget(x, y, type, action.getQueueSize());','builder,type,"build",x,y')]:
            change(path,instruction,instruction+'\n        Dispatch.receipt(context,'+record+');')
        change(path,'context.command(units).setRepairTarget(target);',
            'context.command(units).setRepairTarget(target);\n        for (var u:units) Dispatch.receipt(context,u,target.r(),"help",target.posX,target.posY);')
        strategy=out/'TrainingStrategy.java'
        change(strategy,'    public static final int TIDE_PLUS = 92;', '''    public static final int TIDE_PLUS = 92;
    public static final int ESCORT = 95;
    public static final int ESCORT_PLUS = 96;
    public static AiDefinition escortDefinition(boolean plus) {
        String id=plus?"rwai.escort.plus":"rwai.escort.equal";
        String rate=plus?"1.5x":"1x";
        return AiDefinition.custom(plus?ESCORT_PLUS:ESCORT,id,"赤潮 ("+rate+")",
                "赤潮（收入 "+rate+"）",()->new TrainingStrategy(id,true))
                .withIncomeMultiplier(plus?1.5f:1f);
    }''')
        change(strategy,'if (policy.equals("crimson-ii")) return TIDE;',
               'if (policy.equals("crimson-ii")) return ESCORT;')
        change(strategy,'|| policy.equals("crimson-ref-plus")) return TIDE_PLUS;',
               '|| policy.equals("crimson-ref-plus")) return ESCORT_PLUS;')
        change(strategy,'private CrimsonEconomy crimson;', 'private CrimsonEconomy crimson;\n    private Budget ledger;\n    private Dispatch dispatch;')
        change(strategy,'TidePlan plan = upgraded ?', 'dispatch=Dispatch.open(team,home,pools,center);\n            TidePlan plan = upgraded ?')
        change(strategy,'crimson.update(context, own, visible);','''if (dispatch==null) crimson.update(context, own, visible);
            else {
                try {
                    dispatch.begin(context,own,visible);
                    crimson.update(context, own, visible);
                    dispatch.finish(context);
                } finally { Dispatch.LOCAL.remove(); }
            }''')
        inject(out,change,mobile=True)
        install(out,change)
        if manifest['build'].startswith('town_'):
            from neural.town.wiring import install as city
            city(out,change,mobile=True)
            from android.precise import install as install_decisions
            install_decisions(out,change)
            change(out/'PlacementRanker.java','new java.io.FileInputStream(System.getProperty("field.net.urban"))',
                   'MobilePolicy.open("urban")')
            change(out/'ClashNet.java','new FileInputStream(System.getProperty("field.net.clash"))',
                   'MobilePolicy.open("clash")')
            change(out/'MoveNet.java','new FileInputStream(System.getProperty("field.net.moves"))',
                   'MobilePolicy.open("moves")')
            if 'moves' in expected:
                change(out/'Maneuver.java','    private int choose(Engagement e){','''    private boolean invoked;
    private int choose(Engagement e){
        if(!invoked){invoked=true;System.out.println("CT3_MOVES_READY "+z.p.fieldTeam+" "+now);}''')
            change(out/'ContactOrder.java','    boolean withdraw;', '    boolean withdraw,observed;')
            change(out/'ContactOrder.java','                    double prob=chance(g);',
                   '''                    double prob=chance(g);
                    if(model!=null && !observed){
                        observed=true;
                        System.out.println("CT3_CONTACT "+z.p.fieldTeam+" "+t);
                    }''')
            change(out/'PlacementRanker.java','        if(logged<z.now){',
                   '''        if(logged==0)System.out.println("CT3_PLOT_ACTIVE "+z.p.fieldTeam+" "+z.now);
        if(logged<z.now){''')
            change(out/'TownGrid.java','    int failures;', '    int failures;\n    boolean placed;')
            change(out/'TownGrid.java','                held.add(new Pending(q,now+1800));',
                   '''                if(!placed){
                    placed=true;
                    System.out.println("CT3_FIRST_PLOT "+z.p.fieldTeam+" "+now+" "+type.v());
                }
                held.add(new Pending(q,now+1800));''')
        change(out/'CrimsonForce.java','        if(DuelPractice.reserveTest(c,army,home))return;','')
        # The older one-shot worker selector is disabled in the registered candidate.
        change(out/'ExpansionPolicy.java','String mode = OfflineActor.MOBILE ? "greedy" : System.getProperty("ct3.mode."+team,"off");',
               'String mode = "off";')
        change(out/'TidePlan.java','third = OfflineActor.MOBILE || Boolean.getBoolean("ct3.active."+team);','third = false;')
        # Full sessions and games resumed mid-cycle have no training horizon or fixed first tick.
        d=out/'Dispatch.java'
        change(d,'horizon=Integer.getInteger("ct3.seconds",1800)*60;', 'horizon=Integer.MAX_VALUE;')
        change(d,'normalTime=Integer.getInteger("field.clock",horizon/60)*60;', 'normalTime=900*60;')
        change(d,'    int tick;', '    int tick, sampleCount, phase=-1;\n    boolean snapshot;')
        change(d,'        if ((tick-25)%150!=0) return;', '''        if(phase<0)phase=tick%150;
        snapshot=tick%150==phase;
        if (!snapshot) return;
        sampleCount++;''')
        change(d,'opponent=Boolean.getBoolean("field.quiet."+team);','opponent=true;')
        change(out/'WorkPlan.java','if ((now-25)%150!=0)return false;', 'if (!d.snapshot)return false;')
        change(out/'WorkPlan.java','if(now==25 || now+25>=d.horizon || invested)', 'if(d.sampleCount==1 || invested)')
        change(out/'WorkPlan.java','        if (choice!=0) {',
               '''        if(d.sampleCount==2)System.out.println("CT3_DECISION "+team+" "+now+" "+choice);
        if (choice!=0) {''')
        sea=out/'Maritime.java'
        change(sea,'if((now-25)%150!=0 && runs.isEmpty())return;', 'if(!Dispatch.LOCAL.get().snapshot && runs.isEmpty())return;')
        change(sea,'if((now-25)%150!=0)return;', 'if(!Dispatch.LOCAL.get().snapshot)return;')
        change(out/'CrossingNet.java','if (m.now!=25+steps*150)throw new IllegalStateException("crossing clock");',
               'if (steps==0)System.out.println("CT3_CROSS_READY "+m.team+" "+m.now);')
        change(out/'CrossingNet.java','if(logged!=m.now){',
               'if(logged==0)System.out.println("CT3_CROSS_RANK "+m.team+" "+m.now);\n        if(logged!=m.now){')
        fleet=out/'FleetChoice.java'
        change(fleet,'    int action,saveDeadline,','    boolean chosen;\n    int action,saveDeadline,')
        change(fleet,'if(m.now==950){','if(!chosen && m.now>=950){\n            chosen=true;')
        change(out/'Forecaster.java','new FileInputStream(path)','MobilePolicy.open(path)')
        for file in ['Intent.java','CrossingNet.java']:
            change(out/file,'new FileInputStream(System.getProperty("field.net."+key))','MobilePolicy.open(key)')
        change(out/'WorkPlan.java','new Forecaster(System.getProperty("field.net.look0"))','new Forecaster("look0")')
        change(out/'WorkPlan.java','new Forecaster(System.getProperty("field.net."+key))','new Forecaster(key)')
        result={}
        town_sources={v.name for v in (root/'neural/town').glob('*.java')}
        for f in sorted(out.glob('*.java')):
            text=f.read_text('utf8')
            text=re.sub(r'System.getProperty\("field.mode."\+(team|p.fieldTeam|c.team\(\).teamId),"off"\)',
                        r'MobilePolicy.mode(\1)',text)
            text=re.sub(r'Integer.getInteger\("ct3.rival."\+(team|p.fieldTeam),\s*-1\)',r'MobilePolicy.rival(\1)',text)
            text=text.replace('OfflineActor.MOBILE','false')
            text=text.replace('new ByteArrayInputStream(OfflineActor.read())','MobilePolicy.open("disabled")')
            # Do not allocate full observation or order traces during phone matches.
            if f.name!='Dispatch.java':
                text=re.sub(r'Dispatch\.report\([^;]*\);','{}',text)
            text=re.sub(r'System\.out\.println\("(?:PULSE |SEA_E |SEA_PRED |SEA_TRIP |SEA_NEAR |SEA_STOP |SEA_INDUSTRY |SEA_STAGE |SEA_CAP |SEA_LOST |SEA_GAIN |SEA_PICK |SEA_WAVE |SEA_WAVE_END )[^;]*\);','{}',text)
            result[f.name]=text
            if f.name in town_sources or f.name in ('Coast.java','CrimsonEconomy.java','CrimsonForce.java'):
                result[f.name]=re.sub(r'System\.out\.println\("(?:TOWN_|X_|R_|B_|LATE_CONTACT )[^;]*\);','{}',text)
        result['MobilePolicy.java']=policy
        return result
