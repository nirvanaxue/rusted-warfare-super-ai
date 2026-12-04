# 试打看什么：三种不同的证据，不是一条万能配置

先确认你使用本分支的固定 RWX 构建，而不是把代码或回放放进 Steam 原版目录。没有传 `--policy` 的时候仍用原历史冠军。Linux 的本轮原生引擎和回放通过验证；真人桌面房、Steam 兼容都未验证。

| 你想复看什么 | 试用候选 | 可以期待什么 |
|---|---|---|
| 开放地面图，对照旧冠军 | `arena-resolved` | [独立 60 局](../reports/rebuild/formal-resolved-summary.md) 47 胜 11 负、2 无判定；没有泛化到所有岛图。 |
| 两出生位确实被海峡隔断时 | `arena-amphibious` | [跨水验证](../reports/rebuild/amphibious-transfer-summary.md) 陆路不够用时才切悬浮，Islands 8 战全胜；Coastline 有多场无判定。 |
| 最先吃亏的是对方早期空袭 | `arena-portfolio` | [独立 48 局](../reports/rebuild/portfolio-transfer-summary.md) 对专门空袭 AI 由 5–3 到 7–1；对等收入的原版强对手没有净提升。 |
| 陆工只有本岛初始矿，另一岸完全断开 | `arena-portfolio-island-bridge` | [Random Islands 独立验证](../reports/rebuild/island-bridge-transfer-summary.md) 双倍率换位四胜，旧臂四无判定；仅支持触发拓扑和实测对手。 |

## 自己试一盘

先运行 `python play_local.py maps` 取得本地精确地图名。示例：

```sh
python play_local.py start --run practice-two-lines --policy arena-portfolio --income 1.0
```

传 `--map` 时，整段地图名必须带引号。命令只安排本地试打房，不公开，不替你开局。

要试本轮确实跑过的断岸图，可以用：

```sh
python play_local.py start --run practice-island --policy arena-portfolio-island-bridge --map "maps/skirmish/[p8]Random Islands (8p).tmx" --income 1.0
```

这张图的两出生位都只有一座陆路可达矿。若换图发现工人本来就能走到下一座矿，悬浮工程师版不会强制走昂贵的跨水科技路线。

## 建议先看这组同场对照

[一盘普通拦截败局](../reports/rebuild/replays/portfolio-control-air-loss-0000.replay) 对 [一盘双产线胜局](../reports/rebuild/replays/portfolio-dual-line-air-win-0002.replay)。两者是同一图、同一种子、同收入与出生位。可用 `python arena_verify_published.py portfolio-dual-line-air-win-0002.replay` 校验归档文件；[完整得分与核验范围](../reports/rebuild/portfolio-summary.md) 比单盘演示更重要。

先看第一批对地飞机进入视野前，己方是否真有可用拦截机。再看抢矿后实际落地的军力与对方是否改变打法。军队更多、局更长、下单次数更多，本身都不是胜负。
