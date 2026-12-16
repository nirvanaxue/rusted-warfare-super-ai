"""Generated sources are local to each batch. No changes to Steam or the phone build."""
from pathlib import Path
import shutil


def capacity(folder,count):
    # Count the current two-hour round, including intermediate builds and model snapshots.
    used=sum(p.stat().st_size for sub in (folder,folder/'build',folder/'weights') for z in sub.glob('sea_*')
             for p in z.rglob('*') if p.is_file())
    if used+count*5*2**20>=15*2**30 or shutil.disk_usage(folder).free<20*2**30:
        raise RuntimeError('Storage review required before collecting further games')


def install(out,change):
    for p in Path(__file__).parent.glob('*.java'):
        if out.parent.name in ('sea_flow','sea_replica') and p.name in ('Contest.java','Operations.java'):continue
        shutil.copyfile(p,out/p.name)
    plan=out/'TidePlan.java'
    change(plan,'    final int fieldTeam;', '    final Maritime sea;\n    final int fieldTeam;')
    change(plan,'        fieldTeam=team;', '        fieldTeam=team;\n        sea=new Maritime(team,home,center,pools);')
    change(out/'WorkPlan.java','if (key.startsWith("net")','if (key.startsWith("sea")) continue;\n                    if (key.startsWith("net")')
    econ=out/'CrimsonEconomy.java'
    change(econ,'            plan.observe(c, own, seen, mines);','''            plan.observe(c, own, seen, mines);
            plan.sea.collect(c,plan,own,seen);''')
    change(econ,'        best.worker = lead.objectId;','''        if(plan!=null)plan.sea.dispatch(c,lead,best.at);
        best.worker = lead.objectId;''')
    change(econ,'                s.retry = now + (w == null || ambush ? 2300 : 1000);','''                if(plan!=null)plan.sea.cancel(c,s.worker,w==null?"lost":s.occupied?"occupied":ambush?"risk":"expired");
                s.retry = now + (w == null || ambush ? 2300 : 1000);''')
    if (Path(__file__).with_name('experts.py')).exists():
        from .experts import install_experts
        install_experts(out,change)
