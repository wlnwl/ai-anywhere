package local.ai.anywhere;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.LinkedHashSet;
import java.util.Locale;

/** Local execution and explicit confirmation of commands requested by the selected computer. */
final class LocalShellUi {
    interface Sender { String send(String action, JSONObject payload); }
    interface DiagnosticClaims { ChatDiagnosticSession.RemoteRead claim(String connection, String nonce, String query); }

    static final String ENABLE = "phone.shell.enable";
    static final String REQUEST = "phone.shell.request";
    static final String CANCEL = "phone.shell.cancel";
    private static final String DISABLE = "phone.shell.disable";
    private static final String RESULT = "phone.shell.result";
    private static final int MAX_APPROVAL_MS = 45_000;
    private static final int MAX_REMEMBERED_REQUESTS = 64;
    private static final String ROOT_SETTING = "phoneShellRoot";

    private final Activity activity;
    private final DialogUi ui;
    private final Sender sender;
    private final DiagnosticClaims diagnosticClaims;
    private final SharedPreferences preferences;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinkedHashSet<String> seenRequests = new LinkedHashSet<>();
    private final Runnable expireApproval = () -> rejectPending("Approval expired on the phone.");
    private DialogUi.Sheet sheet;
    private DialogUi.Sheet approval;
    private EditText command;
    private LinearLayout rootControl;
    private LinearLayout remoteControl;
    private TextView status;
    private TextView output;
    private LocalShell.Execution active;
    private boolean rootEnabled;
    private boolean remoteEnabled;
    private boolean remoteRequested;
    private boolean authenticated;
    private boolean foreground;
    private boolean destroyed;
    private String scope = "";
    private long registrationVersion;
    private String enableRequestId;
    private RemoteRequest pendingApproval;
    private RemoteRequest remoteExecution;

    LocalShellUi(Activity activity, DialogUi ui, Sender sender) {
        this(activity, ui, sender, null);
    }

    LocalShellUi(Activity activity, DialogUi ui, Sender sender, DiagnosticClaims diagnosticClaims) {
        this.activity = activity;
        this.ui = ui;
        this.sender = sender;
        this.diagnosticClaims = diagnosticClaims;
        this.preferences = activity.getPreferences(Activity.MODE_PRIVATE);
        rootEnabled = preferences.getBoolean(ROOT_SETTING, false);
    }

    DialogUi.Sheet open() {
        if (sheet != null) return sheet;
        if (destroyed || activity.isFinishing() || activity.isDestroyed()) return null;
        DialogUi.Sheet current = ui.create("本机", "手机 Shell", "命令在这台 Android 手机上执行。");
        sheet = current;
        current.dialog.setOnDismissListener(dialog -> {
            if (sheet != current) return;
            clearSheet();
        });

        rootControl = new LinearLayout(activity);
        rootControl.setOrientation(LinearLayout.VERTICAL);
        current.content.addView(rootControl);
        renderRootControl();
        remoteControl = new LinearLayout(activity);
        remoteControl.setOrientation(LinearLayout.VERTICAL);
        current.content.addView(remoteControl);
        renderRemoteControl();

        current.content.addView(ui.label("命令"));
        command = ui.field("例如 id", "", true);
        command.setTypeface(Typeface.MONOSPACE);
        command.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LocalShell.MAX_COMMAND_LENGTH)});
        current.content.addView(command);

        status = ui.label(active == null ? "" : "正在结束上一条命令…");
        status.setAccessibilityLiveRegion(TextView.ACCESSIBILITY_LIVE_REGION_POLITE);
        current.content.addView(status);
        output = ui.label("");
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        current.content.addView(output);

        current.setPrimary("执行", this::runCommand);
        renderButtons();
        current.show();
        return current;
    }

    void close() {
        disconnect(true);
        destroyed = true;
        DialogUi.Sheet current = sheet;
        clearSheet();
        if (active != null) { active.cancel(); active = null; }
        if (current != null) current.dismiss();
    }

    void setForeground(boolean value) {
        foreground = value;
        if (!value) revokeRemote(authenticated);
        else registerRemote();
    }

    /** Called only after MainActivity authenticates the exact server/account/computer selection. */
    void connected(String authenticatedScope) {
        if (destroyed) return;
        String next = authenticatedScope == null ? "" : authenticatedScope;
        if (next.isEmpty()) {
            disconnect(false);
            scope = "";
            remoteRequested = false;
            seenRequests.clear();
            renderRemoteControl();
            return;
        }
        if (!scope.equals(next)) {
            // Sender may already point at the new connection: never send an old result/disable to it.
            revokeRemote(false);
            scope = next;
            remoteRequested = preferences.getBoolean(remotePreferenceKey(scope), false);
            seenRequests.clear();
        }
        authenticated = true;
        registerRemote();
        renderRemoteControl();
    }

    void disconnect(boolean canSendDisable) {
        revokeRemote(canSendDisable && authenticated);
        authenticated = false;
        renderRemoteControl();
    }

    void handleResponse(String requestId, boolean ok) {
        if (enableRequestId == null || !enableRequestId.equals(requestId)) return;
        enableRequestId = null;
        remoteEnabled = ok && remoteRequested && authenticated && !scope.isEmpty() && foreground && !destroyed;
        if (remoteEnabled) preferences.edit().putBoolean(remotePreferenceKey(scope), true).apply();
        renderRemoteControl();
        if (sheet != null && !ok) sheet.setError("无法接收 Agent 请求，请确认已连接电脑且连接器已更新。");
    }

    void handleRemoteEvent(String event, JSONObject payload) {
        if (payload == null || !authenticated || scope.isEmpty() || destroyed) return;
        String id = payload.optString("requestId", "");
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) return;
        if (CANCEL.equals(event)) {
            remember(id);
            if (pendingApproval != null && id.equals(pendingApproval.id)) {
                RemoteRequest cancelled = detachApproval();
                if (cancelled.diagnostic != null) cancelled.diagnostic.close();
            }
            if (remoteExecution != null && id.equals(remoteExecution.id)) cancelRemoteExecution();
            return;
        }
        if (!REQUEST.equals(event) || !remember(id)) return;
        if (!canAcceptRemote()) {
            reportResult(id, "rejected", -1, "Phone Shell is not accepting requests.", false);
            return;
        }
        if (active != null || pendingApproval != null) {
            reportResult(id, "rejected", -1, "Phone Shell is busy.", false);
            return;
        }
        Object commandValue = payload.opt("command");
        Object rootValue = payload.opt("root");
        long timeout = payload.optLong("timeoutMs", -1);
        long approvalMs = payload.optLong("approvalMs", -1);
        if (!(commandValue instanceof String) || !(rootValue instanceof Boolean)
                || approvalMs <= 0 || approvalMs > MAX_APPROVAL_MS || timeout <= 0 || timeout > LocalShell.COMMAND_TIMEOUT_MS) {
            reportResult(id, "rejected", -1, "Invalid phone shell request.", false);
            return;
        }
        String requested = (String) commandValue;
        boolean root = (Boolean) rootValue;
        LocalShell.Execution execution;
        ChatDiagnosticSession.RemoteRead diagnostic = null;
        try {
            if (payload.has("diagnosticNonce")) {
                Object nonce = payload.opt("diagnosticNonce");
                if (!(nonce instanceof String) || !((String) nonce).matches("[a-f0-9]{32}") || diagnosticClaims == null) {
                    throw new IllegalArgumentException("Invalid diagnostic binding.");
                }
                diagnostic = diagnosticClaims.claim(scope, (String) nonce, requested);
                requested = diagnostic.plan.command;
                root = diagnostic.plan.root;
            }
            execution = LocalShell.command(requested, root, timeout);
        }
        catch (IllegalArgumentException error) {
            if (diagnostic != null) diagnostic.close();
            reportResult(id, "rejected", -1, payload.has("diagnosticNonce")
                    ? "Diagnostic request rejected: active chat binding, expiry, budget or read-only query did not match. No command ran."
                    : "Invalid phone shell request.", false);
            return;
        }
        RemoteRequest remote = new RemoteRequest(id, execution, SystemClock.elapsedRealtime() + approvalMs, scope, registrationVersion, root, diagnostic);
        if (diagnostic != null && diagnostic.automatic) {
            if (!diagnostic.current()) { diagnostic.close(); reportResult(id, "rejected", -1, "Diagnostic session is no longer current.", false); return; }
            remoteExecution = remote;
            diagnostic.start(execution);
            start(execution, false, root);
            return;
        }
        pendingApproval = remote;
        DialogUi.Sheet prompt = ui.create("Agent 请求", root ? "以 Root 执行命令？" : "执行手机命令？",
                root ? "命令将以手机 Root 权限运行。" : "命令以本 App 的权限启动，也可调用手机已授予 App 的 su。");
        approval = prompt;
        TextView code = ui.label(visibleCommand(requested));
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextIsSelectable(true);
        prompt.content.addView(code);
        prompt.setSecondary("拒绝", () -> rejectPending("Rejected on the phone."));
        prompt.setPrimary(root ? "以 Root 执行" : "执行", () -> approve(remote));
        prompt.dialog.setOnDismissListener(dialog -> {
            if (approval == prompt) rejectPending("Approval closed on the phone.");
        });
        prompt.show();
        handler.postDelayed(expireApproval, approvalMs);
    }

    private void clearSheet() {
        sheet = null;
        command = null;
        rootControl = null;
        remoteControl = null;
        status = null;
        output = null;
        if (active != null && remoteExecution == null) active.cancel();
    }

    private void renderRemoteControl() {
        if (remoteControl == null) return;
        remoteControl.removeAllViews();
        if (remoteRequested || remoteEnabled || enableRequestId != null) {
            String detail = remoteEnabled ? "已记住所选服务器、账号和电脑；当前聊天发起的已授权只读诊断可连续执行，其他请求在手机前台确认。"
                    : enableRequestId != null ? "正在连接；可随时关闭。"
                    : "允许选择已保留；前台连接恢复后接收。当前聊天发起的已授权只读诊断可连续执行，其他请求前台确认。";
            remoteControl.addView(ui.actionLink("停止接收 Agent 请求", detail, this::disableRemote));
            if (!remoteEnabled && enableRequestId == null && authenticated && foreground) {
                remoteControl.addView(ui.actionLink("重试连接 Agent", "保留当前选择，重新注册这台手机。", this::registerRemote));
            }
        } else remoteControl.addView(ui.actionLink("允许 Agent 请求",
                "为当前已认证的服务器、账号和电脑保存；当前聊天发起的已授权只读诊断可连续执行，其他请求在手机前台确认。", this::enableRemote));
    }

    private void enableRemote() {
        if (sheet == null || !foreground || destroyed) return;
        if (!authenticated || scope.isEmpty()) { sheet.setError("请先连接并认证所选电脑。"); return; }
        remoteRequested = true;
        registerRemote();
    }

    private void registerRemote() {
        if (!remoteRequested || !authenticated || scope.isEmpty() || !foreground || destroyed
                || activity.isFinishing() || activity.isDestroyed() || enableRequestId != null || remoteEnabled) return;
        if (sheet != null) sheet.setError("");
        String label = Build.MODEL == null ? "" : Build.MODEL.trim();
        try {
            enableRequestId = sender.send(ENABLE, new JSONObject().put("label",
                    label.isEmpty() ? "Android 手机" : label.substring(0, Math.min(64, label.length()))));
        } catch (JSONException | RuntimeException ignored) {
            enableRequestId = null;
        }
        if (enableRequestId == null && sheet != null) sheet.setError("连接尚未恢复，可重试或停止接收请求。");
        renderRemoteControl();
    }

    private void disableRemote() {
        remoteRequested = false;
        if (!scope.isEmpty()) preferences.edit().remove(remotePreferenceKey(scope)).apply();
        revokeRemote(authenticated);
    }

    private void revokeRemote(boolean notify) {
        boolean registered = remoteEnabled || enableRequestId != null;
        if (notify) rejectPending("Phone Shell stopped accepting requests.");
        else {
            RemoteRequest dropped = detachApproval();
            if (dropped != null && dropped.diagnostic != null) dropped.diagnostic.close();
        }
        cancelRemoteExecution();
        remoteEnabled = false;
        enableRequestId = null;
        registrationVersion++;
        if (notify && registered) sendQuietly(DISABLE, new JSONObject());
        renderRemoteControl();
    }

    private boolean canAcceptRemote() {
        return remoteEnabled && remoteRequested && authenticated && !scope.isEmpty() && foreground && !destroyed
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** Observe only on the UI thread; no registration, preference mutation or command is triggered. */
    RemoteState remoteState(String expectedScope) {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Phone Shell state must be read on the UI thread");
        boolean current = sameAuthenticatedScope(expectedScope, scope, authenticated);
        return new RemoteState(current,
                current && preferences.getBoolean(remotePreferenceKey(scope), false),
                current && remoteRequested, current && remoteEnabled,
                current && enableRequestId != null, current && canAcceptRemote(),
                current && (active != null || pendingApproval != null), foreground);
    }

    static boolean sameAuthenticatedScope(String expected, String actual, boolean authenticated) {
        return authenticated && expected != null && !expected.isEmpty() && expected.equals(actual);
    }

    static final class RemoteState {
        final boolean scopeMatches, saved, requested, registered, registering, accepting, busy, foreground;
        RemoteState(boolean scopeMatches, boolean saved, boolean requested, boolean registered,
                    boolean registering, boolean accepting, boolean busy, boolean foreground) {
            this.scopeMatches = scopeMatches; this.saved = saved; this.requested = requested;
            this.registered = registered; this.registering = registering; this.accepting = accepting;
            this.busy = busy; this.foreground = foreground;
        }
    }

    private boolean remember(String id) {
        if (!seenRequests.add(id)) return false;
        if (seenRequests.size() > MAX_REMEMBERED_REQUESTS) seenRequests.remove(seenRequests.iterator().next());
        return true;
    }

    private RemoteRequest detachApproval() {
        handler.removeCallbacks(expireApproval);
        RemoteRequest request = pendingApproval;
        pendingApproval = null;
        DialogUi.Sheet prompt = approval;
        approval = null;
        if (prompt != null) prompt.dismiss();
        return request;
    }

    private void rejectPending(String message) {
        RemoteRequest request = detachApproval();
        if (request != null) {
            if (request.diagnostic != null) request.diagnostic.reject();
            reportResult(request.id, "rejected", -1, message, false);
        }
    }

    private void approve(RemoteRequest request) {
        if (pendingApproval != request) return;
        if (!canAcceptRemote() || !scope.equals(request.scope) || registrationVersion != request.version
                || request.diagnostic != null && !request.diagnostic.current()
                || active != null || SystemClock.elapsedRealtime() >= request.expiresAt) {
            rejectPending("Phone Shell is unavailable or approval expired.");
            return;
        }
        detachApproval();
        remoteExecution = request;
        if (request.diagnostic != null) request.diagnostic.start(request.execution);
        start(request.execution, false, request.root);
    }

    private void cancelRemoteExecution() {
        if (remoteExecution == null) return;
        remoteExecution.execution.cancel();
        if (remoteExecution.diagnostic != null) remoteExecution.diagnostic.close();
        remoteExecution = null;
    }

    private void reportResult(String id, String state, int code, String text, boolean truncated) {
        try {
            JSONObject payload = new JSONObject().put("requestId", id).put("status", state)
                    .put("exitCode", code < 0 ? JSONObject.NULL : code).put("output", text).put("truncated", truncated);
            sendQuietly(RESULT, payload);
        } catch (JSONException ignored) { /* All fields are bounded fixed JSON types. */ }
    }

    private void sendQuietly(String action, JSONObject payload) {
        try { sender.send(action, payload); }
        catch (RuntimeException ignored) { /* The selected connection is no longer available. */ }
    }

    private static String visibleCommand(String command) {
        StringBuilder visible = new StringBuilder(command.length());
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c != '\n' && (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) {
                visible.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            } else visible.append(c);
        }
        return visible.toString();
    }

    private void renderRootControl() {
        if (rootControl == null) return;
        rootControl.removeAllViews();
        rootControl.addView(rootEnabled
                ? ui.actionLink("关闭 Root", "已记住手动 Shell 的 Root 选择；每次执行仍验证实际权限。", this::toggleRoot)
                : ui.actionLink("请求 Root 权限", "由手机上已有的 su 管理器授权。", this::toggleRoot));
    }

    private void toggleRoot() {
        if (sheet == null || active != null || pendingApproval != null) return;
        if (rootEnabled) {
            rootEnabled = false;
            preferences.edit().remove(ROOT_SETTING).apply();
            sheet.setError("");
            status.setText("已恢复普通权限。");
            renderRootControl();
            return;
        }
        start(LocalShell.probeRoot(), true, true);
    }

    private void runCommand() {
        if (sheet == null || active != null) return;
        try {
            if (pendingApproval != null) return;
            start(LocalShell.command(command.getText().toString(), rootEnabled, LocalShell.COMMAND_TIMEOUT_MS), false, rootEnabled);
        } catch (IllegalArgumentException error) {
            sheet.setError("请输入有效的 Shell 命令。");
        }
    }

    private void start(LocalShell.Execution execution, boolean probing, boolean usingRoot) {
        DialogUi.Sheet current = sheet;
        active = execution;
        if (current != null) {
            current.setError("");
            status.setText(probing ? "等待手机上的 Root 授权…" : "正在执行…");
            if (!probing) output.setText("");
        }
        renderButtons();
        Thread worker = new Thread(() -> {
            LocalShell.Result result = execution.run();
            activity.runOnUiThread(() -> complete(current, execution, probing, usingRoot, result));
        }, "aianywhere-phone-shell");
        worker.setDaemon(true);
        worker.start();
    }

    private void renderButtons() {
        if (sheet == null) return;
        if (active == null) {
            sheet.setSecondary("关闭", sheet::dismiss);
            sheet.setBusy(false, "");
        } else {
            sheet.setSecondary("取消执行", () -> {
                if (active != null) active.cancel();
                status.setText("正在结束本次执行…");
            });
            sheet.setBusy(true, "运行中…");
        }
    }

    private void complete(DialogUi.Sheet origin, LocalShell.Execution execution, boolean probing, boolean usingRoot, LocalShell.Result result) {
        if (active != execution) return;
        active = null;
        if (remoteExecution != null && remoteExecution.execution == execution) {
            RemoteRequest request = remoteExecution;
            remoteExecution = null;
            String output = result.output.isEmpty() && result.status != LocalShell.Status.EXITED
                    ? commandStatus(result) : result.output;
            if (authenticated && remoteEnabled && foreground && !destroyed && scope.equals(request.scope) && registrationVersion == request.version) {
                if (request.diagnostic == null || request.diagnostic.current()) {
                    reportResult(request.id, result.status == LocalShell.Status.EXITED ? "completed" : "failed",
                            result.exitCode, output, result.truncated);
                }
            }
            if (request.diagnostic != null) request.diagnostic.complete(result);
        }
        boolean denied = !probing && usingRoot && rootDenied(result);
        if (probing) {
            rootEnabled = result.hasRoot();
            preferences.edit().putBoolean(ROOT_SETTING, rootEnabled).apply();
        } else if (denied) {
            rootEnabled = false;
            preferences.edit().remove(ROOT_SETTING).apply();
        }
        renderRootControl();
        if (sheet == null) return;
        renderButtons();
        if (sheet != origin) {
            status.setText("");
            return;
        }
        if (probing) {
            status.setText(rootEnabled ? "Root 授权已确认。" : "仍使用普通权限。");
            if (!rootEnabled) sheet.setError(probeFailure(result.status));
            return;
        }
        status.setText(denied ? "Root 授权被拒绝，已恢复普通权限。" : commandStatus(result));
        String text = result.output.isEmpty() ? "没有命令输出。" : result.output;
        output.setText(result.truncated ? text + "\n[输出已截断]" : text);
    }

    static String remotePreferenceKey(String scope) { return "phoneShellRemote:" + scope; }

    /** Do not confuse command failures (for example grep exit 1) with loss of su authorization. */
    static boolean rootDenied(LocalShell.Result result) {
        if (result.status != LocalShell.Status.EXITED || result.exitCode == 0 || result.truncated) return false;
        String error = result.output.trim().toLowerCase(Locale.ROOT);
        return result.exitCode == 126 && error.equals("root access denied")
                || (result.exitCode == 1 || result.exitCode == 126)
                && (error.equals("permission denied") || error.equals("su: permission denied") || error.equals("su: access denied"));
    }

    private static String probeFailure(LocalShell.Status status) {
        switch (status) {
            case START_FAILED: return "无法启动 su，请确认手机上的 Root 管理器可用。";
            case TIMED_OUT: return "等待 Root 授权超时。";
            case CANCELLED: return "已取消 Root 授权检查。";
            default: return "未取得 Root 权限，请在手机上的 Root 管理器中确认授权。";
        }
    }

    private static String commandStatus(LocalShell.Result result) {
        switch (result.status) {
            case START_FAILED: return "无法启动 Shell。";
            case TIMED_OUT: return "命令超时，已结束等待。";
            case CANCELLED: return "已取消等待。";
            default: return "退出码 " + result.exitCode;
        }
    }

    private static final class RemoteRequest {
        final String id;
        final LocalShell.Execution execution;
        final long expiresAt;
        final String scope;
        final long version;
        final boolean root;
        final ChatDiagnosticSession.RemoteRead diagnostic;

        RemoteRequest(String id, LocalShell.Execution execution, long expiresAt, String scope, long version, boolean root, ChatDiagnosticSession.RemoteRead diagnostic) {
            this.id = id;
            this.execution = execution;
            this.expiresAt = expiresAt;
            this.scope = scope;
            this.version = version;
            this.root = root;
            this.diagnostic = diagnostic;
        }
    }
}
