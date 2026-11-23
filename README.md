# 铁锈战争超级 AI 训练环境

在独立的 Windows RWX 无头进程里跑本地 AI 对 AI。项目以固定版本的引擎、规则和种子作对照，保留每局的结果与原生回放。

## 当前默认策略

`train-v0.1.2` 使用 `screened:5:5:500:900`。陆路受限时优先发展对地空军，发现敌机后预留拦截机和防空预算。四张评估图使用四个新种子并互换出生侧。普通龟缩爆兵从 0/32 胜到 8/32，先发展八分钟的攻坚场景从 3/32 胜到 19/32，两个场景的败局均持平。胜场净增来自《Islands》和《Depth charges》，陆路连通的两张图对龟缩爆兵的胜场持平。 [第三轮结果](reports/round-03.json)

第二轮的 25 局超时均通过原生回放校验。按历史赛程重跑后，《Beach landing》原来的 10 局超时转成 5 胜、5 超时。《Ice Island》和《Big Island》的 15 局仍在时限内无法分出胜负。 [超时复盘](reports/round-03-review.json) · [第三轮首版试验](reports/round-03-trial.json) · [第二轮结果](reports/round-02.json) · [第一轮结果](reports/round-01.json)

`match` 和默认配置的 `train` 使用 `champion.json` 记录的策略。用下列命令重跑第三轮修正版的固定对照。

```powershell
uv run --python 3.12 --offline python arena.py train --config training-screened.json --run round-03-repeat --workers 4 --hours 8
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

- 1v1，双向换出生侧。双方收入 1.0、原生视线迷雾、相同初始资金与单位设置。候选仅使用本队单位、可见敌军、侦察记忆和地图资源点。策略通过原生命令队列建造、生产、移动及攻击。
- 固定对手为同收入 Impossible、快攻和龟缩爆兵。常规训练要求候选在开发赛程总胜场增加，并在开发和评估赛程均通过逐对手胜场回归。龟缩爆兵专题要求普通和后期两个场景各至少提高 15 个百分点的胜率、至少两张图和两个出生侧有净增胜场、败局持平或减少，还需通过快攻和 Impossible 回归。评估赛程用同一组配对规则验收。超时单独统计。
- 后期场景先让双方按正常收入发展八分钟，再开放主动进攻。结果记录第八分钟的双方单位数，便于区分成熟防线与早期崩盘。
- [VastSky09 1.15 资料库](https://github.com/VastSky09/rusted-warfare-115-database/commit/6fc4c3491874512ee764aae0e1cf459501bb9ac5) 为 T1 坦克、火炮、采集器和科技链提供静态核对。指令是否可用及资源是否够用由游戏动作接口实时验证。Steam 工坊 [harder AI](https://steamcommunity.com/sharedfiles/filedetails/?id=3459364672) 供行为研究，采用该模组的对局应使用独立赛程。

## 备份内容

项目配置、源码、报告和许可随 Git 跟踪。Steam 文件、原始回放、日志、SDK、依赖和本机设置不进入远端。引擎适配遵循上游 AGPL-3.0 许可证。资料库数据归其作者并采用 CC BY 4.0。

在已授权的项目账号下，`uv run --python 3.12 --offline python backup.py --tag env-v0.1` 将已提交的 Git 树备份至私有远端，并验证远端提交和标签。脚本通过已登录的 GitHub CLI 使用 Git 对象 API。
