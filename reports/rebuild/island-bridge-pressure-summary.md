# 悬浮工程师面对等收入原版强对手：没有净收益

Isle Ring / Random Islands，2511 和 2531，双方 1× 同收入、换位。地图已用过，改的是**对手和种子**，不是再一组新图。16 局全部产生原生终局、回放全部核验。

| 策略 | 胜 | 负 |
|---|---:|---:|
| 只给现有工人分配矿址 | 3 | 5 |
| 再储蓄升级、买跨水工程师 | 2 | 6 |

八对同席对照：2 个原负转新胜、3 个原胜转新负、3 个都负。两次翻赢都在 Isle Ring 的席位 0；Random Islands 的新增策略四场全负。后者四场都出现储蓄记录，但没有观察到升级、工程师完工，或第 10 个游戏分钟多出任何矿。八对里只有一对由一矿变三矿，恰好从胜转负；绝不能把矿数视为胜负替代。

此前对 rush 时，跨水工程师确实能打破特定出生地形的经济僵局。这里的反例说明：**能过水，不代表值得在压力下先存科技钱。** 这组能定位到储蓄立项早于实际收益，但不能单凭日志证明每场因果关系。保留该候选为研究策略，不升默认；下一步用独立小样本分离「储蓄挤占保护性订单」与「保护建好仍不能赢」。

[等收入预登记](island-bridge-pressure-plan.json) · [原生逐局结果](island-bridge-pressure-results.json) · [配对胜负](island-bridge-pressure-contrast.json) · [按共同游戏时间量的完工矿与工人](island-bridge-pressure-observed.json)

同场可复看：[普通矿位版的胜局](replays/island-pressure-baseline-random-win-0004.replay.gz) vs [储蓄版的败局](replays/island-pressure-bridge-random-loss-0006.replay.gz)。都是 Random Islands、2511、出生位 0、等收入 impossible；两份解压后均与原裁判计算的 SHA-256 相符。它们是预登记配对内的一个明显反例，不代表全部地图。
