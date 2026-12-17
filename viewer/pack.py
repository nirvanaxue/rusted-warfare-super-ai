"""Local Windows installation. No signing material, credentials, or private recordings are part of the program."""
import os, subprocess,sys,zipfile,struct
from build import R,ROOT,D,BASE,LIB,BIN,JDK,shutil,Path
home=Path(sys.argv[1]).resolve()
app=home/'程序'
app.mkdir(parents=True,exist_ok=True)
for n in ['接管录像','数据导出','精彩对局','数据']:(home/n).mkdir(exist_ok=True)
java=app/'runtime/bin/java.exe'
if not java.exists():
    subprocess.run([JDK/'bin/jlink.exe','--add-modules',
        'java.desktop,java.management,java.logging,java.net.http,java.naming,java.sql,java.instrument,java.prefs,java.xml,jdk.crypto.ec,jdk.charsets,jdk.localedata,java.scripting,jdk.unsupported,jdk.zipfs,jdk.management,jdk.security.auth,jdk.unsupported.desktop,jdk.nio.mapmode',
        '--strip-debug','--no-header-files','--no-man-pages','--compress=zip-6','--output',app/'runtime'],check=True)
def copy_tree(source,dest):
    for path in source.rglob('*'):
        if path.is_symlink():continue
        if not path.is_file():continue
        target=dest/path.relative_to(source)
        if target.exists() and target.stat().st_size==path.stat().st_size and target.stat().st_mtime_ns==path.stat().st_mtime_ns:continue
        if path.suffix.lower() in {'.dpapi','.p12','.replay','.apk','.log','.jks','.part'}:raise ValueError(path)
        target.parent.mkdir(exist_ok=True,parents=True)
        shutil.copy2(path,target)
if '--update' in sys.argv:
    if not (app/'runtime/bin/javaw.exe').is_file() or not (app/'assets').is_dir() or not (app/'lib').is_dir():
        raise RuntimeError('需要先安装完整的播放环境')
else:
    copy_tree(LIB,app/'lib')
    copy_tree(BASE/'assets',app/'assets')
extra=ROOT/'.local/field_maps/assets/maps/skirmish'
for f in extra.glob('*.tmx'):
    target=app/'assets/maps/skirmish'/f.name
    if f.name.startswith(('Relief_','Civic_')) and not target.exists():shutil.copyfile(f,target)
shutil.copyfile(BASE/'LICENSE',app/'RWX-License.txt')
prefs=home/'数据/preferences.toml'
if not prefs.exists():shutil.copyfile(R/'data/preferences.toml',prefs)
staged=app/'battle.jar.tmp'
with zipfile.ZipFile(staged,'w',zipfile.ZIP_DEFLATED)as jar:
    for f in BIN.rglob('*'):
        if f.is_file() and f.suffix in ('.bin','.class','.kotlin_module') and f.stem.split('$')[0] not in ('Check','LiveCheck','TakeTest','Verify','Logo'):
            jar.write(f,f.relative_to(BIN).as_posix())
subprocess.run([java,'-cp',BIN,'io.github.rwx.watch.Logo',R],check=True)
icons=[(n,(R/('logo%d.png'%n)).read_bytes())for n in (16,32,48,64,128,256)]
ico=R/'viewer.ico'
with ico.open('wb')as fp:
    fp.write(struct.pack('<HHH',0,1,len(icons)))
    i=6+16*len(icons)
    for size,blob in icons:
        fp.write(struct.pack('<BBBBHHII',size%256,size%256,0,0,1,32,len(blob),i));i+=len(blob)
    for _,blob in icons:fp.write(blob)
compiler=Path(os.environ['WINDIR'])/'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
subprocess.run([compiler,'/nologo','/t:winexe','/optimize+','/codepage:65001','/r:System.Windows.Forms.dll','/win32icon:'+str(ico),
               '/out:'+str(app/'启动.tmp.exe'),D/'Start.cs'],check=True)
staged.replace(app/'battle.jar')
(app/'启动.tmp.exe').replace(home/'赤潮回放.exe')
if (D/'说明.txt').exists():shutil.copyfile(D/'说明.txt',home/'使用说明.txt')
print(home/'赤潮回放.exe',sum(p.stat().st_size for p in home.rglob('*')if p.is_file()))
