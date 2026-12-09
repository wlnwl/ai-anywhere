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

    MikaAppControl(MainActivity activity) {
        this.activity = activity;
        this.credentials = new MikaCredentials(activity);
    }

    static boolean matches(String text) { return MikaTaskApi.isUserCommand(text); }

    /** Runs off the UI thread. Checks only API metadata at the saved loopback address. */
    String connectionStatus() {
        try {
            String saved = credentials.token();
            if (saved.isEmpty()) return "请先在「设备工具 → 连接 Mika」保存连接令牌。";
            JSONObject metadata = new JSONObject(new MikaTaskApi(credentials.port(), saved).metadata());
            return metadata.optInt("api_version") == 1 && metadata.optJSONArray("capabilities") != null
                    ? "已连接 Mika · 接口 v1" : "已收到响应，Mika 接口版本不兼容。";
        } catch (MikaTaskApi.ApiException error) { return error.getMessage(); }
        catch (java.net.SocketTimeoutException timeout) { return "Mika 本机接口响应超时，尚未确认连接。请打开 Mika Dev 检查本机连接，再回来复验。"; }
        catch (java.net.ConnectException unavailable) { return "Mika 本机端口未接受连接，请核对端口并在 Mika 中开启本机连接。"; }
        catch (Exception error) { return "无法验证连接，请在连接设置核对 Mika 服务和已保存的端口。"; }
    }

    void openSettings() { openSettings(false); }

    DialogUi.Sheet openHistorySettings() { return openSettings(true); }

    private DialogUi.Sheet openSettings(boolean phoneHistory) {
        DialogUi.Sheet sheet = activity.popupUi.create("手机应用操作", "连接 Mika",
                "在 Mika 的「电脑连接」中启用本机连接，把访问令牌粘贴到这里。AI Anywhere 使用这部手机的 127.0.0.1 连接 Mika。");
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
        TextView connectionStatus = activity.popupUi.label("");
        boolean[] checking = {false};
        sheet.content.addView(activity.popupUi.actionLink("验证已保存的连接", "用保存的令牌查询本机接口版本", () -> {
            if (checking[0]) return;
            checking[0] = true;
            connectionStatus.setText("正在验证已保存的连接…");
            new Thread(() -> {
                String status = connectionStatus();
                handler.post(() -> {
                    checking[0] = false;
                    if (sheet.dialog.isShowing()) connectionStatus.setText(status);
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
        String token = credentials.token();
        if (token.isEmpty()) throw new NoReadConnection();
        return new ReadConnection(new MikaTaskHistory(new MikaTaskApi(credentials.port(), token)), credentials.packageName().endsWith(".dev"));
    }
    static final class ReadConnection {
        final MikaTaskHistory history;
        final boolean development;
        ReadConnection(MikaTaskHistory history, boolean development) { this.history = history; this.development = development; }
    }
    static final class NoReadConnection extends IOException {
        NoReadConnection() { super("尚未配置 Mika 连接。请点“连接设置”保存本机访问令牌；不会因此提交任务。"); }
    }
    void openSavedMika() { openMika(credentials.packageName().endsWith(".dev"), ""); }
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

    void close() { if (active != null) abandon(active); }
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
