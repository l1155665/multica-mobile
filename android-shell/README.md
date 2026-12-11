# Android WebView 外壳

此工程为 Android 端启动器，运行在 Android 8.0（API 26）及以上，网页还要求系统 WebView 足够新。源码版本为 1.2.0（`versionCode=5`）。打开后由用户填写手机可访问、证书有效的 Multica HTTPS 地址；安装包不会预填或自动连向某台服务器。

安装 JDK 17、Android SDK Platform 34 和 Build-Tools 34.0.0，按环境设置 `JAVA_HOME`、`ANDROID_HOME`。在本目录执行：

```sh
./gradlew testDebugUnitTest assembleDebug
```

Windows 上用 `.\gradlew.bat testDebugUnitTest assembleDebug`。安装产物 `app/build/outputs/apk/debug/app-debug.apk`，打开并填写自身部署的网页地址。桌面浏览器不参与连接。可用 `-PmulticaAddressHint=https://multica.example.com` 指定输入框提示；只有用户提交的输入才是连接地址。

如需自行签名，Windows 脚本 `build-release.ps1` 接受 `-ToolsRoot` 和 `-SigningDir`，两项均须显式传入。工具目录包含 `jdk-17*` 和 `sdk`；签名目录在仓外，包含 `release.p12`（别名 `multica-release`）及 `password.txt`。脚本运行单测、Lint、构建和签名核验。用自己的密钥签名，签名不同的 APK 不能直接覆盖已安装的一份。

整页重载入口在「设置 → 重新加载网页」。从设置重载或在加载错误页点「重试」，都要先确认。主页面还没加载好时，按系统返回键或打开「设置」也会先确认。

页面的竖屏功能来自服务端网页，见[网页补丁](../web-patches/README.md)。Multica 图标及上游版权信息随附在[上游许可与声明](../docs/third-party/multica/)中。
