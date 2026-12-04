# 如何继续演化候选

1. 从 GitHub 的 `xingtong/arena-rebuild` 分支开始。历史标签不改，默认真人对局仍使用历史冠军。先看 [结论索引](../reports/rebuild/README.md)，避免重复已失败的路线。
2. 在 `overlay/core/.../custom/training/` 给假设独立的命名与开关。只读己方单位、当下可见接触与公开地形；派发原生游戏命令。把回放诊断写到比赛结束后的读取器，不给策略看全局回放状态。
3. 构建后先跑测试和来源核查：
   ```sh
   python3 bootstrap_linux.py --offline
   python3 -m unittest discover -s tests -v
   python3 arena_engine_provenance.py
   ```
   首次没有缓存时构建不加 `--offline`，依赖与上游锁定；Windows 有仓库的 PowerShell 构建入口，但这轮 GUI 没验收。
4. 用同一 seed、对手、地图和倍率换边。优先做一个因素的开发对照，不把游戏时长窗口当作主成绩。
   ```sh
   python3 arena_duel.py --run my-change --candidate arena-intercept --candidate arena-amphibious --opponent impossible --seed 29 --wall-seconds 115 --workers 4
   python3 arena_ablation.py runs/my-change/duel-results.json --candidate arena-intercept --baseline arena-amphibious --opponent impossible
   ```
5. 预先锁测试地图和种子，再跑正式。保存 manifest、逐局结果、校验和和少数可点开的原生样本；报完整换位块、未核验原因及分地图结果，而非只列分数高的图。
   ```sh
   python3 arena_duel.py --config training-water-transfer.json --split holdout --run frozen-transfer-copy --candidate arena-amphibious --candidate arena-resolved --opponent land-mech-room:6:5:500:900 --wall-seconds 108 --workers 4
   python3 arena_holdout_report.py runs/frozen-transfer-copy
   ```
6. 如需确认机制，用 `arena_replay_insights.py` 生成原生时间线，再用 `arena_factory_story.py` / `arena_water_trace.py` 查施工或渡水；若当前浏览器下载的样本要校验，先用 `arena_verify_published.py` 核对原始字节和原生回放。结果只代表被验证的场景和对手。编译与新测试共用引擎锁，遇到锁不得强制覆盖。

## 多样化对手池

已实际有不同架构候选时，用有预算的两侧联赛分配开发局，不消耗冻结场景：

    python3 arena_league.py --config training-league-pilot.json --run pool-1 \
      --candidate arena-amphibious --candidate arena-intercept \
      --opponent land-mech-room:6:5:500:900 --opponent impossible --opponent arena-resolved \
      --pairs 8 --deadline <本次试验带时区的结束点>

每格先换位一次，再根据前面输在谁手里选下一对。见 [联赛口径](LEAGUE.md)。首次试运行等原生对照落地后再把状态写成已验证。

## 正式候选的信息边界

锁定 RWX 的 AiContext.visibleEnemies 用作用侧的雾过滤，不取人类当前视角。AiContext.canReach 到原生 AIController.isPathPossibleBetweenPoints，再读 PathCostMap.g；该连通分组由仅基于地图图层的 PathCostMap.d 静态代价生成，与动态建筑占用层 PathCostMap.e 分离。建造前另要求当前队伍能看见目标周围足迹范围，再走原生命令。后验的两个 ReplayAudit 读取全局属于独立复盘，不在任何正式候选回调中运行。上面是针对这些代码路径的源码审计，不等于证明原版引擎所有间接可观察量都没有信息泄露。

## 云环境可恢复的对照

新批次可以加 --interleave，把同地图、种子、收入和对手的双方、各候选排在一起，降低中途资源截止时只测了某一臂的风险。若批次异常中断，用同样的全部参数追加 --resume。只恢复使用新格式启动、且引擎指纹、评测脚本、配置、计划和截止时间完全一致的批次；已完逐局结果和原生回放哈希必须原样可验证，不覆盖终版，未完成目录单独归档。环境若彻底丢失仍以已提交证据为准，这个机制不凭空恢复不存在的回放。

[本轮原生中断复验](../reports/rebuild/resumable-native-diagnostic.json)：第一盘写入后终止自己的诊断进程，原有逐局行和原生回放 SHA-256 不变，第二盘未完成的目录原样移入中断区，恢复后八个原生回放均通过。90 秒是诊断窗口，八盘未产生正式胜负。

当自然局迟迟没有裁定时，可在开发用例打开 --progress-audit：裁判每 3600 帧写一次观察行，保留当时视野、剩余建筑、机动编成和离对方出生地的距离。它不改变游戏步骤、不判胜负、比赛策略不读取该文件。若最终墙钟中断，可用原生进度区分「仿真没动」「两方仍在交战」「已经不接触但也没有结束」，再设计一个验证，不靠拉长限时提升分数。

纯诊断工具 arena_stalemate_probe.py 从旧批次挑选前两个不同条件的墙钟无结果场景，重新采集一份裁判局部状态，保留旧场和重放实验；不把复测变成自动补分，也不因过程军力领先而计胜。

从支持源证明的 Linux 构建开始，编译成功后将实际安装的覆盖源码哈希、原生策略注册文件哈希与这一份引擎 JAR 指纹绑定；评测用对应戳，不用活动分支在开跑时的 HEAD 冒充实际编译状态。若戳缺失或引擎指纹不符，则明示未证明，不用旧戳替代。

有截止时间或可能中断的多地图、多对手测试可选 --balanced-prefix。每个同种子、同地图、同收入的候选换位块保持完整，并按地图/对手轮流取第一个条件，再取下一层。投放顺序不看结果；已完成的前缀仍不是整个冻结集，不可拿偏覆盖的前缀取代完整成绩。

回放清单统一以回放目录为相对路径。可离线核对归档容器：`(cd reports/rebuild/replays && sha256sum -c SHA256SUMS.txt)`。压缩档在 Python 原生回放检查器中另外校验解压后的字节；容器或内容哈希正确不等于引擎回放接受。诊断用的已知分叉样本刻意另放在 `reports/rebuild/diagnostic`，不混进已核验回放清单。
