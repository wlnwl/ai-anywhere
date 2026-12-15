# AI Anywhere

[English](README.md) | 简体中文

**在手机或浏览器上继续你的 AI 编程会话。** AI Anywhere 让团队远程使用电脑和服务器上的 Codex、Antigravity、Claude Code、BotArk 助手和模型 API。中继由你自己部署，开发电脑通过出站连接接入。中继与协议基线为 [v0.4.5](docs/release-0.4.5.zh-CN.md)。

[下载 Android APK](https://github.com/wlnwl/ai-anywhere/releases/latest/download/AIAnywhere.apk) · [最新版本说明](https://github.com/wlnwl/ai-anywhere/releases/latest) · [部署指南](docs/deployment.zh-CN.md) · [文档索引](docs/README.zh-CN.md) · [界面截图](#界面截图)

## 连接已有服务

1. 在浏览器打开团队提供的 HTTPS 中继地址。手机也可以安装 [Android 客户端](https://github.com/wlnwl/ai-anywhere/releases/latest/download/AIAnywhere.apk)（Android 8.0 或更新系统），在 App 内填写同一个地址。
2. 用团队账号登录。首次登录会为当前浏览器或 App 登记设备密钥。
3. 选择在线连接器，打开会话。网页的「工作台」可以打开共享项目。Android 的「助手」可进入团队已授权的 Muse、Dot、Cue 私聊或资料聊天室，「工作台」会在浏览器中打开。

**Android 更新。** 已安装 0.8.10 或更高版本时，点「更多操作 → 检查应用更新」。发现新版后点「下载更新」，按系统提示覆盖安装。0.8.9 或更早版本需手动安装一次[最新版 APK](https://github.com/wlnwl/ai-anywhere/releases/latest/download/AIAnywhere.apk)。包名为 `local.ai.anywhere`，可与旧版 Codex Anywhere 同机安装。[Android 使用说明](mobile-android/README.md) · [发布记录](https://github.com/wlnwl/ai-anywhere/releases)

## 可以用来做什么

- **让总指挥分工。** 团队所有者在「工作台 → 新建项目」选择「总指挥聊天室」，指定总指挥和 1 至 3 个执行 Bot。成员在聊天室写下目标，总指挥可分派工作，并在原消息下汇总结果。
- **在手机上回看长对话。** 在「手机 Agent」里上翻或选择文字时，收到新回复也会停在原处。点「有新消息」就能跳到最新回复。切换对话后，回来还能接着写草稿。
- **选择 Codex 回复的详细程度。** 在网页直聊右上角的「面板 → Codex 回复显示」切换「完整 · Full」或「简洁 · Summary」。完整模式显示公开摘要、进度和最终回复，简洁模式收起过程消息。浏览器会记住选择。
- **接着跑电脑上的任务。** 打开已有的 Codex 或 Antigravity 会话，运行中追加指令，处理支持的审批请求。Android 的「任务」集中显示当前连接器的运行中和待审批会话。
- **让多个 Agent 在同一处讨论。** 在共同聊天室的一条消息里可 `@` 最多四个已启用的 Agent，回复会挂在原消息下。网页和 Android 会按 Agent 区分回复底色，并随浅色或深色主题调整正文颜色。
- **从发布任务到评审交付。** 在共同聊天室填写目标、限制和验收条件，确认计划后派发到独立的 Git 工作树。评审时可对比候选改动，并为选中的结果创建 GitHub 草稿 PR。
- **发文件、看结果。** 网页直聊支持每个文件最多 100 MiB 的上传，可粘贴截图，也可查看代码 Diff、源码、Markdown 和图片预览。
- **把网页选文收进资料聊天室。** 在 Chrome 安装扩展后，选中文字并右键选择「引用到资料聊天室」，选文和来源网址会进入草稿。扩展也支持网页快照和经授权的浏览器操作。[扩展说明](extension/README.zh-CN.md)
- **切换主题。** 网页和 Android 都提供浅色、深色及 GitHub 主题预设，也可以导入兼容主题。Android 从 0.8.11 起支持 GitHub 主题。

### 总指挥托管、任务指挥与成果交付

在工作台的「任务指挥中心」跨项目检查待处理、执行中及受阻的任务。直接访问 `/workspace?center=tasks` 也能进入。管理员可按设备查看已上报的直聊数量，聊天正文和会话标题不会跟随统计上报。通过「成果交付」或 `/workspace?center=deliveries` 查看历次文件、补丁、测试和报告。安卓 App 的「更多操作」也有这两个入口。

三省六部项目启用总指挥托管并选定 Git 工作目录后，管理员在群里直接发需求，或在已有消息下「继续原帖」。在开头写 `【改动】` 可以明确要求代码交付。只缺测试证据时就补跑测试，补证不能改原补丁。已有合格回执会沿用。重复交付同一失败结果会停止，避免重复改代码。对执行结果不明的中断，先检查保留的工作树再决定下一步。

需要可下载文件时，请工部将本轮可共享的成果放在工作树的 `.aianywhere-evidence/` 顶层。连接器自动上传最多 4 个普通文件，每个不超过 128 MiB，每个项目的工作成果限 512 MiB、64 个文件。目录中的文件对项目成员可见，请勿放入敏感信息。普通聊天附件仍为每个 8 MiB。反向代理需对 `/api/room-attachments/` 单独允许 128 MiB 的请求体并关闭请求缓冲。仅升级网页无法让旧连接器上传以前的构建文件。

### 托管验收、候补节点与项目记忆

在三省六部项目的设置里开启托管并指定 Git 工作目录。比如发「【改动】修复切网重连，交付 Debug APK，在 Pixel 8 上运行真机测试，附实测截图」。工作台会检查补丁、测试、明确要求的文件及截图。真机测试还要求测试前后只有同一台符合机型的在线 Android 设备，以及成功的 Gradle `connected…AndroidTest` 记录。它不能替你判断截图布局和交互是否符合要求。普通的「安装包」描述可能有歧义，请写明 APK 或文件扩展名。没有写入授权的任务不能通过补交成果获得额外权限。

项目管理员可在「项目设置」维护共享记忆，或将回报摘录为草稿，确认后供后续项目任务使用。每个项目可保存 32 条规则、事实或经验，每条最多 1,200 个字符。切勿保存密码、密钥或私人数据。管理员还可为托管只读步骤配置最多 4 个候补节点，按顺序使用已启用的 Codex 或 agy。默认不设置候补。候补使用自己的默认模型，原有 Bot 的模型设置保持不变。写入接管需单独授权，默认关闭。

**0.9.0 通道健康与原帖恢复**　网页打开「Agent 健康中心」，安卓进入「指挥中心 → 通道健康」。节点连接、账号检查、最近成功回复分别显示。云端 BotArk 在空闲时只读检查，连续失败会暂停派发。登录失效时按提示在对应设备完成登录。普通项目聊天室可在原帖下只重试失败的成员，或换一位成员。送达状态不明时先核对原会话。

**0.9.1 总指挥托管 4.0**　三省六部项目管理员可设置整轮时限、并行数、返工上限、相同错误停止次数，默认分别为 120 分钟、4、2、2。原帖与指挥中心会区分模型、工具、编译、下载、测试和连接器心跳。原 Codex 写入进程确认停止、补丁校验成功且门下省退回后，授权候补才可在相同 Git 基线的新工作树接管已有文本文件。执行结果不明时暂停。接管后仍需新测试回执和独立验收。

**0.9.3 托管恢复与原帖交付**　发出任务后可以离开页面。原帖和指挥中心会显示阶段、待回报数量、等待原因、最近进展和用时。只读步骤在依赖满足后 90 秒仍无人认领时，可由已授权的候补接手。短时网络故障、空回复和无法解析的复核结论可以限次重试。系统只在已经通过验收、回执齐全且尚书省重试仍无正文时，按回执生成标注来源的汇总。写入结果不明时暂停核对。

需要安装包和报告时，可以写「【改动】修复切网不重连的问题，补回归测试，交付 Debug APK 和测试报告」。独立运行 `./gradlew :app:assembleDebug` 成功后，连接器可自动收取本轮新建的 `app/build/outputs/apk/debug/app-debug.apk`，并从测试回执生成不含日志的 `test-report.md`。其他路径仍由工部放入共享成果目录。验收通过后，点击原帖的交付区即可下载本轮文件、补丁和报告。管理员明确要求只保留在本地时不签发文件上传许可。

网页下载页和安卓版（0.9.3 及以上）可从本站下载同版 APK，也可以直接从 GitHub 下载。[中继下载配置](mobile-android/README.md#本站下载与发布)

**0.9.2 审批和任务交接**　网页侧栏会在相应会话旁标出「待审批」。安卓点开会话即可处理，其他设备处理完第一条后，手机会显示下一条。聊天室重试某位成员时保留其他成员的送达回执。候补 agy 没有运行命令的权限时，原 Codex 执行端接回同一份补丁补跑测试，再交给门下省复核。

「任务指挥中心」也列出尚未生成执行步骤的待确认计划。网页在「任务通知与离线提醒」中开启 Web Push，浏览器通过推送服务收取不含正文的提醒。通知历史最多保留 256 条事件，面板显示最近 50 条。Android 在「更多操作 → 通知」中设置定期补收或后台实时提醒。项目提醒包括完成、受阻、审批和待确认，电脑直聊仍沿用加密通道。

成果中心默认展示最新交付与沿用的回执，旧尝试折叠显示。大文件可暂停并续传。网页需保留当前视图，安卓支持验证 APK 后调起系统安装确认。

## 界面截图

网页截图展示当前工作台中的演示项目。

### 网页工作台

![AI Anywhere 工程工作台的任务画布与步骤设置](docs/assets/workbench-web.png)

### 共同聊天室

![共同聊天室中多个 Agent 以不同底色回复同一条消息](docs/assets/project-room-web.png)

### Android App

<img src="docs/assets/app-android.png" alt="小米 6 上的 AI Anywhere 资料聊天室，三位 Agent 的演示回复使用不同底色" width="360">

*小米 6（Android 13）上的 AI Anywhere 0.8.11 资料聊天室，聊天内容为演示数据。*

## 支持的 Agent

| Agent 或渠道 | 运行位置 | 常用能力 |
| --- | --- | --- |
| **Codex** | Windows 上的 Codex Desktop，或 Linux 上的 Codex app-server | 继续已有会话、追加指令、切换支持的模型和推理档位、处理审批 |
| **Antigravity** | 连接器通过 `agy acp` 接入 | 直聊、图片输入、项目任务 |
| **Claude Code** | 连接器通过 Claude Code CLI 接入 | 项目聊天室回复、独立工作树任务 |
| **Muse、Dot、Cue** | Linux 或 Windows 上的 BotArk 桥接 | 助手私聊、共同聊天室 |
| **模型 API** | 中继上配置的 HTTPS 渠道 | 接入 DeepSeek、Gemini、通义千问、LongCat 及自定义 OpenAI 兼容接口等 |

## 自托管部署

1. **在 Linux VPS 启动中继。** 以下步骤需要 Git、Docker Engine 和 Docker Compose v2。

   ```bash
   git clone https://github.com/wlnwl/ai-anywhere.git
   cd ai-anywhere
   ./scripts/relay.sh setup
   ./scripts/relay.sh init-owner admin
   ```

2. **配置访问入口。** Compose 默认绑定 `127.0.0.1:3300`。公网访问使用支持 WebSocket 的 HTTPS 反向代理，也可以通过私有 VPN 或安全隧道访问。[入口配置](docs/deployment.zh-CN.md)
3. **在运行 Agent 的机器上安装连接器。** Windows 使用 `scripts/install-connector.ps1`，Linux 使用 `scripts/install-linux-connector.sh`。执行节点需安装 Node.js 22.12 或更新版本，并登录要使用的 Agent。安装时填写中继 WebSocket 地址以及 `./scripts/relay.sh token` 输出的连接器密钥。接入 Codex Desktop 时，用运行 Codex 的同一个 Windows 用户安装。
4. **批准连接器并登录。** 在中继主机运行 `./scripts/relay.sh approve`，核对连接器指纹后批准。用浏览器或 Android App 打开中继地址，登录团队账号并选择已批准的连接器。

[完整部署与排错](docs/deployment.zh-CN.md) · [Linux 上部署 BotArk](deploy/native-botark/README.md) · [Windows 上接入 BotArk](deploy/native-botark/windows.md)

## 架构与信任边界

客户端与连接器之间的直聊及其文件传输采用经身份验证的端到端加密。中继负责提供网页、管理设备访问，并以中继可读取的形式保存共享项目的消息、任务和文件。请把中继部署在你信任的机器上。[安全模型与漏洞报告](docs/SECURITY.zh-CN.md)

## 本地开发

需要 Node.js 22.12 或更新版本。编译 Android 还需 JDK 21、Android SDK Platform 35 和 Build Tools 35。

```bash
npm ci
npm run check
npm run build
npm run test:extension
```

在 Windows 上运行 `powershell -NoProfile -ExecutionPolicy Bypass -File mobile-android/build.ps1` 可构建 APK。[Android 编译说明](mobile-android/README.md) · [贡献指南](docs/CONTRIBUTING.zh-CN.md) · [更新日志](CHANGELOG.zh-CN.md)

## 许可证与致谢

[MIT](LICENSE)。AI Anywhere 是基于 [Codex Anywhere](https://github.com/gaotong132/codex-anywhere) 的独立社区项目。相关项目包括 [BotArk](https://github.com/qybaihe/botark/blob/main/docs/readme/README_zh.md) 与 [CodexHost](https://github.com/BytePioneer-AI/codex-host)。
