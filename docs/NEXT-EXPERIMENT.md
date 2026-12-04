# 从今天的证据继续，而不是另起一套规则

1. **解决强对手缺点，不为历史冠军过拟合。** 在等收入 impossible 对照里，静态防空订单多并不等于建成、出战；拦截候选五成不到，已有助益也不能全部归因于实际拦截。先把下单→就绪→交战的发生顺序对齐，查最低可重现的差异。已安排现有陆厂机动屏障和纯拦截护航两次消融；若中途换工作环境，先找已归档结果再继续。
2. **让对手池决定最值钱的下一场。** [联赛](LEAGUE.md)同时面对历史冠军、等收入原版和另一支重写候选；首轮完全覆盖、后续追踪己方弱项。已写独立入口，不把自适应样本当正式比赛。若某个对手系统性失败，从最早有效分歧提取新的局部试验，再把靠谱修改送到冻结验证。
3. **独立冻结，不复用正式留出调参。** 既有匹配结论见[结果索引](../reports/rebuild/README.md)。陆地图族和 Islands 的优势可信，Coastline 与对新强对手还有不确定。晋升前做未用地形、两个倍率、不同对手和真人试打；要写明真人兼容和真实强度目前未验证。

[第一轮工作假设](ARCHIVE-INITIAL-RESEARCH.md)已单独保留，避免把最初「尚未胜过冠军」误当作当前状态。

## 当前接力顺序

归档过的对局不要重跑。源代码与每个已完阶段可从 GitHub 实验分支恢复，临时回放目录可能随云电脑会话丢失。接力按实物判断：

1. `native-opponent-league-2`：更换快攻、空袭、配比生产三类对手的第二轮。保留原生逐局结果与哪些格子被自适应多分配了一轮。
2. `air-escort-controlled-gated`：原生对称夹具，必须先编译带诊断门的树，再运行 `arena_air_contact_lab.py`。首次入口拒绝已单独记录，不算胜负。选四组经过校验的真实伤害与归因移除，不用时窗判胜。
3. `airguard-transfer-native`：按已经提交的 [独立验证协议](AIRGUARD-EVALUATION.md) 跑两张未使用地图和不同的对手，不动原先学到的候选逻辑。如果活动在第一轮里停到一半，记无判定而不是算负。
4. 仍有时间且结果有信号再继续；首选从最难对手的真实回放判断是早期经济、夺取空间还是反应来不及，再构造最小验证。不靠重复调权堆漂亮胜率。运行到指定时点停，保留原冠军和历史标签。

## 双产线以后

- 已完成的是双产线 vs 普通拦截的开发和独立迁移。两个证据集、可浏览的原生胜负回放在 [新开局总览](../reports/rebuild/portfolio-summary.md)。抗空袭可推荐研究试用；对最强原版行为没有净提高，不能替换历史默认。
- 目前首先完成 `portfolio-escort-transfer`（Interlocked Large / Enclosed Island，2111、两倍率、空气/快攻/原版行为，48局）。其 JAR 指纹与当时实际装入的 overlay 已通过[独立核对](../reports/rebuild/portfolio-escort-transfer-build.json)，不能把以后增加的海岛代码当成这个冻结评测的一部分。
- 接着才构建 `arena-portfolio-island`，跑 `island-supply-dev`（Shore to Shore / Isle Ring，1×、2243/2297、对 rush 换位，16局，裁判打开进程观察）。归档 [独立矿位预算](ISLAND-SUPPLY.md) 的实际矿井完工数与相同条件终局，不因看到了新工人订单而称成功。用 `arena_expansion_report.py` 生成已完成矿井的指标。
- 如岸边矿位方案不起效，先区分「从未找到现有工人能走的矿」「有路线但命令失败」「矿成了但仍然接敌困难」。成本较高的悬浮工程师与舰/机运输只作后续假设，尚未跑实测。项目截止前只推进有明确可验证目标的工作。

## 水图机制已复现，最后换强对手

公开地形普查仅选中一张未用图 Random Islands。[过水工人的 8 局](../reports/rebuild/island-bridge-transfer-summary.md)均已结束或标明未判定：两档收入、双方座位下，新策略四局真实胜利，四个配对都多建了矿，控制四局无裁定。结论仅限这个对手与相应拓扑。

云电脑重置后以 `portfolio-escort-transfer-r1` 重启护航独立对照：不换冻结地图，改用各对手和地图轮换的队列。阶段快照只保留当时已记录的局，不重造丢失的回放，也不把未知当输。该批完成后，或在中断、无法继续后，最有价值的下一组是[矿业研究中锁定的对手压力测试](ISLAND-SUPPLY.md)：

```sh
python arena_duel.py --config training-island-bridge-pressure.json --run island-bridge-pressure \
  --candidate arena-portfolio-island --candidate arena-portfolio-island-bridge \
  --opponent impossible --income 1 --seed 2511 --seed 2531 --workers 4 \
  --wall-seconds 125 --balanced-prefix --progress-audit --deadline 2026-12-04T10:00:00Z
```

每局双方收入倍率相同。这里用的是已经打过的两张岛图，仅改变对手和种子，不称全新地图。到了指定时点停止新试验，以已核验记录为准。
