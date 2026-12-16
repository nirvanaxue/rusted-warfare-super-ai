# 赤潮 III · 工程与复盘入口

这轮在 E 盘独立项目执行。终端从项目根目录启动，使用 `neural/run.ps1` 的进程级环境。历史预算实验见 [BUDGET.md](BUDGET.md)。本轮清单、命令摘要、回放和模型位于 `runs/ct3/field`。实验源码位于 `neural/fieldlab`，只编入无头训练构建。手机实验包没有接入本轮候选。

## 读取结果

以下脚本对已经完成的记录重新汇总。审计会覆盖对应的派生统计，原始录像与冻结模型保持不变。先读 `plan.json`、`status.json`、`report.json`。每个 match 目录下的 audit.json 保存引擎日志、整份原生录像和有序命令块的摘要。

```powershell
.\neural\run.ps1 fieldstats foundation --align
.\neural\run.ps1 scorecard placement --out places
.\neural\run.ps1 scorecard recovery --out recovery
.\neural\run.ps1 activity long_base --prior
.\neural\run.ps1 activity long_train
.\neural\run.ps1 activity overtime
.\neural\run.ps1 task_audit long_base --receipts
.\neural\run.ps1 task_audit branches --baseline intent_dev --receipts
.\neural\run.ps1 reaction recovery
.\neural\run.ps1 reaction counter_test
.\neural\run.ps1 intent verify intent_dev projects0
.\neural\run.ps1 field_export projects0 intent_dev
.\neural\run.ps1 outlook_check responders
.\neural\run.ps1 casebook
```

复盘页由已通过原生校验的记录生成。它只包含聚合后的曲线、时间点和阵营数据。生成后的 `reports/ct3-review.html` 留在本机，可直接用浏览器打开。原生录像、指令流、训练日志和私钥没有打包在页面里。

## 构建和恢复

- 启动器同时检查 Java 类文件、底层引擎、地图清单、参赛座位、视线迷雾、开局资金、收入、录像结束、命令总数和原生回放。实验使用 4000 起资、双方同一房间收入 2.5 倍、个人系数 1.0。没有保护期。验证日志直接以 gzip 存在当局目录。
- 每个 `--build` 第一次使用会生成隔离构建，同名构建以后只读复用。已有运行的编译副本位于 `runs/ct3/field/build/<名称>`。其中 sources 与 build.json 对应该轮实际编译内容。若修改了源码，另取构建名。仅凭同一版本号不能认定引擎一致。早期构建与当前工作树存在差异，复核历史样本请使用保存的构建。
- 需要 0.1.10 实验对手时，使用本机 .local/teachers110 的已归档源码及 neural/teacher110.json。上游资源、原生工具和训练依赖不随 Git 传播。drain.py 仅在训练副本修改录制收尾，停止接收新命令后继续排空队列，再写原有协议的尾部。没有降低录像完整性要求。
- 在没有同批进程写入时，给原 field 命令添加 `--resume` 可在整局边界接续。已有结果按原赛程、模型与文件摘要核对。实验候选不得跨构建接续 PPO。不可把产生新订单后回放不一致的对局当成平局。
- 数据盘预留 20 GiB，每批启动检查本轮的 15 GiB 采样软预算。不自动清理已有对局。提交仅包括源代码、资产引用、实验汇总和审核入口。
- 时间参数分别用于比赛上限和模型输入。`--seconds 3600 --clock 900` 让比赛在第 15 分钟后继续，输入时钟沿用原实验的剩余时间标度，之后降至零。决策仍会继续。这个标度用于保持先前配对的观察前缀可比。进程异常的墙钟超时与游戏时限是两件事。

## 真实决策

1. Dispatch 在第 25＋150k 帧采集 48 个本队或队伍可见特征，并带上过去一段内 17 类原生订单计数。对手只提供房间公开的起始席位和视线内对象。AiOrders 的采样钩子记录全部六次经济回调的实际订单。首次派工维持原规则。
2. forecast 用 0.1.10 的单教师数据预测下一窗口的多类订单及 90 秒后的两项经济事件。固定的 look0 预测器与调度网络一起导出。该预测量是模拟得到的历史规律，实时输入不包含未来数据。
3. WorkPlan 组织一个额外的短期任务。候选绑定生产者、具体位置或助建对象。已在本帧接单的工人和生产者不再分配。模型可以维持既有安排，原调度仍处理其他时点和既有任务。此处不等同于完全接管全局经济。
4. 项目网络的输入宽度为 101，包括 65 个观测或上步计数、17 个合法标志、19 个预测值。可选集合为维持、建造者、基础拦截机、轻型侦察机、重型拦截机、二级防空、争矿炮塔、防空塔、助建。其他动作在本轮训练中被屏蔽。下一次经济回调相隔 25 帧，按当时队伍、资金、可见性、工厂队列和可建性复核。失败、撤销和截断均单列。
5. Settlements 按本方建筑对象追踪开工、完工和消失。工厂队列清空不自动认定产物存活。task_audit 对照实际原生命令检查生产者、时间、地点或维修目标。
6. M0 使用 48 维 tanh 层，M1 使用 48 维 GRU。离线模仿按同场策略组合与原规则结局差加权，重复前缀降权。整局权重只能说明策略组合的偏好。另有一次只替换一项决策的分支试验。循环 PPO 使用新鲜完整序列和实际掩码，先与 Java 重算行为概率和值估计，再更新模型。胜负奖励为 +1 和 −1，未决为 0，没有刷移动、建拆或囤钱奖励。
7. BattlePulse 每 300 帧记录一次本队状态，双方数据在赛后才合并。Recovery 追踪守住时的具体单位是否离开防区和产生伤害。Counterplay、试验性集结、提前补兵、两栖状态切换、侧翼远行和后期经济储备均为可独立开关的分支。请以 external-plan.json 中实际锁定的选项为准。

## 学习与联赛复现索引

以下为实际使用的输入和随机种子。模型目录已经存在时拒绝覆盖。复算需使用独立名称或新的本机实验工作区。

| 阶段 | 输入 | 输出 | 说明 |
|---|---|---|---|
| 多订单教师 | ref110、foundation | look0、look1、look111 | 0.1.10 主教师，0.1.11 单独做对照，种子 47012 |
| 任务模仿 | offers_train、offers_dev | projects0、projects1 | 训练和开发按家族分开，种子 18861 |
| 在线强化 | season1、season2 | trained1、trained2 | 赛程种子 72531、72532，各 40 局，冻结副本 30%、历史规则 25%、专项 25%、早期模型 20% |
| 长局事件预测 | long_train、long_base | field_m0、field_m1 | 每 5 秒观察，未来 60 秒为标签，按整局和前缀去重，种子 51011 |
| 独立评估 | layouts.json、external-plan.json | external_eval | 第 30 分钟预先指定主终点，继续到结算或 60 分钟，按基准布局整组重采样 |

```powershell
.\neural\run.ps1 forecast ref110 look0 --architecture mlp
.\neural\run.ps1 forecast ref110 look1 --architecture gru
.\neural\run.ps1 forecast foundation look111 --architecture gru --opponent v111
.\neural\run.ps1 intent m0 offers_train projects0
.\neural\run.ps1 intent m1 offers_train projects1
.\neural\run.ps1 intent ppo season1 trained1 --prior projects1
.\neural\run.ps1 intent ppo season2 trained2 --prior trained1
.\neural\run.ps1 outlook field
```

## 长局诊断与故障复测

发布评估使用 release1 构建中的 net0。rescue3 独立构建只用于后续试验。watchdog 表示对留守时间、交火记录和出击兵力进行复核，mobilize 在相同条件下提高出击规模。reserveTest、shelter 和 waves 用于人为限制普通指令，不能作为正式对手替代品。带有这些标志的对局必须单列。

修正前若原局单人上限为 1000 而重放误用 250，recheck.py 从当局日志读取原值，在独立 cap-recheck 目录复制相同录像，保留原录像与失败日志。仅在引擎、录像、尾部计数和完整校验结果都一致后纳入专项审计。此后的新场次在校验前就会固定原局上限。不会修改房间、跳过校验或改写已经结束的对局。

```powershell
.\neural\run.ps1 recheck idle_watch idle_fix idle_wave
.\neural\run.ps1 late_audit idle idle_watch idle_final
.\neural\run.ps1 late_audit endurance late_huge guarded_late long_capital
.\neural\run.ps1 scorecard counter_test guard_final mobilize_final --base net0 --out guard_final
.\neural\run.ps1 casebook
.\neural\run.ps1 field_manifest --seal
.\neural\run.ps1 test_field
```

## 封存协议

layouts.py 在独立资源目录构造旋转对称的遭遇战地图。训练与旧图不共用这些布局。12 张预演图不计入封存比较。48 张评估图对应 24 个基础布局，每组两种关联变化，分别为 1 对 2 和 1 对 4 号位。地图仅引用本机图块集。清单的 SHA-256 为 `ef7e34d72be39386b11a19b51ef9ccf6690e14fc668b9c60096684ff859df8c8`。

confirm.ps1 按已完成的开发对照锁定一个候选、引擎和权重。field_gate.py 按共同对手、同地图、同座位、同种子和同房规比较。只检查结果时运行 `neural/run.ps1 field_gate evaluate`。评估过的布局不得再次作为依据调整过的模型的陌生地图。采用 24 个布局的配对区间，同时列出仅按 6 种地形生成方法聚类的敏感性结果。即使这项测试达到标准，真人、ARM64 兼容性和性能仍需分别审查。
