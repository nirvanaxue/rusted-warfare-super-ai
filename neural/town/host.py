"""Compile a local entry point for stage drills. Refresh references after native state load."""
from pathlib import Path
import os,subprocess
from ..field import b,ARENA,arena,sha
from .human import LOCAL

HOST=LOCAL/'host'


def compile_host():
    java,lib=arena.paths()
    host=b.HOME/'desktop/src/main/kotlin/io/github/rwx/headless/TrainingMain.kt'
    source=host.read_text('utf8')
    setup='        if (roleFixture != null) RoleFixture.prepare(roleFixture, engine, teams[0], teams[1])'
    if source.count(setup)!=1:raise ValueError('Unexpected entry point')
    source=source.replace('val teams = listOf(left, right).mapIndexed','var teams = listOf(left, right).mapIndexed')
    source=source.replace(setup,setup+'''
        if (roleFixture == "recorded-stage") {
            teams = listOf(0,secondSeat).map { PlayerTeam.k(it) as AIController }
            check(teams.map { it.spectatorEnergyFactor } == rates)
            engine.playerTeam = teams[0]
        }''')
    HOST.mkdir(exist_ok=True)
    out=HOST/'TrainingMain.kt'
    out.write_text(source,'utf8',newline='\n')
    repo=Path(os.environ['GRADLE_USER_HOME'])/'caches/modules-2/files-2.1'
    deps=[next((repo/'org.jetbrains.kotlin'/x/'2.4.20').glob('*/*.jar'))for x in ('kotlin-compiler-embeddable','kotlin-script-runtime')]
    cp=os.pathsep.join(map(str,deps+[lib/'*']))
    classes=HOST/'classes'
    classes.mkdir(exist_ok=True)
    libs=os.pathsep.join(str(x) for x in lib.glob('*.jar'))
    desktop=next(lib.glob('desktop-*.jar'))
    subprocess.run([java,'-Xmx1600m','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect',
            '-jvm-target','25','-Xfriend-paths='+str(desktop),'-classpath',libs,'-d',classes,out],check=True)
    arena.write(HOST/'manifest.json',dict(source=sha(host),script=sha(Path(__file__)),main=sha(out)))


if __name__=='__main__':compile_host()
