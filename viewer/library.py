"""Install selected verified games locally. User-provided recordings only via the explicit --personal switch."""
from pathlib import Path
import re,hashlib,json,sys,shutil
from build import ROOT
FIELD=ROOT/'runs/ct3/field'
DEST=Path(sys.argv[1])/'精彩对局'
DEST.mkdir(exist_ok=True,parents=True)
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
rows=[]
def save(f,title,tag,focus,age,markers):
    # A short native name also works when double-clicked in Explorer.
    stem=f'{len(rows)+1:02}_'+title.replace(' · ','_').replace(' ','_')
    dst=DEST/(stem+'.replay')
    if not dst.exists():shutil.copy2(f,dst)
    assert sha(f)==sha(dst)
    rows.append(stem+'='+title+'|'+tag+'|'+str(focus)+'|'+str(age)+'|'+';'.join(str(t)+':'+label for t,label in sorted(markers.items())))

def trial(group,i,title,tag):
    loc=FIELD/('town_x_'+group)/f'match-{i:04}'
    info=json.loads((loc/'audit.json').read_bytes())
    src=loc/'replays/match.replay'
    assert info['verified'] and info['replay']==sha(src)
    offset=info.get('stage',0)
    log=(loc/'engine.log').read_text('utf8',errors='ignore')
    side=info['team'];marks={}
    waves=re.findall('^X_ARC '+str(side)+r' (\d+) (\d+) ',log,re.M)
    for n,(frame,num) in enumerate(waves[:5]):
        when=max(0,int(frame)-60*offset-180)
        marks[when]='集结 '+num+' 架'
    hq=next((int(t.split()[2]) for t in log.splitlines() if t.startswith('X_ECO '+str(1-side)+' ')and int(t.split()[8])==0),None)
    if hq and hq>offset*60:marks[max(0,hq-offset*60-660)]='总部交锋'
    if not marks:marks[info['ticks']//2]='中盘'
    marks[max(0,info['ticks']-1500)]='决胜前'
    save(src,title,tag,side,offset,marks)

trial('shore',3,'海岸对峙 · 机群突袭','原局 40 分钟接手',)
trial('late',3,'熔岩网格 · 破局','完整对局 · 赤潮胜')
trial('shore',1,'海岸对峙 · 逆转','原局 20 分钟接手')
trial('island',5,'大岛 · 重坦压境','原局 10 分钟接手')
trial('late',4,'大型熔岩峡谷 · 分区清场','完整对局 · 赤潮胜')
trial('late',1,'海岛分割 · 越海进攻','完整对局 · 赤潮胜')
trial('shore',7,'海岸对峙 · 空袭失守','原局 60 分钟接手')
trial('island',7,'大岛 · 防线失守','原局 12 分钟接手')
if '--personal' in sys.argv:
    for name,title,marks in [
       ('big','大岛 · 真人进攻',{14400:'前置陆厂',25200:'重坦集结',52800:'冲击总部'}),
       ('shore','海岸对峙 · 真人防守',{14400:'防线成型',72000:'训练第 20 分',144000:'训练第 40 分',216000:'训练第 60 分',240000:'反攻'})]:
        f=ROOT/'runs/ct3/private_town'/name/'replays/match.replay'
        save(f,title,'私人原局 · 玩家对赤潮',1,0,marks)
(DEST/'目录.txt').write_text('\n'.join(rows)+'\n','utf8')
print('Library',len(rows))
