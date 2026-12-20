# 铁锈战争超级 AI · 赤潮 Crimson Tide

## 赤潮安卓版

[下载最新安卓试打包 0.2.7](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.7/RW1.15-CrimsonTide-v0.2.7.apk) · [实战测试与限制](reports/tide-v027.md) · [安卓构建](android/README.md)

赤潮提供同经济和 1.5× 两个入口，两档共用策略和离线权重。新版按公开地图和席位分工，尝试短时集火、机甲控距、岛矿防守和敌后空降。39 组探索性复测中，胜负未决从 14 / 15 / 10 变为 15 / 12 / 12，尚未证明稳定提升。

### 上一版 0.2.5

[下载 0.2.5](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.5/RW1.15-CrimsonTide-v0.2.5.apk) · [实战测试与限制](reports/tide-v025.md) · [复核方法](neural/advance/CHANNEL.md)

两档共用六个离线模型。新策略优先截断争夺矿点的施工和增援，给拆塔机群预留撤离路线。船厂可在只有一座矿时升二级，海军建造者可以从岸边拿矿。基地会为关键机枪塔和安全矿点升级留钱。试打版仍有失败和未决局。

### 上一版 0.2.4

[下载 0.2.4](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.4/RW1.15-CrimsonTide-v0.2.4.apk) · [分支训练和测试结果](reports/tide-v024.md) · [下载复盘网页](reports/ct3-branch.html) · [复核方法](neural/branch/README.md)

同经济与 1.5× 共用六个离线模型。新模型比较集火、轮换、控距、接应等动作的预计收益。资源投资优先考虑安全矿点升级。修正后在 96 场新布局对照中多赢了 7 场，60 分钟得分差的置信区间仍跨零。试打版保留完整的失利和未决记录。

### 上一版 0.2.3

[下载 0.2.3](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.3/RW1.15-CrimsonTide-v0.2.3.apk) · [实测与局限](reports/tide-v023.md) · [构建说明](android/README.md)

同经济和 1.5× 共用策略与五个离线模型。新增攻击红线方向接应、陆图重坦补充和机枪机甲对一级电磁塔的进退控制。比较结果尚未达到综合强度门槛，本次作为预发布提供。

### 上一版 0.2.2

[下载上一版](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.2/RW1.15-CrimsonTide-v0.2.2.apk) · [安装和回放](reports/tide-v022.md) · [训练记录](reports/ct3-contact.md)

游戏中只有一个赤潮 AI。主菜单选「赤潮 · 同经济」或「赤潮 · 1.5×」。两个入口使用同一套策略和五份离线模型，后者只增加 AI 的个人收入。点击「回放与分享」可以导出对局。

赤潮会把侦察到的目标交给能攻击它的部队，参考兵种、射程、剩余生命和护盾评估交战。后期机群会尝试绕开已侦察到的防空密集区，打击总部和生产设施。实战仍可能陷入僵局。各项测试和失败场景见训练记录。

## 以下为历史发布记录

### 赤潮 III · 0.2.1 安卓版

[下载 0.2.1 签名 APK](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.1/RW1.15-CrimsonTide-v0.2.1.apk) · [安装与回放](reports/tide-v021.md) · [布局学习和对照结果](reports/ct3-town-04.md) · [安卓构建](android/README.md)

主菜单选「基地规划 · 同经济」或「基地规划 · 1.5×」。两档共用一套策略，1.5× 只增加 AI 个人收入。新版本限制制造仪前置，按周边威胁补防空和地面塔，经济成型后扩大产能并组织集结。左滑菜单仍能选择「经典 0.2.0」的两个档位。回主菜单点「回放与分享」可导出录像。

32 张新布局上，0.2.1 和 0.2.0 各赢 73/128。新版海图多赢一局，陆图少赢一局。部分长局仍出现大量部队无法结束战斗的情况。

## 历史版本 · 赤潮 III 0.2.0 安卓版

[下载签名 APK](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/download/train-v0.2.0/RW1.15-CrimsonTide-v0.2.0.apk) · [本次发布说明](reports/tide-v020.md) · [训练复盘](reports/ct3-sea-03.md) · [安卓构建](android/README.md)

在主菜单点「赤潮 III · 同经济」或「赤潮 III · 1.5×」，选图后在战役室开始。两档共用同一套策略，第二档给 AI 额外 50% 收入。默认房间收入为 2.5 倍，所以第二档会显示玩家 2.5 倍、赤潮 3.75 倍。

本版把经济预测、任务选择和跨岛选矿三个模型放在手机上离线运行。海图增加早期船厂与战列舰调度，后期尝试扩产和组织侧翼反攻，纯陆图增加额外经济投资的资金限制。实测仍有部分出生位抢矿不利、后期资金积压等问题。完整测试范围见发布说明。

安装要求 Android 9 或更高版本。与 0.1.11 使用同一包名和签名，建议升级前另存重要回放。对局结束后回主菜单点「回放与分享」即可导出。新版文件名中 `CT_III_100` 为同经济，`CT_III_150` 为 1.5 倍。旧版下载入口继续保留。

## 历史版本 · 赤潮 II 0.1.11

[下载 0.1.11](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/tag/train-v0.1.11) · [本版复盘与对照](reports/tide-v0111.md) · [安卓构建说明](android/README.md) · [全部历史版本](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases)

0.1.11 在家附近缺矿、陆路可达的矿点又成对分布时，提前派工争夺相邻矿位，同时保留早期空中掩护。侦察到密集防御且一段时间未见机动部队压上时，机群会搜索侧翼。遇到持久封锁，赤潮会调整生产、远程支援和经济升级。若敌方转为集中空袭，优先补充拦截力量。

0.1.10 在有安全矿点、前线有兵力时为三级矿短暂留钱，遇到基地威胁会中断储蓄。陆图根据已侦察到的空中威胁补拦截机。海岛开局会给跨海工程单位留预算，避免多名工程单位同时去同一片矿区。小队可在外岛矿区附近临时护送工人，船厂遭破坏后会暂缓重建。

0.1.9 会检查海岸和海域连通性，选择合适的位置派工建造船厂。空中部队根据侦察到的防区、近期损失和矿区威胁重新选路，选择绕行、分队、集结或回防。海图开局随本地可达矿量调整。

0.1.8 会统计基地附近能够步行抵达的矿位。资源密集的岛屿会分派多名建造者抢矿，安排空中掩护，再由工程单位向其他岛扩张。普通陆地图则根据可能的出生点数量选择早期侦察或提前发展空军。

两种难度都能在开局前读图。加载地图时，赤潮读取地图标记的全部可能出生点、矿位和静态陆路，估算各出生点到矿区的路程。前两座矿优先保证生产，后续扩张时考虑绕路和争夺风险。首轮侦察后仍找不到敌方基地时，赤潮会搜索未探明的出生点。

多人地图的空位也会列入候选。赤潮只凭己方视野和侦察记忆判断哪一处有人。缺少标准总部标记的自定义地图沿用原有搜索方式。超大地图会跳过耗时的全图路程估算。

在 Android 9 及以上设备，安装 `RW1.15-CrimsonTide-v0.1.11.apk`。和旧版赤潮使用相同签名，建议更新前先另存重要回放。每场本地对局会自动录制，回到主菜单点「回放与分享」即可播放、分享或另存为 `.replay` 文件。

安卓主菜单的「赤潮 II · 1.5×」和「赤潮 II · 同经济」都先选地图，再开 1 对 1 战役室。默认房间基础收入 2.5 倍，挑战档仅将赤潮收入乘 1.5，双方起资各 4,000。旧版 AI 编号 90 保留，91 和 92 分别对应同经济和挑战档。使用独立的编号让原生回放能恢复收入规则。

Windows 可双击 [赤潮II对战.cmd](赤潮II对战.cmd) 选难度和地图。也可在构建后使用以下命令。

```powershell
uv run --offline --python 3.12 python -X utf8 play_local.py start --tide plus --income 2.5 --choose-map
uv run --offline --python 3.12 python -X utf8 play_local.py start --tide equal --income 2.5 --map "Big Island"
```

[本版分局结果](reports/tide-v0111.json) 区分 49 图换边对照与录像陪练测试。复盘练习用的 `fixtures/ReplayDrill.java` 和 `fixtures/FortressDrill.java` 只在本地测试编译时加载，真人录像与操作轨迹不随项目分发。

无头测试的 `--second-seat` 使用从零开始的编号。例如地图上的 1 号和 3 号出生位对应 `--second-seat 2`。分局结果中的 side 表示对局双方的顺序，实际出生位由 seats 给出。原生录像复盘会识别非连续的双人出生位。

## 旧版入口与兼容性

[train-v0.1.7](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/tag/train-v0.1.7) 加入了赛前地图预判，详见[测试记录](reports/tide-v017.md)。

[train-v0.1.6](https://github.com/nirvanaxue/rusted-warfare-super-ai/releases/tag/train-v0.1.6) 保留双难度、自由选图与回放分享。该版的[49 图测试和压力测试](reports/tide-v016.md)单独存档。

**train-v0.1.5** 提供真人挑战版赤潮和本地 AI 对战测试。赤潮在高收入局用轻型飞机侦察、工兵分路抢矿，再用机枪和激光机甲推进。双方使用相同的房间收入倍率，赤潮根据本队视野、已侦察的建筑位置和静态地形行动。

## 在 Windows 上挑战赤潮

使用独立 RWX 战役室，Steam 游戏和模组保持原样。源码包需要先构建，准备 PowerShell 7、Git、GitHub CLI 和 uv。在项目根目录执行以下命令。首次构建会获取锁定的上游引擎、JDK 和 Gradle。

```powershell
uv python install 3.12
.\bootstrap.ps1
.\赤潮对战.cmd
```

以后双击 [赤潮对战.cmd](赤潮对战.cmd) 即可重开。看到红方 **AI 2 - Crimson Tide** 后点「开始游戏」。默认地图为 Fire Bridge，绿方玩家出生点 1，红方 AI 出生点 2，双方各 4,000 起资、2.5 倍收入、视线迷雾。支持用 `play_local.py start --crimson --income 1` 改为一倍收入。未加 `--crimson` 时沿用 `champion.json` 的训练基线。

### 录像与赛后复盘

启动器会为下一局开启原生录像。需要自动收尾和复盘时，可在 PowerShell 中用以下命令代替双击启动器。每局使用不同的目录名。最后一条命令会等待本局结束，请保留终端并在结算后给它几秒钟保存录像。

```powershell
$run = Get-Date -Format 'duel-yyyyMMdd-HHmmss'
uv run --offline --python 3.12 python -X utf8 play_local.py start --crimson --income 2.5 --run $run
uv run --offline --python 3.12 python -X utf8 watch_duel.py --run $run
```

原生录像在 `runs/human/<局名>/replays/`，复盘在 `review/duel-review.md`。复盘先验证录像，再提取双方指令、矿位视野与部分建筑损失。符合条件的高收入对局会在隔离进程中比较首批轻型飞机的不同数量上限，最多跑 8 场短局。结果只保存在本机，实战参数保持不变。

### 测试范围

本机四组陆图测试中，赤潮共取得 94 胜，包含双方换边和不同收入。另一次预先部署防空的开发对照为 10 胜、1 负、1 超时。每批使用单个种子，固定脚本的赛果无法预测真人胜率。详见 [测试报告与复测命令](reports/crimson-20261212.md) 和 [汇总数据](reports/crimson-20261212.json)。

## 保留的训练基线

`train-v0.1.4` 默认使用 `land-mech-room:6:5:500:900`。实际房规为 2.5 倍时启用机甲推进，侦察接上机甲会合、分路护卫和持续集火。其余倍率沿用第四轮 `land-guarded`。两档均从开局正常交战，定版逐局核对了一倍快攻和水图。 [第五轮定版报告](reports/round-05-mech-advance.json)

第四轮复盘了《Ice Island》和《Big Island》的 15 局超时，新策略按原赛程重跑取得 11 胜。两批独立陆图验证覆盖六张图，均交换出生侧。八分钟发展组对龟缩爆兵的胜场分别从 1/24 增至 20/24、从 3/12 增至 8/12，直接对打合计 36/36 胜。第一批常规组双方均为 0 胜，败局从 7 局降至 4 局。补充确认的常规组从 1/12 增至 6/12。快攻通过回归检查，水图对固定脚本的 72 对结果一致。同收入 Impossible 使用批量汇总，原生随机调用会带来同房间种子下的变动。 [第四轮报告](reports/round-04.json) · [第四轮试验](reports/round-04-trial.json)

第三轮 `screened:5:5:500:900` 把《Beach landing》的 10 局历史超时转成 5 胜、5 超时，保留了《Ice Island》和《Big Island》的 15 局卡局供第四轮复盘。 [第三轮结果](reports/round-03.json) · [超时复盘](reports/round-03-review.json) · [第三轮首版试验](reports/round-03-trial.json) · [第二轮结果](reports/round-02.json) · [第一轮结果](reports/round-01.json)

`match` 和默认配置的 `train` 使用 `champion.json` 记录的策略。下列命令重跑第四轮开局防守开发赛和独立后期确认赛。

```powershell
uv run --python 3.12 --offline python land_benchmark.py development --config training-land-siege-guarded.json --run round-04-dev-repeat --workers 4 --hours 8
uv run --python 3.12 --offline python land_benchmark.py holdout --config training-land-siege-late-confirmation.json --run round-04-confirmation-repeat --candidate land-guarded:6:5:500:900 --workers 4 --hours 8
```

本机保有第二轮原始对局时，可用 `uv run --python 3.12 --offline python audit_timeouts.py` 重放 25 局，输出逐分钟采样到 `runs/round-03-review/`。

## 安装和控制

需要 PowerShell 7、GitHub CLI、Git、`uv` 与 Python 3.12。安装位置可以自选。以下命令从此项目目录运行。

```powershell
uv python install 3.12
.\bootstrap.ps1
uv run --python 3.12 --offline python arena.py check
uv run --python 3.12 --offline python arena.py match --map 'maps/skirmish/[p2]Lake (2p).tmx' --right boom --seed 7
uv run --python 3.12 --offline python arena.py train --run first --workers 4 --hours 8
```

用 `arena.py match --income 2.5` 可设置双方房间收入。真人试打可用 `play_local.py start --income 2.5`，从开局开始保存原生录像。

另开一个 PowerShell 窗口就能管理正在跑的任务。

```powershell
uv run --python 3.12 --offline python arena.py status --run first
uv run --python 3.12 --offline python arena.py stop --run first
uv run --python 3.12 --offline python arena.py resume --run first --workers 4 --hours 8
uv run --python 3.12 --offline python arena.py verify-replay --run first --match 0
```

`stop` 停止派发新场次，允许在跑实例完成并写入回放。`resume` 沿用原计划，跳过成功的场次并补跑错误场次。续跑核对引擎与依赖指纹。每次运行可设独立时间预算，单局另设防挂死上限。`verify-replay` 检查原生回放读到结束标记且校验一致。

引擎使用 [固定 RWX-Agent 提交](https://github.com/KKTQawa/RWX-Agent/commit/a3e585da8bc2e11258d2395dbf4806dcfda57df1) 的本地房间、AI 注册与录像实现。版本和校验值见 `environment.json` 与 `upstream-files.tsv`。Windows 上用已校验的 Gradle Wrapper 对应发行包构建 `:desktop:headlessDist`。也可通过 `-RwxArchive` 指定同一提交的 ZIP。安装产物在 `.local/`，每局的配置、结果、回放和进程日志在 `runs/`。

## 对局口径

- 1v1，双向换出生侧。双方收入相同，赛程按一倍或 2.5 倍设定。采用原生视线迷雾、相同初始资金与单位设置。候选仅使用本队单位、可见敌军、侦察记忆和地图资源点。策略通过原生命令队列建造、生产、移动及攻击。
- 固定对手为同收入 Impossible、快攻和龟缩爆兵。常规训练要求候选在开发赛程总胜场增加，并在开发和评估赛程均通过逐对手胜场回归。第四轮补充确认在新地图和种子上要求后期胜率至少提高 15 个百分点、至少两张图和两个出生侧有净增胜场、败局持平或减少。常规对爆兵和快攻要求胜场持平或增加、败局持平或减少。同收入 Impossible 的批量回归容许至多两局胜场下降或败局增加。超时单独统计。
- 第四轮历史后期赛程曾先发展八分钟，现阶段按开局即可交战的房规验证。
- [VastSky09 1.15 资料库](https://github.com/VastSky09/rusted-warfare-115-database/commit/6fc4c3491874512ee764aae0e1cf459501bb9ac5) 为 T1 坦克、火炮、采集器和科技链提供静态核对。指令是否可用及资源是否够用由游戏动作接口实时验证。Steam 工坊 [harder AI](https://steamcommunity.com/sharedfiles/filedetails/?id=3459364672) 供行为研究，采用该模组的对局应使用独立赛程。

## 备份内容

项目配置、源码、报告和许可随 Git 跟踪。Steam 文件、原始回放、日志、SDK、依赖和本机设置不进入远端。引擎适配遵循上游 AGPL-3.0 许可证。资料库数据归其作者并采用 CC BY 4.0。

发布脚本使用已登录的 GitHub CLI。默认检查私有仓库。使用 `publish.py --public` 可核对仓库已公开的状态，脚本不会修改仓库可见性。
