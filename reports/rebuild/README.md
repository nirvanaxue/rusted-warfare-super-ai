# 铁锈战争超级 AI：重构实测入口

这不是“换个默认名字”或一套只跑玩具模拟器的脚本。新增的规划、机动判断和行为对照都在锁定的 RWX 原生对局中测试；原默认冠军与 `train-v0.1.4` 标签不变。

| 问题 | 可核验结论 |
|---|---|
| 新开局 + 原生类型修正能赢历史冠军吗？ | [第一批冻结留出 60 局](formal-resolved-summary.md)：47 胜 11 负 2 未决，覆盖 28/30 个换位块 |
| 能外推到岛屿/登陆类吗？ | [第二环境 36 局](island-stress-summary.md)：4 胜 29 负 3 局回放未核验，不能外推 |
| 击败别的强对手了吗？ | [等收入原版行为 impossible](secondary-resolved-native-1.json)：两张开发图，简单候选 1 胜 7 负；[额外对照](secondary-native-controls-1.json)含未决，不能排成统一榜 |
| 分组扩张、纯侦察和集合分别有效吗？ | [逐步实测](../../docs/PROGRESS.md)保留正反证据；多种实现没有晋升，不凭下单数量和时长判定强弱 |
| 专门的可达性判断有没有改善渡水？ | [匹配开发条件](amphibious-dev-contrast.json)四个 Beach Landing 出生位/倍率条件由负转胜；Big Island四局不变。[独立迁移协议](../../docs/WATER-EVALUATION.md)与逐局文件单独维护 |

- [可下载的原生回放](replays/)含确定的好局与败局，附 SHA-256；不是原版游戏安装包。
- [运行说明及可选真人练习 CLI](../../README.md)；未验收真人、GUI 实机或 Steam 原版兼容。
- [RWX 覆盖边界核验](source-provenance.json)、[留出规则](../../docs/HOLDOUT-PROTOCOL.md)、[阶段记录](../../docs/PROGRESS.md)。不把超时、缺失或回放分叉计成任何一方获胜。
