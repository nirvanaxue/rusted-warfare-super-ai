# 铁锈战争超级 AI 训练环境

在独立的 Windows RWX 无头进程里跑本地 AI 对 AI。项目以固定版本的引擎、规则和种子作对照，保留每局的结果与原生回放。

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
```

`stop` 停止派发新场次，允许在跑实例完成并写入回放。`resume` 沿用原计划，跳过成功的场次并补跑错误场次。续跑要求引擎与依赖的指纹一致。每次运行可设独立时间预算，单局另设防挂死上限。

引擎使用 [固定 RWX-Agent 提交](https://github.com/KKTQawa/RWX-Agent/commit/a3e585da8bc2e11258d2395dbf4806dcfda57df1) 的本地房间、AI 注册与录像实现。版本和校验值见 `environment.json` 与 `upstream-files.tsv`。Windows 上用已校验的 Gradle Wrapper 对应发行包构建 `:desktop:headlessDist`。也可通过 `-RwxArchive` 指定同一提交的 ZIP。安装产物在 `.local/`，每局的配置、结果、回放和进程日志在 `runs/`。

## 对局口径

- 1v1，双向换出生侧。双方收入 1.0、原生视线迷雾、相同初始资金与单位设置。候选仅使用本队单位、可见敌军、侦察记忆和地图资源点。策略通过原生命令队列建造、生产、移动及攻击。
- 固定对手为同收入 Impossible、快攻和龟缩爆兵。候选以已冻结的共同赛程比较，只有总胜场增加且三个对手分别无回退时才替换基线。超时保留为独立结果。留出地图不参与选优。
- 后期场景先让双方按正常收入发展八分钟，再开放主动进攻。结果记录第八分钟的双方单位数，便于区分成熟防线与早期崩盘。
- [VastSky09 1.15 资料库](https://github.com/VastSky09/rusted-warfare-115-database/commit/6fc4c3491874512ee764aae0e1cf459501bb9ac5) 为 T1 坦克、火炮、采集器和科技链提供静态核对。指令是否可用及资源是否够用由游戏动作接口实时验证。Steam 工坊 [harder AI](https://steamcommunity.com/sharedfiles/filedetails/?id=3459364672) 供行为研究，采用该模组的对局应使用独立赛程。

## 备份内容

项目配置、源码、报告和许可随 Git 跟踪。Steam 文件、原始回放、日志、SDK、依赖和本机设置不进入远端。引擎适配遵循上游 AGPL-3.0 许可证。资料库数据归其作者并采用 CC BY 4.0。

在已授权的项目账号下，`uv run --python 3.12 --offline python backup.py --tag env-v0.1` 将已提交的 Git 树备份至私有远端，并验证远端提交和标签。脚本通过已登录的 GitHub CLI 使用 Git 对象 API。
