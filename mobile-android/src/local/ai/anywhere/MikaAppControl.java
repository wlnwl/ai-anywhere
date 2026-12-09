package local.ai.anywhere;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Explicit user commands only. Mika remains responsible for its own permissions and hand-offs. */
final class MikaAppControl {
    private final MainActivity activity;
    private final MikaCredentials credentials;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Job active;
    private Authorization authorizing;
    private static int nextAuthorization = 0x6b00;

    MikaAppControl(MainActivity activity) {
        this.activity = activity;
        this.credentials = new MikaCredentials(activity);
    }

    static boolean matches(String text) { return MikaTaskApi.isUserCommand(text); }

    /** Runs off the UI thread; the selected connection never falls back to another transport. */
    String connectionStatus() {
        try {
            MikaCredentials.Mode selected = credentials.mode();
            boolean local = selected == MikaCredentials.Mode.LOCAL_READ;
            JSONObject metadata = new JSONObject(selectedReadApi(selected).metadata());
            return metadata.optInt("api_version") == 1 && metadata.optJSONArray("capabilities") != null
                    ? (local ? "已连接 Mika Dev · 本机只读 · 接口 v1" : "已连接 Mika · 令牌连接 · 接口 v1") : "已收到响应，Mika 接口版本不兼容。";
        } catch (MikaLocalRead.ReadException | NoReadConnection error) { return error.getMessage();
        } catch (MikaTaskApi.ApiException error) { return error.getMessage(); }
        catch (java.net.SocketTimeoutException timeout) { return "Mika 本机接口响应超时，尚未确认连接。请打开 Mika Dev 检查本机连接，再回来复验。"; }
        catch (java.net.ConnectException unavailable) { return "Mika 本机端口未接受连接，请核对端口并在 Mika 中开启本机连接。"; }
        catch (Exception error) { return "无法验证连接，请在连接设置核对 Mika 服务和已保存的端口。"; }
    }

    void openSettings() { openSettings(false); }

    DialogUi.Sheet openHistorySettings() { return openSettings(true); }

    private DialogUi.Sheet openSettings(boolean phoneHistory) {
        DialogUi.Sheet sheet = activity.popupUi.create("手机应用操作", "连接 Mika",
                "可由 Mika Dev 在本机授权读取任务，无需复制令牌或启用局域网。需要创建、停止任务时，可明确配置下方原有令牌连接，或到 Mika 亲自操作。");
        TextView mode = activity.popupUi.label(modeLabel()); mode.setContentDescription("Mika 连接方式"); sheet.content.addView(mode);
        sheet.content.addView(activity.popupUi.actionLink("管理发送给模型的授权", "查看或撤销允许接收 Mika 任务资料的具体模型配置；不改变本机连接或访问令牌。", () -> {
            new MikaTaskConsentUi(activity).open();
        }));
        TextView connectionStatus = activity.popupUi.label("");
        sheet.content.addView(activity.popupUi.actionLink("授权 Mika Dev 本机读取", "核验包名和签名后，由 Mika Dev 显示本机只读授权。只读取接口版本和公开任务。", () -> authorize(sheet, mode, connectionStatus)));
        sheet.content.addView(activity.popupUi.actionLink("管理或撤销本机授权", "到 Mika Dev 的授权页查看或撤销；此处不会取得访问令牌。", () -> authorize(sheet, mode, connectionStatus)));
        sheet.content.addView(activity.popupUi.actionLink("断开本机只读连接", "停止在 AI Anywhere 使用本机授权。撤销授权请使用上一项；不会自动改用已存令牌。", () -> {
            if (authorizing != null) return;
            if (!localReadOnly()) { connectionStatus.setText("当前未使用本机只读连接，连接方式未改变。"); return; }
            try { credentials.select(MikaCredentials.Mode.DISCONNECTED); mode.setText(modeLabel()); connectionStatus.setText("已断开；Mika 内的授权未被撤销，旧令牌仍保留但不会使用。"); }
            catch (IOException error) { sheet.setError(error.getMessage()); }
        }));
        if (credentials.hasToken()) sheet.content.addView(activity.popupUi.actionLink("使用已保存的令牌连接", "明确切回原有本机 HTTP 连接，允许按原流程创建和停止任务。", () -> {
            if (authorizing != null) return;
            try { credentials.select(MikaCredentials.Mode.LEGACY); mode.setText(modeLabel()); connectionStatus.setText("已选择原有令牌连接。"); }
            catch (IOException error) { sheet.setError(error.getMessage()); }
        }));
        sheet.content.addView(activity.popupUi.label("访问令牌使用 Android 密钥库加密保存。它允许创建和管理 Mika 任务；可随时在这里清除，或在 Mika 中重新生成。"));
        EditText port = activity.popupUi.field("端口", String.valueOf(credentials.port()), false);
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText token = activity.popupUi.field("粘贴令牌；留空保留已保存的令牌", "", false);
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        CheckBox development = new CheckBox(activity);
        development.setText("使用 Mika 开发版");
        development.setTextColor(activity.popupUi.accentColor());
        development.setChecked(credentials.packageName().endsWith(".dev"));
        sheet.content.addView(port);
        sheet.content.addView(token);
        sheet.content.addView(development);
        boolean[] checking = {false};
        sheet.content.addView(activity.popupUi.actionLink("验证已保存的连接", "仅通过当前选择的连接查询接口版本；失败不切换通道。", () -> {
            if (checking[0]) return;
            checking[0] = true;
            MikaCredentials.Mode checkedMode = credentials.mode();
            connectionStatus.setText("正在验证已保存的连接…");
            new Thread(() -> {
                String status = connectionStatus();
                handler.post(() -> {
                    checking[0] = false;
                    if (sheet.dialog.isShowing() && credentials.mode() == checkedMode) connectionStatus.setText(status);
                });
            }, "mika-connection-check").start();
        }));
        sheet.content.addView(connectionStatus);
        sheet.content.addView(activity.popupUi.label(phoneHistory
                ? "手机 Agent 中输入 /Mika 查看公开任务和答复。明确的闹钟或倒计时请求会先显示目标，只有你点“交给 Mika”才提交；其他目标请到 Mika 亲自创建。保存预览只保留在本地对话。"
                : "在当前对话输入 /Mika 打开时钟并查看闹钟。任务交给 Mika 执行，需要确认时在 Mika 内处理；这里只回传任务状态。不要用它读取私人聊天、凭据或受保护内容。"));
        sheet.content.addView(activity.popupUi.actionLink("打开 Mika", "启用连接、查看权限和处理任务", () -> openMika(development.isChecked(), "")));
        sheet.content.addView(activity.popupUi.actionLink("清除连接令牌", "请求停止当前任务，并删除此应用保存的凭据", () -> {
            close();
            try { credentials.clear(); sheet.dismiss(); activity.notice("已清除 Mika 连接令牌"); }
            catch (Exception error) { sheet.setError("清除密钥未完成，请重试"); }
        }));
        sheet.setPrimary("保存连接", () -> {
            if (authorizing != null) return;
            try {
                String value = token.getText().toString().trim();
                if (value.isEmpty()) value = credentials.token();
                credentials.save(Integer.parseInt(port.getText().toString().trim()), value, development.isChecked());
                token.setText("");
                sheet.dismiss();
                activity.notice(phoneHistory ? "已保存 Mika 连接，可以查看公开任务" : "已保存；回到对话发送 /Mika 加操作目标");
            } catch (IllegalArgumentException invalid) { sheet.setError("请检查端口（1024–65535）和完整访问令牌"); }
            catch (Exception error) { sheet.setError("无法保存加密令牌，请清除连接后重试"); }
        });
        sheet.setSecondary("关闭", sheet::dismiss);
        sheet.show();
        return sheet;
    }

    /** Read-only client plus the selected package, captured together for a local preview. */
    ReadConnection readConnection() throws Exception {
        MikaCredentials.Mode mode = credentials.mode();
        return new ReadConnection(new MikaTaskHistory(selectedReadApi(mode)), mode == MikaCredentials.Mode.LOCAL_READ || credentials.packageName().endsWith(".dev"));
    }
    private MikaTaskApi selectedReadApi(MikaCredentials.Mode mode) throws Exception {
        if (mode == MikaCredentials.Mode.LOCAL_READ) return new MikaTaskApi(new MikaLocalRead(activity));
        if (mode != MikaCredentials.Mode.LEGACY) throw new NoReadConnection();
        String token = credentials.token();
        if (token.isEmpty()) throw new NoReadConnection();
        return new MikaTaskApi(credentials.port(), token);
    }
    static final class ReadConnection {
        final MikaTaskHistory history;
        final boolean development;
        ReadConnection(MikaTaskHistory history, boolean development) { this.history = history; this.development = development; }
    }
    static final class NoReadConnection extends IOException {
        NoReadConnection() { super("尚未选择 Mika 连接。请点“连接设置”授权本机只读，或明确保存令牌连接；不会因此提交任务。"); }
    }
    void openSavedMika() { openMika(localReadOnly() || credentials.packageName().endsWith(".dev"), ""); }
    boolean localReadOnly() { return credentials.mode() == MikaCredentials.Mode.LOCAL_READ; }
    boolean localAuthorizationPending() { return authorizing != null; }

    private String modeLabel() {
        switch (credentials.mode()) {
            case LOCAL_READ: return "当前连接：Mika Dev 本机只读授权。可读版本、任务列表和详情；不能创建或停止任务。";
            case LEGACY: return "当前连接：已保存的令牌连接（本机 HTTP）。原有任务操作仍需明确发起。";
            default: return "当前连接：未连接。保存的旧令牌不会自动使用。";
        }
    }

    private void authorize(DialogUi.Sheet owner, TextView mode, TextView status) {
        if (authorizing != null || !owner.dialog.isShowing() || !activity.foreground) return;
        String nonce = UUID.randomUUID().toString();
        try {
            Intent intent = new MikaLocalRead(activity).authorization(nonce);
            if (nextAuthorization > 0x6bff) { owner.setError("本次授权请求过多，请关闭并重新打开应用。"); return; }
            Authorization request = new Authorization(nextAuthorization++, nonce, owner, mode, status);
            authorizing = request;
            status.setText("请在 Mika Dev 核对并选择是否授权本机读取；取消不会更改当前连接。");
            activity.startActivityForResult(intent, request.code);
        } catch (MikaLocalRead.ReadException error) { authorizing = null; owner.setError(error.getMessage()); }
        catch (IOException | android.content.ActivityNotFoundException | SecurityException error) {
            authorizing = null; owner.setError("无法打开受支持的 Mika Dev 授权页面，连接方式未改变。");
        }
    }

    boolean onActivityResult(int code, int result, Intent data) {
        if (code < 0x6b00 || code > 0x6bff) return false;
        Authorization request = authorizing;
        if (request == null || request.code != code) return true;
        if (!live(request)) { authorizing = null; return true; }
        if (result != android.app.Activity.RESULT_OK) {
            authorizing = null; request.status.setText("已返回，连接方式未改变。若已在 Mika 撤销，可验证当前连接查看状态。"); return true;
        }
        try {
            if (data == null || !MikaLocalRead.validGrant(request.nonce, data.getStringExtra("nonce"),
                    data.getIntExtra("api_version", -1), data.getStringExtra("authority"), data.getBooleanExtra("granted", false)))
                throw new IOException("授权结果不匹配");
        } catch (RuntimeException | IOException invalid) {
            authorizing = null; request.owner.setError("授权结果不匹配，连接方式未改变。"); return true;
        }
        request.status.setText("正在核验 Mika Dev 本机读取授权…");
        new Thread(() -> {
            Exception failure = null;
            try {
                JSONObject metadata = new JSONObject(new MikaLocalRead(activity).metadata());
                if (metadata.optInt("api_version") != 1 || metadata.optJSONArray("capabilities") == null) throw new IOException("接口不匹配");
            } catch (Exception error) { failure = error; }
            Exception error = failure;
            handler.post(() -> {
                if (!live(request)) { if (authorizing == request) authorizing = null; return; }
                authorizing = null;
                if (error != null) { request.owner.setError(error instanceof MikaLocalRead.ReadException ? error.getMessage() : "未能验证本机授权，连接方式未改变。"); return; }
                try {
                    credentials.select(MikaCredentials.Mode.LOCAL_READ);
                    request.mode.setText(modeLabel()); request.owner.setError(null);
                    request.status.setText("已连接 Mika Dev · 本机只读 · 接口 v1。没有复制令牌，未提交或修改任务。");
                } catch (IOException failed) { request.owner.setError(failed.getMessage()); }
            });
        }, "mika-local-authorization-check").start();
        return true;
    }

    private boolean live(Authorization request) {
        return authorizing == request && request.owner.dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed();
    }

    void showReadOnlyTaskInfo() {
        DialogUi.Sheet sheet = activity.popupUi.create("手机 Agent · Mika", "本机连接仅允许读取",
                "当前本机授权只能查看接口版本、公开任务和答复，不能创建或停止任务。没有使用保留的旧令牌，也没有提交操作；请到 Mika 亲自创建或处理任务。");
        sheet.setPrimary("打开 Mika Dev", () -> { sheet.dismiss(); openMika(true, ""); });
        sheet.setSecondary("返回对话", sheet::dismiss); sheet.show();
    }

    private static final class Authorization {
        final int code; final String nonce; final DialogUi.Sheet owner; final TextView mode, status;
        Authorization(int code, String nonce, DialogUi.Sheet owner, TextView mode, TextView status) {
            this.code = code; this.nonce = nonce; this.owner = owner; this.mode = mode; this.status = status;
        }
    }
    void openReadConversation(boolean development, String conversation) {
        if (!MikaTaskHistory.validConversation(conversation)) { activity.notice("此任务没有可打开的 Mika 对话编号"); return; }
        openMika(development, conversation);
    }

    void prepare(String text, BooleanSupplier current, Consumer<String> send) {
        prepare(text, current, send, "把状态发送到当前对话");
    }

    void prepare(String text, BooleanSupplier current, Consumer<String> send, String resultAction) {
        prepare(text, current, send, resultAction, null);
    }

    void prepare(String text, BooleanSupplier current, Consumer<String> send, String resultAction, Consumer<String> inspectTask) {
        if (!current.getAsBoolean() || !activity.foreground) return;
        if (localReadOnly()) { showReadOnlyTaskInfo(); return; }
        if (credentials.mode() != MikaCredentials.Mode.LEGACY) { openSettings(); return; }
        if (active != null) { activity.notice("已有 Mika 任务，请先处理或停止当前任务"); return; }
        String goal = text.trim().substring(5).trim();
        if (goal.isEmpty()) { openSettings(); return; }
        final MikaTaskApi api;
        try {
            MikaTaskApi.validateGoal(goal);
            String token = credentials.token();
            if (token.isEmpty()) { openSettings(); return; }
            api = new MikaTaskApi(credentials.port(), token);
        } catch (IllegalArgumentException invalid) { activity.notice(invalid.getMessage()); return; }
        catch (Exception error) { activity.notice("无法读取 Mika 令牌，请重新连接"); openSettings(); return; }
        DialogUi.Sheet sheet = activity.popupUi.create("手机应用操作", "Mika 正在处理",
                "操作目标：" + goal + "\n需要确认时请到 Mika 处理。此处不会保存或转发应用画面、聊天内容或任务回答。");
        TextView status = activity.popupUi.label("正在提交任务…");
        sheet.content.addView(status);
        Job job = new Job(text, goal, api, credentials.packageName().endsWith(".dev"), current, send, sheet, status, resultAction, inspectTask);
        active = job;
        if (inspectTask != null) {
            job.localSave = activity.popupUi.actionLink(resultAction, "仅保存目标和终态；完整答复可点“查看任务答复”", () -> sendStatus(job));
            job.localSave.setEnabled(false); sheet.content.addView(job.localSave);
        }
        sheet.content.addView(activity.popupUi.actionLink("打开 Mika 查看或处理", "保留 Mika 原生确认和接管流程", () -> openMika(job.development, job.conversation)));
        sheet.setSecondary("停止任务", () -> cancel(job));
        sheet.dialog.setOnDismissListener(dialog -> abandon(job));
        sheet.show();
        request(job, true);
    }

    private void request(Job job, boolean submit) {
        if (!live(job) || job.busy) return;
        job.busy = true;
        handler.removeCallbacks(job.poll);
        job.sheet.setError("");
        job.sheet.setPrimary("查询状态", () -> request(job, false));
        job.sheet.setBusy(true, submit ? "正在提交…" : "查询中…");
        new Thread(() -> {
            String result = null;
            Exception failure = null;
            try { result = submit ? job.api.start(job.goal, job.id) : job.api.status(job.id); }
            catch (Exception error) { failure = error; }
            // A close can race the initial POST. Cancel again after it settles, using this task's id only.
            if (job.closed && submit) cancelQuietly(job);
            final String response = result;
            final Exception error = failure;
            handler.post(() -> {
                job.busy = false;
                if (!live(job)) return;
                job.sheet.setBusy(false, "");
                if (job.cancelRequested) { cancel(job); return; }
                if (error != null) { failedRequest(job, error); return; }
                try {
                    JSONObject task = new JSONObject(response);
                    if (!job.id.equals(task.optString("task_id"))) throw new IOException("task mismatch");
                    String state = task.getString("status");
                    String label = MikaTaskApi.statusLabel(state);
                    String conversation = task.optString("conversation");
                    if (MikaTaskHistory.validConversation(conversation)) job.conversation = conversation;
                    job.state = state;
                    job.terminal = MikaTaskApi.isTerminal(state);
                    job.status.setText("任务状态：" + label + (state.startsWith("waiting_") ? "\n请打开 Mika，完成它提出的确认或接管操作。" : ""));
                    if (job.terminal) {
                        if (job.inspectTask == null) job.sheet.setPrimary(job.resultAction, () -> sendStatus(job));
                        else {
                            job.localSave.setEnabled(true);
                            job.sheet.setPrimary("查看任务答复", () -> {
                                if (!live(job) || !activity.foreground || !job.terminal) return;
                                finish(job); job.inspectTask.accept(job.id);
                            });
                        }
                        job.sheet.setSecondary("关闭", () -> finish(job));
                    } else {
                        job.sheet.setPrimary(state.startsWith("waiting_") ? "打开 Mika 处理" : "查询状态",
                                () -> { if (state.startsWith("waiting_")) openMika(job.development, job.conversation); else request(job, false); });
                        handler.postDelayed(job.poll, 2000);
                    }
                } catch (Exception invalid) { failedRequest(job, new IOException("invalid task response")); }
            });
        }, "mika-task-request").start();
    }

    private void failedRequest(Job job, Exception error) {
        boolean missing = error instanceof MikaTaskApi.ApiException && ((MikaTaskApi.ApiException) error).status == 404;
        job.status.setText("尚未确认任务状态。请求可能已到达 Mika；查询和重试会使用同一个任务编号。");
        job.sheet.setError(error instanceof MikaTaskApi.ApiException ? error.getMessage()
                : "连接未完成，请确认 Mika 已启用电脑连接，且端口与令牌正确。也可打开 Mika 查看任务。");
        job.sheet.setPrimary(missing ? "重试原任务" : "查询状态", () -> request(job, missing));
    }

    private void cancel(Job job) {
        if (!live(job) || job.terminal) return;
        job.cancelRequested = true;
        if (job.busy) { job.status.setText("已请求停止，等待当前请求返回…"); return; }
        job.busy = true;
        handler.removeCallbacks(job.poll);
        job.sheet.setPrimary("查询停止状态", () -> request(job, false));
        job.sheet.setBusy(true, "正在请求停止…");
        new Thread(() -> {
            Exception failure = null;
            try { job.api.cancel(job.id); } catch (Exception error) { failure = error; }
            final Exception error = failure;
            handler.post(() -> {
                job.busy = false;
                job.cancelRequested = false;
                if (!live(job)) return;
                job.sheet.setBusy(false, "");
                if (error != null) {
                    job.status.setText("尚未确认停止。请重试停止，或打开 Mika 结束任务。");
                    job.sheet.setError("停止请求未完成");
                } else { job.status.setText("Mika 已收到停止请求，正在确认状态…"); request(job, false); }
            });
        }, "mika-task-cancel").start();
    }

    private boolean live(Job job) {
        if (active != job || job.closed) return false;
        if (!job.current.getAsBoolean()) { abandon(job); return false; }
        return true;
    }

    private void sendStatus(Job job) {
        if (!live(job) || !activity.foreground || !job.terminal) return;
        String message = job.text + "\n\n【Mika 手机操作】\n任务状态：" + MikaTaskApi.statusLabel(job.state)
                + "。这是本机已提交任务的状态回执，请勿再次执行操作目标。具体结果请在 Mika 中查看；未附加应用内容或任务回答。";
        finish(job);
        job.send.accept(message);
    }

    private void finish(Job job) {
        job.closed = true;
        handler.removeCallbacks(job.poll);
        if (active == job) active = null;
        job.sheet.dialog.setOnDismissListener(null);
        job.sheet.dismiss();
    }

    private void abandon(Job job) {
        if (job.closed) return;
        boolean cancel = !job.terminal;
        finish(job);
        if (cancel) {
            new Thread(() -> cancelQuietly(job), "mika-task-close").start();
            activity.notice("已请求停止 Mika 任务；请在 Mika 中确认是否已结束");
        }
    }

    private static void cancelQuietly(Job job) {
        try { job.api.cancel(job.id); } catch (Exception ignored) { /* The UI never claims cancellation is confirmed. */ }
    }

    private void openMika(boolean development, String conversation) {
        String name = development ? "com.wangzan101.mika.dev" : "com.wangzan101.mika";
        Intent intent = activity.getPackageManager().getLaunchIntentForPackage(name);
        if (intent == null) { activity.notice("未找到所选 Mika 版本，请先安装或检查开发版选项"); return; }
        if (!conversation.isEmpty()) intent.putExtra("open_conversation", conversation);
        try { activity.startActivity(intent); }
        catch (android.content.ActivityNotFoundException error) { activity.notice("无法打开 Mika，请从桌面打开"); }
    }

    void close() { authorizing = null; if (active != null) abandon(active); }
    void closeOwned(BooleanSupplier owner) { if (active != null && active.current == owner) abandon(active); }

    private final class Job {
        final String id = UUID.randomUUID().toString();
        final String text, goal, resultAction;
        final MikaTaskApi api;
        final boolean development;
        final BooleanSupplier current;
        final Consumer<String> send;
        final Consumer<String> inspectTask;
        android.view.View localSave;
        final DialogUi.Sheet sheet;
        final TextView status;
        final Runnable poll;
        volatile boolean closed;
        boolean busy, cancelRequested, terminal;
        String state = "starting", conversation = "";
        Job(String text, String goal, MikaTaskApi api, boolean development, BooleanSupplier current,
                Consumer<String> send, DialogUi.Sheet sheet, TextView status, String resultAction, Consumer<String> inspectTask) {
            this.text = text; this.goal = goal; this.api = api; this.development = development;
            this.current = current; this.send = send; this.sheet = sheet; this.status = status; this.resultAction = resultAction;
            this.inspectTask = inspectTask;
            poll = new Runnable() {
                @Override public void run() {
                    if (!live(Job.this)) return;
                    if (activity.foreground) request(Job.this, false);
                    else handler.postDelayed(this, 2000);
                }
            };
        }
    }
}
