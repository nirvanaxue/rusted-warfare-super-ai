# 赤潮 III 定时预算实验

本轮截至 P3，结论和验收范围见 [训练报告](../reports/ct3-budget-01.md)。本地目录为 `E:\RustedWarfareAI`，以下命令从项目根目录运行。实验成果在 `runs/ct3`。已经跑完的赛程无需重跑。路线图中的停损条件已经触发，先使用现有录像复盘，暂停扩充训练量。

## 状态与复现

- 工作目录的运行环境见 [环境说明](README.md)。归档教师由 `.local/teachers110` 的 9 个 Java 文件按 `neural/teacher110.json` 校验，来自旧版 0.1.11 全图对照的 sources 中的 Ref*.java 和 FortressDrill.java。原始对局、完整引擎、私人资料和权重不随本次训练报告发布。
- 运行时只在批次的 lab、sources、classes 中生成预算试验类。不会自动覆盖桌面游戏或安装包。只有显式指定 --budget 的对局会采集预算时钟。外层 shadow 表示保留规则派工，--budget 参数指定预算网络的模式。
- 可直接重算现有结果。gates 会重写同名的汇总文件。先读各局 result、budget 和批次的 plan、report。任何一侧校验失败则在所有比较策略中同步排除该组正反局。训练检查点保留在 clock_m0、clock_m1、recurrent1、recurrent2，均为独立目录。正式版和默认设置未切换。
- 前置派工实验代码位于 4d95c5a；单独保存的早期移动试验使用旧派工模型，和本次预算检查点完全独立。后续发布前要重新设计手机绑定，不应把该测试包当作预算模型交付。
- 使用现有权重复核时只加载本机可信的 checkpoint.pt。联赛只读取当前批次冻结的 actor.bin，模型与引擎指纹不同则拒绝续训。固定种子按局重置，从整局首帧重新展开 GRU。不要将两个回放拼成同一记忆序列。

### 现有结果的审计

```powershell
.\neural\run.ps1 causal teachB
.\neural\run.ps1 causal budget110 --branch worker625
.\neural\run.ps1 league_audit cycle1 recurrent1
.\neural\run.ps1 league_audit cycle2 recurrent2
.\neural\run.ps1 gates b0dev dev_m0 dev_m1
.\neural\run.ps1 gates b0dev dev_r1 dev_r2
.\neural\run.ps1 receipts dev_r1 dev_r2 cycle1 cycle2
.\neural\run.ps1 diagnose b0dev dev_r1 dev_r2
.\neural\run.ps1 budget_export recurrent2 dev_r2
.\neural\run.ps1 history_check b0dev clock_m0 clock_m1 recurrent1 recurrent2
```

### 受控实验配置

以下为重现实验时在空输出目录使用的正式采样配置。首个版本 budget110 已因动作覆盖不足淘汰，worker625 使用当时相同构建。修正后的 teachB 不可与旧分支跨构建比较。重做反事实时应另开同构建的对照和干预两组。

```powershell
.\neural\run.ps1 league teachB train+dev shadow --archive --teacher110 --budget shadow --seconds 900 --seed 36018 --opponents new
.\neural\run.ps1 causal teachB
.\neural\run.ps1 recurrent m0 teachB clock_m0 --direct
.\neural\run.ps1 recurrent m1 teachB clock_m1 --direct
.\neural\run.ps1 twins bclock_twins clock_m1 --budget
.\neural\run.ps1 league b0dev dev shadow --archive --budget shadow --seconds 900 --seed 36018 --opponents new --workers 2
.\neural\run.ps1 league dev_m0 dev shadow --archive --budget greedy --seconds 900 --seed 36018 --opponents new --weights runs/ct3/clock_m0/actor.bin
.\neural\run.ps1 league dev_m1 dev shadow --archive --budget greedy --seconds 900 --seed 36018 --opponents new --weights runs/ct3/clock_m1/actor.bin
.\neural\run.ps1 league cycle1 train shadow --archive --budget sample --league --seconds 900 --seed 61031 --weights runs/ct3/clock_m1/actor.bin --frozen runs/ct3/clock_m1/actor.bin --early runs/ct3/clock_m0/actor.bin --workers 3
.\neural\run.ps1 recurrent ppo cycle1 recurrent1 --prior clock_m1
.\neural\run.ps1 league dev_r1 dev shadow --archive --budget greedy --seconds 900 --seed 36018 --opponents new --weights runs/ct3/recurrent1/actor.bin
.\neural\run.ps1 league cycle2 train shadow --archive --budget sample --league --seconds 900 --seed 61032 --weights runs/ct3/recurrent1/actor.bin --frozen runs/ct3/recurrent1/actor.bin --early runs/ct3/clock_m0/actor.bin --workers 4
.\neural\run.ps1 recurrent ppo cycle2 recurrent2 --prior recurrent1
.\neural\run.ps1 league dev_r2 dev shadow --archive --budget greedy --seconds 900 --seed 36018 --opponents new --weights runs/ct3/recurrent2/actor.bin
```

## 数据契约

每队独立，每局新建。观察帧为 25＋150k，首发、紧急和终局不足 25 帧时关闭接管。每个预算时点先按当时合法性筛选，再由模型提出至多一项购买。排队、费用和安全性在 25 帧后复查。失败归入原选择。未接管的经济回调、侦察、已有订单与战术继续由规则执行。同类中有多个执行者时优先使用规则本来选择且仍合法的执行者，否则按快照的既定顺序绑定。不会在执行失败后临时换人。

- budget.json 的 steps 每条含队伍、帧、34 维输入、10 维掩码、绑定单位、教师类型、已选类型、行为对数概率、价值、是否接管、全体合法执行者。数据中的队伍号、对象 ID、教师标签、结局、全图复盘和未来帧不进入推理。commits 记录队伍、观察帧、执行帧、类型、结果。1 为引擎已接受，0 为维持，−1 为执行失败。misses 单列窗口外或未表达的教师订单。
- 输入按 lab/Budget.java 中 x 的顺序生成。包括时间与时限、本队资金与资产估计、工人数与闲置、矿量与等级、在建数、空厂与升级量、机群、防空、当前可见敌情、最近接触年龄、基地告警、公开矿位与开局席位距离、收入与上步实际反馈。计数按代码中固定分母缩放，无跨分区标准化。原始订单记录只给离线核对。常规日志可能包含预约行为，实际订单应以 commits 和原生录像核对结果为准。
- 10 类动作依次为维持、建造者、基础拦截机、轻型武装机、重型拦截机、两栖战机、二级矿、三级矿、空厂升级、防空升级。此处网络只决定投资类型。生产者绑定和其他操作仍由规则负责。
- M0 使用 48 维 tanh 隐层，M1 使用 48 维 GRU。训练与 Java 均将 34 维观察和 10 维掩码拼接。整局展开，每局独立清零，补齐项不计损失。BC 对不重复的可选时点做加权交叉熵，付费类别权重 5。PPO 使用完整新采样批次，γ 为 1，GAE λ 为 0.97，学习率 0.0003，裁剪 0.2，熵系数 0.01，4 轮更新，经验 KL 超过 0.015 时提前结束。采用整局批处理，未启用截断序列和预热片段。
- checkpoint.pt 保存网络和优化器、随机状态与来源哈希。step.onnx 固定批量 1，输入 features、legal、prior，输出 scores、value、state。按局重置 prior，不能重复使用上局末帧的状态。
