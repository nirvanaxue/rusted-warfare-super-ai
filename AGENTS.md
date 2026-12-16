# 铁锈战争超级 AI 接手说明

## 工作目录和目标

- 神经网络项目根目录是 `E:\RustedWarfareAI`。即使新对话从 Steam 打开，训练、缓存、构建和 Git 操作也在 E 盘项目目录执行。F 盘旧项目和 Steam 安装只读保留。
- 赤潮 III 实验从 `neural/README.md` 和 `runs/ct3` 接手。使用 `neural/run.ps1` 设置本进程的 E 盘环境。先检查各批次的 plan、status 和 report，避免重复启动。安卓发布版为 0.2.1，桌面默认仍为 0.1.11。实验检查点不写入 champion.json。
- 用 RWX 无头实例跑 AI 对 AI 训练与对照，用户试打使用独立的 RWX 桌面战役室。单局使用独立数据目录，原始日志和回放放在 `runs/`。
- 先查 `git status --short`、`champion.json`、对应的 `reports/` 和 `runs/<run>/status.json`。若已有任务在跑，从原赛程和指纹接手，避免重复启动或中途换构建。
- 每次收尾记录可重复的证据、未通过的门槛和接下来优先验证的机制。下一步写清使用的对照和判断标准，方便下一次直接接手。

## 正式版本发布

- 用户已授权每个正式版本都发布到原 GitHub 仓库 `nirvanaxue/rusted-warfare-super-ai`。0.1.10 发布前仓库已公开，用户明确同意按现有公开状态发布 0.1.10，该次发布在命令后加 `--public`，仅检查可见性。保持仓库权限不变。今后定版后在同一轮完成发布和远端核对，给出 Release 链接。用户另有指示时以最新指示为准。试验候选和未完成的构建留在本地。
- 先提交该版源码和报告，保留原有标签与旧版附件。安卓包沿用赤潮签名，在复核包名、版本号和签名后，把安装包 SHA-256 写入对应报告的 `android_sha256` 字段。将中文发布说明放在 `.local` 下，运行 `uv run --offline --python 3.12 python -X utf8 publish.py <版本号> --apk <签名APK路径> --notes <发布说明路径> --title <标题>`。可先加 `--check-only` 进行本地检查。
- `publish.py` 调用 `backup.py` 同步已提交的文件树和 `train-v<版本号>` 标签，随后创建 GitHub Release，上传签名 APK、源码 ZIP、测试报告和 SHA256SUMS.txt。中断后先查远端状态，用相同提交和附件重试。核对 main、标签、最新版和附件摘要。只有桌面源码的正式版本也要创建对应 Release，附上该版构建与报告链接。
- 原始游戏安装包、真人回放、指令记录、日志、签名密钥及凭据留在本机。签名后的赤潮 APK 仅作为 Release 附件发布。

## 当前训练方向

- 0.2.1 先看 [安卓记录](reports/tide-v021.md)、[基地规划对照](reports/ct3-town-04.md) 和 [复核方法](neural/town/README.md)。默认基地规划为 town_room5 的 seaStaged，旧策略仍从经典入口启动。首轮未过强度门槛。修正版在 32 张新布局与旧版各胜 73/128，未证明更强。试验用图已全部揭盲。
- 下一轮先在 Lava Bio-grid 的第 2 出生位复现对 0.1.11 的未决局，核对侦察接触后有效对地兵力能否接手和清场。对照原版保留同一图、种子 36018 和 7200 秒。另测新地图和陆图 20 分钟兵力，防止扩防挤出进攻。原始回放和 Crimson-III-review.html 仅保存在本机。安卓回放前缀带 021 时为本轮基地规划策略。

### 0.2.0 的记录

- 安卓 0.2.0 使用 sea_inland 加 seaStable。先看 [发布记录](reports/tide-v020.md) 和 [安卓构建](android/README.md)。Android 13 模拟器验证了两档和回放，ARM 真机和长时稳定性仍待复核。优先复盘 CT_III_100 与 CT_III_150 的新录像。下文的未发布状态指训练结束时的历史结论。

### 安卓移植前的训练结论

- 2026-12-16 第二个两小时训练窗口完成。优先看 [海陆训练报告](reports/ct3-sea-03.md)、[复现方法](neural/SEA.md)、[时间轴](reports/ct3-sea-review.html) 和 `runs/ct3/field/sea_local_candidate.json`。本机继续训练的候选是 sea_inland 加 seaStable，未替换正式 0.1.11。两个同配方 PPO 检查点没有稳定增益。37 批合计 3556 个有效记录，另有两轮迷雾检查。
- 本轮已揭盲 80 张自制图和补测 24 张纯陆图。用作回归，后续正式验收另建地图家族。独立主测试海图 79 胜升到 150 胜，分母均为 192。陆图 55/128 回落到 49/128。限制额外扩产的修正只在另 96 组陆图对照中恢复到原模型的 42 胜。下一轮优先做陆图反例、工人争矿的分支学习、急需工程师时首舰后是否补舰，以及对下潜前后实际损失与回收的检查。保留 30 分钟读数和后续交战记录，继续区分活跃消耗和消极留守。不得把新机制的胜场全部归功于选矿网络。

### 上一轮记录

- 2026-12-16 依据用户提供的 Crimson-Neural-Roadmap-v1.md，训练优先，暂不做安卓验证或正式发布。先看 reports/ct3-field-02.md、neural/FIELD.md 和 runs/ct3/field/external-plan.json。独立评估已结束，候选 M0 未过正式门槛，48 张生成评估图已揭盲。切勿重用这些地图选模后再称为封存验证。原来仅按 15 分钟截断的筛选不能判断消极，按完整战斗、守军外移和实际接战分别复盘。rescue3 构建的 net0+watchdog 是留守修正分支，未进入封存评估。下轮先针对新布局的跨海扩张、防线和进攻兑现诊断。

- 已核对本机 1.15 的 131 个单位配置、52 个原生枚举入口及项目的原生产线记录，并结合玩家攻略恢复同规则对照。 [全单位与对战打法](reports/vanilla-1.15-units-and-tactics.md)
- 一倍开局先看抢矿、快攻和对手的第一批实兵。重坦、机枪机甲、喷火机甲、重型拦截机、飞艇和空降按可见敌情、实际收入、产线、路线和护航判断。每局从开局正常交战。

## 真人试打与回放

- `uv run --python 3.12 --offline python -X utf8 play_local.py start --income 2.5` 打开独立桌面战役室。当前默认从 `champion.json` 读取，玩家在 A 阵营绿色出生点 1，默认 AI 在 B 阵营红色出生点 2。地图《Fire Bridge》，双方初始 4,000 资金、收入倍率可设、视线迷雾，开局即可交战。
- 点「开始游戏」启动原生录像。正常结算后先停在游戏界面，用本局端口的 `rwx-game-replay-stop` 收尾原始文件。`play_local.py verify --run <局名> --replay <文件名>` 读取结束帧、校验原生录像并输出十秒采样。对局目录是 `runs/human/<局名>/`。
- 2026 年 11 月 24 日已用桌面短局核验人方指令、录像开始与结束及原生回放。真人试打 `duel-20261124` 按用户指定使用双方 2.5 倍收入，与无头一倍晋级赛程独立记录。 玩家在 9:23 获胜。首台机枪机甲在 3:00 摧毁中矿，3:07 拆掉前置陆厂，之后 AI 只有一矿一厂，终局余额 48,025。逐帧核验表明红方只见过玩家五座采集器的一座。左侧边矿全局未探索，右侧边矿只在开工前有过短暂视野。已逐条复盘本局玩家的 245 条指令，按双工兵开局、边矿和中路分工、前置产能与合兵收尾提炼动作。 [真人回放复盘](runs/human/duel-20261124/review/duel-review.md) · [逐帧视野](runs/human/duel-20261124/review/replay-mine-sight.json)

## 第四轮交接状态

- 第四轮晋级的是 `land-guarded:6:5:500:900`。当时的 `match` 和默认 `train` 已实测通过。本地提交 `3b8c5babd42066aa4c7d727e0f7381f1524e6235`，私有 GitHub 标签 `train-v0.1.3`，远端提交 `7c1b6009b875401740610eb8b04a21e801b117f5`。文件树和 `champion.json` 已核验。 [第四轮 GitHub 版本](https://github.com/nirvanaxue/rusted-warfare-super-ai/tree/train-v0.1.3)
- 《Ice Island》《Big Island》原 15 局超时用同规则重跑后转成 11 胜。原局、新构建的基线和最终候选共 45 份原生回放通过校验。逐分钟采样中，炮兵进入敌方对陆防御建筑射程的场次从 2 局增至 12 局。开局保住第一座矿、给战斗单位留出生产窗口，侦察到成组防御后再用有护卫的炮兵攻坚。
- 最终候选的两批正式陆图验证分别是 `round-04-guarded-holdout` 和 `round-04-late-confirmation`。对龟缩爆兵的八分钟发展组分别从 1/24 增至 20/24 胜、从 3/12 增至 8/12 胜，直接对打合计 36 胜。常规组第一批双方均 0 胜，败局从 7 局降到 4 局。补测常规组从 1/12 增至 6/12 胜。第五轮应首先解释两批中仍超时的战局。
- 快攻通过回归，水图对固定对手的 72 对模拟结果一致。原生 Impossible 有未绑定房间种子的随机调用，按批量胜负汇总。最终两批的陆图主对照抽检通过，第一批抽检有 12 份水图回放出现原生校验差异。模拟结果、回放校验和场景门槛分别记录。 [第四轮报告](reports/round-04.json) · [早期试验](reports/round-04-trial.json)

## 第五轮任务

1. 从 `runs/round-04-guarded-holdout/` 和 `runs/round-04-late-confirmation/` 的 `plan.json` 找出两批 `land-standard` 对局。先复盘当前默认对固定爆兵对手的超时，参照同场基线和常规直接对打。核对首次接敌、视野覆盖、侦察地点、目标失效、部队掉队、通路与卡点。
2. 新候选使用独立策略名，与 `land-guarded:6:5:500:900` 同构建、同地图、同种子、同经济规则换边配对。对局从开局正常交战。常规陆图优先把超时转为胜局，同时保住水图、快攻并覆盖不同对手。用开发赛程选候选，再在独立地图和种子上确认。稳定通过后更新 `champion.json`、提交报告并备份新标签。旧的禁火分组保留作历史复现。
3. 长期对手包括真人和他人设计的 AI。用多种行为和地图地形检验策略，覆盖快攻、龟缩、佯动或换线、视野丢失和窄口拥塞。侦察应维护视野盲区和敌情时效。单兵考虑移动类型、通路、射程及脱困，集群考虑通道、会合点、护卫和掉队。兵种克制按可攻击目标、有效射程、当前血量和武器输出估计，核对炮兵对固定防御、对空单位对飞行器及护卫对近身威胁的表现。实战策略只使用本队单位、本队视野、侦察记忆和静态地形信息。全局数据只用于离线复盘。

4. 轻型自行火炮作为历史对照和前期骚扰候选。新打法围绕重坦、机枪机甲、喷火机甲、重型拦截机、导弹飞艇集群及飞行堡垒空降展开。主要条件是可见敌军、己方经济和生产线，以及实际编队与路线。预置兵种和高资金的机制测试独立记账。

## 第五轮筛选结果

- 两批正式常规组共复盘 44 份超时原生回放，全部通过校验。对爆兵的 23 局均在前三分钟接敌，终局每局仍有炮塔，21 局仍有总部。逐分钟采样中有 16 局观察到炮兵进入射程。另有 21 局是对第四轮旧版的直接对打。 [第五轮复盘](reports/round-05-review.json)
- 第五轮累计完成 7,682 场有效模拟。换边对照表明，较长集结和陆厂升级可挽回部分超时，但重坦候选的独立常规组从 5/24 增至 10/24 胜时，败局也从 4 局增至 5 局，对主动混合兵种脚本和现用默认直接对打存在回退。提前回防和按射程响应改善了部分开局。本轮定版使用 `land-mech-room:6:5:500:900`，版本标签 `train-v0.1.4`。它按实际房规选定 2.5 倍机甲推进与一倍的第四轮策略。 [第五轮汇总](reports/round-05.json) · [逐批记录](reports/round-05-trial.json)

- 续测验证了四份混合兵种回放，发现单车侦察和等待集结可能延迟接敌。接敌改瞄与绕行改善了部分控制组，常规爆兵胜场持平。按需重炮版的开发常规组从 3/20 到 7/20 胜，独立组双方均为 5 胜、8 负、11 超时。限时储备和出击规模校准也未达到晋级条件。 [续测记录](reports/round-05-trial.json)
- 新一批跑了 497 局并核验了 30 份十秒采样回放。抽查的六对双车前探对照在首次见敌时间上相同。整体重整常规从 4/20 到 6/20 胜，快攻多一负。掩护后撤守住了快攻和八分钟组，在三个触发样本中有两个短时保留更多原班单位，但常规降至 3/20 胜。这三对样本在约九十秒后均已失去触发前的原班战斗单位。 [接敌和重整记录](reports/round-05-trial.json)

## 玩家攻略与混合兵种续测

- 《原版两岸主要玩法介绍》列了机甲前压、轻坦闪击、空军夺权和屯经济几条路线，强调持续侦察和中矿卡射程。Steam 社区资料提供了配兵反制和维修保障的实战思路。 [铁锈盒子原版攻略](https://www.rtsbox.cn/39582.html) · [多人基础攻略](https://steamcommunity.com/sharedfiles/filedetails/?id=1858207046&l=russian) · [防御建设攻略](https://steamcommunity.com/sharedfiles/filedetails/?id=1449760671)
- 铁锈盒子的《铁锈觉悟人机》作者页面描述了 AI、兵种和经济扩展。当前对照使用锁定的原版规则，模组可作为独立规则环境的候选。 [AI 模组作者页](https://www.rtsbox.cn/57588.html) · [模组目录](https://www.rtsbox.cn/category/rts-mod)
- 攻略续测新增 1,270 局。机甲开局改善常规组和空袭对照，八分钟组回退。接敌后转机甲在独立常规组从 4/24 到 8/24 胜，净增集中在一个出生侧。读取空厂的对空专项新图从 0/12 到 1/12 胜。另用新种子加专职侦察后从 0/12 到 3/12 胜，但多一负。专项收益仍待跨出生侧和对手形态确认。
- 维修初筛没有建成维修站，抽样三局有维修需求时资金均不足。修正资源点周边的施工可达检测后，前压矿点在二十局常规组下单两次，附属炮塔尚未下单，胜负超时总数持平。 [攻略续测记录](reports/round-05-trial.json)

## 防空、抢矿与归队复测

- 新增 270 局，零执行异常，270 份原生回放全部通过校验。空军对照固定《Hills》《Lake》《Dire Strait》、两个种子和两个出生侧。早空袭的诊断组 36 局都先见到飞机，随后才见到过半建成的空厂。现用默认的 11 局矿点受袭样本均已有防空武器完工，同一采样时刻能打到来机的有 3 局。防空计时每模拟秒取样一次，覆盖前十分钟。 [三种开局计时](runs/round-05-air-timing-diagnostic/air-timing-report.json)
- 陆厂轻型悬浮坦克把早空袭组首件可打空武器的完工中位数从 92 秒提早到 66.5 秒。派驻版在双方受袭的是同一矿位的 6 对早空袭中，首波覆盖仍各 1 局。三种新方案的纯地面快攻对照均为 7 胜、5 超时，早空袭和延后空军的整局表现没有达到扩大试验的条件。 [防空筛选](runs/round-05-air-cover-screening/air-timing-report.json)
- 前压矿点另核验 8 份旧回放。两对常规对局都是重建同一座曾经掉过的矿，两个版本在同一采样点完工且一分后仍在。候选矿旁 120 范围内观察到的战斗单位早 30 秒和 40 秒到场。两局快攻中候选没有建成所选矿点。 [抢矿复盘](reports/round-05-trial.json)
- 锁定的归队对照完成 18 局，包含《Crossing》爆兵 7993、《Two cold sides》混合兵种 8081、《Valley Pass》快攻 8167，均换边。四对同时触发原后撤，一对在约三十秒时把原班存活和有可见攻击目标的单位都从 2 台提高到 5 台，九十秒时该对均归零。新候选的六个赛果与默认全同。 [归队配对](runs/round-05-covered-rejoin/rejoin-report.json)
- 对原机甲响应常规独立组核验 24 份十秒回放。两个出生侧的机甲厂完工场次分别为 1/12 和 7/12，完工的八局随后均观察到火炮机甲。粗略资金窗口在两个出生侧分别覆盖 5 局和 2 局，仅凭该资金采样无法解释建厂差异。现用默认的常规、八分钟攻坚和水图各重跑一局，模拟结果逐项复现且原生回放通过。 [第五轮逐批记录](reports/round-05-trial.json)

## 机甲厂落位和假空厂复测

- 原 24 对常规局的两种策略结果逐项复现。两个出生侧分别有 52、53 次满足原建厂条件，只有 2、11 次同时有基地附近的空闲工兵。工兵到位时均找到可下单的厂址，最终分别有 1/12、7/12 局建成机甲厂。记录是实时经济阶段采样，原生回放复验了对局结果。 [建厂复盘](runs/round-05-mech-window-diagnostic/mech-opening-report.json)
- 保留请求、延后派工的候选使常规组从 4/24 增至 9/24 胜，原超时有 4 局转胜，败局仍为 6。晚开工补成一座机甲厂的场次仍超时，新增的那局常规胜场里首厂开工相同，但候选减少一次重复派工。八分钟攻坚和快攻通过，`adaptive` 有一场胜转超时，延后空军有一场超时转败。额外买工兵版常规组多两负。 [工兵调度筛选](runs/round-05-mech-worker-screen/mech-opening-report.json) · [回归复盘](runs/round-05-mech-worker-regression-audit/regression-audit.json)
- Fire Bridge 的退步局里，预检查通过的第一单 `(460.57, 2272.17)` 实际落到 `(450, 2270)`，原生落位格不可建。全面对齐机甲厂指令后，该复现局用第一单建成并恢复胜局。对齐版八分钟、快攻及现有混合门槛通过，常规开发组只有 7/24 胜，三局超时转胜，未达常规门槛。三张水图的一种子换边抽查有 12 对候选与默认的模拟结果逐项一致，Beach landing 的 6 个基线和候选回放均有原生校验和差异。 [落位复现](runs/round-05-mech-grid-order-probe/grid-probe-report.json) · [水图抽查](runs/round-05-mech-worker-water-check/water-check-report.json)
- 已加入假空厂对手，使用原生资金造空厂后持续出地面兵。读空厂版在 12 局中有 8 局下单防空机甲。等到见飞机再买防空的机甲储备版和读空厂版均为 11 胜、1 超时。当前样本证明会对假信号投入防空，整局胜负持平。 [真假空厂对照](runs/round-05-air-feint/air-timing-report.json)
- `land-mech-validated-order:6:5:500:900` 保留原建筑指令坐标，按原生落位格、工兵路径和可见威胁决定是否暂缓备用工兵。开发常规组 9/24 胜、6 负，四局超时转胜，两边净增分别为 1 和 4 局。八分钟、快攻和混合都通过，原生主组抽检 24/24。独立图赛程使用《Ice Island》《Big Island》《Crossing》，新种子及固定地图、经济、迷雾和换边规则。 [原生落位校验开发](runs/round-05-mech-validated-development/paired-report.json)
- 独立确认完成 348 局，陆图原生抽检 30/30。常规组由默认 11 胜、13 超时变为候选 10 胜、14 超时，唯一退步为《Big Island》10597 的出生侧 1。八分钟组各 15/18 胜，快攻各 12/12 胜，水图 36 对模拟结果逐项相同。原生对手和混合门槛均通过，直接对打为 3 胜、4 负、5 超时。独立常规门槛未通过。 [独立确认](runs/round-05-mech-validated-holdout/paired-report.json)
- 复查《Crossing》四个新种子的两侧，共 16 份常规原生回放。两版每局都有本方作战单位进入敌方总部 450 世界单位内，炮兵每局均出现过进入防御建筑射程的样本，终局每局仍有敌总部和炮塔。当前采样里未出现持续 20 秒、移动目标 180 世界单位以外、无可见攻击目标且位移小于 30 的行军单位。逐炮塔火力持续性仍需复盘。 [独立常规僵局](runs/round-05-mech-validated-holdout/ordinary-stalemate-review.json)

## Crossing 逐炮台复盘与原版混编

- 《Crossing》局号 32–47 的 16 份原生回放全部核验。历史对照使用原版自行火炮 `c_artillery`，16 局中 15 局实际摧毁过被其命中的炮塔，共 89 座。头一座被其命中的炮塔有 7 局在一分钟内倒下。5658 个炮塔在炮兵射程内的单炮秒中，5429 个可见，4919 个炮兵实际瞄准射程内可见炮塔。清塔后有 23 次在 90 秒、190 世界单位范围内出现新炮塔。286 门自行火炮阵亡，死前一秒内 200 门附近少于两名健康护卫。 [炮台复盘](runs/siege-trace-round-05-mech-validated-holdout/siege-summary.json)
- 八对机制检验中，单独加强集火多一局首塔在一分钟内倒下。计入总部射程并优先拦贴炮坦克后，倒塌前一分钟有至少三次炮兵伤害的炮塔从 40 增到 53，转出一胜。额外分队跟进仍一胜；逐门等待护卫把炮损从 139 减到 123，但一胜变成超时，另有一局超时变败。旧攻坚候选在四图开发的常规组从 13/28 增至 17/28 胜，未达原常规门槛。旧独立赛程在 45 局常规对局后暂停。 [集火机制](runs/round-05-crossing-focus-probe/crossing-siege-report.json) · [逐门护卫](runs/round-05-crossing-escort-probe/crossing-siege-report.json)
- 当前混编配置开局即允许交战，轻型自行火炮移出陆图候选产线。重坦作地面核心，机枪与喷火机甲按可见轻装密度选择，重型拦截机按实际来袭飞机出动，导弹飞艇以编队和弹药状态控制。飞行堡垒从本队单位单独调度，核对可见防空、装载和落点。预置产线与资金的机制回放验证了机枪和喷火机甲、两艘飞艇一起攻同一目标、重型拦截机和三辆重坦完成空降。独立机枪场景回放有原生校验差异，喷火场景同时验证了机枪机甲。 [原版兵种机制](runs/round-05-native-role-recheck/report.json)
- 正常开局的反应式混编已下单机甲厂和对空产线，常规抽检实际观察到重坦及重型拦截机。开发常规 3/20 胜，默认 5/20。独立新图探索为 3/12 胜，默认 6/12。快攻均持平，六对水图模拟逐项一致且十二份回放通过。当前默认和私有备份继续以已经通过晋级的版本为准。 [新图探索](runs/round-05-combined-reactive-new-maps/paired-report.json) · [水图](runs/round-05-combined-open-water/water-open-report.json)

## 侦察接力与重坦攻坚续测

- 《Valley Arena》种子 12113、出生侧 1。原混编打掉总部后，45 个十秒采样点中有 42 个失去敌方视野，99/101 个作战单位最后向同一点攻击移动。敌陆厂和四座此前看见过的炮塔仍在。收尾候选在己方确认总部消失后，让快单位复查旧阵地，主力按移动类型分批跟进。这局转为胜利，十秒采样仅有 1/11 个点失去敌方视野。八个固定场次中，原混编胜 3，收尾版胜 4，默认胜 6。 [旧局核验](runs/siege-trace-round-05-combined-reactive-new-maps/siege-summary.json) · [三种侦察对照](runs/round-05-valley-survey-probe/survey-probe-report.json) · [收尾换边](runs/round-05-valley-cleanup-probe/survey-probe-report.json)
- 四图开发常规组默认 9 胜、2 负、9 超时，收尾版 5 胜、0 负、15 超时。快攻各 8/8 胜，含延后空袭、陆战突击和假空厂的对手组合通过控制门槛，六对水图结果逐项相同。独立《Crossing Large》《Two Sides Remake》《Kingdoms》换边，默认 6/12 胜，原混编和收尾版逐项相同、各 1/12 胜。收尾版十二份原生回放通过，11 局超时的敌总部均仍在，该候选在这批中未触发残局搜索。 [四图开发](runs/round-05-cleanup-development/paired-report.json) · [水图](runs/round-05-cleanup-open-water/water-open-report.json) · [三张独立图](runs/round-05-cleanup-new-maps/survey-new-maps-report.json) · [敌总部复查](runs/round-05-cleanup-new-maps/cleanup-replay-evidence.json)
- 两局《Volcano》原混编仅用 T1 坦克持续交战。针对可见塔群、己方矿点和兵力充足的留资试验让两局都出了重坦。十秒回放观测到 34 辆和 3 辆不同的重坦到过敌总部 450 世界单位内，同一采样点最多分别为 4 辆和 1 辆。原生伤害日志里，任意十秒内同一座敌 T1 炮塔最多挨过一辆重坦的命中。两局均超时，终局敌总部和七座 T1 炮塔仍在。 [八对留资对照](runs/round-05-valley-fort-tech-probe/survey-probe-report.json) · [十秒位置](runs/pressure-trace-round-05-valley-fort-tech-probe/opening-summary.json) · [原生命中](runs/siege-trace-round-05-valley-fort-tech-probe/siege-summary.json)

## 重坦合火与激光坦克补位

- 小队只挑已看见、有可达进场路线的炮塔，两辆重坦和至少两台护卫先会合，再进场打同一目标。固定两图同种子换边，14 次出击有 11 次出现两辆重坦十秒内命中同塔，其中 9 次在出击后 30 秒内打掉该塔。《Volcano》两局分别用约 12 秒和 10 秒打掉指定塔，两局仍超时，原小队在清塔后的约 8 秒和 35 秒采样时均已全损。第一局 90 秒内附近出现一座新塔。 [合火对照](runs/round-05-land-breach-probe/breach-probe-report.json) · [清塔后跟进复盘](runs/round-05-land-breach-probe/after-first-tower.json)
- 激光版在八个常规场次中有两局实际造出激光坦克。回放确认一次在距 T1 炮塔 179 世界单位处打掉该塔剩余生命，炮塔对其射程为 165。《Volcano》四局两版均超时。《Crossing Large》两版各赢两局，默认赢四局，留资版赢三局。两图合计，合火和激光各 2/8 胜，默认 6/8。 [激光补位对照](runs/round-05-land-breach-laser-probe/breach-probe-report.json)
- 快攻三版各赢 4/4，延后空袭的两局默认均负、两候选均超时，陆路突击各负两局。两候选与默认的水图合计 12 对引擎结果逐项相同。初次《Islands》路径后缀写错，六局开局前失败，已按原种子和出生侧补齐。本批 106 个有效对局全部通过原生回放校验，候选未达到晋级条件。 [控制组与路径修正](runs/round-05-land-breach-controls/controls-report.json)

## 真人整局打法候选

- 候选 `land-player-mech:6:5:500:900` 实现协建开局、矿旁进场、持续巡矿、矿防分兵、就地补产和按可见目标交战。开局试验排查了两个问题。工兵对矿心的寻路判定不等于可在矿旁施工。机枪与喷火机甲可越崖，防空机甲走普通陆路。候选用实际移动类型安排进场和护卫接应。 [整局复盘](runs/human/duel-20261124/review/duel-review.md) · [原生机制证据](runs/round-05-player-mech-full/native-mech-evidence.json)
- 三张独立图的 2.5 倍直接对打候选 6/6 胜。普通爆兵默认 12/12、候选 11/12。地面快攻默认 5/6、候选 4/6，候选余下两局超时。陆路突击默认 2/6、候选 5/6，败局由 3 降到 1。候选有 12 局重新看见此前见过的矿位。 [独立换边](runs/round-05-player-mech-holdout/player-mech-report.json)
- 最终构建的一倍小样本常规从 1/4 到 3/4 胜，快攻各 4/4，六对水图引擎结果逐项一致。本次新增 272 局有效对局，零新增执行异常，均从开局正常交战。候选仍处于本地试验，默认和备份标签按原已晋级版本执行。 [一倍回归](runs/round-05-player-mech-final-controls/player-mech-report.json)
- 优先复用《Two Sides Remake》种子 15101。候选对爆兵出生侧 0 终局有 121 台机枪机甲和一台喷火，已核验的十秒回放里作战单位始终未进入敌总部 450 范围，基地与八座对地塔仍在。同图两个出生侧的快攻对照均由胜转超时。先复核侦察与主力入场有没有接上，按机甲和护卫的实际移动类型比较两条可达入口，测试首轮有效开火、后续跟进及快攻收尾。 [残局证据](runs/round-05-player-mech-holdout/native-holdout-evidence.json)

## Two Sides Remake 攻坚复盘与定版

- 同规则复盘确认普通陆路和越崖机甲都能静态到达敌总部附近。旧局 19 次侦察派遣有 5 次确认获得矿位视野，目标曾 34 次切到小坦或重坦，始终未见总部。炮塔露面 16 个一秒采样点，作战部队没有进入可见炮塔射程。旧局全为越崖机甲。同图延后空袭局另查普通陆路防空护卫跟进。 [旧局接敌记录](runs/approach-trace-round-05-player-mech-holdout/approach-summary.json)
- 候选将侦察接到持续的进场点，分开找越崖机甲和陆路护卫的通路，前排先会合、获得视野后对同一座塔持续开火。原超时局改为 26,634 帧取胜，18,360 帧前排进入总部 450 范围。三座塔各有至少两台机枪在十秒内命中并被拆掉。同种子延后空袭样本证实了普通陆路防空单位接近前锋。 [原生复测](runs/approach-trace-round-05-mech-advance-probe/approach-summary.json)
- 三张此前未用于竞赛的连通图在 2.5 倍的直接换边中为 18/18 胜，普通同对手从 20/24 到 24/24 胜。两张图原已全胜，新增的四胜均为 Hercules 的败局转胜。对上一版机甲流，默认 0/12、候选 8/12，三图和两个出生侧都有提升。 [定版报告](reports/round-05-mech-advance.json)
- 直接把新推进用于一倍，扩展快攻回归出现新增败局。定版按原生房规在 2.5 倍启用新推进，其余倍率沿用第四轮策略。定版引擎 90 局与各自已核验分支结果逐项相同，包含一倍 12 对快攻和 6 对水图。第五轮本批新增 490 局，零执行异常，490 份原生回放通过。 [按收入选择的定版检查](runs/round-05-mech-room-check/room-report.json)

## 已记录的训练线索

- 先用本轮扩展回归的一倍快攻败局查明低收入下的保线缺口。2.5 倍分支继续用真人或未参与调参的对手验证换线与空地接战。

- 下一批先复用《Volcano》种子 12011 出生侧 1、12113 出生侧 0，再跑《Crossing Large》种子 13007 换边。以第一座同打炮塔倒塌为起点，测前排耗损、第二批部队实际到场、同一路径是否通畅，以及能否压住新塔并转火已见的下一目标。优先单测首波进场前预留一支接应小队，按视野、敌方覆盖和实际到场决定继续或撤回。若正面通道持续被多座防御覆盖，再单独验证可达的侧翼目标。保留快攻、水图、空袭和换线对手。

- 持续保留真假空厂，分别检查对手可见的生产信号和真正出击的兵种。矿点防御按实际完工、矿位占有时间和护卫到场复核。用 `air_timing_benchmark.py run --run <赛程> --stage feint` 复现真假空厂对照，用 `audit_opening_pressure.py --run <赛程> --match <局号>` 生成十秒采样。

## 第三轮历史交接

- 完成的晋级策略为 `screened:5:5:500:900`，旧基线为 `cohesive:5:5:500:900`。`match` 和默认配置的 `train` 从 `champion.json` 读取当前策略。第三轮的 `round-03-screened` 已完成 304/304 局，零异常。
- 私有仓库为 `nirvanaxue/rusted-warfare-super-ai`。第三轮备份标签 `train-v0.1.2` 已验证，远端提交 `125fb2c9a533d217f0a7d09f38d852ef70c4fa19`。后续以 `.local/backup.json`、GitHub 标签和 `champion.json` 核对最新状态。 [第三轮 GitHub 版本](https://github.com/nirvanaxue/rusted-warfare-super-ai/tree/train-v0.1.2)
- 第三轮正式评估每组每版 32 局，四图、四个新种子、交换出生侧。普通对龟缩爆兵从 0 胜增至 8 胜，超时从 29 局减到 21 局。双方先发展八分钟的攻坚从 3 胜增至 19 胜，超时从 24 局减到 8 局。两个场景败局持平，快攻 16 胜持平，同收入 Impossible 从 0 胜增至 2 胜且各负 1 局。新增爆兵胜场来自《Islands》和《Depth charges》，两个出生侧均有增益。 [正式对照](reports/round-03.json)
- 旧版 25 局超时均完成原生回放校验。《Beach landing》10 局未接敌，终局仍有 215–217 辆普通坦克，新版按原条件重跑取得 5 胜、5 超时。《Ice Island》6 局和《Big Island》9 局均已接敌并留下至少一座敌方炮塔和敌方总部，新版重跑这 15 局仍超时。连通陆地图的旧版最多只有 0–1 座采集器，13 局终局有空军工厂，15 局终局均无空战单位。 [25 局复盘](reports/round-03-review.json)
- 第三轮首版 `siege:5:5:500:900` 有后期收益，但对快攻和 Impossible 回退。`screened` 在陆路受限时走跨水空军分支，加入防空、拦截预算和回防，连通陆地走旧版编队逻辑。分析连通图时从 `screened` 起步，并把 `siege` 的供给和集火改动作为可单测的候选。 [首版试验与回归](reports/round-03-trial.json)

## 第四轮历史复盘起点

1. 优先查连通陆地图的 15 局历史卡局。原对局在 `runs/round-02/`，逐分钟复盘在 `runs/round-03-review/`，同种子重跑在 `runs/round-03-recheck/`。从复盘 JSON 的 `cases[].match` 找局号，对读 `engine.log`、`replay-state.json` 和 `result.json`。
2. 围绕外围采集、炮兵和护卫是否能生产并抵达射程、敌方炮塔是否被持续压制来定位瓶颈。分别试验经济和攻坚改动，先用历史场次定位和筛选，再用预先锁定的陆路评估场次确认是否能把超时转成胜局。保留水图、快攻和同收入 Impossible 的回归对照。
3. 候选使用独立策略名，与当前基线在同一构建中运行。每对场次固定地图、种子、对手、出生侧、资金、收入、视野、时限和开火条件。第三轮采用 4 实例、8 小时预算、25 分钟模拟时限、视线迷雾、4000 初始资金、1 倍收入，后期组前八分钟限制主动进攻。策略只读本队单位、可见敌军、侦察记忆和静态地图。全局单位快照用于离线复盘。
4. 根据开发赛程挑候选，用独立种子和地图做最终对照。汇总按图、出生侧和对手分组，分别记录胜负、超时和异常。第三轮的门槛和配对格式可参考 `training-screened.json` 与 `arena.py`。下一轮重点检查连通陆地的净增胜场，同时核对海岛收益和控制组表现。稳定通过后再更新 `champion.json`、提交报告并备份新标签。

## 本机入口

```powershell
Set-Location -LiteralPath 'F:\RustedWarfareAI'
uv run --python 3.12 --offline python arena.py check --seconds 180
uv run --python 3.12 --offline python arena.py status --run round-03-screened
uv run --python 3.12 --offline python arena.py verify-replay --run round-03-screened --match 96
```

- `arena.py` 提供 `check`、`match`、`train`、`status`、`stop`、`resume` 和 `verify-replay`。暂停会让在跑对局结束，续跑会按原计划跳过有效场次并补跑错误。第三轮复现用 `train --config training-screened.json --run round-03-repeat --workers 4 --hours 8`。
- 第五轮用 `audit_land_openings.py` 复盘历史常规回放，用 `opening_benchmark.py` 运行开发和正式配对。配置、构建指纹与轮次目录见第五轮汇总。
- 策略改在 `overlay/core/src/main/java/com/corrodinggames/rts/game/ai/custom/training/TrainingStrategy.java`。无头开局、胜负和回放采样在 `overlay/desktop/src/main/kotlin/io/github/rwx/headless/TrainingMain.kt`。引擎改完后用 `./bootstrap.ps1` 重建。上游固定在 `a3e585da8bc2e11258d2395dbf4806dcfda57df1`，使用项目 JDK 25 和 `:desktop:headlessDist`。 [构建和命令](README.md)
- 正式发布遵循上方「正式版本发布」。需要单独同步已提交的 Git 树时，用 `uv run --python 3.12 --offline python backup.py --tag <新标签>`，并核对远端标签、文件树和策略配置。
