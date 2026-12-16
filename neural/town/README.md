# 赤潮 III 基地规划与后期集结实验

本轮从 Android 0.2.0 对应的 `sea_inland` 策略出发，保留经济预测、任务执行与跨区选点权重。用两份经用户授权的回放学习同类建筑的布置，分别评估设施位置、实际投产、家中防御、兵力峰值和胜负。游戏按每秒 60 帧换算，下文提到的分钟均为模拟时间。

## 数据分区

原始录像与重建材料位于本机 `runs/ct3/private_town`。该目录和 `runs/ct3/field` 下的训练目录均不得公开。报告仅提取汇总统计。私有复盘页包含单位位置，不能随发布包上传。人类录像用于已授权研究，公开的安卓安装包只装入推理所需的模型。游戏内没有录像数据查询接口，候选不读取地图文件名、回放、真人指令或陪练的计划。

- Shore to Shore 与 Big Island 已经用于复盘。Big Island 由旧版未用分区转为本轮已知案例，不能再声称它对本轮候选是新地图。
- `town_ward` 是常用开发图，`town_pilot` 是自制开发布局。选择阶段固定相同的对手、房规、出生组合和种子。三个入围方案分别是后期调度、加入选址网络，以及在这两项上提前投入地面工厂。
- `town_confirmation` 是本轮独立布局。测试前 `gate.py` 按两组开发数据在 30 和 60 分钟的家族均分差选择一个候选，对最弱一项作轻度扣分。随后固定模型文件、构建、评价代码、房规、种子、对手和地图。测试结束后将本轮新图转为回归案例。用它们调整过的策略需要另外一批新地图。
- 重建局面在固定出生位上做压力测试。它们和普通起始局互相独立，不能合并计算胜率。初次从零开始模仿玩家的陪练偏弱，另保留了从中后期已成型位置接手的难局。
- 首轮未过强度要求。0.2.1 使用修正版 seaStaged。town_follow 在另外 32 张布局上同时对照 0.2.0、首轮和修正版，16 个家族分开重采样。两批地图均已查看过结果，后续只作回归使用。经典入口仍保留旧策略。

## 策略组成

`Town.java` 汇总本方和本队可见状态。`TownGrid.java` 用公开出生位连线定义前后方向，退化时只使用地图中心。制造仪有前方投影约束，另设离主基地区域的距离限制。优先沿同类建筑形成行列，给陆厂出口、矿点和工地留空间。出发前分别复查下令位置、引擎对齐后的建造原点、能见度、费用、可达性和占用。暂时失败的位置被冷却，不能把订单数当成完工数。开局首厂、海上船坞、矿点和实验工厂仍有各自的选址逻辑。

`GuardPosts.java` 和 `GuardShift.java` 按可支配收入、已有防御、已见空军和地面威胁调整建设顺序。经济不足时避免过早占用工人和资金。弥补防御缺口不要求先承受基地伤害。忙碌和未完工目标分开记录。急迫时调高当下缺少的对应防御优先级。`ReserveBudget.java` 协调建造与升级的冷却期。

`ProductionCycle.java` 将后期投入分为近矿升级、制造仪、工厂、接替部队。预留资金有期限，受压时可中止。`FleetReserve.java` 在有足够产能时留一批机动力量，集结规模随三级生产设施、已知防御和等待时间变化。路径通畅时可从侧面接近目标。受到重压、有效兵力折损过高或超出任务时间后结束额外调度。常规指挥和侦察仍然存在。

`Foundry.java`、`Muster.java` 包含更早的地面产能和不同编队方案。部分方法只在对照组启用。是否实际启用以 `android/models/manifest.json` 和 `town_protocol.json` 的字符串为准。录制型陪练和局面装载器位于 fixtures，安卓生成流程明确跳过。

## 复核方法

从 E 盘项目目录执行。第一次处理原始回放时，向 human 命令的 `--files` 依次传入原始 Shore to Shore、Big Island 路径。已有本机资料时可省略该参数。默认只检查既有文件。

```powershell
.\neural\run.ps1 town.human
.\neural\run.ps1 town.worlds
.\neural\run.ps1 test_town
.\neural\run.ps1 town.parity town_layout1 town_tutor town_rehearsal
.\neural\run.ps1 town.gate evaluate
.\neural\run.ps1 town.score town_confirmation
.\neural\run.ps1 activity town_confirmation
.\neural\run.ps1 task_audit town_confirmation --receipts
.\neural\run.ps1 town.follow evaluate
.\neural\run.ps1 task_audit town_follow --receipts
.\neural\run.ps1 town.trials
.\neural\run.ps1 town.desk --trials
.\neural\run.ps1 town.check --complete
.\neural\run.ps1 town.evidence
```

上述复查需要本地训练产物、已构建的手机版和原始回放。首次追加修正版测试用 town.follow start。town.regress 的 staged、staged_cash 和 staged_shore 子命令分别运行常用案例、5000 资金换边和中后期接手测试。接触前的迷雾复测分两步，先执行 fieldtwins town_staged_fog town_room5 projects0 --marine --town --staged，再将名称换为 town_staged_fogprobe 并增加 --probe。复查报告不含原始录像或对局日志。

训练入口为 `town.apprentice <新检查点名>`，使用 22 个特征、24 个隐藏单元和一个相对评分输出。每次选址只看之前最近的本队采样。用同一玩家曾成功建成的其他位置作为对照，剔除附近已占用的点。替代位置不保证当帧全部合法，因此结果只表示相对偏好，游戏内仍需复核所有建造条件。按采样时间连续分段，避免同批建筑跨越训练和留出段。另做按录像互换训练和验证。两场录像不能代表所有玩家。

`town.freeze` 从验证过的录像解析实际局面，记录当时的单位与建筑类型、坐标、等级、生命值、建造进度等。`town.syllabus` 只读取玩家自己的建造订单。`town.host` 编译额外的隔离测试入口。中盘接手时先原生保存并重新读入，使碰撞和对象顺序与回放一致。原生 96 协议按整数保存资金。场上既有建筑与部队的冷却、队列、载具内单位、动态迷雾记忆、之前的指挥以及真人后续决策不能完整恢复。陪练看到不同态势会采用简化行为。

早期工程试验中有 4 局重建后校验分歧，另有 4 次读档后队伍引用失效。均单独列为排除试验。另有早期重建组把续打时长误当成绝对结束时刻，导致附加任务过早停用。原结果归入 `timing_probe`。重测时按原局时间加续打时长确定新上限，`stage_clock` 字段标记为 `absolute_tick_plus_continuation`。该修正只影响带 `stage` 的测试，标准开局和手机无限时长的策略均不受影响。
