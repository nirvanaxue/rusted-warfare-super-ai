# 赤潮 II · 0.1.6 测试记录

2026 年 12 月 13 日。1v1，本地 RWX 1.15。每种组合互换前两个出生点，双方起资各 4,000，房间基础收入 2.5 倍，视线迷雾，无禁战期。当前地图自带的起始单位予以保留。

## 正式赛程

每行的结果依次为胜、负、超时。平局为零。原版赤潮指 0.1.5。RWX High 和 AI_S 使用各自原有逻辑，收入系数均为 1。各组单独使用一个固定房间种子，原生对手仍有独立随机性。

| 组别 | 地图数 | 对手 | 种子 | 胜 / 负 / 超时 | 录像通过 |
|---|---:|---|---:|---:|---:|
| 挑战档 | 49 | 原版赤潮、RWX High | 51419 | 196/0/0 | 196/196 |
| 同经济 | 49 | 原版赤潮 | 51419 | 77/19/2 | 98/98 |
| 额外压力测试 | 12 | 原生 Impossible，收入系数 3.7 | 53489 | 11/3/10 | 23/24 |

挑战档每张地图 4 局，上限 30 模拟分钟。23 张预留地图在本轮调整策略时未使用，共 92 局。其余 26 张图用于开发。所有全图挑战局的开局第 20 帧都记录到 AI 资金 4,033.75，普通方 4,022.50。该时点双方都还没花钱，增量之比为 1.5。

人机强度有边界。测试只覆盖内置遭遇战地图、固定对手、1v1 和前两个出生点。未覆盖全部出生组合、自定义模组、多人混战或各种真人操作。压力组的对手有更高收入，单局上限 25 模拟分钟。

## 收入和策略分别比较

在 Fire Bridge、Lake、Islands、Volcano 上，分别对 AI_S、早空袭、地面快攻和积累爆兵脚本换边对打。每组 32 场，种子 52057，上限 1,400 模拟秒。

| 策略 | AI 收入系数 | 胜 / 负 / 超时 | 录像通过 |
|---|---:|---:|---:|
| 0.1.5 | 1 | 27/1/4 | 32/32 |
| 0.1.5 | 1.5 | 26/1/5 | 32/32 |
| 0.1.6 | 1 | 31/0/1 | 32/32 |
| 0.1.6 | 1.5 | 32/0/0 | 32/32 |

## 逐图结果

地图分类按本局本队的陆路连通性判定。两侧可能有不同的通行条件。每个格子为胜 / 负 / 超时。

| 地图 | 样本 | 挑战档对旧版 | 挑战档对 High | 同经济对旧版 |
|---|---|---:|---:|---:|
| [p2]Beach landing (2p) [by hxyy] | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p2]Big Island (2p) | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p2]Dire Straight (2p) [by uber] | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p2]Fire Bridge (2p) [by uber] | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p2]Hills (2p) [By Tstis & KPSS] | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p2]Ice Island (2p) | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p2]Lake (2p) | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p2]Small Island (2p) | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p2]Two cold sides (2p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p3]Hercules (2vs1p) [by uber] | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p3]King of the Middle (3p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]Depth charges (4p) [by hxyy] | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]Desert (4p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]Ice Lake (4p) [by hxyy] | 预留 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p4]Island freeze (4p) [by hxyy] | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p4]Islands (4p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]Lava Maze (4p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]Lava Vortex (4p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]Magma Island (4p) | 预留 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p4]Manipulation (4p) [By Tstis] | 开发 | 2/0/0 | 2/0/0 | 0/2/0 |
| [p4]Nuclear war (4p) [by hxyy] | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p4]RWX Circle Control Test (4p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p6]Crossing (6p) | 开发 | 2/0/0 | 2/0/0 | 0/2/0 |
| [p6]Shore to Shore (6p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p6]Valley Pass (6p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Bridges Over Lava (8p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Coastline (8p) [by hxyy] | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Huge Subdivide (8p) | 开发 | 2/0/0 | 2/0/0 | 1/0/1 |
| [p8]Interlocked (8p) | 预留 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p8]Interlocked Large (8p) | 预留 | 2/0/0 | 2/0/0 | 1/0/1 |
| [p8]Isle Ring (8p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Large Ice Outcrop (8p) | 预留 | 2/0/0 | 2/0/0 | 0/2/0 |
| [p8]Lava Bio-grid(8p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Lava Divide(8p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Many Islands (8p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Random Islands (8p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Tornado eye (8p) [by hxyy] | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Two Sides (8p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [p8]Volcano (8p) | 开发 | 2/0/0 | 2/0/0 | 1/1/0 |
| [p8]Volcano Crater(8p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Crossing Large (10p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Enclosed Island (10p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Kingdoms (10p) [by Vulkan] | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Large Lava Divide (10p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Many Islands Large (10p) | 开发 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Two Sides Remake (10p) | 开发 | 2/0/0 | 2/0/0 | 0/2/0 |
| [z;p10]Two Large Islands (10p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Valley Arena (10p) [by uber] | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |
| [z;p10]Wetlands (10p) | 预留 | 2/0/0 | 2/0/0 | 2/0/0 |

## 回放复核

Beach landing 的初次挑战档回放有 3 份校验不一致。同一画面出现不同路径的第一处样本是水面单位，回放刚读入存档时没有刷新水面通行空间。修复仅在回放读取第 0 帧执行，未改对战指令、资金和校验项。全部 196 份挑战录像再次使用修复后的读取器复核，录像哈希与原文件一致。

安卓移植使用相同的策略源码，并适配旧版系统缺少的 Java 集合接口。Android 13 x86_64 模拟器实测了 Big Island 同经济开局和 Dire Straight 挑战档，分别取得 6 条和 721 条指令的可校验回放。最终修复包又在 Beach landing 完成 4 分 54 秒的功能测试，18,397 帧、392 条指令，电脑端原生校验通过。模拟器测试没有计入上表，也没有将这些测试当作真人对战。尚未实测 ARM 真机。

额外压力组的 Kingdoms 出生点 1 对局在第 77,150 帧出现校验偏差，这局按引擎结算记为超时，不能用于逐帧推断。

## 复现入口

先执行项目的 bootstrap.ps1。以下命令从项目目录运行，输出目录名需唯一。时间上限按每秒 60 帧计算。逐局种子、出生侧、结果和原始录像哈希见 [汇总数据](tide-v016.json)。

~~~powershell
uv run --offline --python 3.12 python -X utf8 tide_benchmark.py maps-repeat --maps all --policies plus --against old,rwx-high --seconds 1800 --seeds 51419 --workers 6 --verify
uv run --offline --python 3.12 python -X utf8 tide_benchmark.py equal-repeat --maps all --policies new --against old --seconds 1800 --seeds 51419 --workers 5 --verify
uv run --offline --python 3.12 python -X utf8 tide_benchmark.py pairs-repeat --maps 3,6,15,38 --policies old,subsidy,new,plus --against rwx-s,air-raid,ground-rush,boom --seeds 52057 --seconds 1400 --workers 3 --verify
uv run --offline --python 3.12 python -X utf8 tide_benchmark.py stress-repeat --maps 3,4,6,8,15,22,23,24,28,31,42,46 --policies plus --against native-max --seeds 53489 --seconds 1500 --workers 2 --verify
~~~

下一轮优先对照同经济下双侧失利的四张图，分别检查首批外矿存活率、第一台主力完工时间、机群脱离防空区后重新出击的时间。以两侧都改善且跨图对照不倒退作为筛选依据。
