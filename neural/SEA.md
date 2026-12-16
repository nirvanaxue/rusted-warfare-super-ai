# 赤潮 III 海陆训练工作台

2026 年 12 月 16 日。目录为 `E:\RustedWarfareAI`。使用桌面 RWX 引擎，不写入正式配置。先读 [本轮报告](../reports/ct3-sea-03.md)、[机器摘要](../reports/ct3-sea-03.json)、[时间轴](../reports/ct3-sea-review.html) 和 [上一轮接口](FIELD.md)。所有可重放的原始文件均在本机 `runs/ct3/field`。

## 先区分三个模型

| 名字 | 负责什么 | 缺少什么信息 |
|---|---|---|
| `look0` | 依据视野内状态预测下一小段经济订单 | 无权查询对手资源与生产队列 |
| `net0` | 旧版 `projects0`，从当前合法的附加经济任务中挑一项，也可保留原安排 | 不接管一线每个单位的全部命令 |
| `seaM0` | 评估当前工程师去往候选异区矿点后，抵达、建成、持有的概率 | 没见过的敌方动态信息只能靠本方侦察 |

海陆联合方案为 `net0+seaPier+seaM0+seaScale+seaMass+watchdog`。`seaPier` 在可用海域和沿岸矿位满足条件时提前启动船厂，优先形成可作战的舰队。`seaScale` 在第 10 分钟后检查前线和资金，逐步增加资源制造仪、升级和产能。`seaMass` 从第 13 分 20 秒起，按己方收入、防守压力和现有设施判断是否投资高价机动部队。第 15 分钟后视可用健康单位安排侧翼队伍。首队至少要有 24 个符合条件的主力，留一个在编队外。失利后提高下一次门槛。两次未到场或实际输出过低就停止额外调度，常规指挥继续。`watchdog` 保留前一轮对长期留守的反应。对手基地只取公开的赛前出生点，后续目标按本队视野和记忆更新。

操作模块属于规则调度，候选排序和任务决策使用模型。额外协调任务不能自动归功于神经网络。具体贡献见单独关闭 `seaM0` 的同场比较。纯陆图不满足跨区或海军条件时仍可使用经济模型和后期调度。

## 跨区训练

- 地图上矿点和己方基地的陆地连通区不同才标为异区。地形可能由水、熔岩或其他障碍隔开。报告分别注明海图和全图的范围。
- 每 150 帧采一条状态，55 维状态经过线性层或单层 GRU，得到 32 维编码。拼接 9 个当前选点特征，再经 32 维隐藏层预测三种结果。候选特征来自工人到矿点的距离、周边矿点数、矿点与公开出生位的相对距离和地图中的异区、沿岸、水面比例。
- 每次派工只用该时刻或更早的快照。工程师接近目标到 165 单位内记抵达。按矿位对应最近一次已开工的任务，90 秒内投产才确认建成。投产后再观察 90 秒。明确提前丢矿计负例，对局结束导致后续状态未知时屏蔽相应标签。观察不到结果不等同于丢矿。已建成后保住 90 秒的记录按事件计，同一矿点可能反复易手。
- `CrossingNet.cost` 使用三项概率的加权和，分别占 15%、35%、50%。只调整工程师候选排序，保留占用、危险、通路和建造合法性检查。另一个开局网络 `seaNav` 仅参加开发对照。
- `sea_home`、`sea_homevariants`、`sea_basins`、`sea_experts` 构成原始数据。旧外部测试地图已降级为开发数据。内置图遵循冻结分区，旧自制图按整个家族分割。训练模型的 `metrics.json` 内含训练与验证家族、唯一样本数和报告摘要。新 80 布局从未用作这轮训练或选模数据。

## 复核与重现

在项目根目录运行下列命令。检查现有对局不必重新训练。审计程序读取固定的计划、模型和回放，刷新本机统计。完整扫描可能需要数分钟。

```powershell
Set-Location -LiteralPath 'E:\RustedWarfareAI'
.\neural\run.ps1 sea_review ppo
.\neural\run.ps1 sea_review prefix
.\neural\run.ps1 sea_review end sea_compound sea_capital2 sea_lift sea_mass sea_break sea_ice sea_latejoint
.\neural\run.ps1 sea_gate evaluate
.\neural\run.ps1 sea_calibration
.\neural\run.ps1 test_sea
.\neural\run.ps1 activity sea_confirm
.\neural\run.ps1 maritime sea_confirm sea_ablation
.\neural\run.ps1 task_audit sea_confirm --receipts
.\neural\run.ps1 sea_audit --complete --force
.\neural\run.ps1 sea_results
.\neural\run.ps1 sea_casebook
```

以下是训练命令的记录。训练器拒绝覆盖旧检查点。复用已收集的原始数据时，为复现实验另取全新的输出名。旧 PPO 的第二批轨迹只能对照当时冻结的第一批模型，不能给另一个行为策略继续训练。

```powershell
.\neural\run.ps1 harbor sea_cross sea_home sea_homevariants sea_basins sea_experts
.\neural\run.ps1 navigator sea_opening
.\neural\run.ps1 harbor_check sea_pilot sea_cases
.\neural\run.ps1 harbor_check --distance
.\neural\run.ps1 intent ppo sea_epoch1 sea_actor1 --prior projects0
.\neural\run.ps1 intent ppo sea_epoch2 sea_actor2 --prior sea_actor1
.\neural\run.ps1 field_export sea_actor1 sea_trials
.\neural\run.ps1 field_export sea_actor2 sea_trials
```

联赛使用 `field --maps sea_league --league`，种子分别为 84126 和 84127。每轮在训练分区抽 12 张水域图和 8 张其他图，各打两侧。历史池使用当轮行为模型的冻结快照，早期对手使用 `projects1`。每批 40 局全部结束后才更新，重算合法掩码和动作概率。终局胜负按 ±1，平和未决为 0。沿用前馈主策略做两批 PPO，循环模型只在跨区预测中对比。学习率 0.0003，裁剪 0.2，熵系数 0.01，梯度范数裁剪 0.5，最多四轮。两批没有稳定收益，暂不继续叠加同一训练配方。

## 测试设计与边界

- 由 `tidework/worlds.py` 在本地素材目录生成布局，固定清单 `tidework/worlds.json`。10 个地形模板各有一个预演家族，另有 4 个独立测试家族。每个家族有两种布局，改变地形细节、资源、方向及出生位。程序生成器只有 10 种，40 个家族不能代替 40 种完全无关的地图设计。
- `sea_trials` 的 8 张开发图、两侧、两个旧版和 4 个方案负责选模。`sea_gate freeze` 已写入 `sea_protocol.json`，不可覆盖。调用 `sea_gate evaluate` 复核模型、地图、对手、时钟和预先指定的比较。`sea_ablation_plan.json` 单独记录跨区模块关闭试验。若根据结果改变策略，这 80 张图以后只能做回归。
- 主测试用 `sea_flow`，可以在独立目录用 `sea_replica` 重建相同的类指纹。单局上限为 3600 模拟秒。第 1800 秒读数是主终点。输入时钟的剩余比例在 900 秒归零，绝对时间继续，调度继续。两小时难局另记。进程异常按同一计划续跑，保留错误目录，异常不计胜负。
- `sea_contest`、`sea_dispute`、`sea_operations` 及 `sea_capstone` 各自在独立构建上做同场对照。后两组使用 `sea_ops` 和 `sea_peak`。这些分支均未进入锁定的主测试。单独建塔、分散派工、提前防空、帮建、下潜、拦工人、并行扩厂和出击规模的影响分开报告。
- 原始命令、压缩校验记录、构建快照和权重留在 E 盘。所有本轮比赛均为无头测试。未做安卓实机、签名或正式发布。
- 测试结束后的 `sea_calibration` 只读取海图候选方实际派工，在同一批派工上比较两个冻结模型和训练集的距离分箱频率。成绩按有标签的派工计算，不是整场胜率。`sea_probe` 在初次接敌前进行影子评分，不负责选矿。它的命令流与 `sea_fog` 逐局一致才可用于迷雾测试。

## 独立测试后再查陆图

原方案能赢而海陆联合落败的 6 场纯陆图，首条不同命令恰好出现在 `SEA_REINVEST` 帧。用 `sea_results.first_land_difference` 按原生回放核对，记录下令前最近一次本队经济采样。这个时间关系足以定位首次干预，无法单独证明其后的整个败局只由一笔支出造成。

另编译 `sea_inland`，把相同海陆联合方案与增加 `seaStable` 的版本放在同一构建。仅在没有异区矿、没有沿岸矿、采样水面比例不足 6.5% 时约束额外扩张。连续 3600 帧资金不低于 12000 且没有基地告急或空袭，才允许启动额外经济扩产。常规经济和留守反应继续。新分支的换边对照在 `sea_landcheck`，注册文件为 `sea_inland_plan.json`，沿用 4 个地形模板另取 12 个家族共 24 张新布局，每种策略各 96 局。使用 `.\neural\run.ps1 inland evaluate` 重新核对。这个小规模对照不取代主测试。

开发补测中，`sea_slow` 把房间收入改为 1 倍，`sea_plus` 只再把候选个人倍率调到 1.5。`sea_styles` 复查防守、固守、快攻和旧策略。`sea_positions` 固定 Desert、Nuclear war、Shore to Shore，与第 3 及第 4 出生位交换双方。所有附加试验均不纳入独立测试分母。

`sea_channel_test` 是浅滩图的旧局复测，只有同场对照命令与主测试全部相同才汇总。`sea_shore` 分开试首舰后暂缓补舰和提前上岛。`sea_bridge_end`、`sea_bridge_dev` 和 `sea_intercept` 在陆图保护版上复查长局、常用开发图和额外出生位。试验结束后 `sea_results` 生成本机候选清单 `runs/ct3/field/sea_local_candidate.json`，包含三个权重路径、摘要、构建指纹和选项。未通过全面门槛的分支不可混作原始测试结果。

复现当前本地候选的开发对照，可以在全新赛程名下运行。下方命令不会更改已完成的赛程。

```powershell
$candidate = Get-Content -LiteralPath .\runs\ct3\field\sea_local_candidate.json -Raw | ConvertFrom-Json
$models = @()
foreach ($m in $candidate.files.PSObject.Properties) {
    $models += @('--model', ($m.Name + '=runs/ct3/field/weights/' + $m.Value))
}
.\neural\run.ps1 field sea_repeat_local --build $candidate.build --maps diagnostic --seeds 36018 --arms "net0,$($candidate.arm)" --seconds 3600 --clock 900 --workers 4 @models
```
