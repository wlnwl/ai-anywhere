package local.ai.anywhere;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local configuration observations with user-operated links to existing settings pages. */
final class LocalAgentReadinessUi {
    private static final int APP_SETTINGS = 0x2742;
    private final MainActivity activity;
    private final LocalAgentNetworkUi.SettingsReturn settingsReturn = new LocalAgentNetworkUi.SettingsReturn();
    private DialogUi.Sheet sheet, child;
    private TextView body;
    private LinearLayout repairs;
    private JSONObject latest;
    private BooleanSupplier current;
    private Consumer<String> receipt;
    private Thread sampling;
    private long generation;
    private boolean pendingRefresh;
    private LocalShell.Execution rootExecution;
    private String pendingRootResult;
    private TextView rootResult;
    private View verifyRoot, cancelRoot;

    LocalAgentReadinessUi(MainActivity activity) { this.activity = activity; }

    static boolean matches(String text) {
        if (text == null || text.length() > 80 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) return false;
        String value = text.trim().toLowerCase(Locale.ROOT).replaceAll("[ \\t\\u3000]+", "").replaceAll("[？?！!。]+$", "");
        if (value.equals("/手机自检")) return true;
        return value.matches("(?:为什么|怎么)(?:手机)?agent(?:不能|无法|没法)(?:排查|诊断|检查)(?:手机|本机|这部手机)")
                || value.matches("(?:手机)?agent为什么(?:不能|无法|没法)(?:排查|诊断|检查)手机")
                || value.matches("(?:请|帮我|请帮我)?(?:检查|查看)(?:一下)?手机agent(?:的)?(?:权限|配置)")
                || value.equals("手机agent自检") || value.equals("手机agent还缺哪些权限");
    }

    static Set<String> actions(JSONObject report) {
        Set<String> result = new LinkedHashSet<>();
        JSONArray checks = report.optJSONArray("checks");
        for (int i = 0; checks != null && i < checks.length(); i++) {
            JSONObject check = checks.optJSONObject(i); if (check == null) continue;
            String action = check.optString("action");
            if (action.equals("app_settings") || action.equals("diagnostic_settings") || action.equals("phone_shell_settings")) result.add(action);
        }
        return result;
    }

    void open(BooleanSupplier current, Consumer<String> receipt) {
        close(); this.current = current; this.receipt = receipt;
        if (!current.getAsBoolean() || !activity.foreground) return;
        sheet = activity.popupUi.create("本机检查", "手机 Agent 自检", "只读 AI Anywhere 配置和 Android 当前状态。已配置不等于已经实测可用；默认检查不会运行 Root 命令或截图。需要调整时由你进入设置操作。");
        body = activity.popupUi.label("正在读取实际配置与权限…"); body.setTextIsSelectable(true);
        body.setContentDescription("手机 Agent 自检结果"); sheet.content.addView(body);
        repairs = new LinearLayout(activity); repairs.setOrientation(LinearLayout.VERTICAL); sheet.content.addView(repairs);
        verifyRoot = activity.popupUi.actionLink("验证当前 Root 身份", "仅执行已有的固定身份检查，可能出现 Root 管理器询问；不会更改诊断开关。", this::verifyRoot);
        sheet.content.addView(verifyRoot);
        rootResult = activity.popupUi.label("本次页面尚未进行手动身份验证；上方自检的未实测状态不会自动执行验证。");
        rootResult.setContentDescription("本次手动 Root 身份验证"); sheet.content.addView(rootResult);
        cancelRoot = activity.popupUi.actionLink("取消身份验证", null, () -> { if (rootExecution != null) rootExecution.cancel(); });
        cancelRoot.setVisibility(View.GONE); sheet.content.addView(cancelRoot);
        sheet.setPrimary("重新检查", () -> sample(true)); sheet.setSecondary("关闭", this::close);
        DialogUi.Sheet owner = sheet; owner.dialog.setOnDismissListener(ignored -> { if (sheet == owner) close(); });
        sheet.show(); sample(false);
    }
    private boolean live() { return sheet != null && sheet.dialog.isShowing() && current != null && current.getAsBoolean() && !activity.isFinishing() && !activity.isDestroyed(); }
    private void sample(boolean record) {
        if (!live() || sampling != null || rootExecution != null || pendingRootResult != null || child != null || !activity.foreground) return;
        long owner = ++generation;
        sheet.setBusy(true, "正在重新读取…"); verifyRoot.setEnabled(false); sheet.setError(null); repairs.removeAllViews();
        sampling = new Thread(() -> {
            JSONObject result = null;
            try { result = LocalAgentReadiness.read(activity); } catch (Exception unavailable) { /* Fixed local error, no secrets from exception messages. */ }
            JSONObject value = result;
            activity.syncHandler.post(() -> {
                if (owner != generation || !live()) return;
                sampling = null; sheet.setBusy(false, null); verifyRoot.setEnabled(true);
                if (value == null) { sheet.setError("本次自检未完成，旧读数没有被替换。可重新检查。"); return; }
                latest = value; String text = LocalAgentReadiness.format(value); body.setText(text);
                for (String action : actions(value)) {
                    String label = action.equals("diagnostic_settings") ? "手机诊断授权" : action.equals("phone_shell_settings") ? "手机 Shell 设置" : "系统应用详情";
                    repairs.addView(activity.popupUi.actionLink(label, "由你在设置中核对；返回后重新读取", () -> settings(action)));
                }
                if (record && receipt != null) receipt.accept(text);
            });
        }, "local-agent-readiness"); sampling.start();
    }
    private void settings(String action) {
        if (!live() || !activity.foreground || sampling != null || rootExecution != null || pendingRootResult != null || child != null) return;
        if (action.equals("app_settings")) {
            if (!settingsReturn.opened()) return;
            try { activity.startActivityForResult(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.getPackageName(), null)), APP_SETTINGS); }
            catch (android.content.ActivityNotFoundException | SecurityException unavailable) { settingsReturn.clear(); sheet.setError("系统未提供可打开的应用详情页。没有更改权限。"); }
            return;
        }
        if (!action.equals("diagnostic_settings") && !action.equals("phone_shell_settings")) return;
        child = action.equals("phone_shell_settings") ? activity.phoneShell.open() : activity.openDiagnosticAuthorization();
        DialogUi.Sheet opened = child;
        if (opened == null) return;
        opened.content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                view.removeOnAttachStateChangeListener(this);
                activity.syncHandler.post(() -> {
                    if (child != opened) return;
                    child = null;
                    if (!live()) return;
                    if (activity.foreground) sample(true); else pendingRefresh = true;
                });
            }
        });
    }
    void pause() { settingsReturn.left(); }
    void resume() {
        if (!live()) { if (sheet != null) close(); return; }
        publishRootResult();
        boolean returned = settingsReturn.consume(activity.foreground);
        if (activity.foreground && child == null && (pendingRefresh || returned)) { pendingRefresh = false; sample(true); }
    }
    boolean onActivityResult(int request, int result, Intent data) {
        if (request != APP_SETTINGS) return false;
        settingsReturn.left(); resume(); return true;
    }
    private void verifyRoot() {
        if (!live() || !activity.foreground || sampling != null || rootExecution != null || pendingRootResult != null || child != null) return;
        LocalShell.Execution execution = LocalShell.probeRoot(); rootExecution = execution;
        long owner = generation;
        rootResult.setText("正在进行本次手动身份验证… 如有系统或 Root 管理器询问，请自行决定。最多等待 45 秒。");
        verifyRoot.setEnabled(false); cancelRoot.setVisibility(View.VISIBLE); sheet.setPrimaryEnabled(false);
        new Thread(() -> {
            LocalShell.Result result = execution.run();
            String text = "本次手动身份验证 · " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new java.util.Date())
                    + "\n" + rootProbeText(result);
            activity.syncHandler.post(() -> {
                if (owner != generation || execution != rootExecution || !live()) return;
                rootExecution = null; pendingRootResult = text; publishRootResult();
            });
        }, "local-agent-root-identity").start();
    }
    static String rootProbeText(LocalShell.Result result) {
        if (result.hasRoot()) return "本次固定身份检查返回 UID 0。仅证明这一次获得了 Root 身份，不保证其他命令或后续请求可用；诊断开关没有改变。";
        switch (result.status) {
            case TIMED_OUT: return "本次手动验证超时，未确认 Root 身份。可以在 Root 管理器核对后自行重试；诊断开关没有改变。";
            case CANCELLED: return "本次手动验证已取消，未取得可用结果；诊断开关没有改变。";
            case START_FAILED: return "本次未能启动固定身份检查，可能没有可用的 su。未确认 Root 授权；诊断开关没有改变。";
            default: return "本次未获得可确认的 UID 0 身份（退出码 " + result.exitCode + "），可能未获授权或 su 不可用；诊断开关没有改变。";
        }
    }
    private void publishRootResult() {
        if (pendingRootResult == null || !live() || !activity.foreground) return;
        String result = pendingRootResult; pendingRootResult = null;
        rootResult.setText(result); verifyRoot.setEnabled(true); cancelRoot.setVisibility(View.GONE); sheet.setPrimaryEnabled(true);
        if (receipt != null) receipt.accept(result);
    }
    void close() {
        generation++; current = null; receipt = null; latest = null; pendingRefresh = false; settingsReturn.clear();
        if (rootExecution != null) rootExecution.cancel(); rootExecution = null; pendingRootResult = null;
        if (sampling != null) sampling.interrupt(); sampling = null;
        DialogUi.Sheet nested = child; child = null; if (nested != null) nested.dismiss();
        DialogUi.Sheet owner = sheet; sheet = null; if (owner != null) { owner.dialog.setOnDismissListener(null); owner.dismiss(); }
    }
}
