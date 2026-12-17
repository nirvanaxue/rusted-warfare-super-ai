# 赤潮的侦察接应和交战评估

[本轮数据](../../reports/ct3-contact.json) · [训练结论](../../reports/ct3-contact.md) · [安卓版](../../reports/tide-v022.md)

## 文件与边界

- `schedule.py` 与 `neural/field.py` 使用独立原生对局。训练和发布的策略源文件在 `neural/town`。未开关的旧行为用于对照。只有部署清单中的策略会在手机上运行。安卓菜单只显示赤潮，历史编号查询兼容原经济档。
- `Review.java` 仅在电脑记录本队采样。每 5 秒记录资产和当前能接敌的兵力，每 15 秒记录兵种。脚本在战后合并双方，不把全图对象传给策略。线上选点只使用静态地图、公开座位、本队信息、可见单位和此前目击的位置。
- `Clash.java` 生成 36 维局部交战输入。`data.py` 对比同一批单位 15 秒后的造价折算损失。`train.py` 训练 32 维隐藏层，使用 AdamW 和按对局均衡的损失。训练集、选轮次的验证集和测试集按地图家族隔开。同一地图同一指令流只提取一次，扩充训练还会去除重复片段。模型训练时用千分位精度记录特征，部署时使用浮点值。
- `ContactOrder.java` 决定短时集火与回撤，`Balance.java` 协调陆图补兵，`WingSupply.java` 协调后期投资和空军生产，`Strike.java` 选择绕行、目标和搜索分区，`MaritimeCleanup.java` 分配反潜单位。`Perimeter.java` 按实际威胁给防空升级留出资金。训练中存在只供对照的分支，不能将所有试验当作正式功能。
- `gate.py` 先记录代码、地图、对手、模型、房规和引擎指纹，再运行两边换位的比较。`revision.py` 在第一次测试结果公开之后创建另一组新布局。之前批次按原始编译目录复核，不能直接用新代码重建后宣称与历史对照等价。

## 本机复核

从 E 盘项目根目录运行。工作区的 runs、.local、上游引擎和专用训练环境均保留在本地。以下命令需要这些资料。公开 APK 可直接运行，不依赖本地日志。新训练使用新检查点名。

```powershell
.\neural\run.ps1 advance.test
.\neural\run.ps1 advance.train example_clash duel1 duel2 duel3
.\neural\run.ps1 advance.parity clash2 meeting mature
.\neural\run.ps1 advance.gate evaluate update
.\neural\run.ps1 advance.metrics normal shore island late
.\neural\run.ps1 advance.audit --complete
.\neural\run.ps1 advance.view
.\neural\run.ps1 advance.report
```

`town_x_final` 和 `town_x_equal` 是第一次锁定的候选，`town_x_update` 是复测。最终发布版的代码以 `android/models/manifest.json` 和 `town_roomX16` 的构建指纹为准。不同构建可以使用同一组策略标志，复核必须同时匹配构建和权重。训练语料由 `advance.data` 从 collect、alpha、contact 三批生成。已知问题场景的输入来自两份获准使用的私人录像，训练专用的陪练、局面快照和原录像不打包。

`advance.android_test` 检查手机端录制、桌面改名重读和模型加载日志。`advance.phonecheck` 在电脑用相同引擎分别运行训练代码和安卓生成的 Java，再比较命令哈希。任何跨端校验差异都应保留在报告中。实机耗电、帧率和长时间运行仍要单独验证。
