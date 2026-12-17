# 赤潮的沿海交战与工人调度

本轮保留六个网络及其权重。策略通过同局面的不同决策分支和换边对照选择。试打包使用与桌面实验同源的 Channel 和 Coast。两档难度只改变收入。

## 数据边界

- 开局可用地形、矿点和公开出生位。运行时只接收己方单位、当前可见敌人及已侦察的建筑位置快照。再次观察原址后清除失效的固定火力记录。
- 游戏侧通过可见防空塔的施工状态及队列是否为空判断升级窗口。判定不读取敌方余额、工厂队列内容、暗处单位位置或隐蔽建筑的生命值。普通移动目标不会在失去可见性后继续被点杀。
- 封锁由争夺矿点附近的交战触发。判断本地补员能力时只考虑已发现的生产建筑。失去工人视野不能当成击杀。侦察、断援最多占用两架健康对地飞机，来路和绕行都要避开已知防空。没有安全航路或本部受威胁时放弃。
- 训练侧 RoleFixture 可选恢复两队的原始迷雾格和可见升级场景的防空塔进度。真人录像、逐帧文件、建造计划和对局目录只在本机。无迷雾格的早期重建排错批次不计入最终分支对照。重建不包含全部在途炮弹、冷却、移动、生产队列或先前策略记忆。对手按时间分段的建设计划继续行动，不能据此推断对真人的胜率。

## 测试方法

在配置好训练工作区和已有模型的环境内运行。配方起点为 x_rematch_challenge.json 中的 recipe，追加下列组件。不同源码修订必须使用不同构建目录。

```powershell
$start = (Get-Content runs/ct3/field/x_rematch_challenge.json -Raw | ConvertFrom-Json).recipe
$prior = "$start+ArcStep+DepthLine+Commit+Maneuver+Steady+OreFirst"
$current = "$prior+Coast+Channel"
& ./neural/run.ps1 advance.channel layouts
& ./neural/run.ps1 advance.schedule dirDevB20 B20 $current '2,1,23,3,6,4,12,20' 'v021,v111' 3000 4 --seed 714972 --weight clash3 --moves branchCombined
& ./neural/run.ps1 advance.schedule dirConfirmB16 B16 "$prior,$current" district v021 2400 5 --seed 143117 --manifest runs/ct3/field/x_channel_guard.json --weight clash3 --moves branchCombined
& ./neural/run.ps1 advance.schedule dirFinalB19 B19 "$prior,$current" district v021 2400 5 --seed 337691 --manifest runs/ct3/field/x_channel_final.json --weight clash3 --moves branchCombined
& ./neural/run.ps1 advance.schedule dirFinalB20 B20 $current district v021 2400 5 --seed 337691 --manifest runs/ct3/field/x_channel_final.json --weight clash3 --moves branchCombined
& ./neural/run.ps1 advance.channel report
```

最后一条汇总命令需要同时保有旧版基准、封锁前实验及冻结文件。缺少历史档案时可独立运行B20 下的两种配方同构建对比（把最后一组单配方改为双配方，并指定新批次名），按地图、种子、对手和席位匹配。生成地图不包含原游戏图像或地形文件。

统计胜负和未决。未决在计分时折半，比赛时限仅是离线比较的观察窗口。每种地形布局及其换边结果作为一个整体，进行一万次有放回抽样，报告配对得分差的 95% 区间。样本较小，不能把方向性变化当成稳定优势。订单事件按有记录的场次计数。完工观测按每 15 秒采集的存活建筑计数，短暂存在的单位可能被漏记。
