"""Private replay fixture builder. This module and trajectories are never included in the game."""
import shutil
import arena

def build_drill(directory):
    # Replay inputs belong outside the source tree. Fixture-only tests need no recording.
    source = arena.ROOT / '.local' / 'drill.tsv'
    if source.is_file():
        shutil.copyfile(source, directory / 'drill.tsv')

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
    path.write_text(s,encoding='utf8')
