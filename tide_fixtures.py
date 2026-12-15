"""Private replay fixture builder. This module and trajectories are never included in the game."""
import shutil
import os
import hashlib
import re
import zipfile
import arena

def build_drill(directory):
    # Replay inputs belong outside the source tree. Fixture-only tests need no recording.
    source = arena.ROOT / os.environ.get('TIDE_DRILL', '.local/drill.tsv')
    if source.is_file():
        shutil.copyfile(source, directory / 'drill.tsv')

def reference(dest):
    """Compile archived policies under separate names. No reference code enters the mobile build."""
    baseline=os.environ.get('TIDE_REFERENCE','ref17')
    versions={'ref17':('0.1.7','acb1cbd75d3b3ed094f5d9402155d2e2083863ad063cfc41d6f8e9a348862f92'),
              'ref18':('0.1.8','f543880d45d1c549b9a9a83c0b92e17f8e7c559ba5494e1d4c7e59f36afb3433'),
              'ref19':('0.1.9','55e85c22faa3cd3a6a186eba0465e216df608d45486809f2feae753b1a9d2902'),
              'ref110':('0.1.10','b6a7228daf7102ea777e044054a661fd942208f02f0d9e79d6153c601065cd3c')}
    version,expected=versions[baseline]
    archive=arena.ROOT/f'.local/release-train-v{version}/Crimson-Tide-II-v{version}-source.zip'
    if not archive.exists():
        return False
    if hashlib.sha256(archive.read_bytes()).hexdigest()!=expected:
        raise ValueError(f'Bad {version} source archive')
    names=['CrimsonEconomy','CrimsonForce','TideIndustry','TidePlan','TideColumn','TideFlight']
    if baseline in ('ref19','ref110'):
        names.extend(['TideFleet','TideAirLanes'])
    with zipfile.ZipFile(archive) as z:
        for cls in names:
            file=next(k for k in z.namelist() if k.endswith('/training/'+cls+'.java'))
            old=z.read(file).decode('utf8')
            text=re.sub(r'\b('+ '|'.join(names)+r')\b',lambda m:'Ref'+m[0],old)
            if baseline=='ref110' and cls=='TideIndustry':
                shutil.copyfile(arena.ROOT/'fixtures/FortressDrill.java',dest/'FortressDrill.java')
                anchor='        boolean alert=p.baseThreat();'
                if text.count(anchor)!=1: raise ValueError('Reference industry hook changed')
                text=text.replace('final class RefTideIndustry {','final class RefTideIndustry {\n    private final FortressDrill fort=new FortressDrill();')
                text=text.replace(anchor,anchor+'\n        if (p.style.equals("bastion") && fort.opening(c,p,base,own,seen,workers,available,mines,hubs)) return;')
            (dest/('Ref'+cls+'.java')).write_text(text,'utf8')
    return True

def inject(dest):
    build_drill(dest.parent)
    shutil.copyfile(arena.ROOT/'fixtures/ReplayDrill.java',dest/'ReplayDrill.java')
    path=dest/'TrainingStrategy.java'
    s=path.read_text(encoding='utf8')
    def sub(a,b):
        nonlocal s
        if s.count(a)!=1:raise ValueError(a)
        s=s.replace(a,b)
    sub('public static int policyCode(String policy) {','''private ReplayDrill replayDrill;
    @Override public void onFrame(AiContext c,float elapsed) {
        if (replayDrill!=null) replayDrill.step(c);
    }
    public static int policyCode(String policy) {
        if (policy.equals("drill")) return CODE;
        if (policy.startsWith("fixture-")) return TIDE;''')
    sub('boolean upgraded = next', '''boolean scripted = requested.equals("drill");
        if (scripted) requested="crimson:6:5:500:900";
        if (requested.startsWith("fixture-")) System.setProperty("tide.style."+team,requested.substring(8));
        boolean upgraded = next''')
    sub('if (profile.mode == Mode.LAND_RECON_COUNTER) {','''if (scripted) { replayDrill=new ReplayDrill(home,pools); return; }
        if (profile.mode == Mode.LAND_RECON_COUNTER) {''')
    for phase in ['onEconomy','onTactics']:
        a='public void '+phase+'(AiContext context, float elapsedFrames) {'
        sub(a,a+'\n        if (replayDrill!=null) return;')
    if reference(dest):
        sub('private ReplayDrill replayDrill;', '''private ReplayDrill replayDrill;
    private RefCrimsonEconomy referenceEconomy;
    private RefCrimsonForce referenceForce;''')
        sub('if (policy.equals("drill")) return CODE;', '''if (policy.equals("drill")) return CODE;
        if (policy.equals("ref17")) return TIDE;''')
        sub('TidePlan plan = upgraded', '''if (requested.startsWith("ref17")) {
                RefTidePlan archive=new RefTidePlan(home,center,pools,islandOpening,team);
                referenceEconomy=new RefCrimsonEconomy(home,center,pools,archive);
                referenceForce=new RefCrimsonForce(home,center,pools,landmarks,archive);
                return;
            }
            TidePlan plan = upgraded''')
        sub('if (crimson != null) {','''if (referenceEconomy!=null) {
            var seen=context.visibleEnemies();
            referenceEconomy.update(context,own,seen);
            if (context.tick()>=peaceTicks) referenceForce.update(context,own.stream()
                    .filter(TrainingStrategy::combat).toList(),seen);
            return;
        }
        if (crimson != null) {''')
        sub('if (crimson != null) return;', 'if (crimson != null || referenceEconomy!=null) return;')
        s=s.replace('"ref17"', '"'+os.environ.get('TIDE_REFERENCE','ref17')+'"')
        if os.environ.get('TIDE_REFERENCE')=='ref110':
            sub('if (policy.equals("ref110")) return TIDE;', 'if (policy.equals("ref110") || policy.equals("bastion")) return TIDE;')
            sub('if (requested.startsWith("ref110")) {','''if (requested.equals("ref110") || requested.equals("bastion")) {
                if (requested.equals("bastion")) System.setProperty("tide.style."+team,"bastion");''')
    path.write_text(s,encoding='utf8')
