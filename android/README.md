# 赤潮 III 0.2.7 Android 构建

安装时直接使用 Release 内的签名 APK。自行构建需要 Windows、PowerShell 7、Git、GitHub CLI、uv、Android SDK Platform 37 和 Build Tools 36.0.0。项目使用 environment.json 锁定的 RWX 源码和工具链。请使用独立检出目录，输出会写到 .local，避免和其他版本共用生成文件。

## 准备

先设置 ANDROID_HOME，再从项目根目录运行。将下面的 APK 路径改为本地的 RW1.15.apk。脚本只读取输入，校验其 SHA-256，并提取与移植版本匹配的资源。原始 APK 和开发者签名密钥不在仓库内。

```powershell
uv python install 3.12
.\bootstrap.ps1
uv run --offline --python 3.12 python -X utf8 android/prepare.py 'D:\Games\RW1.15.apk'
```

输入文件 SHA-256 为 `60e05a1fd3d8de493521cfeffaca1a7e66082335de994a68bc711f9930903287`。platform.patch 提供安卓平台改动，包括回放、分享和单人战役室。tide_android.py 调用 android/ct3.py 从源文件生成运行时代码，读取 android/models/manifest.json 并逐一核对 14 份离线参数。各文件位于 APK 的 ct3 目录。工程在 .local/ct027-release/rwx，初次生成后可用 `uv run --offline --python 3.12 python -X utf8 tide_android.py` 刷新模型和代码。不要在同一目录反复执行 prepare.py。

## 生成安装包

```powershell
$root = (Get-Location).Path
$env:JAVA_HOME = Join-Path $root '.local/toolchains/jdk-25.0.5'
$env:GRADLE_USER_HOME = Join-Path $root '.local/gradle-home'
$gradle = Join-Path $root '.local/toolchains/gradle-9.8.0/bin/gradle.bat'
$tools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
Set-Location .local/ct027-release/rwx
& $gradle --max-workers=4 :android:assembleRelease
Set-Location ..
uv run --offline --python 3.12 python -X utf8 compact.py
& "$tools/zipalign.exe" -f -P 16 4 compact.apk aligned.apk
& "$tools/apksigner.bat" sign --ks 'D:\Keys\my-signing-key.p12' --out Crimson.apk aligned.apk
& "$tools/apksigner.bat" verify --verbose --print-certs Crimson.apk
```

原仓库签名版本还可在项目根目录复核。先将项目 JDK 的 bin 加入当前进程的 Path，再传入已下载的 APK 与 Build Tools 目录。

```powershell
$env:Path = "$env:JAVA_HOME/bin;$env:Path"
uv run --offline --python 3.12 python -X utf8 android/verify_ct3.py .\RW1.15-CrimsonTide-v0.2.7.apk $tools
```

签名步骤使用构建者自己的密钥并由工具询问密码。使用不同密钥的安装包无法直接覆盖发布版，也不会通过官方签名指纹检查。测试签名构建也可用 `:android:assembleDebug`。应用包名为 `io.github.rwx.crimson`，最低 Android API 28。支持 arm64-v8a、armeabi-v7a 和 x86_64。

应用列出赤潮同经济和 1.5 倍两个入口。两档使用相同策略，保留旧编号和旧存档对应的收入倍率。回放前缀分别为 CT_III_100_027 和 CT_III_150_027。

## 决策模块

android/precise.py 把 android/precision 中的运行时代码接到原有安卓控制器。启动时校验清单中的 14 个参数文件，包含兼容和实验参数，触发条件决定具体参与决策的模块。未启用短时随机试验分支。MobileBoard 只读公开地图和阵营，按开局矿位去重并计算 19 个特征。布局未匹配时交由动态策略选择首厂。不同对局重新初始化协作频道与矿位预约。

构建需要解析 Gradle 依赖，首次构建请保持联网。若用于覆盖安装，必须与已安装应用签名一致。原发布密钥和真人录像均不包含在源码包中。
