# 双产线的独立地图验证：对空袭有迁移，但不是全局强

两张未用作此策略开发的地图 Shore to Shore / Two Sides，种子2011、1×与2.5×、双方换位，设计在知道这些输入的对局成绩前锁定。48 局记录完整，40 局有校验通过的原生胜负；2 局录像校验和分叉，6 局未取得终局。无判定均不计胜负。

| 对手 | 普通拦截 | 双产线开局 |
|---|---:|---:|
| air-raid | 5 胜 3 负 | **7 胜 1 负** |
| rush | 6 胜 0 负、2 无判定 | 4 胜 0 负、4 无判定 |
| 等收入 impossible | 3 胜 4 负、1 无判定 | 3 胜 4 负、1 无判定 |

- **有效迁移：** 对空袭在 Shore to Shore 2.5×、Two Sides 1× 各一场明确负转胜，无胜转负，两张图各一个完整改善块。
- **快攻不回归只能限定地图：** Two Sides 的四场对照均为胜。Shore to Shore 1× 两臂都没有结果，2.5× 旧臂两胜而双线有两个无判定，不能声称快攻跨图均不退步。
- **不泛化为新冠军：** impossible 两边净胜负相同，具体两场翻好、两场翻坏，并各有一个未判定，不能当成普适优势。默认策略未改，也未真人实际对战。

[冻结规则](../../docs/PORTFOLIO.md) · [48 场逐局证据](portfolio-transfer-games.json) · [空袭配对](portfolio-transfer-air-raid-contrast.json) · [快攻配对](portfolio-transfer-rush-contrast.json) · [原版行为配对](portfolio-transfer-impossible-contrast.json)。

复盘了两次负转胜和两个同条件控制。两次胜局均有真实拦截机交战，原生回调分别把 110 / 35 次敌机移除归给拦截机（比赛时长不同，不做横比，也不证明单一因果）。两次控制败局都没有该单位造成伤害的记录。说明不是只给基地多开一座厂，也不是预测报表替代真正的出战。[原生交战回调](portfolio-heldout-air-flips-combat.json)
