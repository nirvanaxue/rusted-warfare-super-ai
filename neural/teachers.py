"""Build the archived 0.1.10 and 0.1.11 teachers in a private training tree."""
from pathlib import Path
import shutil
import hashlib
import json
import tide_benchmark as b

ARCHIVE=b.ROOT/'.local/teachers110'


def generate(root):
    out=root/'lab'
    out.mkdir()
    for p in b.SRC.glob('*.java'):
        shutil.copyfile(p,out/p.name)
    expected=json.loads(Path(__file__).with_name('teacher110.json').read_bytes())
    for name,digest in expected.items():
        path=ARCHIVE/name
        if hashlib.sha256(path.read_bytes()).hexdigest()!=digest:
            raise ValueError('Wrong archive '+name)
        shutil.copyfile(path,out/name)

    def replace(path,pairs):
        data=path.read_text('utf8')
        for a,z in pairs:
            if data.count(a)!=1:
                raise ValueError((path,a,data.count(a)))
            data=data.replace(a,z)
        path.write_text(data,'utf8',newline='\n')

    replace(out/'TrainingStrategy.java',[
      ('private CrimsonEconomy crimson;', '''private CrimsonEconomy crimson;
    private RefCrimsonEconomy referenceEconomy;
    private RefCrimsonForce referenceForce;'''),
      ('public static int policyCode(String policy) {','''public static int policyCode(String policy) {
        if (policy.equals("ref110") || policy.equals("bastion")) return TIDE;'''),
      ('TidePlan plan = upgraded ?', '''if (requested.equals("ref110") || requested.equals("bastion")) {
                if (requested.equals("bastion")) System.setProperty("tide.style."+team, "bastion");
                RefTidePlan archive=new RefTidePlan(home,center,pools,islandOpening,team);
                referenceEconomy=new RefCrimsonEconomy(home,center,pools,archive,team);
                referenceForce=new RefCrimsonForce(home,center,pools,landmarks,archive);
                return;
            }
            TidePlan plan = upgraded ?'''),
      ('if (crimson != null) {','''if (referenceEconomy!=null) {
            var seen=context.visibleEnemies();
            referenceEconomy.update(context,own,seen);
            if (context.tick()>=peaceTicks) referenceForce.update(context,own.stream()
                    .filter(TrainingStrategy::combat).toList(),seen);
            return;
        }
        if (crimson != null) {'''),
      ('if (crimson != null) return;', 'if (crimson != null || referenceEconomy!=null) return;')])
    # Only copy the passive observation and decision hooks, preserving the original scoring function.
    current=(out/'CrimsonEconomy.java').read_text('utf8')
    obs=current[current.index('                if (expansion != null) {'):current.index('                if (cost < score) {')]
    replace(out/'RefCrimsonEconomy.java',[
        ('RefCrimsonEconomy(PointF home, PointF center, List<PointF> deposits, RefTidePlan plan) {',
         '''private final RefExpansionPolicy<Site> expansion;
    RefCrimsonEconomy(PointF home, PointF center, List<PointF> deposits, RefTidePlan plan,int team) {
        expansion=RefExpansionPolicy.open(team,plan);'''),
        ('Site best = null;', '''int teacher=-1;
        if (expansion!=null) expansion.reset();
        Site best = null;'''),
        ('                if (cost < score) {',obs+'                if (cost < score) {'),
        ('        if (best == null) return false;', '''        if (best == null) return false;
        if (expansion!=null) {
            var action=expansion.choose(teacher);
            lead=action.worker();
            best=action.site();
        }'''),
        ('best.retry = now + 1100;', '''best.retry = now + 1100;
            if (expansion!=null) expansion.trace(now,false);'''),
        ('best.worker = lead.objectId;', '''if (expansion!=null) expansion.trace(now,true);
        best.worker = lead.objectId;''')])
    cls=(out/'ExpansionPolicy.java').read_text('utf8')
    cls=cls.replace('ExpansionPolicy','RefExpansionPolicy').replace('TidePlan','RefTidePlan')
    cls=cls.replace('plan.third ? plan.rival :','').replace('bit(plan.remoteFields)','0')
    (out/'RefExpansionPolicy.java').write_text(cls,'utf8',newline='\n')
    for file in Path(__file__).with_name('lab').glob('*.java'):
        shutil.copyfile(file,out/file.name)
    replace(out/'TrainingStrategy.java',[
        ('private RefCrimsonEconomy referenceEconomy;', 'private Budget ledger;\n    private RefCrimsonEconomy referenceEconomy;'),
        ('if (requested.equals("ref110") || requested.equals("bastion")) {',
         'ledger=Budget.create(team,home,pools);\n            if (requested.equals("ref110") || requested.equals("bastion")) {'),
        ('referenceEconomy.update(context,own,seen);','''if(ledger!=null) ledger.begin(context,own);
            referenceEconomy.update(context,own,seen);
            if(ledger!=null) ledger.end();'''),
        ('crimson.update(context, own, visible);','''if(ledger!=null) ledger.begin(context,own);
            crimson.update(context, own, visible);
            if(ledger!=null) ledger.end();''')])
    for prefix in ('','Ref'):
        replace(out/(prefix+'CrimsonEconomy.java'),[
            ('c.orders().tryProduceUnit(type, p)','Budget.order(c,p,type,false)'),
            ('c.orders().tryUpgrade(u, to)','Budget.order(c,u,to,true)')])
        replace(out/(prefix+'TideIndustry.java'),[
            ('c.orders().tryUpgrade(h,null)','Budget.order(c,h,null,true)')])
    return out
