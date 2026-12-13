"""Consolidate results against each match manifest and the unmodified recorded replay files."""
from pathlib import Path
from collections import Counter
import hashlib, json, statistics, re
import arena, tide_benchmark as league
from datetime import datetime

ROOT=arena.ROOT
reports=ROOT/'reports'
dist=ROOT/'.local/ct16'
apk=dist/'CrimsonTide-1.15-0.1.6.apk'
def digest(p):
    with open(p,'rb') as fh:return hashlib.file_digest(fh,"sha256").hexdigest()
def stats(group):
    return {"games": len(group), "win":sum(x['outcome']=='win' for x in group),
            "loss":sum(x['outcome']=='loss' for x in group), "timeout":sum(x['outcome']=='timeout' for x in group),
            "draw":sum(x['outcome']=='draw' for x in group), "replay_ok":sum(x['validated'] for x in group)}
def short(group):
    z=stats(group)
    return f"{z['win']}/{z['loss']}/{z['timeout']}"
tests=arena.read(arena.RUNS/'tide-reader-check/report.json')
retest={(r["run"],r["index"]):r for r in tests["rows"]}
summary={"version":"0.1.6","android_sha256":digest(apk),"reader_build":tests['engine'],
         "pretest_map_ids":league.DEV+league.EXTRA,"holdout_map_ids":league.HOLD,
         "maps":league.MAPS,"groups":{}}
data={}
for name,count in [('maps',196),('equal',98),('pairs',128),('stress',24)]:
    root=arena.RUNS/f'tide-release-{name}'
    report=arena.read(root/'report.json'); plan=arena.read(root/'plan.json')
    assert len(report['rows'])==len(plan['jobs'])==count
    assert plan['maps']==league.MAPS and plan['fingerprint']==report['fingerprint']
    assert not plan['config']['lab'] and not plan['config']['source']
    assert summary.setdefault('match_build',plan['base'])==plan['base']
    for row in report['rows']:
        i=row['index']
        job=plan['jobs'][i]; f=arena.job(root,i)
        spec=arena.read(f/'match.json'); native=arena.read(f/'result.json')
        assert spec==job['match'] and native['status']=='valid'
        assert row['side']==job['side'] and native['map'].endswith(league.MAPS[row['map']])
        assert spec['policies'][row['side']]==league.policy(row['policy'])
        assert native['start_credits']==[4000,4000] and native['income']==2.5 and native['peace_seconds']==0
        assert native['fog']=='line-of-sight' and row['outcome'] in ('loss','win','timeout','draw')
        assert row['outcome']==('loss' if native.get('winner')==1-row['side'] else native['outcome'])
        assert native['start_units'][0]==native['start_units'][1]
        if name=='maps':
            assert row['policy']=='plus' and row['opponent'] in ('old','rwx-high')
            assert native['team_income_factors'][row['side']]==1.5 and native['team_income_factors'][1-row['side']]==1
            assert native['tick20_credits'][row['side']]==4033.75 and native['tick20_credits'][1-row['side']]==4022.5
        if name=='equal':
            assert native['team_income_factors']==[1,1] and native['tick20_credits']==[4022.5,4022.5]
        newer=retest.get(('release-'+name,i))
        row['validated']=newer['ok'] if newer else row['replay_ok']
        row['replay_sha256']=digest(f/native['replay'])
        if newer: assert row['replay_sha256']==newer['sha256']
        if name=='maps': assert newer
    rows=report['rows']
    if name in ('maps','equal'):
        assert len({(r['map'],r['side'],r['opponent']) for r in rows})==count
        assert {r["map"] for r in rows}==set(range(49))
    data[name]=rows
    summary["groups"][name]={"run":root.name,"seed":spec['seed'],"sim_seconds":spec['seconds'],
       "per_policy":{key:stats([r for r in rows if r["policy"]==key]) for key in sorted(set(r['policy'] for r in rows))},
       "holdout":stats([r for r in rows if r['map'] in league.HOLD]),"rows":rows}
summary["source_sha256"]={p.relative_to(ROOT).as_posix():digest(p) for p in [*league.SRC.glob("*.java"),ROOT/'bootstrap.ps1',ROOT/'tide_benchmark.py',ROOT/'tide_android.py',ROOT/'play_local.py']}
assert summary['reader_build']==arena.engine_fingerprint()
arena.write(reports/'tide-v016.json',summary)
lines=['# 赤潮 II · 0.1.6 测试记录','',
'2026 年 12 月 13 日。1v1，本地 RWX 1.15。每种组合互换前两个出生点，双方起资各 4,000，房间基础收入 2.5 倍，视线迷雾，无禁战期。当前地图自带的起始单位予以保留。','',
'## 正式赛程','',
'每行的结果依次为胜、负、超时。平局为零。原版赤潮指 0.1.5。RWX High 和 AI_S 使用各自原有逻辑，收入系数均为 1。各组单独使用一个固定房间种子，原生对手仍有独立随机性。','',
'| 组别 | 地图数 | 对手 | 种子 | 胜 / 负 / 超时 | 录像通过 |',
'|---|---:|---|---:|---:|---:|']
labels={'maps':('挑战档','原版赤潮、RWX High'),'equal':('同经济','原版赤潮'),'stress':('额外压力测试','原生 Impossible，收入系数 3.7')}
for name,(label,rival) in labels.items():
    g=data[name]; st=stats(g)
    lines.append(f"| {label} | {len(set(r['map'] for r in g))} | {rival} | {g[0]['seed']} | {short(g)} | {st['replay_ok']}/{len(g)} |")
lines+=['','挑战档每张地图 4 局，上限 30 模拟分钟。23 张预留地图在本轮调整策略时未使用，共 92 局。其余 26 张图用于开发。所有全图挑战局的开局第 20 帧都记录到 AI 资金 4,033.75，普通方 4,022.50。该时点双方都还没花钱，增量之比为 1.5。','',
'人机强度有边界。测试只覆盖内置遭遇战地图、固定对手、1v1 和前两个出生点。未覆盖全部出生组合、自定义模组、多人混战或各种真人操作。压力组的对手有更高收入，单局上限 25 模拟分钟。','',
'## 收入和策略分别比较','',
'在 Fire Bridge、Lake、Islands、Volcano 上，分别对 AI_S、早空袭、地面快攻和积累爆兵脚本换边对打。每组 32 场，种子 52057，上限 1,400 模拟秒。','',
'| 策略 | AI 收入系数 | 胜 / 负 / 超时 | 录像通过 |','|---|---:|---:|---:|']
for k,ver,rate in [('old','0.1.5',1),('subsidy','0.1.5',1.5),('new','0.1.6',1),('plus','0.1.6',1.5)]:
    g=[r for r in data['pairs'] if r['policy']==k]
    assert len(g)==32
    lines.append(f"| {ver} | {rate} | {short(g)} | {stats(g)['replay_ok']}/32 |")
lines+=['','## 逐图结果','',
'地图分类按本局本队的陆路连通性判定。两侧可能有不同的通行条件。每个格子为胜 / 负 / 超时。','',
'| 地图 | 样本 | 挑战档对旧版 | 挑战档对 High | 同经济对旧版 |','|---|---|---:|---:|---:|']
for i,mapname in enumerate(league.MAPS):
    a,b=[[r for r in data['maps'] if r['map']==i and r['opponent']==o] for o in ('old','rwx-high')]
    c=[r for r in data['equal'] if r['map']==i]
    assert len(a)==len(b)==len(c)==2
    lines.append(f"| {mapname[:-4].replace('_',' ')} | {'预留' if i in league.HOLD else '开发'} | {short(a)} | {short(b)} | {short(c)} |")
lines+=['','## 回放复核','',
'Beach landing 的初次挑战档回放有 3 份校验不一致。同一画面出现不同路径的第一处样本是水面单位，回放刚读入存档时没有刷新水面通行空间。修复仅在回放读取第 0 帧执行，未改对战指令、资金和校验项。全部 196 份挑战录像再次使用修复后的读取器复核，录像哈希与原文件一致。','',
'安卓移植使用相同的策略源码，并适配旧版系统缺少的 Java 集合接口。Android 13 x86_64 模拟器实测了 Big Island 同经济开局和 Dire Straight 挑战档，分别取得 6 条和 721 条指令的可校验回放。最终修复包又在 Beach landing 完成 4 分 54 秒的功能测试，18,397 帧、392 条指令，电脑端原生校验通过。模拟器测试没有计入上表，也没有将这些测试当作真人对战。尚未实测 ARM 真机。','',
'额外压力组的 Kingdoms 出生点 1 对局在第 77,150 帧出现校验偏差，这局按引擎结算记为超时，不能用于逐帧推断。','',
'## 复现入口','',
'先执行项目的 bootstrap.ps1。以下命令从项目目录运行，输出目录名需唯一。时间上限按每秒 60 帧计算。逐局种子、出生侧、结果和原始录像哈希见 [汇总数据](tide-v016.json)。','',
'~~~powershell',
'uv run --offline --python 3.12 python -X utf8 tide_benchmark.py maps-repeat --maps all --policies plus --against old,rwx-high --seconds 1800 --seeds 51419 --workers 6 --verify',
'uv run --offline --python 3.12 python -X utf8 tide_benchmark.py equal-repeat --maps all --policies new --against old --seconds 1800 --seeds 51419 --workers 5 --verify',
'uv run --offline --python 3.12 python -X utf8 tide_benchmark.py pairs-repeat --maps 3,6,15,38 --policies old,subsidy,new,plus --against rwx-s,air-raid,ground-rush,boom --seeds 52057 --seconds 1400 --workers 3 --verify',
'uv run --offline --python 3.12 python -X utf8 tide_benchmark.py stress-repeat --maps 3,4,6,8,15,22,23,24,28,31,42,46 --policies plus --against native-max --seeds 53489 --seconds 1500 --workers 2 --verify',
'~~~','',
'下一轮优先对照同经济下双侧失利的四张图，分别检查首批外矿存活率、第一台主力完工时间、机群脱离防空区后重新出击的时间。以两侧都改善且跨图对照不倒退作为筛选依据。']
(reports/'tide-v016.md').write_text('\n'.join(lines)+'\n',encoding='utf8')
for k,g in summary['groups'].items():print(k,g['per_policy'])
