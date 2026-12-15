# 手机 Agent 真机回归

在 Android 10 及以上的授权测试设备上使用。下列示例从仓库根目录运行，要求已准备当前版本的正式 APK、配套资源和 Android SDK。用 `adb devices -l` 确认设备后，把示例中的设备参数替换成目标序列号。请保持屏幕解锁，使用系统软键盘。

```powershell
$serial = '<设备序列号>'
$qa = 'mobile-android/tests/local-agent-ui'
$build = 'mobile-android/out/device-qa'
$version = ([xml](Get-Content -Raw mobile-android/AndroidManifest.xml)).manifest.versionName
& "$qa/build-device.ps1" -TargetApk "mobile-android/out/AIAnywhere-$version.apk"
adb -s $serial install -t -r "$build/DeviceTarget.apk"
adb -s $serial install -t -r "$build/runner/LocalAgentUiSmoke.apk"
& "$qa/device/test.ps1" -Serial $serial
```

脚本从给定 APK 提取并核对 `classes.dex`，从当前工作树打包资源。测试应用和测试工具使用独立包名、测试签名及数据目录。请勿将测试工具改为指向正式应用。默认报告保存在 `mobile-android/out/device-qa/reports`。截图只绘制测试应用的界面，系统键盘和通知栏不会入图。

- `long` 检查 450 条记录的分段加载、切换过程显示、滑动停住再松手、回到最新。`firstLayoutUs` 记录从开始渲染到消息列表首次布局的时间，`renderCpuUs` 只计渲染期间的线程 CPU 时间。`pageDelta`、`swipeDelta*` 和 `afterRelease*` 记录阅读位置的偏移像素数。
- `keyboard`、`attachment`、`bubbles` 检查横屏软键盘、带附件的多行草稿、移除附件、选中文本和收到新消息时的阅读位置。
- `settings` 分别打开聊天、打开模型配置、切换模型各 6 次。`chatOpenUs`、`clickUs`、`switchUs` 只计主线程处理对应操作的时间。`channelUs`、`firstRowUs` 从点击计到通道入口、当前配置行分别完成布局、取得窗口焦点且可点击。`switchReadyUs` 从选中模型计到聊天顶栏显示新模型并恢复焦点。以上均以微秒计，另记的 `openMs` 包含等待界面空闲的时间。
- `settings` 对 64 个演示模型执行 33 次过滤，`filterUs` 只计算主线程处理搜索输入的时间。`agyAlias` 检查能否用简称找到改名后的电脑。测试还会模拟配置读写受阻，检查聊天和设置能否关闭重开、通道入口能否及时显示、旧请求会不会覆盖新页面，以及连续点选时是否只切换一次。对应结果为 `blockedChatRecovery`、`blockedReadRecovery`、`channelDuringRead` 和 `blockedSwitchRecovery`。
- `sheet` 检查服务器设置、校验、重开、取消，以及双击「更多操作」后能否一次关闭并返回主界面。
- `files` 在选择器返回处注入测试文件的 URI。要实际走系统文件选择器，另运行 `& "$qa/device/test.ps1" -Serial $serial -Cases picker`。此项在公共媒体目录临时创建合成 PNG 和 PDF，只点选与本次文件名完全匹配的 DocumentsUI 项目，结束时按 URI 删除。本机 HTTPS 测试接收端解码请求，核对颜色、页序和下一条纯文字，不连接真实模型。

测试结束后，只卸载这两个测试包。

```powershell
adb -s $serial uninstall local.ai.anywhere.deviceqa.runner
adb -s $serial uninstall local.ai.anywhere.deviceqa
```
