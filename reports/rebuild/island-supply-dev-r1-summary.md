# 矿位预算在一张水图解决了僵局，另一张水图没有第二座地面可达矿

复原源码后，完成两图、两种子、1×、双方换位的 16 局开发对照。四局有真实原生胜负与校验通过的回放；其余十二局均无原生裁定，未算输赢。

| 地形 | 原双线 | 有矿位预算的双线 | 同游戏时间验证 |
|---|---:|---:|---|
| Shore to Shore | 0 胜、0 负、4 无裁定 | **4 胜、0 负** | 四个匹配条件同在第 10 游戏分钟从 1 座变 3 座 |
| Isle Ring | 0 胜、0 负、4 无裁定 | 0 胜、0 负、4 无裁定 | 原生公开路网 LAND 仅 1 座可接近，HOVER 能接近 20；没有新的地面工人抢矿项目，采样值无变化 |

Shore 的新行为确实消除了这组比较里的无结算状态，但**没有「原本确定输、再次确定赢」的证据**。开发闸门的完工矿组通过、原负变胜数量没通过，故不打开这一策略的留出地图，不改默认。Isle Ring 需要能过水的工人，而不是为不可达的地面路线再多花预算；这被另立成开发机制实验。

[冻结清单](island-supply-dev-r1-plan.json) · [16 局原生证据](island-supply-dev-r1-games.json) · [共同时间窗配对矿井](island-supply-dev-r1-observed.json) · [逐座变化](island-supply-dev-r1-contrast.json) · [开发门槛](island-supply-dev-r1-gate.json) · [Shore 原生回放样本](replays/island-supply-shore-win-0002.replay.gz)。
