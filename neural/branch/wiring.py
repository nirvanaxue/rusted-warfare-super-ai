"""Only the batch host can force a move or observe a future outcome."""
from pathlib import Path
import shutil
from ..field import change
def attach(stage,source):
    town=Path(__file__).parents[1]/'town'
    for f in ['Engagement','Maneuver']:shutil.copyfile(town/(f+'.java'),stage/(f+'.java'))
    shutil.copyfile(source/'Town.java',stage/'Town.java')
    change(stage/'Town.java','    final ArcStep duel;','    final ArcStep duel;\n    final Maneuver maneuver;')
    change(stage/'Town.java','        duel=new ArcStep(this);','        duel=new ArcStep(this);\n        maneuver=new Maneuver(this);')
    call='        if(plan!=null && plan.sea.track)army=plan.town.duel.act(c,army,seen);'
    change(stage/'CrimsonForce.java',call,call+'\n        if(plan!=null && plan.sea.track)army=plan.town.maneuver.apply(c,army,seen);')
    path=stage/'Maneuver.java'
    text=path.read_text('utf8')
    brief='false' if stage.name=='simM1' else 'true'
    text=text[:text.index('    private final MoveNet selector;')]+'''    Maneuver(Town z){
        this.z=z;
        steady=false;
        brief='''+brief+''';
        enabled=z.p.fieldTeam==Integer.getInteger("harvest.side",0);
    }
    private int choose(Engagement e){
        if(com.corrodinggames.rts.gameFramework.GameEngine.getInstance().currentTick!=25)return 0;
        ForkDriver.observe(now,e.x,e.mask,e.battle.friends,e.battle.foes);
        return ForkDriver.forced();
    }
'''+text[text.index('    List<OrderableUnit> apply('):]
    path.write_text(text,'utf8',newline='\n')
    change(path,'private void issued(){sent++;}','private void issued(){sent++;ForkDriver.sent();}')
