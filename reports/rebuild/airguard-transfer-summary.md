# 普通拦截：新图迁移未通过晋升阈值

按[冻结协议](../../docs/AIRGUARD-EVALUATION.md)使用 Nuclear war / Ice Lake、新种子1549、两档倍率与换位，对比地形候选和普通拦截。未使用这个结果回调策略。

| 对手 | 地形候选 | 普通拦截 |
|---|---:|---:|
| 等收入 impossible | 1 胜、5 负、2 无判定 | 1 胜、6 负、1 无判定 |
| air-raid | 6 胜、2 负 | 7 胜、1 负 |

只有 Ice Lake 2.5× 对 air-raid 的一个完整换位块改善（一局负转胜）；对 impossible 的已核验配对没有胜负翻转。三个无判定是两局原生回放校验和分叉、一局未取得终局。**未达到预定两个独立改善块；继续把拦截作为实验选项，不改默认。** 不把新图两选手都打赢 air-raid 误解为拦截机的功效，也不能覆盖第二轮联赛对同空袭对手的两张失败图。

[运行清单](airguard-transfer-plan.json) · [32 局逐场](airguard-transfer-games.json) · [空袭配对](airguard-transfer-air-raid-contrast.json) · [原版行为配对](airguard-transfer-impossible-contrast.json) · [指令统计](airguard-transfer-intents.json)。
