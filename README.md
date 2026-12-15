# AI Anywhere

English | [简体中文](README.zh-CN.md)

**Continue your coding sessions from your phone or browser.** AI Anywhere connects your team's browser and Android clients to Codex, Antigravity, Claude Code, BotArk, and model APIs. The relay is self-hosted, and your development machines connect to it over outbound connections. Relay and protocol baseline: [v0.4.5](docs/release-0.4.5.md).

[Download Android APK](https://github.com/wlnwl/ai-anywhere/releases/latest/download/AIAnywhere.apk) · [Latest release notes](https://github.com/wlnwl/ai-anywhere/releases/latest) · [Deployment guide](docs/deployment.md) · [Documentation](docs/README.md) · [Screenshots](#screenshots)

## Connect to an existing relay

1. Open your team's HTTPS relay address in a browser, or install the [Android app](https://github.com/wlnwl/ai-anywhere/releases/latest/download/AIAnywhere.apk) on Android 8.0 or later and enter the same address.
2. Sign in with your team account. Your first sign-in registers a device key for that browser or app installation.
3. Select an online connector and open a session. In the web app, select **Workspace** to open a shared project. On Android, open **Assistants (助手)** for team-authorized Muse, Dot, and Cue chats or the research room. **Workspace (工作台)** opens the full workbench in your browser.

**Android updates.** On 0.8.10 or later, open **More (更多操作) → Check for app updates (检查应用更新)**. When an update is available, select **Download update (下载更新)** and follow the Android prompt. On 0.8.9 or earlier, install the [latest APK](https://github.com/wlnwl/ai-anywhere/releases/latest/download/AIAnywhere.apk) once. The package ID is `local.ai.anywhere` and can coexist with the older Codex Anywhere app. [Android guide](mobile-android/README.md) · [Release history](https://github.com/wlnwl/ai-anywhere/releases)

## What you can do

- **Delegate through a coordinator.** In the web workbench, a team owner can create a project with the **Coordinator room** template and choose a lead and one to three worker bots. Post a goal in the room. The coordinator can delegate to the workers and summarize their results under your original message.
- **Read long chats on Android.** In Phone Agent, scroll up or select text without losing your place when a reply arrives. Tap the new-message button to catch up. The composer expands as you type and keeps your draft when you switch chats.
- **Choose how much Codex shows.** Open the panel at the top right of a web chat and look for **Codex reply display**. Full shows public summaries, progress updates, and final replies. Summary folds away the progress messages. The browser remembers your choice.
- **Continue real coding sessions.** Open a Codex or Antigravity session, send a follow-up while it runs, and handle supported approval requests. Android's **Tasks (任务)** view lists running sessions and requests awaiting approval on the selected connector.
- **Collaborate in a project room.** Mention up to four enabled agents in one message. Their replies stay under the original post. Web and Android give each agent a consistent reply background and adjust text colors for the selected light or dark theme.
- **Plan, run, and review work.** Publish a goal, constraints, and acceptance criteria from the project room. Review the proposed tasks before dispatching them to separate Git worktrees. Compare candidate diffs and open a draft pull request for the changes you select.
- **Send and review files.** Web direct chat supports uploads up to 100 MiB per file, pasted screenshots, code diffs, and source, Markdown, and image previews.
- **Save a quote while researching.** With the optional Chrome extension installed, select text on a web page and right-click to append the quote and source URL to the research room draft. The extension also supports page snapshots and authorized browser control. [Extension guide](extension/README.md)
- **Set your appearance.** Use built-in light and dark themes or choose from GitHub theme presets on web and Android (0.8.11+). Both clients support importing compatible themes.

### Managed tasks and deliveries

Open the task center at `/workspace?center=tasks` to see what needs attention across projects. The delivery center at `/workspace?center=deliveries` keeps files, patches, test results and reports from each round. Both views are also available under More actions on Android. Team admins can see reported direct-chat activity counts by device. Those counts carry no conversation titles or message text.

In a managed Three Departments and Six Ministries room with a Git workspace, an admin can post a request or continue the original thread. Start a message with `【改动】` to request a code change. If only test evidence is missing, the worker reruns checks against the same patch. Previously accepted work is retained. Repeated identical failures stop the loop. Inspect the retained worktree when the outcome of an interrupted write is unknown.

To deliver a build, ask the worker to place shareable files directly in `.aianywhere-evidence/` in its worktree. An updated connector uploads up to four regular files per delivery, each up to 128 MiB, with a project limit of 64 files and 512 MiB. Project members can access these files. Keep secrets out of this directory. Normal chat attachments retain their 8 MiB limit. Allow request bodies up to 128 MiB and disable request buffering specifically for `/api/room-attachments/` on your reverse proxy. Old local builds are not uploaded retroactively.

### Acceptance, handover and project memory

In a managed room, explicitly name the required files, device and screenshots. The acceptance list checks patch and test receipts, uploaded files and supported file formats. A device check requires the same single matching Android device before and after a successful Gradle `connected…AndroidTest` run. A screenshot alone cannot prove that an interaction works.

In Project settings, an owner can save up to 32 shared rules, facts or lessons of 1,200 characters each. Review excerpts before saving them and keep credentials out. Managed read-only steps can use up to four authorized backup Codex or agy connectors, in order, using the backup’s default model. No backup is selected by default. Write transfer requires a separate grant and defaults to off.

**Agent health and reply recovery (0.9.0).** Open Agent health in the workspace or the task center on Android. A connection, an authenticated account check and a successful reply are separate signals. Cloud BotArk checks idle accounts without sending a message. Temporary failures pause dispatch. Sign in on the host if the provider requires it. In a normal project room, retry one failed reply or select another member on the same post. Check the original conversation before repeating any unconfirmed request.

**Managed execution 4.0 (0.9.1).** In a Three Departments project, owners can adjust the round deadline (120 minutes), worker limit (4), rework limit (2) and repeated-error threshold (2). Task cards distinguish model, build, download and test activity from the connector heartbeat. A stopped Codex writer can transfer a verified text patch only after a review requests rework. The authorized backup needs the same Git base and a new isolated worktree. Uncertain writes remain on hold. Independent acceptance still requires fresh test receipts.

**Recovery and delivery (0.9.3).** Leave the page after submitting a managed request. The original post and task center show the current stage, outstanding reports, wait reason, elapsed time and most recent progress. Authorized backups can claim read-only steps left unclaimed for 90 seconds after dependencies finish. Recovery from transient interruptions, empty replies and invalid reviews is bounded. If the coordinator still returns no summary after a retry, a labeled system summary can close a verified round with complete receipts. An uncertain write remains on hold.

To request both deliverables, try “Fix reconnection after a network change, add a regression test and deliver a Debug APK and a test report.” After a successful standalone `./gradlew :app:assembleDebug`, the connector can collect a newly created `app/build/outputs/apk/debug/app-debug.apk` and produce `test-report.md` from test receipts without raw logs. Use the evidence directory for custom outputs. Open the original post to download accepted files, patches and reports. A local-only instruction withholds the file upload grant.

The download page and the Android app (0.9.3 and later) can use a [relay copy of the GitHub release](mobile-android/README.md#本站下载与发布). GitHub remains available for direct downloads and updates.

**Approvals and handoffs (0.9.2).** A pending approval appears next to the conversation in the web sidebar. Tap that conversation on Android to review the request. If someone handles it on another device, the next pending request appears. Retrying one teammate’s reply keeps other delivery receipts. When a restricted agy backup returns a patch, the original Codex worker can run the missing checks on that same patch before independent review.

Pending plans appear in the task center before the first worker starts. Use Task notifications there for browser push and recent project events. Web Push carries no chat content. On Android, enable notifications for scheduled catch-up and optionally enable the persistent live service. Direct messages keep their existing encrypted notification path.

The delivery center separates current and replaced attempts. Keep the web view open when resuming a download. On Android you can request system installation after the APK passes integrity checks.

## Screenshots

The web screenshots show a demo project in the current workbench.

### Web workbench

![AI Anywhere engineering workbench with a task canvas and step settings](docs/assets/workbench-web.png)

### Shared project room

![Shared project room with color-coded agent replies under the original message](docs/assets/project-room-web.png)

### Android app

<img src="docs/assets/app-android.png" alt="AI Anywhere research room on a Xiaomi Mi 6, with three demo agent replies in different colors" width="360">

*AI Anywhere 0.8.11 research room on a Xiaomi Mi 6 (Android 13), using demo chat data.*

## Supported agents

| Agent or channel | Where it runs | What to use it for |
| --- | --- | --- |
| **Codex** | Codex Desktop on Windows or a headless Codex app-server on Linux | Existing sessions, live steering, and supported model, reasoning, and approval controls |
| **Antigravity** | `agy acp` through a connector | Direct chat, image input, and project tasks |
| **Claude Code** | Claude Code CLI through a connector | Project room replies and delegated worktree tasks |
| **Muse, Dot, Cue** | BotArk bridge on Linux or Windows | Assistant chats and shared project rooms |
| **Model APIs** | HTTPS channels configured on the relay | Replies from configured providers such as DeepSeek, Gemini, Qwen, LongCat, and OpenAI-compatible endpoints |

## Self-host a relay

1. **Start the relay on a Linux VPS.** The commands below use Git, Docker Engine, and Docker Compose v2.

   ```bash
   git clone https://github.com/wlnwl/ai-anywhere.git
   cd ai-anywhere
   ./scripts/relay.sh setup
   ./scripts/relay.sh init-owner admin
   ```

2. **Set up client access.** The Compose setup binds to `127.0.0.1:3300`. For internet access, put an HTTPS reverse proxy with WebSocket support in front of it. A private VPN or secure tunnel also works. [Network setup](docs/deployment.md)
3. **Install a connector on the machine that runs your agent.** Use `scripts/install-connector.ps1` on Windows or `scripts/install-linux-connector.sh` on Linux. The connector host needs Node.js 22.12 or later and a signed-in agent. Use the relay WebSocket URL and the connector token from `./scripts/relay.sh token`. For Codex Desktop, install under the same Windows user that runs Codex.
4. **Approve the connector and sign in.** Run `./scripts/relay.sh approve` on the relay and verify the connector fingerprint. Open the relay address in your browser or Android app, sign in with the team account, then select the approved connector.

[Full deployment and troubleshooting](docs/deployment.md) · [BotArk on Linux](deploy/native-botark/README.md) · [BotArk on Windows](deploy/native-botark/windows.md)

## Architecture and trust

Direct chat between the client and connector uses authenticated end-to-end encryption, including file transfers on that channel. The relay serves the web app, manages device access, and stores shared project messages, tasks, and files in a form it can read. Run it on infrastructure you trust. [Threat model and security reporting](docs/SECURITY.md)

## Develop locally

Use Node.js 22.12 or later. Android builds also require JDK 21 and Android SDK 35 platform and build tools.

```bash
npm ci
npm run check
npm run build
npm run test:extension
```

Build the Android APK on Windows with `powershell -NoProfile -ExecutionPolicy Bypass -File mobile-android/build.ps1`. [Android build instructions](mobile-android/README.md) · [Contributing](docs/CONTRIBUTING.md) · [Changelog](CHANGELOG.md)

## License and credits

[MIT](LICENSE). AI Anywhere is an independent community project based on [Codex Anywhere](https://github.com/gaotong132/codex-anywhere). [BotArk](https://github.com/qybaihe/botark/blob/main/docs/readme/README_zh.md) and [CodexHost](https://github.com/BytePioneer-AI/codex-host) are related projects.
