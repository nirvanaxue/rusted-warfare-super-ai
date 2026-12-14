# Android 构建

安装时直接使用 Release 内的签名 APK。自行构建需要 Windows、PowerShell 7、Git、GitHub CLI、uv、Android SDK Platform 37 和 Build Tools 36.0.0。项目使用 environment.json 锁定的 RWX 源码和工具链。请使用独立检出目录，输出会写到 .local，避免和其他版本共用生成文件。

## 准备

先设置 ANDROID_HOME，再从项目根目录运行。将下面的 APK 路径改为本地的 RW1.15.apk。脚本只读取输入，校验其 SHA-256，并提取与移植版本匹配的资源。原始 APK 和开发者签名密钥不在仓库内。

```powershell
uv python install 3.12
.\bootstrap.ps1
uv run --offline --python 3.12 python -X utf8 android/prepare.py 'D:\Games\RW1.15.apk'
```

输入文件 SHA-256 为 `60e05a1fd3d8de493521cfeffaca1a7e66082335de994a68bc711f9930903287`。platform.patch 提供安卓平台改动，包括回放、分享和单人战役室。tide_android.py 应用当前版 AI 和界面改动。

## 生成安装包

```powershell
$root = (Get-Location).Path
$env:JAVA_HOME = Join-Path $root '.local/toolchains/jdk-25.0.5'
$env:GRADLE_USER_HOME = Join-Path $root '.local/gradle-home'
$gradle = Join-Path $root '.local/toolchains/gradle-9.8.0/bin/gradle.bat'
$tools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
Set-Location .local/ct110/rwx
& $gradle --max-workers=4 :android:assembleRelease
Set-Location ..
uv run --offline --python 3.12 python -X utf8 compact.py
& "$tools/zipalign.exe" -f -P 16 4 compact.apk aligned.apk
& "$tools/apksigner.bat" sign --ks 'D:\Keys\my-signing-key.p12' --out Crimson.apk aligned.apk
& "$tools/apksigner.bat" verify --verbose --print-certs Crimson.apk
```

最后两行使用构建者自己的密钥并由工具询问密码。使用不同密钥的安装包无法直接覆盖发布版。测试签名构建也可用 `:android:assembleDebug`。应用包名为 `io.github.rwx.crimson`，最低 Android API 28。支持 arm64-v8a、armeabi-v7a 和 x86_64。
