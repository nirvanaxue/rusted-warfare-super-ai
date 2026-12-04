# 已知失败的原生回放，仅用于修裁判

`escort-interlocked-large-desync.replay.gz` 是护航换图试验第 3 号位置的原生回放。**此局不计胜负。** 归档它是为了复现裁判分叉，不是保存胜局。解压 SHA-256 为 `9df62d9b897244890bbc42bcb5c454b01d9241fff34f8e921346cc86008eb277`。[第 3 号原始结束时钟](../portfolio-escort-transfer-r1-results.json)和[真实构建证明](../portfolio-escort-transfer-r1-checkpoint.json)不可用别局代替。

在锁定的 RWX 构建里用原生回放读取器，输入该原生文件和该槽位的记录 ticks。用相同 JAR、从原运行目录和干净目录各读了一遍：首个不同值同在第 95325 tick，随后两次校验也逐个相同。见[逐帧摘要](../portfolio-escort-replay-diagnostic.json)。此失败可能来自记录与重放的引擎路径差异；没有证据宣称根因就是护航、线程竞争或地图尺寸。不从首个不同 tick 后推断可验证战果。
