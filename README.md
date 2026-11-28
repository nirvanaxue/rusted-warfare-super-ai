# 铁锈战争超级 AI 训练环境

在独立的 RWX 无头进程里跑本地 AI 对 AI，支持 Windows 和 Linux x86-64。项目以固定版本的引擎、规则和种子作对照，保留每局的结果与原生回放。

## 当前默认策略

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

## Linux 无头运行

需要 Linux x86-64、Python 3.12、`curl`、`tar` 和 `unzip`。首次构建下载固定 RWX 源码、Temurin JDK 25.0.5+8、Gradle 9.8.0 和上游 Gradle 依赖。工具链和构建缓存存放在 `.local/`。在支持用户网络命名空间的系统上，可用 `unshare` 在无外部网络接口的环境中运行对局。

```bash
python3 -B bootstrap_linux.py
python3 -B arena.py check
python3 -B arena.py match \
  --map 'maps/skirmish/[p2]Fire Bridge (2p) [by uber].tmx' \
  --right boom --seed 7 --seconds 1500 --income 2.5 --run linux-fire-bridge-s7
python3 -B arena.py verify-replay --run linux-fire-bridge-s7
python3 -B arena.py train --run linux-baseline --workers 2 --hours 0.03
python3 -B arena.py status --run linux-baseline
```

Linux 与 Windows 复用同一个引擎提交、策略覆盖层、赛程、结果格式和原生回放入口。Linux JDK 的发布包与 SHA-256 见 `environment-linux.json`。缓存准备后可用 `python3 -B bootstrap_linux.py --offline` 重建。短训练仍使用原计划，时间预算用完后可用 `resume` 继续。Linux 对局结果用独立运行名保存在 `runs/`。

Linux 对局仅共享 `.local/skiko-native-cache/` 中的原生运行时库缓存，偏好、临时文件、存档和回放仍逐局隔离。保留缓存可避免反复解压原生库。

## 对局口径

- 1v1，双向换出生侧。双方收入相同，赛程按一倍或 2.5 倍设定。采用原生视线迷雾、相同初始资金与单位设置。候选仅使用本队单位、可见敌军、侦察记忆和地图资源点。策略通过原生命令队列建造、生产、移动及攻击。
- 固定对手为同收入 Impossible、快攻和龟缩爆兵。常规训练要求候选在开发赛程总胜场增加，并在开发和评估赛程均通过逐对手胜场回归。第四轮补充确认在新地图和种子上要求后期胜率至少提高 15 个百分点、至少两张图和两个出生侧有净增胜场、败局持平或减少。常规对爆兵和快攻要求胜场持平或增加、败局持平或减少。同收入 Impossible 的批量回归容许至多两局胜场下降或败局增加。超时单独统计。
- 第四轮历史后期赛程曾先发展八分钟，现阶段按开局即可交战的房规验证。
- [VastSky09 1.15 资料库](https://github.com/VastSky09/rusted-warfare-115-database/commit/6fc4c3491874512ee764aae0e1cf459501bb9ac5) 为 T1 坦克、火炮、采集器和科技链提供静态核对。指令是否可用及资源是否够用由游戏动作接口实时验证。Steam 工坊 [harder AI](https://steamcommunity.com/sharedfiles/filedetails/?id=3459364672) 供行为研究，采用该模组的对局应使用独立赛程。

## 备份内容

项目配置、源码、报告和许可随 Git 跟踪。Steam 文件、原始回放、日志、SDK、依赖和本机设置不进入远端。引擎适配遵循上游 AGPL-3.0 许可证。资料库数据归其作者并采用 CC BY 4.0。

在已授权的项目账号下，`uv run --python 3.12 --offline python backup.py --tag env-v0.1` 将已提交的 Git 树备份至私有远端，并验证远端提交和标签。脚本通过已登录的 GitHub CLI 使用 Git 对象 API。

### Natural-verdict comparisons

`arena.py match` now defaults to no game-time limit and no match wall-clock deadline.
It runs until the native engine declares a winner or a draw, then checks the
native replay. Use identical maps, seeds, room settings, and swapped or matched
starting positions when comparing policies. Ongoing matches and operator stops
are not draws or losses. If the engine no longer advances or exits without a
verdict, treat that as an execution error, not a game result.

An explicit `--seconds` remains available for short observation windows and
reproducing old fixtures. A result of `timeout` in those runs means only that
there was no verdict when recording stopped. Historical `train` configurations
remain bounded for reproducibility; do not use their timeout counts as natural
verdicts. Use the uncapped match entry point for new verdict comparisons.

### Three selectable styles

- `style-air-v4`: early resource sorties plus air interception, then a missile-airship wing.
- `style-mech-v3`: field Miniguns first; only buy repair support when multiple existing mechs actually need it.
- `style-tank-v4`: heavy tank core, artillery or mobile anti-air as needed, and separate late scouting if terrain blocks the ground formations.

These are selectable alternatives, not a change to the default champion.
Use `python3 check_three_styles.py --run local-three-check` on the Linux arena
to reproduce six ordinary skirmishes, with unrestricted duration and native replay verification.
In the existing Windows duel launcher, `--style air|mech|tank` selects the corresponding profile.
The launcher argument is covered by CLI validation; desktop end-to-end startup was not retested on Windows.
See [operations and evidence](reports/three-styles-design.md).
