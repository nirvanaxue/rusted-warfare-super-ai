# 同时预算两条产线：已找到支持新开局的开发证据

Manipulation / Crossing、1811 与 1907、1× 双出生位；32 局皆为原生胜负与通过校验的回放。只比较开局决策框架；普通拦截版在可见威胁后的反应保留，不用隐藏信息。

| 原生对手 | 普通拦截开局 | 双产线开局 |
|---|---:|---:|
| air-raid | 0 胜 8 负 | 5 胜 3 负 |
| rush | 8 胜 0 负 | 8 胜 0 负 |

五局都是同地图、种子、出生位的负转胜，零反向退步。快攻已测试的八个条件全胜，没有拿这种已知的地面压力换分。**开发测试通过，尚不是未知地图/不同倍率的推广。** 正在复查机场就绪及是否在第一波接敌前已有拦截机，再按原先锁定的新图和对手验证。这不覆盖之前普通拦截的独立负面结论，也不改默认。

[开局算法和预登记](../../docs/PORTFOLIO.md) · [32 局逐场结果](portfolio-dev-games.json) · [空袭配对](portfolio-dev-air-raid-contrast.json) · [快攻配对](portfolio-dev-rush-contrast.json)。

### 同一出生位的原生复盘

Manipulation、种子 1811、1×、侧 0，等条件换开局，保留[普通拦截败局](replays/portfolio-control-air-loss-0000.replay)及[双线胜局](replays/portfolio-dual-line-air-win-0002.replay)。两盘都在正式原生裁定后通过回放校验，发布字节与原始结果 SHA-256 一致。它们不是游戏安装文件；查看与再核验用此仓库的锁定 RWX 版本，不保证 Steam 原版可直接读。
