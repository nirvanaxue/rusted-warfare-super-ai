# 赤潮 III 训练入口

最新一轮使用原生存档重复续打，比较同一局面的不同命令。[分支训练方法](branch/README.md) · [试打结果和限制](../reports/tide-v024.md)

**前期记录**　[赤潮训练与评估](../reports/ct3-contact.md) · [复核办法](advance/README.md) · [使用说明](../reports/tide-v022.md)

[上轮基地布局、补防与集结](../reports/ct3-town-04.md) · [上轮复现实验](town/README.md)

[海陆训练与跨区选矿](../reports/ct3-sea-03.md) · [海图交互复盘](../reports/ct3-sea-review.html) · [跨区选矿复现](SEA.md)

[上一轮长局、反攻和封存评估](../reports/ct3-field-02.md) · [经济任务接口](FIELD.md) · [定时预算训练与检查点](BUDGET.md)。以下为先前的派工实验。

当前工作区在 `E:\RustedWarfareAI` 的 `neural` 分支。旧训练目录与 Steam 安装保留原样。桌面 0.1.11 的规则仍是默认，只有无头对局显式传入某一队的实验参数时才加载该队模型。模型、日志、真实对局资料、编译副本都留在本机。

## 从现有工作区运行

在项目根目录打开 PowerShell。控制端使用 uv 管理的 Python 3.12，游戏使用本地锁定的 RWX 无头包及 JDK 25。学习端使用 `.local/torch310` 的 Python 3.10、PyTorch 2.7.1+cu128、NumPy 1.26.4，导出使用 `.local/onnx310` 的 ONNX 1.17.0 和 ONNX Runtime 1.22.1。这些运行环境没有纳入 Git。运行脚本会暂时把缓存、临时文件放在 E 盘，退出时恢复进程环境。

以下为首轮实际配置。在全新输出目录按顺序执行。已有同名批次时先读报告，换用新名称并同步更新后续引用。工程测速使用 `runs/neural-p0`，其余产物在 `runs/ct3`。本机已经跑过的批次不需要重跑。

```powershell
.\neural\run.ps1 bench
.\neural\run.ps1 league shadow1 probe shadow
.\neural\run.ps1 league seats1 seats shadow
.\neural\run.ps1 league teacher1 train+dev shadow --seconds 900 --seed 36017 --opponents 'old,new'
.\neural\run.ps1 train bc teacher1 bc1
.\neural\run.ps1 twins twins1 bc1
.\neural\run.ps1 league roll1 train sample --seconds 900 --seed 50001 --opponents 'old,new,frozen' --weights runs/ct3/bc1/actor.bin --frozen runs/ct3/bc1/actor.bin
.\neural\run.ps1 train ppo roll1 ppo1 --prior bc1
.\neural\run.ps1 league reference test shadow --seconds 900 --seed 84119 --opponents 'old,new'
.\neural\run.ps1 league bc_test test greedy --seconds 900 --seed 84119 --opponents 'old,new' --weights runs/ct3/bc1/actor.bin
.\neural\run.ps1 league ppo_test test greedy --seconds 900 --seed 84119 --opponents 'old,new' --weights runs/ct3/ppo1/actor.bin
.\neural\run.ps1 export bc1 --live bc_test
.\neural\run.ps1 export ppo1 --live ppo_test
.\neural\run.ps1 review reference bc_test ppo_test
.\neural\run.ps1 league route_control dev greedy --seconds 900 --seed 36017 --opponents 'old,new' --weights runs/ct3/ppo1/actor.bin
.\neural\run.ps1 league route_mask dev greedy --seconds 900 --seed 36017 --opponents 'old,new' --weights runs/ct3/ppo1/actor.bin --route
.\neural\run.ps1 review route_control route_mask
```

首轮权重和原型赛程对应本地提交 `4d95c5a`。路线对照为后续的独立构建，原模型权重保持冻结。修改过 Java 后需要为新训练批次重新生成教师数据，避免跨构建混用。已有的两个路线对照可直接运行 review 汇总。详见 [首轮学习报告](../reports/ct3-m0-01.md)。

- 中断后先确认已没有工作进程在写同一批次。给原始 league 命令追加 `--recover`，复用已完成的原生结果并检查地图、构建、对手与模型。恢复时的耗时单独记录。任何命令总数与录像尾部不一致的对局均隔离。复核依赖原始录像、引擎日志和校验日志，切勿清理。
- `old` 为 `crimson:6:5:500:900`，`new` 为 0.1.11 的 `crimson-ii`，`frozen` 为固定贪心神经对手。先跑同经济，双方初始资金 4000，房间收入均为 2.5 倍，单方补贴均为 1，视线迷雾。使用 `--income 1` 单独开标准收入批次。当前任务时限 900 秒。不能将超时转成胜利。
- `maps.json` 锁定 49 张地图的哈希、已知近似家族和分区。30 张训练、9 张开发、10 张留测。规则时代看过这些地图。留测集只用于冻结模型的一次配对比较。之后若按留测结果调参，需另找独立的测试地图。
- 另做一次 PPO 迭代时必须以本轮导出的 actor.bin 重新执行 sample 并传入对应的 --prior。每批开始前复制权重，完成后核对 SHA-256。已有轨迹不能给新策略再做在线更新。

## 接管范围与数据契约

保留首发派工。旧规则产生空闲建造者与可争取矿位的候选。按原经济回调同步打分，网络只选择一对建造者和矿位。已有任务、采矿预算、危险区、通路与建造合法性仍由规则负责。路线二次检查失败时保持原重试行为，记录失败且不改选。通过检查仅表示分配任务，矿建好与否还要看后续。暂没有等待、升级、产能和防守预算候选，也没有循环记忆和手机端异步延迟。

训练数据以事件保存。每条为 [队伍、帧、教师索引、已选索引、通过路线检查、所选动作对数概率、选择耗时纳秒、候选列表]。候选依次记录工人编号、矿点横纵坐标、Java 打分、30 个可观察特征。模型仅读取最后 30 个浮点数。特征次序和归一化见 export.py 及模型目录的 export.json。距离采用游戏世界单位。准备界面公开的对手席位由赛程传入，开局只查静态 TMX 标记，标记缺失、歧义或与己方出生点不符时视为未知。敌方动态单位来自本队视野或已见记录。

每个候选共享 30→64→1 的 tanh 评分器。变长候选按有效项计算一次 softmax。ONNX 以 48 行分块，丢弃填充再全局归一化。部署用 actor 共 1920 个参数，独立的价值网络只参与 PPO。模型拒绝错误的权重格式。缺失或损坏时回到规则，联赛拒收有接管日志的对局。

模仿学习排除首发、强制动作和未通过路线复核的示范。按无序候选特征去重，用开发集交叉熵选检查点。强化学习保留被拒绝的自由选择。终局胜负分别为 +1 和 −1，平局和限时结束为 0。使用事件级 GAE，γ 为 1，λ 为 0.97。四轮全批 PPO，学习率 0.0003，裁剪 0.2，熵权重 0.01，KL 超过 0.015 提前结束。每次更新前重算动作概率并核对 Java 日志。每局独立重置，单学习方与冻结对手对战。

## 继续方向

优先比较选择前检查路线与现有选择后检查，尤其观察 Nuclear war 的重复派工。随后加入抢矿受阻时的等待、周边建造、预留资金和增派工人等真实选择。对抗实验覆盖提前侦察和防御、巡逻助建、争夺矿点、分兵和合兵、海军开局及两栖切换。用换边对照检查对局收益、完工时间和闲置资金，再扩大网络权限。手机端必须单独核对推理、整局性能、断网、回退与回放。
