# 对等收入 impossible 的原生防空对照

两张地图 Hills、Fire Bridge，两个收入倍率，交换出生位。seed 29 用于复盘开发；seed 73 是预登记后才开放的新种子，但地图并不新。所有 48 局均有可核验的原生胜负。

| 等收入对手 | 方案 | 开发种子 29 | 新种子 73 |
|---|---|---:|---:|
| impossible | 跨水版不加防空 | 2 胜 6 负 | 1 胜 7 负 |
| impossible | 补空厂 / 拦截机 | 2 胜 6 负 | 3 胜 5 负 |
| impossible | 补基地静态防空 | 2 胜 6 负 | 0 胜 8 负 |

新种子的拦截分支在 Fire Bridge 1×、Hills 2.5× 的两个完整换位条件各翻一局，没有反向退步，达到预设的复测门槛。但其中一场翻转没有记录到新增防空下单，另一场记录了五次拦截机命令接受。尚不能把两场都归因于拦截机实际参战。开发种子的净改善为零，对强对手依然败多胜少，不替换默认。静态方案无支持证据：甚至有两场接受了 710 / 360 次静态建造命令仍输，必须从回放区分命令落地、施工、完工和交战。

- [预登记规则](../../docs/AIRGUARD-EVALUATION.md)
- [开发逐局](airguard-dev-games.json) · [新种子逐局](airguard-fresh-games.json)
- [拦截逐条件](intercept-73-contrast.json) · [静态逐条件](flak-73-contrast.json) · [下单明细](airguard-73-intents.json)
