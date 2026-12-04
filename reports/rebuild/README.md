# 铁锈战争超级 AI：重构实测入口

这不是“换个默认名字”或一套只跑玩具模拟器的脚本。新增的规划、机动判断和行为对照都在锁定的 RWX 原生对局中测试；原默认冠军与 `train-v0.1.4` 标签不变。

| 问题 | 可核验结论 |
|---|---|
| 新开局 + 原生类型修正能赢历史冠军吗？ | [第一批冻结留出 60 局](formal-resolved-summary.md)：47 胜 11 负 2 未决，覆盖 28/30 个换位块 |
| 能外推到岛屿/登陆类吗？ | [第二环境 36 局](island-stress-summary.md)：4 胜 29 负 3 局回放未核验，不能外推 |
| 击败别的强对手了吗？ | [等收入原版行为 impossible](secondary-resolved-native-1.json)：两张开发图，简单候选 1 胜 7 负；[额外对照](secondary-native-controls-1.json)含未决，不能排成统一榜 |
| 分组扩张、纯侦察和集合分别有效吗？ | [逐步实测](../../docs/PROGRESS.md)保留正反证据；多种实现没有晋升，不凭下单数量和时长判定强弱 |
| 地形驱动的悬浮兵能否过水并提升成绩？ | [新图 32 局](amphibious-transfer-summary.md)：候选 11 胜 0 负 5 未核验；Islands 8 战全胜、Coastline 仍不确定。[Ice Island](amphibious-ice-contrast.json) 开关未触发，16 局对照不变。 |
| 对方出空军时，补防空有用吗？ | [开发结果](airguard-summary.md)有局部收益；[32 局新图](airguard-transfer-summary.md)只翻一场空袭对局，未达到晋升阈值。 |
| 训练会自行把预算换到更难对手吗？ | [原生联赛 16 局](league-summary.md)：跑通先覆盖、再适应；同时发现同构策略会虚占困难对手席位。 |
| 双产线能反制早期空袭吗？ | [开发](portfolio-summary.md)对空袭 0–8→5–3；[陌生地图](portfolio-transfer-summary.md)5–3→7–1。快攻在一水图未核验，impossible 净分不变。 |
| 水图为什么打不完？ | [原生裁判复盘](island-stalemate-summary.md)：两局推进约 3 小时游戏时间，长期一矿、只反复接触，仍无胜负。 |
| 地面工人扩矿能破僵局吗？ | [16 局开发](island-supply-dev-r1-summary.md)：Shore 扩到 3 矿、4 局有真实胜负；Isle Ring 无第二个陆工可达矿，仍无裁定。 |
| 当陆工只有出生矿可达怎么办？ | [Isle Ring 开发](island-bridge-dev-summary.md)与[Random Islands 独立验证](island-bridge-transfer-summary.md)均为悬浮工人四胜、原预算臂四无裁定；勿把未判算负。 |

- [可下载的原生回放](replays/)含确定的好局与败局，附 SHA-256；不是原版游戏安装包。
- [运行说明及可选真人练习 CLI](../../README.md)；未验收真人、GUI 实机或 Steam 原版兼容。
- [RWX 覆盖边界核验](source-provenance.json)、[留出规则](../../docs/HOLDOUT-PROTOCOL.md)、[阶段记录](../../docs/PROGRESS.md)。不把超时、缺失或回放分叉计成任何一方获胜。

## 护航组合未通过独立复验

[48 局独立对照](portfolio-escort-transfer-r1-summary.md)已完成，27 局原生终局可核验，21 局不计分。专职护航未复现开发图的抗空袭收益，不晋升为默认。Interlocked Large 的三份空袭回放出现校验分叉，基线和候选都受影响。选取候选侧一份已经生成的回放，在干净目录用同一 JAR 重放，前三个分叉帧与两侧校验值完全相同；[复验记录](portfolio-escort-replay-diagnostic.json)仅证明这一份录制/回放差异可复现，不能定位根因，也不能用对局进程里的赢家字段代替回放。另一类失败是墙钟保护先到、没有原生终局；两类都单列，不计胜负。

## 跨水工程师的适用边界

[强对手压力试验](island-bridge-pressure-summary.md) 16 局全部可核验：基线 3–5、跨水工程师 2–6，Random Islands 新臂四次储蓄都没形成运营收益，四局全负。保留对快攻与特定地形的实证，不将它升级为原版强对手或真人的通用配置。

[现款专用臂](island-bridge-cash-dev-summary.md)不再因等待科技而压住常规生产，但 8 场均没有真实专属订单，也没有多矿。弱对手的四个真实胜局仍来自旧储蓄模式，不把现款版未判或较少失败当进步。

[普通工人搭悬浮艇的 4 次原生机制测试](ferry-crossing-r1-summary.md)在两张图的两个出生位均成功。此项只验可行机制与正常命令，不算竞赛、不夸大为可对敌的部署。

[运输策略首版实盘](island-ferry-dev-r1-summary.md)没有在八场候选局得到一次真实专属订单；四场对强对手 1–3，和本次对照同分。不要把夹具完整建矿成绩当成正常开局有矿。

[提前升级的独立开发诊断](island-ferry-first-dev-summary.md)确认四次都下了真实升级却没买船。同批两臂皆 0–4，供判断整体预算而非作为新冠军。[本日收尾和试用建议](../../docs/CLOSEOUT-2026-12-04.md)。
