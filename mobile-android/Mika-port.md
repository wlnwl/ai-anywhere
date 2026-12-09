# Mika 能力迁移范围

## 0.8.42 安卓本机工作区

在手机 Agent 输入“/手机工具”，或从对话的工具菜单进入。电脑工作台和助手聊天也能识别本机指令。配置模型的操作使用 AI Anywhere 自己保存的服务配置。以下是手机端功能的具体范围。

| 类别 | 入口和行为 |
| --- | --- |
| 操作 App | 在系统中将 AI Anywhere 设为默认数字助理。系统提供的普通页面文字可以预览并总结。“在设置里打开显示页面”可通过无障碍打开普通菜单，并核对页面标题。微信、QQ 等通讯应用沿用单个联系人、单条消息的可见界面流程。群聊总结只覆盖给出的消息。 |
| 上网 | 输入“/研究 耳机型号 用户评价”，搜索公开网页并对最多三个来源生成带出处的答复。研究浏览器可切换桌面和手机网站、保持登录、选择一个文件上传和保存下载。输入“/论文”可选择 PDF 逐页翻译和导出中文 Markdown。 |
| 文件 | “文件与媒体制作”支持音频转写和会议纪要、最多六张截图识别为一个 Excel 工作簿。“/沙箱”打开本对话的离线 Linux。Python、Node.js 与 shell 在模拟机里执行，可导入文件，执行完成后保存 /work 并导出 tar。“/沙箱 任务 …”将已选工作区的处理任务交给模型。 |
| 生成 | 选择照片、目标服务、媒体模型 ID 和编辑提示词，用 OpenAI 或 Gemini 编辑。火山方舟 Seedance 支持提示词或首帧图片生成 5 秒视频，可以按已提交的任务 ID 查询结果。费用和模型可用性取决于用户自己的 Key 和端点。 |
| 电话 | “打给王师傅，问明天几点能来修空调”按姓名查找联系人并打开系统拨号器。返回后填写实际通话结果，确认后进入微信草稿。 |
| 手机数据 | 日历改期后可逐一预览参会人短信，并在系统短信应用发送。支持带结束时间的勿扰规则。在系统短信中选择单条验证码文本分享给 AI Anywhere，可仅在本机查看。 |
| 自动化 | “/签到”可选择淘宝、京东、支付宝及每日时间。需要手机解锁、可见签到入口和系统无障碍授权。当系统限制后台启动时，通知带回本机例程。价格条件支持绝对金额或百分比，网页需提供无歧义的公开商品价格。 |
| 小应用 | 内置喝水记录支持按天和本周统计。自然语言可建立带文本、数字和布尔字段的本地表单。每个工具独立存储，可查询记录和撤销最近写入。也可以安排定时追加一条带来源的提醒记录。提醒单独标记，不计入实际喝水量。 |

参考源码固定在 [Mika 7d5bc78](https://github.com/wangzan101/Mika/tree/7d5bc78b7111c20477a29acc58a8044e764d489e)。离线 Linux 的内核、模拟器、用户态包和哈希在 `assets/sandbox/sources.json`，构建脚本为 `prepare-sandbox.py`。真实联系人收发、运营商通话、支付及自付费生成需要用户的账号、服务和相应的系统授权。

## 0.8.41 手机独立模式的八类能力

本表针对 AI Anywhere 安卓端在未连接 Mika 或电脑时的功能。[Mika 中文说明](https://github.com/wangzan101/Mika/blob/main/docs/readme/README.zh-CN.md)

通信发送参照了 Mika 在 Android 无障碍树里结合文字、描述、提示文字和控件类型定位元素的做法。AI Anywhere 用提示文字辅助识别搜索框，跳过密码控件，只在一条明确指令指定的应用内查找和核对联系人。Mika 的多屏采集、桌面浏览器和可执行沙箱各有独立模块。[Mika 控件查询](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/cap/phone/PhoneAutomationEngine.kt) · [多屏采集](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/cap/phone/PhoneAutomationTools.kt) · [浏览器](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/app/src/main/java/com/wangzan101/mika/cap/web/WebScreen.kt) · [沙箱](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/cap/sandbox/SandboxTools.kt)

| 类别 | AI Anywhere 已接入 | 仍缺的用例 |
|---|---|---|
| 操作 App | 打开应用，在可识别的通信界面按完整姓名查找并发送一条文字 | 自动翻阅群聊并总结全天内容、默认数字助理携当前屏唤起、在任意应用自主导航 |
| 上网 | 调起浏览器搜索，在内置网页阅读页提取选定页面的文字供模型总结 | 手机独立 Agent 驱动桌面浏览器跨网站调研、自动下载论文并交付整篇译稿、通用上传下载 |
| 文件 | 用户选取文本、图片、日志或 PDF 页面供模型分析，可以保存文本文件 | 每个对话独立运行 Python、Node 或 Shell；录音文件转写；从多张截图直接交付 Excel |
| 生成 | 配置视觉模型后可以分析输入图片 | 生成或编辑图片、照片生成视频及可下载的媒体成品 |
| 电话 | 把给定号码填入系统拨号界面 | AI 拨出或接听并进行语音对话、根据通话内容起草跟进消息 |
| 手机数据 | 查询所选日历、创建日程和确认改期、设置闹钟 | 自动通知参会者、读取短信验证码、定时开关勿扰 |
| 自动化 | 一次性和重复提醒、由用户启动的聊天待办队列 | 定时跨 App 签到、后台盯价并按价格变化通知 |
| 小应用 | 本机聊天保存对话、记忆与技能 | 从对话生成有独立界面和数据的小应用、让定时任务往里写入数据 |

Mika 把长按电源键的数字助理入口注册为 Android 语音交互服务。电话、生成、手机数据和小应用分别有工具入口；定时巡检由条件任务触发器启动。对应实现见 [数字助理](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/app/src/main/java/com/wangzan101/mika/assist/MikaVoiceInteractionService.kt)、[电话](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/calls/PhoneCallsCapability.kt)、[图片工具](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/cap/image/ImageTools.kt)、[视频工具](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/cap/video/VideoTools.kt)、[手机数据](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/cap/phonedata/PhoneData.kt)、[条件任务](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/app/src/main/java/com/wangzan101/mika/task/TriggerRuntime.kt)和[小应用工具](https://github.com/wangzan101/Mika/blob/7d5bc78b7111c20477a29acc58a8044e764d489e/core/src/main/kotlin/com/wangzan101/mika/core/miniapp/MiniAppTools.kt)。

## 0.8.39 手机任务由 AI Anywhere 自己执行

在聊天中输入 `/手机任务 查手机内存`、`/手机任务 打开微信` 或 `/手机任务 倒计时 5 分钟`。系统查询由本机 Android 接口执行，启动应用使用所选资料的实际入口，闹钟和倒计时交给 Android 系统时钟。原有 `/Mika` 前缀作为同一个本机入口的兼容写法。配置模型后，可把完整目标交给 AI Anywhere 的模型工具循环，使用本轮回执决定后续动作。任务中心展示 AI Anywhere 自己的任务。

手机 Agent 也实现了 Mika 自检中的设备和权限检查。输入 `/手机 自检` 查看系统授权、诊断偏好及已选电脑的请求状态。「设备工具 → 手机 Agent 自检」提供设置入口和手动验证当前 Root 身份的按钮。普通自检与任务均无需 Mika 配对。Mika 的虚拟屏幕、通用应用操作和 Linux 沙箱仍属待迁入能力。[Mika 自检项目](https://github.com/wangzan101/Mika/blob/6b903941fca6ac5fe11b4deb40a1d5f72e219ea4/core/src/main/kotlin/com/wangzan101/mika/core/selfcheck/SelfCheck.kt)

现在也可以在本机聊天按应用名称或包名查询运行时权限。对当前 Android 资料，`read_app_status` 用 `GET_PERMISSIONS` 读取所选包的声明与授予标志，并按本机系统定义过滤运行时权限。缺少授予标志时显示“未提供”；对于关联资料，只返回该资料的公开接口实际提供的字段。定位的前台限制、AppOps 与所选照片的具体范围等需在 Android 中查看。[Android PackageInfo](https://developer.android.com/reference/android/content/pm/PackageInfo#requestedPermissionsFlags)

Android 12 模拟器的独立任务专项通过 114 项检查。测试期间系统已停用已安装的 Mika Dev。AI Anywhere 从聊天取得了与 Android 接口相符的内存读数，发起了两次系统闹钟列表请求，并打开了所选测试应用的实际入口。电脑／助手共用的发送入口在任务转入本机时没有调用远端发送回调。多步任务使用本机受控模型端点，三次 HTTPS 请求依次取得内存和设备信息，并在原本机对话回复；没有调用外部模型供应商。复验入口为 `tests/test-agent-upgrade.py --suite phone-tasks`。

同一隔离环境中的自检专项通过 862 项检查。日历权限与 Android 报告一致，未授予日历读取权限时，普通内存查询仍可执行。自检、进入设置、返回重查与模型按回执解释分别通过验收。模拟器内普通应用在用户点击“验证当前 Root 身份”时未能启动固定身份检查；页面报告这次未取得可确认的 Root 身份，持久授权开关保持原值。

## 0.8.38 在对话中打开和分享手机文件、预览日志

这次迁入了 Mika 查看器中的两个文件交接动作：`FileViewer.openElsewhere` 和 `FileViewer.share`。对应的手机 Agent 工具为 `open_file_in_app(package)` 和 `share_file_to_app(package)`。用户从 Android 文件选择器选一份文档，AI Anywhere 按文档提供方给出的 MIME 类型和指定动作查找当前资料的接收入口。确认后，接收应用取得所选文档的临时读取授权。模型收到 Android 是否接受此次交接的回执。接收端能否显示文档、用户是否选定联系人或发送成功，由接收应用决定。[Mika 文件交接实现](https://github.com/wangzan101/Mika/blob/6b903941fca6ac5fe11b4deb40a1d5f72e219ea4/app/src/main/java/com/wangzan101/mika/ui/viewer/FileViewerActivity.kt)

「设备工具 → 查看文本或日志」实现了 Mika 纯文本查看场景，并加入字面查找与摘录。手机在本机解码 UTF-8，分页保留换行和表情。超过 1 MiB 时只预览文件开头，页面标明范围；文件含无效编码或二进制空字节时显示读取问题。选中的文字或当前页可以追加到原聊天草稿。此处的 Markdown 以源文本显示。[Mika 查看器](https://github.com/wangzan101/Mika/blob/6b903941fca6ac5fe11b4deb40a1d5f72e219ea4/app/src/main/java/com/wangzan101/mika/ui/viewer/FileViewerScreen.kt)

在 Android 12 专用模拟器上，单文件交接通过 294 项检查。独立安装的接收应用在交接前无法读取测试文件，接收后凭临时只读授权核对了全部 8192 字节和实际 MIME 类型，退出后再次读取被系统拒绝。五次确认交接分别走过打开、分享和多入口选择；取消或找不到支持应用时，接收端没有收到文件。受控模型的十次本机 HTTPS 请求均未收到文件 URI、文件名或内容。独立的文本预览测试从系统选择器选中日志，核对中文、表情和换行，查找 `[a+b]` 后只将选中文字追加到原草稿。可运行 `tests/test-agent-upgrade.py --suite file-handoff` 复验。

## 0.8.37 在手机对话中复查卡顿、发热和耗电

手机 Agent 增加了 Android 本机的短时性能采样。原有 `read_device_status` 可以先查看即时状态，新工具 `read_performance_trend` 允许模型根据上一步的读数选择内存、温度、电池或综合复查。输入 `/手机 性能复查` 则直接在当前设备做两次采样，适合没有网络时使用。此功能直接调用 Android 接口，独立于 Mika Dev 的连接状态。

读数用于观察采样期间的变化。电池电流是整块电池两次采样时的瞬时净电流，短时读数不足以计算某个应用的耗电量。电池温度来自电池传感器，系统的温控等级另行显示。设备没有提供的读数会在结果中标明。[Android 电池接口](https://developer.android.com/reference/android/os/BatteryManager#BATTERY_PROPERTY_CURRENT_NOW)

即时查询和短时复查共用电池属性读取函数。Android 8.1 的整数接口会在缩窄类型时丢失“设备不支持”标志。新版在转换前先检查原始长整数，这样读不到电流会显示“未获取”，设备实际报告的零值仍可显示为零。[Android 8.1 电池接口实现](https://android.googlesource.com/platform/frameworks/base/+/android-8.1.0_r1/core/java/android/os/BatteryManager.java)

Android 12 隔离模拟器上，受控模型先读综合结果，看到两个时点的低内存告警均为“否”、热限制均为 0，随后请求了电池复查。性能专项通过 388 项检查，16 份结果的实测间隔为 3.000 至 3.003 秒。输入「请读取本机两次性能状态，完成后再回答」时，无模型流程取得两次读数；模型流程在采样时停止或离开原聊天后，均未发出后续请求。运行 `tests/test-agent-upgrade.py --suite performance` 可在专用模拟器复验。

## 0.8.36 在指定应用打开链接与系统设置页

对应 Mika 的 `phone_open_link`（`core/cap/phone/OpenLink.kt`、`core/tool/LinkPolicy.kt`）。手机 Agent 的 `open_app_link` 接受目标包名与 HTTPS 网址。Android 在当前用户资料中匹配可浏览的接收页面，用户看到完整网址与目标后决定是否打开；出现多个入口时可以选择具体入口。接收端按原网址取得路径、查询参数及片段。回执记录 Android 是否接受交接，网页是否加载、用户是否登录或完成后续操作需要在目标应用内查看。当前覆盖 HTTPS 应用链接；Mika 的其他自定义协议仍待迁入。

没有配置模型时，聊天输入「用 应用名 打开 https://…」或从「设备工具 → 手机应用」进入同一流程。对于系统设置，`open_phone_screen` 和「设备工具 → 系统设置」共享目的地清单。这次新增声音、省电模式、应用管理、日期和时间、系统语言、关于手机、位置信息及无障碍八个页面。特定应用的详情继续使用先前的 `open_app_details`。

在 Android 12 模拟器上，普通网页查询只返回浏览器，而按包查询能找到已声明该链接的测试应用。修复后，按显示名搜索和按精确包名搜索均能找到该应用。单独安装的接收器核对了实际接收组件、当前用户、`ACTION_VIEW`、`CATEGORY_BROWSABLE` 和带中文、查询参数及片段的原网址；取消和找不到入口均为零交接。链接专项通过 106 项检查，模型流程使用本机测试服务完成 6 次 HTTPS 请求。设置专项通过 17 项检查，包括实际打开声音、日期和时间页面并返回。可通过 `tests/test-agent-upgrade.py --suite app-links` 在专用模拟器复验。

## 0.8.35 在手机对话中查询 Mika 任务

在手机 Agent 里问「刚才的 Mika 任务怎么样了？」可以从 Mika 的本机任务记录查到实际状态。未配置模型时，最近任务的目标、进度和已有答复直接显示在当前聊天；多项任务仍可通过 `/Mika 任务` 浏览。配好模型后，Agent 可以列出资料、按本轮列出的任务编号读取记录，并根据 Mika 给出的进度、答复与核验状态解释结果。正在等待或执行的记录只反映当前进度。

Mika 的本机配对继续使用 0.8.34 的授权页。本轮查询如需交给模型解释，可以只同意这一次，也可以记住当前配置的模型和接口。到「设备工具 → 连接 Mika → 管理发送给模型的授权」可以收回。长按应用桌面图标后，选择「手机 Agent」可以直接打开上次的本机对话。

代码使用 Mika 的公开任务接口读取记录。在已返回的有效记录中，用 `started_at_ms` 选择最新一项，再按相同编号核对详情。查最新任务时只向模型提供这一项；查近期任务时可按页查看。查询回合只提供 `list_mika_tasks` 和 `read_mika_task`。下轮给模型准备历史时会省略此前的 Mika 任务数据和据此生成的答复，原聊天仍可查看。

隔离 Android 12 模拟器使用两个分别安装的应用，先在 Mika 任务库中写入一条有固定答复的合成记录。无模型的提问从本机取回了原文；配置受控模型后，实际经 HTTPS 收到列表和所选任务的答复，再完成聊天回复。测试也覆盖了换模型、撤销与取消、使用同一模型再次提问，以及桌面入口冷启动和保留草稿的暖启动。专项可通过 `tests/test-agent-upgrade.py --suite mika-chat` 复验，完整参数见脚本帮助和 [模拟器任务夹具](tests/mika-local-read-fixture/README.md)。

## 0.8.34 两个应用之间的本机只读授权

AI Anywhere 和配套的 Mika Dev 通过安卓授权页连接。授权保存在 Mika 私有目录中，绑定同一用户资料中的调用应用、签名和安装身份。授权后可以在 AI Anywhere 检查接口版本、列出公开任务和读取指定任务。断开后可再次选择连接方式；在 Mika 撤销后，读取接口即拒绝后续请求。手机上有原有令牌配置时，用户可以显式切回该连接方式来提交任务。

GitHub 发布页中的 `MikaDev-local-read.apk` 基于 Mika 提交 `6b903941fca6ac5fe11b4deb40a1d5f72e219ea4`，修改见本次发布附带的 `MikaDev-local-read.patch`。在该基线上用 `git apply MikaDev-local-read.patch`，以 JDK 17 和 Android SDK 36 运行 `gradlew -PdevInstall :app:assembleDebug`，可以构建相同代码。自行签名时须将两端的证书固定值更新为对应开发者持有的证书。第三方运行环境和本机程序的对应源码随发布提供。配对、本机独立 Agent 与令牌任务通道分别验证。

Android 12 模拟器上，AI Anywhere 从 0.8.33 覆盖升级后，与单独安装的 Mika Dev 完成配对。分别重启两个应用后可以继续读取，在 Mika 撤销后再次读取会被拒绝。模拟器为一个已完成的测试任务保存了固定答复，AI Anywhere 从列表打开该任务，按编号读到相同答复，经点击保存在原对话。测试任务由夹具直接写入，无需运行手机操作或调用模型。完整升级测试通过 41 组，共 3,940 项断言。模拟器夹具及复验步骤见 [Mika 任务记录测试](tests/mika-local-read-fixture/README.md)。

## 0.8.33 在当前对话回读历史原文

手机 Agent 移植了 Mika 的 `history_read`。模型可以按时间倒序列出当前聊天的已完成轮次，再按页取回当时保存的用户问题、助手答复和配对的工具结果。每次最多列出 20 轮，每页正文最多 8,000 个 UTF-16 码元。回读来自本轮开始时的快照，适合核对被长对话压缩掉的细节。它不会重新运行当时的手机操作。

完整回读按服务协议、已保存的配置 ID、接口地址和模型 ID 绑定。升级前的轮次，仅当历史中已有可匹配的服务来源记录时才开放回读。重新选择原配置可找回相应轮次。手机本地展示的数据、模型私有签名、图片和单独注入的记忆与技能不作为历史读取来源。回读页供当前任务使用，后续消息保留本轮最终答复。

对照来源是 Mika 修订 `46378d910903910b7ce1fc56de134374148b8bde` 中的 `core/general/HistoryRead.kt`。Android 12 模拟器使用生成的长聊天和受控 HTTPS 模型。真实首个请求省略了旧工具结果和答复的中段，模型随后翻过两页列表和三页正文，取回两处测试标记。另一项检查将任务中断并恢复，核对原问题、此前取得的时钟回执和最终答复仍属同一轮，原时钟工具执行次数没有增加。

## 0.8.32 文字与图片的模型分工

手机 Agent 在「模型设置 → 模型分工」中为文字、图片和 PDF 选页指定接收请求的模型。文字使用主配置，图片可以跟随主配置、指定一项已保存的配置或关闭。这些选择与模型凭据一起在本机加密保存。升级后，原有主模型继续处理文字和图片。删除专门指定的图片配置会关闭图片理解，重新指定后才能发送附件。

附件预览显示本次接收图片的配置与模型。图片及本轮工具往返使用发送时选定的配置。下一条纯文字消息使用主模型，并保留上一轮的文字答复；再次查看原图需重新选择附件。图片理解关闭时，手机保留当前草稿和附件。

Android 12 模拟器的模型分工专项对四项测试配置实际发出了 13 次 HTTPS 请求。测试覆盖两页 PDF 的顺序、图片工具往返、切换主模型、关闭图片理解及删除专用配置。已完成的其他模型工具回合转入 Gemini 时保留用户问题和最终答复。强制停止并重启后，用原配置恢复文字任务、执行待办队列时另发出 2 次请求。上述测试使用合成资料和本地测试服务。

此项对应 Mika 的主模型和视觉模型分配。轻量模型自动分流仍待迁移。

## 0.8.31 手机对话里的 Mika 任务

「手机 Agent」接入 Mika 的本机任务接口。可以在对话中查阅近期任务和最终答复，也可以预览并提交查看闹钟、设置倒计时或设置一次性闹钟的请求。它们对应 Mika 的 `phone_show_alarms`、`phone_set_timer` 和 `phone_set_alarm` 使用场景。AI Anywhere 向同机的 Mika 提交规范化的中文目标，实际工具选择和执行结果由 Mika 决定。

任务列表使用 `GET /api/v1/tasks?limit=…`，选中任务后再按编号读取单项。数据来源是 Mika 的远程任务回执，Mika 原生聊天可能有另外的记录。用户选择的详情可以保存在手机聊天记录中，后续的模型请求使用独立的消息历史。此功能需要安装 Mika 或 Mika Dev，启用其本机服务，并在 AI Anywhere 保存连接。任务协议可在 Mika 的 `core/remote/RemoteTaskApi.kt`、`RemoteTasks.kt` 及 Android 的 `task/RemoteTaskHub.kt` 中核对。

协议兼容测试可用 `./mobile-android/test-mika-upstream.ps1 -MikaCheckout <Mika源码目录>` 复现，需先准备 Mika 的 Gradle 构建环境及本项目测试用的 JSON 库。测试启动 Mika 原版 `RemoteHost`，用 AI Anywhere 客户端验证提交、列表、按编号读取、核验说明和鉴权。任务后端使用 Mika 自带的测试夹具。此测试验证两个项目的实际协议，手机时钟的执行效果需另行验收。

Android 12 模拟器从 0.8.30 原位升级到 0.8.31。安卓界面专项使用独立的本机任务服务，记录了 26 次 GET 和 1 次 POST。打开预览或取消均未提交任务，点「交给 Mika」后才发出唯一一次 POST。随后按原编号读取答复并保存到原聊天。专项也核对了草稿、待办队列、模型历史及切换对话后的行为，共通过 214 项检查。清除连接后强制停止应用，在新进程里通过另外 3 项检查，确认保存的连接配置和专用密钥都已清除。

## 0.8.30 手机上的联网排查

Mika 的 `knowledge/apps/android-settings/APP.md` 涵盖 Wi-Fi 等系统设置操作。AI Anywhere 通过 Android 的网络管理接口实现其中的联网排查场景。在手机 Agent 对话输入 `/手机 网络` 可以离线采样；「设备工具 → 网络检查」支持重新检查。连接模型后，`read_device_status` 的 `network` 主题返回同一组系统读数。模型可经用户确认打开系统网络设置，手机在返回原聊天后重新读取并比较两次结果。

新增的普通权限 `ACCESS_NETWORK_STATE` 用于读取 AI Anywhere 所见默认网络的传输类型、互联网能力、系统验证状态、网页登录提示、计费标志及本应用的后台省流量限制。Android 10 及以上优先打开系统互联网面板，旧版 Android 或缺少相应面板的设备使用 Wi-Fi 设置。系统网络读数适用于当前应用；特定网站或模型服务的认证与可达性要另行核对。[Android 网络状态](https://developer.android.com/develop/connectivity/network-ops/reading-network-state) · [Android 系统设置面板](https://developer.android.com/reference/android/provider/Settings.Panel)

## 0.8.29 从服务选择和测试模型

对应 Mika 的模型目录（`core/model/ModelCatalog.kt`）和模型设置页（`ui/ModelsScreen.kt`）。AI Anywhere 的「手机 Agent → 模型设置」支持从当前编辑的服务读取模型、按名称或 ID 搜索、选择并保存。OpenAI 兼容与 Responses 使用模型目录，Anthropic 与 Gemini 的目录支持后续页，Gemini 只列出声明支持生成内容的模型。服务商可能为同一密钥提供多种用途的模型，具体工具能力可在保存前测试。

「测试模型」使用与普通聊天相同的四种协议编码和解析流程。测试给模型一个独立问题和一个无参数工具，只有模型真的调用工具并逐字返回本轮随机标记，才显示工具往返已验证。每次最多发出两条模型请求，成功响应按现有模型用量账本计数。普通文字回复、工具回执不符和认证失败各有对应结果。测试的上下文独立于手机聊天、队列和恢复点。视觉、语音及按任务分配模型仍待单独验证与迁移。

服务端目录字段和分页参数参见 [OpenAI 模型列表](https://developers.openai.com/api/reference/resources/models/methods/list)、[Anthropic 模型列表](https://platform.claude.com/docs/en/api/models/list) 和 [Gemini 模型目录](https://ai.google.dev/api/models)。

Android 12 模拟器的专项验收通过 161 项检查。受控 Anthropic HTTPS 服务记录了 5 次目录读取与 3 次模型请求。前两次模型请求完成独立工具测试，第三次来自保存后的正常手机聊天，服务端核对了所选模型 ID。测试还核对了目录超过 50 项时的本地展开和搜索、下一页去重、取消后旧结果丢弃、未保存的编辑，以及用量和聊天记录各自的变化。四种协议的工具往返另通过本机 HTTP 协议测试验证。

## 0.8.28 按资料查找和打开应用

Mika 的 `AppTools.kt` 在应用列表中区分同包名的不同用户副本，启动时带上该副本的用户标识。AI Anywhere 的手机 Agent 通过 Android 的公开接口查找当前资料和可访问的关联资料。希望查工作资料时，在聊天中使用对应的查询授权，或用离线命令 `/工作应用 关键词`。普通 `/应用` 与普通模型应用查询继续限定在当前资料。

查询返回应用名、包名、资料和启动入口。确认后可打开特定资料内的应用或其系统「应用信息」页面。草稿分享沿用当前资料内的入口。暂停、锁定、删除或被设备管理策略限制的资料以系统当时的可用状态为准。厂商的应用分身是否出现在结果中取决于其系统实现。[Android LauncherApps](https://developer.android.com/reference/android/content/pm/LauncherApps)

手机 Agent 的 `read_app_status` 工具读取指定资料中应用的启用状态、暂停标志及目标 SDK。对于当前资料还会查询系统记录的版本名和版本代码。离线聊天可用 `/应用状态 包名` 查询当前资料，两份应用也可分别从设备工具的应用状态页查看。

当前资料里的应用如果提供多个启动入口或文字接收入口，聊天和设备工具会在 AI Anywhere 内列出名称与组件。选中后由 Android 打开该组件。离开选择页可取消交接。工作资料有多个启动入口时，先在该资料中选定具体组件再打开。

Android 12 专项测试把同一个测试包装在个人和工作资料。通过手机聊天和设备工具打开副本及应用信息页后，从 Android 的前台记录核对了实际用户。多入口测试还核对了接收组件、交接次数和中文草稿全文。专项检查共 384 项，经本机 HTTPS 模型测试服务往返 54 次，覆盖了工作副本停用、系统暂停、资料停止和移除后的结果。测试环境为 AOSP 模拟器；厂商分身及单位的设备管理策略需要在对应设备上验证。

## 0.8.27 应用查找、启动与文字分享

| Mika 工具 | AI Anywhere 的入口和覆盖范围 |
|---|---|
| `phone_list_apps` | 配好模型后，Agent 可以在本轮查询当前 Android 用户可见的桌面应用，按名称或包名筛选并翻页。首次查询在对话中说明传给模型的是应用名称和包名。离线命令 `/应用 关键词` 与「设备工具 → 手机应用」使用同一套查询。 |
| `phone_launch_app` | 用户可按返回的精确包名确认打开。系统报告已接受打开请求后，Agent 可在本轮继续回复。原有按名称打开和系统选择入口也可用。 |
| `phone_share_text` | 聊天和离线设备工具都能将一段文字交给指定应用。确认框显示目标包名和正文。能否发送、保存，以及接下来选哪个收件人，取决于接收应用中的实际操作。 |

这三项对应 Mika 的 `core/cap/phone/AppTools.kt`。AI Anywhere 使用当前用户的公开启动入口及 Android 纯文字分享接口。工作资料或分身账户的选择、任务结束后关闭应用、任意界面的通用点击与输入，仍属于后续迁移范围。[Android 应用可见性](https://developer.android.com/training/package-visibility/declaring) · [Android 应用间分享](https://developer.android.com/training/sharing/send)

Android 12 模拟器中的专项验收使用了单独安装的测试接收应用和本机 HTTPS 模型服务。177 项断言覆盖从聊天按名称查找、按包名打开、接收中文原文、取消、无文字接收入口时的回执，以及离线列表在重开聊天后仍可见。测试还切换了同一段对话的 summary/full，核对工具输出在两种模式下的可见性、草稿、模型请求次数和外部应用收到的操作次数。

## 0.8.26 系统日历与重复闹钟

| Mika 对应能力 | 手机 Agent 入口 | Android 上的实现范围 |
|---|---|---|
| 系统日历（`SystemActionTools.kt` 的日历事件草稿） | 在聊天中问「我下周有哪些日程？」或要求添加、改期 | 保留原有系统草稿，新增本机 Calendar Provider 读写。用户为本轮选择一个日历，Agent 分页读取限期内的普通、全天及重复事件。创建或改期前在聊天中核对，可写日历中的普通事件支持改期，保存结果以系统读回为准。 |
| 设置重复闹钟（`SystemActionTools.kt` 的重复日期和振动） | 在聊天中指定星期、时间、名称和振动 | 通过系统时钟的标准请求传递所选星期和振动选项。此工具的回执记录请求能否交给时钟，实际响铃取决于接收应用。 |

日历工具见 [LocalAgentCalendar.java](src/local/ai/anywhere/LocalAgentCalendar.java) 和 [LocalAgentCalendarUi.java](src/local/ai/anywhere/LocalAgentCalendarUi.java)。一次查询最多覆盖 92 个自然日。工具向模型返回所选日历中匹配的事件标题和起止时间，首次读取和写入分别使用 Android 日历权限。改期前会检查原事件是否已变更。系统字段的定义见 [Android Calendar Provider](https://developer.android.com/identity/providers/calendar-provider)。

在 Android 12 模拟器上创建了两个测试日历。日历操作的 47 项检查覆盖系统授权、选择与取消、定时和全天事件改期、保存后的独立回读、重复事件以及别处修改事件后的处理。另一次从聊天输入框发起的测试经过三次本机 HTTPS 模型请求，回复含所选日历的标题，另一个日历的标题未出现在模型请求中。测试结束后移除了测试日历并还原权限。闹钟测试检查了交给系统的星期和振动参数。

## 0.8.25 模型配置和用量

| Mika 对应能力 | AI Anywhere 的使用入口 | 已迁入的范围 |
|---|---|---|
| 模型配置管理（`settings/ProviderStore.kt`、`ui/ModelsScreen.kt`） | 手机 Agent → 模型设置 → 管理模型配置 | 可创建、修改、选择、删除命名配置。配置使用 Android Keystore 加密。从 0.8.24 升级时保留原配置。队列、恢复点和需要原样回传的模型响应片段绑定到原配置。 |
| 模型用量（`core/usage/UsageLedger.kt`、`UsageQuery.kt`、`ui/UsageScreen.kt`） | 手机 Agent → 模型设置 → 模型用量，或聊天输入 `/用量 近7天` | 四种协议在成功 HTTP 响应时记录一次。按手机自然日、协议和模型查看实际 token 计数，标明缺失或无效的回执。聊天可离线查看汇总。旧聊天不会补算。 |

模型角色自动分配、模型列表与能力探测、费用账本仍待迁入。下表是 0.8.24 发布时的整体基线，模型管理与用量以本节为准。

Android 12 模拟器从签名一致的 0.8.24 原位升级，使用旧版本写入的 Keystore 凭据和待办验证兼容性。原生界面可切换同地址、同模型的两个测试账户。受控 HTTPS 服务在一次工具往返中先报告输入 137、输出 19、缓存读取 7 个 token，第二次返回成功但省略用量。三个日期范围下的模型明细均记录 2 次请求，并标明只有 1 次返回用量。清除测试模型后，聊天仍能离线查询本机汇总。这些读数来自测试服务。

## 0.8.24 整体迁移对照

**0.8.24 已有可独立使用的手机 Agent。** 下表记录该版本的整体迁移范围。后续版本已扩充模型管理、系统日历、应用操作与网络排查，当前范围以本文开头各版本的更新为准。表中的“已本机内置”表示 AI Anywhere 自己执行所列能力，“部分”表示实现了列出的子集，“仅外部”表示现有入口把任务交给另装的 Mika，“尚缺”表示当时的手机 Agent 尚无对应实现。

核对日期：2026-12-09。AI Anywhere 源码为 `56ba35c0d31ea83a20391e0b30f8dc6251a595fa`，`AndroidManifest.xml` 为 `0.8.24 / 51`；本机 Mika 源码为 `46378d910903910b7ce1fc56de134374148b8bde`。本次只读核对注册及入口，没有重新操作设备或运行 APK。下表引用此前已记录的验收，不把源码存在视为端到端通过。

注册依据与计数口径：

- Mika 的 `core/src/main/kotlin/com/wangzan101/mika/core/assembly/TaskTools.kt::toolDispatcher` 实际组装 `phone`、`web`、`sandbox` 三个固定 capability provider，再追加 `mcpServers.map(::McpClientProvider)`；`allTools()` 汇总 `GeneralGroup`、`PhoneCapability`、`WebGroup`、`SandboxGroup`。`RunAssembler.kt` 还按任务来源、只读限制及可用能力筛选，故“源码声明的工具”不等于“某次运行实际提供的工具”。本节不猜测所有配置下的动态工具总数。
- 前台产品入口以 Mika 的 `app/src/main/java/com/wangzan101/mika/ui/Navigation.kt::Route` 和 `SettingsScreen.kt::SettingsPage` 为准，包含对话、记忆、计划、浏览器、运行记录、来源、手机准备、模型、用量、语音、屏幕及设置子页；能力组不能代替这些产品模块的验收。
- AI Anywhere 的实际模型工具由 [LocalAgentTools.java](src/local/ai/anywhere/LocalAgentTools.java)::`definitions()` 组装：[LocalAgentToolCatalog.java](src/local/ai/anywhere/LocalAgentToolCatalog.java) 中 **27 个基础定义**，加 [LocalAgentReminderActions.java](src/local/ai/anywhere/LocalAgentReminderActions.java) 的 **2 个提醒定义**；仅当前用户主动排查时再加 `read_diagnostic_query`。这是直接核对注册表达式得到的 29／30 个定义，不代表每项在当前设备都有权限或处理应用，也不包含电脑工具、`/Mika` 和纯 UI 按钮。
- 本机 Mika 资源树实数为 **23 份 `APP.md`、18 份 `SITE.md`、6 份 `SKILL.md`**，仅表示 `core/src/main/resources/{knowledge,skills}` 的文档文件数。AI Anywhere 实际打包条目以 [catalog.json](assets/local-agent-knowledge/catalog.json) 的 **5 个条目**为准；部分是摘录或适配文本，不能据此宣称相应 App、网站或脚本已适配。

以下 `M-core/` 展开为 Mika 的 `core/src/main/kotlin/com/wangzan101/mika/core/`，`M-app/` 展开为 `app/src/main/java/com/wangzan101/mika/`；AI Anywhere 的 Java 文件均位于本目录 `src/local/ai/anywhere/`。

| 能力／产品模块 | 0.8.24 状态与真实入口 | 实现对照来源 | 验收边界及可验证缺口 |
|---|---|---|---|
| 独立对话、文本／视觉模型与结构化工具循环 | **已本机内置**：首页「手机 Agent → 模型设置」，四种协议、单张图片或最多 4 页 PDF；无需电脑或 Mika | `M-core/model/{OpenAiCompatModel,ResponsesModel,AnthropicModel,GeminiModel}.kt`、`M-core/agent/AgentLoop.kt`；`LocalAgentRunner.java`、`LocalAgentCredentials.java`、`LocalAgentImage.java` | 四协议受控 HTTP／HTTPS 往返和 Android Keystore 已验证；真实在线供应商、具体模型的视觉与工具兼容性仍需逐个用文本→真实工具→图片验证，不能由 mock 通过推定 |
| 模型管理、角色分配、模型能力和用量 | **部分**：手填一个当前配置、独立加密凭据、明确错误；没有 Mika 完整模型中心 | `M-app/settings/{ProviderStore,ModelOptions,ReasoningOptions,ChatGptSignIns}.kt`、`M-app/ui/{ModelsScreen,UsageScreen}.kt`、`M-core/agent/ModelRouter.kt`；`LocalAgentUi.java::openModelSettings` | 尚缺多配置／角色路由、模型列表与能力探测、Mika 登录授权流程及本地模型费用／用量账本；电脑会话中的模型或额度界面不计入手机 Agent |
| 公开设备读数、系统页面、时钟／日历、媒体 | **部分**：聊天和「设备工具 → 时钟与日历／媒体播放」，有白名单状态读取、系统 Intent、专用前台时钟导航 | `M-core/cap/phone/{SystemActionTools,PhoneAutomationTools}.kt`；`PhoneChatDiagnostics.java`、`LocalAgentOrganizer.java`、`OrganizerAccessibility.java`、`LocalAgentMedia.java` | AOSP 时钟标签、可见闹钟及测试播放器回执已验证；日历只验证草稿／日期入口，未宣称保存成功。需在目标 ROM 验证处理应用、时区、闹钟实际落地及播放器实际响应 |
| 通用 App 观察、元素定位、点击、输入、滚动与自主适配 | **仅外部**：普通电脑／助手聊天的 `/Mika 目标`；内置 Agent 没有同等通用屏幕执行器 | `M-core/cap/phone/PhoneGroup.kt`、`M-core/uistate/tools/ScreenTool.kt`、`M-app/cap/phone/{a11y,shell}/`；`MikaAppControl.java`、`MikaTaskApi.java` | 打开 App、已选截图和时钟专用控件均不能替代完整观察—行动—核对。外部连接验证仅证明鉴权／接口可达；具体 App 任务需在 Mika 中按实际结果单独验收 |
| 网页浏览与网站自动操作 | **部分**：「设备工具 → 浏览网页」有可见 WebView、书签／最近记录、预览正文后加入草稿；模型可请求打开 HTTPS 页面 | `M-core/cap/web/WebTool.kt::WebGroup`、`M-app/browser/UserBrowser.kt`；`LocalAgentBrowser.java` | 尚缺 Agent 的 DOM／元素操作、标签调度、脚本、上传下载及站点命令适配；网页正文摘录不等于能登录、填写或完成网站业务。真实登录站点和各 WebView 版本尚未通用验收 |
| 文本、文件夹日志与 PDF | **部分**：聊天按请求弹系统文件／目录选择器；PDF 由「设备工具 → 阅读 PDF」选页 | `M-core/cap/sandbox/SandboxTools.kt`、Mika `core/src/main/resources/skills/documents/`；`LocalAgentFolder.java`、`LocalAgentToolCatalog.java`、`LocalAgentPdf.java`、`LocalAgentPdfUi.java` | 已验证测试文档提供方上的分页、字面递归搜索、部分覆盖及页码／图像顺序；仅读取授权资料范围。尚缺完整文件加工、任意格式转换和持久工作区，云端文档提供方／撤权／离线行为仍需逐项验收 |
| Linux 沙箱、依赖安装、技能脚本与产物导出 | **尚缺**：没有对应本机运行环境或工具注册 | `M-core/cap/sandbox/{SandboxGroup,SandboxTools,SandboxGuard}.kt`、`M-app/cap/sandbox/{RuntimePreparer,RootfsInstaller,SkillsSync,ShareExporter}.kt` | `run_command`、`run_bundled_script`、沙箱文件读写／正则搜索／导出未迁入。SAF 日志查询、纯文字技能、保存一个 `.txt` 都不能作为完整沙箱验收 |
| 用户技能、内置 APP／SITE／SKILL 资料及自动学习 | **部分**：「技能与知识」手动建／改／删／选，5 条内置参考资料 | `M-core/{knowledge/GuideCatalog,knowledge/AppKnowledgeLearning,skills/SkillDrafter,skills/SkillOutcomes,skills/PersonalSkills}.kt`；`LocalAgentSkills.java`、`LocalAgentSkillsUi.java`、`assets/local-agent-knowledge/catalog.json` | 私有存储、按 ID 选用及打包许可已有测试；未迁入完整资料库、包名／域名自动匹配、自动技能抽取、试用修订和脚本执行。完整管理触屏流程及不同版本条目迁移仍需专门验收 |
| 长期记忆与个人资料 | **部分**：「记忆与资料」手动加密保存、搜索／筛选／标签、主动选用与忘记 | `M-core/memory/{MemoryIndex,MemoryExtractor,MemoryContext,ProfileStore}.kt`、`M-app/memory/MemoryRuntime.kt`；`LocalAgentMemory.java`、`LocalAgentMemoryCipher.java`、`LocalAgentMemoryUi.java` | 已验证真实 Keystore、搜索后只发已选正文；未迁入模型自动提取／检索／写回、Mika 记忆数据导入。忘记无法撤回已发内容，也不自动删除旧回复 |
| 长对话请求压缩 | **已本机内置，策略有边界**：每次模型请求前自动处理，无独立开关 | `M-core/agent/{ContextCompressor,HistoryPruner,ContextRecovery,ContextLimits}.kt`；`LocalAgentContext.java`、`LocalAgentRunner.java` | 四协议长历史／工具循环／超长一次重试及完整本地记录保留已验证；当前用固定估算和首尾摘录，未迁入按模型窗口／实际 usage 校准及 Mika 的整轮折叠。不能保证任意长度会话都能继续 |
| 任务中心、恢复与当前对话队列 | **部分**：聊天顶栏「任务」、当前对话「队列」、手动继续／放弃 | `M-core/run/RunContracts.kt`、`M-app/task/{TaskRegistry,TaskRecovery,FileRunStateStore}.kt`；`LocalAgentCheckpoint.java`、`LocalAgentTaskCenter.java`、`LocalAgentQueue.java`、`LocalAgentQueueUi.java::Host` | 已验证跨聊天索引、force-stop 后手动恢复、已执行／未知结果不重放、前台 FIFO；尚缺 Mika 跨任务并行、子 Agent、后台模型任务和自动调度。通知提醒不等于后台 Agent |
| 计划触发与通知提醒 | **部分**：「设备工具 → 本机提醒」，一次／每天／工作日／每周，可改可取消 | `M-core/trigger/`、`M-core/general/ScheduleTask.kt`、`M-app/task/TriggerRuntime.kt`；`LocalAgentReminders.java`、`LocalAgentReminderActions.java`、`LocalAgentReminderPlan.java` | 已验证系统通知、重复规则及旧记录迁移；未迁入到点启动模型任务。各 ROM 省电、重启与通知权限场景需实机核对，不承诺强制停止期间或严格准点送达 |
| 运行证据、来源页面、屏幕档案与经验回放 | **部分**：本机聊天保存文本工具链和恢复进度；其余尚缺 | `M-core/{record/RunEvent,replay/Replayer,agent/RouteReplay}.kt`、`M-app/ui/{RunTimelineScreen,SourceViewModel,ScreensScreen}.kt`；`LocalAgentUi.java`、`LocalAgentCheckpoint.java` | 本地完整文字历史已有检查；没有 Mika 的逐步截图证据、来源绑定、屏幕历史和路线学习／重放。显示“完整过程”或保存摘录不能替代证据链 |
| Root／Shell 诊断与截图 | **部分，含独立旧入口**：手机 Agent 仅在主动排查时提供只读结构化查询；电脑／助手聊天另有截图诊断和手动 Shell | `M-core/shell/`、`M-app/shell/HelperHandoffProvider.kt`；`DiagnosticPipeline.java`、`ChatDiagnosticSession.java`、`DiagnosticCapture.java`、`DiagnosticScreenshot.java`、`LocalShellUi.java` | 白名单、授权、会话绑定和截图流程有专门验收；不是手机 Agent 的任意 Shell 或通用读屏能力。Root 管理器、SELinux、厂商系统及权限撤销须按设备实测，不计安全窗口／锁屏绕过 |
| 外部连接：Mika 任务桥、手机 MCP 客户端／服务、远程网关 | **部分／仅外部**：「设备工具 → 连接 Mika」保存／验证接口，`/Mika` 提交外部任务；手机 Agent 未内置 Mika 全套 MCP／网关 | `M-core/{assembly/McpClientProvider,mcp/McpTaskTools,remote/RemoteTaskApi}.kt`、`M-app/{mcp/McpRuntime,settings/McpServerStore,settings/RelaySettings}.kt`；`MikaTaskApi.java`、`MikaCredentials.java` | 接口版本 GET 和任务协议测试不能证明所有远端能力；尚缺手机 Agent 对任意已配置 MCP server 的工具装配。AI Anywhere 自身电脑中继和 Windows MCP 不是本机迁移完成的证据 |
| 语音、产品设置与维护 | **部分**：系统语音进入可编辑草稿，已有本机外观、模型／资料设置及应用更新入口 | `M-app/ui/{SpeechModelScreen,SettingsScreen,SettingsSubPages,PhoneSetupScreen,SelfCheckScreen}.kt`、`M-app/settings/{FeatureFlags,SelfConfigImpl,NetProxyStore}.kt`；`LocalAgentInputs.java`、`LocalAgentUi.java`、`MainActivity.java` | 尚缺 Mika 独立语音模型、任务悬浮胶囊、统一能力自检／恢复、App 访问策略、运行节奏／自主模式、Agent 修改设置及网络代理管理；页面外观或同名设置不视为已迁移。系统语音和辅助功能入口依赖实际安装服务与用户授权 |

整体验收的完成条件是逐行记录“入口 → 实际执行者 → 工具／结果 → 中断或失败行为”，再更新状态，不能只追加新版本亮点。下一轮至少保留这几类独立验收：目标 ROM 的时钟／日历真实处理结果、实际模型供应商的文本／视觉／工具往返、实际文档提供方的分页与撤权、升级后队列／恢复点不重放，以及仍标“仅外部”的 Mika 任务真正完成并可核对结果。没有实现的行先保持“尚缺”，不以测试替身、UI 截图或源文件数量销项。

## 0.8.24 的增量

| Mika 对照 | 手机 Agent 的使用方式 | 实现范围 |
|---|---|---|
| `core/agent/ContextCompressor.kt`、`HistoryPruner.kt` | 长对话继续提问时自动缩短较早的回复和工具输出。 | 用本地估算和首尾摘录生成本次请求。保留用户原话、当前资料及工具调用与回执的配对。手机上的完整历史独立保存。 |
| `core/memory/MemoryIndex.kt`、`app/ui/MemoryViewModel.kt` | 在「记忆与资料」搜索标题、正文与标签，按类型筛选，查看已选项。 | 在 AI Anywhere 已有的加密条目上本地检索。明确选中的正文随对话发送，检索标签只用于本机匹配。 |
| `core/cap/sandbox/SandboxTools.kt` 的文件访问、`searchFiles` | 在聊天中选一个日志文件夹，递归搜索关键词，按结果的文件名、行号和片段核对原文。 | 使用 Android 系统选择器授予当前提问的目录范围。搜索每个文本文件的前 64 KiB，部分覆盖会在结果中标注。单文件可分段读取前 4 MiB，每页 UTF-8 内容最多 2 KiB。 |

在 Android 12 模拟器中，通过手机聊天的发送按钮提交了含 220 条旧消息的测试会话。原历史 JSON 长度为 174,478 个字符，受控 HTTPS 端点第一次收到的消息数组约 3.1 万字符。端点请求一次真实的本机时钟读数后收到第二次请求，助手的答复回到原聊天，224 条本地消息中所有旧消息与原文逐条相符。检索测试使用三条虚构资料，两个请求均只带上用户选中的两条正文，搜索标签留在本机。这些长度按字符计量，与服务商计费的 token 数不同。

文件夹验收走 Android 系统选择器和独立测试文档提供方。Agent 列出了 20 个条目，分三页完成递归搜索，并在子目录准确找到含字面文本 `[a+b]` 的第三行。换一个问题后，之前用于读取文件的编号失效。测试还核对了超长文件、无效编码及无法读取的文件是否正确标成部分结果。

## 0.8.23 的增量

| 功能 | 手机上的使用方式 | 范围 |
|---|---|---|
| 聊天中的待办队列 | 在当前聊天加入后续问题，调整顺序或移除；点「开始顺序执行」后按顺序在原对话收到回复。 | 每个对话最多保存 32 条文字。等待项在应用私有目录中加密保存；允许接着执行的状态只在本次前台会话有效。已开始的任务中途退出后，回到原对话核对结果。 |
| 控制当前播放器 | 在配好模型的聊天中要求暂停、继续、上一首或下一首，也可在「设备工具 → 媒体播放」直接点按。 | 使用 Android 媒体按键；接收方由系统选择。播放状态显示采样时有无活跃媒体音频及媒体音量。 |

Android 12 模拟器通过原生界面加入四个问题、移除一个并调序。本机 HTTPS 测试服务按调整后的顺序收到三次请求；第一条回复发出前没有第二条请求。另一次运行留下两条待办并强制停止应用，重开后草稿与两条待办均保留，手动开始后分别收到一次答复。媒体验收使用独立进程中的播放器，会话实际收到四种媒体操作，音频服务能读取播放状态。后台调度与跨对话并行执行仍在 Mika。

## 0.8.22 的增量

| 功能 | 手机上的使用方式 | 范围 |
|---|---|---|
| 手机任务中心 | 从手机 Agent 的聊天查看跨对话任务状态，回原对话处理恢复点，或查看已完成但尚待保存的结果。 | 来自 Mika 任务中心的跨对话索引和状态恢复。当前运行状态来自本进程，持久化恢复点来自应用私有加密文件。 |
| 多页 PDF 提问 | 在「设备工具 → 阅读 PDF」翻页并选中 1 至 4 页，确认后加入同一条消息。模型按原页码收到每页的独立 JPEG，能同时比较文字页与扫描页。 | PDF 最大 20 MiB，页面图像合计最多 2 MiB。文件留在本机，页面图像在发送时交给所配模型，持久聊天中保留选过的页码。 |
| 对话验证 Mika 连接 | 在手机 Agent 里问「Mika 连上了吗？」。 | 直接读取已保存的同机接口版本，无需先配置模型。请求超时、端口未接受连接和令牌被拒绝会显示不同结果。 |

0.8.22 的 Android 12 模拟器验收从两个本机聊天出发。任务中心连续刷新、切换原聊天、复用问题、放弃一项任务和接收另一项结果期间，模拟模型端点收到 0 次连接（68 项检查）。原生 PDF 阅读器把先后逆序选取的文字页、扫描页按原顺序放入同一草稿；四种模型协议分别用本机测试服务核对两张图片的内容、顺序和应答。Mika 的聊天入口在模拟器使用测试凭据与模拟的同机服务完成了一次已鉴权的元数据 GET。多任务并行排队、用模型自动调度任务等能力仍在 Mika。

下文记录各版本当时的能力和验证范围。

## 0.8.21 的增量

| 功能 | 手机上现在能做什么 | 已验证的范围 |
|---|---|---|
| 中断后继续任务 | 独立聊天列出已完成的工具和中断阶段。重开后可继续或放弃。恢复记录用 Android Keystore 加密，跟随原会话和原模型配置。已有回执会复用，状态未知的操作留待核对。 | 模拟器真实内存采样后中断，强制停止应用并重开。手动继续只新增一次型号查询，放弃时没有模型请求。 |
| 周期提醒 | 支持每天、工作日、每周，可设时区、查看下次送达时间、修改和取消。0.8.20 的一次提醒可原位读取。通知依赖 Android 调度，省电时可能延迟。 | 隔离模拟器验证旧记录迁移、真实系统通知、周期记录保留下次时间及界面编辑/取消。另有时区、夏令时和重复广播测试。 |
| 系统时钟和日历 | 可设工作日闹钟、查看指定日期、建立全天日程草稿。手动启用「AI Anywhere 时钟操作」后，可在前台切换系统时钟的闹钟、时钟、倒计时、秒表标签，或取得屏幕可见的闹钟时间与开关。 | Android 12 模拟器的 AOSP DeskClock 已验证标签切换和可见闹钟读取。其他厂商的时钟取决于其界面提供的控件。另有 272 项 Android 检查验证工作日、全天草稿、查看日期的参数及处理应用，包含 4 个时区、夏令时和闰日；未在日历中保存事件。 |

下面保留 0.8.20 的逐项对照，以上三项以本次增量为准。跨应用的通用点击与输入、任务中心、多页文档工作流等仍需继续移植。

本清单对照本机 `Mika-root` 源码 **`4db040053cd3937e9f99bf7ac604cf482d98c58a`**，其 `app/build.gradle.kts` 标记 **0.1.35 / versionCode 36**。这是包含本地改动的源码基线，不代表上游最新版本。AI Anywhere 对照基线为 **0.8.19 / `0a674ac278659e81d6a003840c9024a38a091398`**，另列本轮新增源码；“已内置”只指代码归 AI Anywhere 自己执行，不等于所有 Mika 能力已迁移或已通过真机验收。

本轮目标是在手机直接调用用户配置的模型，并通过明确列出的本机工具处理当前对话。原来的电脑会话和 `/Mika` 外部入口继续是不同路径。

0.8.20 APK 的 SHA-256 为 **`3daf0868a48c15368151d1c5dcf336e3fe7bc034fa0cc35db0b364f10120720b`**。该版本通过 109 项原生 Android UI/组件验收，覆盖真实 Keystore、自选图片、两页 PDF 中的扫描页转为图片草稿、失败时保留原草稿，以及 HTTPS 诊断回读和通知到达。模型响应由受控本机 HTTPS 服务提供。

下表 Mika 的 `core/...` 指 `core/src/main/kotlin/com/wangzan101/mika/core/...`，`app/...` 指 `app/src/main/java/com/wangzan101/mika/...`；资源路径按表内完整路径读取。

| 领域 | Mika 实际实现依据 | AI Anywhere 当前归属与范围 | 验证状态 |
|---|---|---|---|
| 手机本地模型对话与工具循环 | `core/agent/AgentLoop.kt`、`core/run/RunContracts.kt`、`app/task/TaskRun.kt` | **本轮内置** `LocalAgentRunner`、`LocalAgentUi`、`LocalAgentCredentials`：OpenAI Chat Completions/兼容、OpenAI Responses、Anthropic、Gemini 四种协议配置，独立凭据、有限轮次的当前对话工具调用；不是 Mika 完整任务中心的复制 | 协议测试和隔离 Android 验收通过；本机 HTTPS 测试服务收到 3 次真实请求，完成设备内存/型号两项真实工具回读。测试服务没有代替所有在线模型供应商的兼容性验收 |
| 设备状态读取 | `core/cap/phone/PhoneCapability.kt`、`app/cap/phone/PhoneServices.kt` | **已内置** `PhoneChatDiagnostics`；本轮 `LocalAgentTools`/`LocalAgentToolCatalog` 提供明确的设备、内存、存储、电池、温度、性能主题 | 本轮 HTTPS 模型协议到工具再回传链已实测内存和型号；其他主题有模块检查，读数仍取决于系统可用信息 |
| 系统页面、应用选择与日历草稿 | `core/cap/phone/PhoneAutomationTools.kt`、`PhoneAutomationEngine.kt` | **本轮内置的有限入口**：系统页面、用户选择或按名称打开应用、系统日历草稿、闹钟/倒计时、地图与拨号/邮件草稿。打开页面/草稿不等于代用户完成保存、拨出或发送 | 参数和 Intent 路径已纳入测试；第三方应用与各手机 ROM 的处理结果仍需相应环境验证 |
| 文本文件读取和保存 | `core/cap/sandbox/SandboxTools.kt`、`app/cap/sandbox/AndroidSandbox.kt` | **本轮内置的有限入口** `LocalAgentTools`：用户通过系统选择 UTF-8 文本/保存位置，读取最多 16 KiB；未迁移通用文件系统或 Linux 沙箱 | 边界测试通过；系统文件提供器兼容性不由此概括 |
| 自选图片与 PDF 页面阅读 | `core/src/main/resources/skills/documents/SKILL.md`、phone 截图与内容观察路径 | **本轮独立内置** `LocalAgentImage`、`LocalAgentPdf`/`LocalAgentPdfUi`：用户选图，或本地渲染 PDF 后明确选一页，先进入同一图片草稿，再由用户发送给视觉模型；不发送源 PDF | PDF 59 项 JVM 边界检查与主机 Poppler 渲染通过；最终 APK 的 109 项隔离 Android 验收包含真实 PdfRenderer 两页/扫描页预览、选页加入草稿和失败保留原图 |
| 用户自建技能与参考知识 | `core/skills/PersonalSkills.kt`、`app/skills/PersonalSkillFiles.kt`、`core/knowledge/KnowledgeStore.kt` | **本轮内置** `LocalAgentSkills`/`LocalAgentSkillsUi`：新增、编辑、删除、查看、当前对话主动选择；应用私有持久化；无自动选用 | 42 项 JVM 存储/边界测试通过，独立 Android UI Java 编译通过；完整触屏流程待验证 |
| Mika 的内置 APP/SITE/SKILL 资料 | `core/src/main/resources/knowledge/{apps,sites}`、`core/src/main/resources/skills`，`docs/dev/knowledge-format.md` | **部分内置**：下列 5 份非执行文字资料可查看、选用，和用户条目区别显示；没有复制按包名/域名自动匹配或自动注入，其余资料仍在 Mika | 42 项用户库检查、46 项从最终 APK 真实条目加载/选用/许可验证通过；不是仅验证开发目录中的替代资料 |
| 自动学习、技能试用、修订归档 | `core/skills/SkillDrafter.kt`、`SkillOutcomes.kt`、`app/knowledge/AppKnowledgeFiles.kt` | **仍在 Mika**：用户主动写入与自动沉淀是不同功能；本轮不从聊天自动保存知识、不运行技能脚本 | 未迁移 |
| 长期记忆与个人资料 | `core/memory/MemoryItem.kt`、`app/memory/MemoryRuntime.kt`、`EncryptedMemoryFile.kt` | **本轮内置手动部分** `LocalAgentMemory`/`LocalAgentMemoryCipher`/`LocalAgentMemoryUi`：用户明确保存、查看、编辑、忘记和当前对话选用，独立 Keystore 加密；Mika 自动提取/历史学习没有迁移，不读取 Mika 私有数据 | 45 项真实 AES-GCM/JVM 检查通过；最终 APK 的 109 项隔离 Android 验收包含真实 Android Keystore 和记忆选用，未读取真实用户资料 |
| 只读 Shell 诊断与截图 | Mika 的 `core/shell/*`、`app/shell/HelperHandoffProvider.kt`；截图/读屏由 phone 能力处理 | **AI Anywhere 已有独立实现** `DiagnosticPipeline`、`ChatDiagnosticSession`、`DiagnosticCapture`、`DiagnosticScreenshot`、`LocalShellUi`；本轮 `LocalAgentTools` 仅在用户明确排查消息时向手机 Agent 提供结构化 `read_diagnostic_query`，经同一白名单重建命令。Root 仍使用既有确认/已保存授权，技能不授予权限；完整截图诊断仍属原有独立流程 | 既有模块此前已有验证，本轮结构化诊断路径另有模块检查；没有授予手机 Agent 任意 Shell 或无限制读屏能力 |
| 任意 App 读屏、点击、输入、滑动 | `app/a11y/MikaAccessibilityService.kt`、`app/cap/phone/a11y/*`、`core/cap/phone/PhoneAutomationEngine.kt` | **仍主要依赖外部 Mika**；AI Anywhere 本轮有限系统入口不等于通用手机自动化 | 未迁移；需要单独设计权限和真实交互验收 |
| 外部 Mika 任务提交、状态、回答、取消 | `core/remote/RemoteTaskApi.kt`、`core/mcp/McpTaskTools.kt` | **仍是外部连接** `MikaAppControl`、`MikaTaskApi`、`MikaCredentials`；明确 `/Mika` 入口、独立任务和令牌 | 已有协议/模拟 HTTP 验证；外部 Mika 可用性仍取决于其应用与连接 |
| 内置浏览器与网站会话 | `app/browser/UserBrowser.kt`、`app/ui/BrowserScreen.kt`、`core/cap/web/*` | **本轮内置浏览部分** `LocalAgentBrowser`：前台 HTTPS WebView、搜索、书签、最近记录，用户确认后把网页文字带入草稿；无原生 JavaScript 桥。Mika 登录态迁移、DevTools 控制、网页自动操作和接管仍未迁移 | 浏览器来源/草稿边界纳入隔离测试；站点登录和各站点业务操作未作通用验收 |
| PRoot/Linux 环境、技能脚本和安装包 | `core/cap/sandbox/*`、`app/cap/sandbox/RuntimePreparer.kt`、`SkillsSync.kt` | **仍在 Mika**；本轮技能正文是参考文本，无可执行脚本附件、下载器、包安装器 | 未迁移 |
| 本机提醒、任务队列与计划触发 | `app/task/TaskRegistry.kt`、`TaskService.kt`、`FileRunStateStore.kt`、`TriggerRuntime.kt`，`core/trigger/*` | **本轮独立内置一次性通知提醒** `LocalAgentReminders`/`LocalAgentReminderUi`：明确保存、查看、取消，使用系统通知。Mika 任务队列、子任务、后台模型恢复与无人值守 Agent 触发仍未迁移 | 设置、取消、到期通知以及 force-stop 后重新打开应用再收到通知已实证；不声称强制停止期间仍可收到通知，省电策略下准点性和各 ROM 重启恢复仍需对应环境验证 |
| 经验回放、上下文压缩 | `core/replay/Replayer.kt`、`core/agent/RouteReplay.kt`、`docs/dev/architecture.md` §7/§9 | **仍在 Mika**；本轮会话长度/轮数限制不是经验回放或压缩能力 | 未迁移 |
| 语音输入与外部 MCP 客户端 | `app/voice/*`、`core/assembly/McpClientProvider.kt`、`app/settings/McpServerStore.kt` | **本轮内置系统语音草稿入口** `LocalAgentInputs`，结果回到可编辑草稿，不自动发送；未迁移 Mika 语音服务或手机内置外部 MCP 客户端，Windows 诊断 MCP 仍是另一条路径 | 返回值/取消逻辑有检查；实际识别能力依赖已安装的系统语音服务。外部 MCP 客户端未迁移 |

## 本机技能库的实际边界

- 保存位置：`Context.getFilesDir()/local-agent-library/items.json`，原子替换写入。应用已关闭 Android 自动备份；此处没有新增同步、共享文件提供器或存储权限，也不声称额外加密。
- 条目分为“技能（做事方法）”和“知识（参考事实）”，包括标题、简介、正文和时间信息。最多 48 条；每条正文 16,000 字符；每次最多选 8 条，提交给模型的合计上下文最多 24,000 字符。超限明确报错，不静默截断资料。
- `LocalAgentSkillsUi.openManager()` 仅管理内容；`openPicker(selected, callback)` 只有点击“用于当前对话”才返回新选择。选择不发消息；取消不改变调用方的选择。
- `context(ids)` 读取这些 ID 的当前保存版本，返回带来源说明的 JSON 参考文本。空选择返回空文本，已删除用户条目不再附带。`builtin:mika:...` 是打包的只读资料 ID，用户自建内容使用 UUID。内容只随用户下一次主动发送给当前配置的模型，不自动送到电脑会话、普通直聊、外部 Mika 或其他会话。
- 数据层没有模型、Shell、网络或权限接口；JSON 文本中的命令和围栏不会被技能库解释或执行。技能内容不替代实际工具白名单、确认弹窗或 Root 授权。
- 编辑/删除不撤回过去已发给模型的文本。当前对话由调用方保存选中 ID；每次发送重新读取内容并替换旧的技能上下文，避免删除后仍从旧会话快照附加。
- 格式损坏或不支持的版本会报错并保留原文件，不当作空库覆盖。本轮没有导入/导出、全文搜索、自动知识提取、历史版本恢复或 Mika 数据迁移功能。

## 手动长期记忆与个人资料

参考 Mika 的 `MemoryItem.kt`、`EncryptedMemoryFile.kt`、`MemoryRuntime.kt` 所区分的条目与持久化职责，本轮采用独立实现，仅处理用户在管理面板亲手输入的内容；不运行记忆提取模型，不监听聊天或其他应用，不导入现有 Mika 数据。

- 管理入口为“记忆与资料”，可选择“长期记忆”或“个人资料”，手动新增、查看、编辑、忘记单条或忘记全部。每条有标题、正文、创建/修改时间，所有字段一起加密。
- 私有文件为 `Context.getFilesDir()/local-agent-memory/memory.bin`，临时文件也只写密文，再经 `fsync` 和原子替换保存；没有明文文件回退。独立密钥别名为 `ai-anywhere.local-agent-private-memory.v1`，与模型配置、外部 Mika 凭据和技能库分离。采用 AES-GCM、随机 12 字节 IV、128 位认证标签与固定用途 AAD。
- 最多 64 条，每条正文最多 6,000 字符；每个对话主动选用至多 12 条，合计上下文最多 12,000 字符。空选择不生成上下文，已忘记的 ID 不再带入。
- 选择不发送消息。仅下一次用户主动向手机 Agent 发送普通模型消息时，所选内容才解密并发给当前配置的模型服务；本机即时状态查询不会因此额外发送私人资料。
- 选中的 ID 按独立本机会话保存；解密后的记忆上下文只用于当前请求，`LocalAgentUi.withoutKnowledge()` 在接收结果和持久化前剔除其 system 快照，避免在明文聊天 JSON 里保存一份记忆库副本。不能保证模型的正常回复不会引用用户已经主动发送的资料。
- 单条“忘记”更新加密库；“忘记全部”只删除此库的固定密文文件、临时文件和独立密钥，不清除模型配置、技能或聊天。弹窗明确说明：无法撤回已发送给模型的内容，也不会自动删除旧聊天里已经产生的相关回复。
- 密钥不可用、认证失败、密文损坏或格式不支持时，读取/保存报错并保留原文件，不默默新建密钥覆盖旧库。用户可以主动“忘记全部”后重新开始。删除不是对闪存物理安全擦除的承诺。

`tests/LocalAgentMemoryTest.java` 使用虚构资料、临时目录和测试密钥提供器运行实际 AES-GCM，验证无明文落盘、重启读取、仅显式选用、编辑/忘记、新旧密钥隔离、随机 IV、篡改/截断拒绝、加密失败保留原数据和内容限制；不读取真实用户资料。运行入口：

```powershell
./tests/test-local-agent-memory.ps1 -JavaHome <JDK路径> -JsonJar <org.json运行时JAR路径> -AndroidJar <android.jar路径>
```

这组 JVM 测试覆盖加密格式和存储语义。另有隔离 Android 综合验收覆盖实际 Android Keystore 保存/读取与明确选用；JVM 测试本身不替代设备检查。不同设备锁状态、厂商 Keystore 实现与真实私人资料的业务使用不在该虚构资料测试范围内。

## PDF 本地选页阅读

`LocalAgentPdfUi` 通过 Android 系统文件选择器接收用户主动选择的 `content:` URI，`LocalAgentPdf` 将源文件限量复制到应用私有缓存，再用 Android `PdfRenderer` 在本机渲染。即使页面没有可提取文字，图片型扫描页也可作为视觉输入。

- 文件最多 20 MiB、1–200 页；单页尺寸必须有效，输出最长边 1,600 像素且不超过 200 万像素，JPEG 最多 2 MiB。一次只渲染一页，渲染任务串行。
- 页面预览提供上一页、下一页和页码跳转；点击“将此页加入草稿”才把当前页面的 JPEG 交给同一视觉草稿入口，关闭 PDF 缓存与预览。选择页不会自动调用模型；仍由用户点击发送。没有源 PDF、源 URI、完整多页文件或嵌入附件上传接口。
- 取消选择不改变草稿；关闭阅读器会取消待处理任务、删除本次缓存并丢弃晚到结果。正在运行的系统原生渲染不能保证立即中断，但它返回后不会向已关闭的会话交付图片。
- 权限拒绝、需要密码、坏 PDF、超限和内存不足都会显示错误；本轮不提供密码破解、PDF 合并/编辑、文字层提取或多页批量发送。异常进程终止可能遗留应用私有缓存，后续由 Android 缓存管理清理，不是永久文档库。

运行 `./tests/test-local-agent-pdf.ps1 -JavaHome <JDK路径>` 可重跑 59 项纯 JVM 限制检查，并在测试输出目录生成 `fixtures/text-and-scan.pdf` 与 `broken.pdf`。前者是可重复生成的真实两页 PDF：第一页为文字，第二页仅有位图。已用本机 Poppler 确认两页、页面尺寸并实际渲染第二页；该主机检查不替代 Android `PdfRenderer` 验收。

Android 选页验收已由 `tests/local-agent-ui` 的隔离 Smoke 流程在上述最终 APK 完成，计入 109 项：自产两页 PDF、系统 `content:` URI、实际 `PdfRenderer`、第二页纯位图预览、明确加入草稿、取消/坏文件不覆盖原图片，以及源缓存清理；没有向模型发送源 PDF。

## 已打包的 Mika 资料与许可

Mika 根目录的 `LICENSE` 为 **Apache-2.0**，`NOTICE` 为 `Mika / Copyright 2026 wangzan101`。所选资料没有单独许可覆盖声明；未引入其第三方二进制或脚本依赖。依该许可证的再分发条件，APK 的 `assets/local-agent-knowledge/` 包含原始 `LICENSE`、逐字保留的 `MIKA-NOTICE`、补充修改说明的 `NOTICE`，以及逐条记录原路径、完整修订、原文件 SHA-256 和改动说明的 `catalog.json`。资料预览可看这些来源信息，管理面板可读完整许可。

资源来自上游提交 **`6b903941fca6ac5fe11b4deb40a1d5f72e219ea4`**；已用 Git 对照确认下列文件及 LICENSE/NOTICE 到本机 Mika 检查基线没有改动。

| APK 可选资料 | 上游真实文件 | 处理 |
|---|---|---|
| Android 设置常识 | `core/src/main/resources/knowledge/apps/android-settings/APP.md` | 改编：保留导航和状态核对事实，删去设备标识与敏感设置枚举，文件头标明修改 |
| Google Calendar 概况 | `core/src/main/resources/knowledge/sites/calendar.google.com/SITE.md` | 原文逐字复制，保留原有简短范围，不补造复杂日历知识 |
| 把内容整理成文字 | `core/src/main/resources/skills/content-transcribe/SKILL.md` | 改编：仅使用用户提供的文字；删去 Mika 浏览器/沙箱工具和路径，文件头标明修改 |
| 文字稿的结果格式 | `core/src/main/resources/skills/content-transcribe/references/transcript-output-formats.md` | 原文逐字复制 |
| PDF 文字与页码核对 | `core/src/main/resources/skills/documents/SKILL.md` | 改编：仅保留非执行核对方法，删去脚本、Python、密码参数和文件操作步骤，明确不提供 PDF 解析/合并工具 |

内置条目为只读资料，不能通过用户库的编辑/删除接口覆盖；取消选用即可不再附加。没有预先勾选。该 Mika 基线未找到时钟或文件管理器的独立 APP.md，本轮没有冒充上游资料另行编造。

## 本轮验证

`tests/LocalAgentSkillsTest.java` 使用临时目录验证新增/修改/删除、实例重建、仅显式选用、删除后不复用、特殊文本按数据序列化、大小与数量限制，以及损坏数据保留。运行入口：

```powershell
./tests/test-local-agent-skills.ps1 -JavaHome <JDK路径> -JsonJar <org.json运行时JAR路径>
```

同一入口还运行 `LocalAgentBundledSkillsTest`，读取真实 5 个资源，分别选入上下文并检查只读边界、来源、LICENSE/NOTICE 原字节哈希。可加 `-KnowledgeAssets <APK路径>` 从 APK 的实际 ZIP 条目读取，而非测试自造资料。资源包/最终 APK 的 ZIP 读取证明资料已打包且库可加载选用，不等同于设备上的触屏验收。

本清单记录源码、主机测试和隔离 Android 验收范围；这些证据不代表已执行真实用户任务，亦不等于 Mika 所有外部能力已内置。
