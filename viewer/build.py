"""Build the viewer against the project's pinned RWX desktop and the mobile replay reader."""
from pathlib import Path
import sys,os,shutil,subprocess,json
ROOT=Path(__file__).resolve().parents[1]
D=ROOT/'viewer'
LOCAL=ROOT/'.local'
JDK=Path(os.environ['JAVA_HOME'])
BASE=LOCAL/'upstream'/json.loads((ROOT/'environment.json').read_text())['rwx']['folder']
LIB=BASE/'desktop/build/headless/lib'
R=LOCAL/'watch'
MOBILE=LOCAL/'ct022-release/rwx/core/src/main'
BIN=R/'classes'
JAVA=JDK/'bin/java.exe'
JAVAC=JDK/'bin/javac.exe'
def cp(*args):return os.pathsep.join(map(str,args))
def build():
    R.mkdir(exist_ok=True)
    BIN.mkdir(exist_ok=True)
    dest=R/'data'
    dest.mkdir(exist_ok=True)
    if not (dest/'preferences.toml').exists():
        (dest/'preferences.toml').write_text('[preferences]\npreferredLocaleTag = "zh-CN"\nslick2dFullScreen = "false"\nshowBackgroundBattleDemo = "false"\nteamUnitCapSinglePlayer = "1000"\nteamUnitCapHostedGame = "1000"\nenableSounds = "false"\nautosaving = "false"\nsendReports = "false"\n','utf8')
    if 'java' not in sys.argv:
        ai=MOBILE/'java/com/corrodinggames/rts/game/ai'
        src=list((ai/'custom/training').glob('*.java'))+[ai/'strategy/AiOrders.java',ai/'strategy/AiRegistry.java',ai/'custom/CustomAiCatalog.java']
        gf=ai.parents[1]/'gameFramework'
        # Age the strategy from the original position while the new replay has its own frame zero.
        context=(ai/'strategy/AiContext.java').read_text('utf8')
        target='public int tick() { return GameEngine.getInstance().currentTick; }'
        if context.count(target)!=1:raise RuntimeError('Unknown AI context')
        (R/'AiContext.java').write_text(context.replace(target,
            'public int tick() { return Integer.getInteger("ct.continuedTick",0)+GameEngine.getInstance().currentTick; }'),'utf8')
        src.append(R/'AiContext.java')
        replay=(gf/'ReplayEngine.java').read_text('utf8')
        k='replayCommand.command = command.cloneCommand();'
        if replay.count(k)!=1:raise ValueError("unexpected recorder")
        (R/'ReplayEngine.java').write_text(replay.replace(k,'io.github.rwx.watch.Lesson.note(command,i);\n            '+k),'utf8')
        src.extend([R/'ReplayEngine.java',gf/'ReplayWriter.java',D/'Lesson.java'])
        # The desktop viewer owns pause and save. Do not leave the embedded HUD's
        # menu or its (scaled) click target over the battlefield during takeover.
        hud=(BASE/'core/src/main/java/com/corrodinggames/rts/gameFramework/ui/GameInterfaceRenderer.java').read_text('utf8')
        marker='    void drawPauseOverlay(final float float1, final boolean boolean2) {'
        if hud.count(marker)!=1:raise RuntimeError("Unknown desktop HUD")
        (R/'GameInterfaceRenderer.java').write_text(hud.replace(marker,marker+"""
        if (this.gameEngine.replayEngine != null && this.gameEngine.replayEngine.isRecording()) {
            if (this.gameEngine.consumeKeyPress(111) && !this.gameUI.clearCurrentAction())
                this.gameUI.clearSelection();
            this.gameUI.isDraggingSelection = false;
            return;
        }"""),'utf8')
        src.append(R/'GameInterfaceRenderer.java')
        subprocess.run([JAVAC,'-J-Dfile.encoding=UTF-8','-encoding','UTF-8','-proc:none','-cp',str(LIB/'*'),'-d',BIN,*src],check=True)
        shutil.copytree(MOBILE/'resources/ct3',BIN/'ct3',dirs_exist_ok=True)
        repo=Path(os.environ['GRADLE_USER_HOME'])/'caches/modules-2/files-2.1'
        compiler=[next((repo/'org.jetbrains.kotlin'/x/'2.4.20').glob('*/*.jar'))for x in ('kotlin-compiler-embeddable','kotlin-script-runtime')]
        libs=cp(BIN,*LIB.glob('*.jar'))
        front=next(LIB.glob('desktop-*.jar'))
        subprocess.run([JAVA,'-Xmx1600m','-cp',cp(*compiler,LIB/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-jvm-target','25','-Xfriend-paths='+str(front),'-classpath',libs,'-d',BIN,D/'Render.kt'],check=True)
    if list(D.glob('*.java')):
        subprocess.run([JAVAC,'-J-Dfile.encoding=UTF-8','-proc:none','-encoding','UTF-8','-cp',cp(BIN,LIB/'*'),'-d',BIN,*D.glob('*.java')],check=True)

if __name__=='__main__':build()
