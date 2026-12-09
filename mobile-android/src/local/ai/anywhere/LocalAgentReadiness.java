package local.ai.anywhere;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;
import android.os.UserManager;
import android.view.accessibility.AccessibilityManager;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Settings and public system facts only. Never executes a capability to test it. */
final class LocalAgentReadiness {
    private LocalAgentReadiness() {}

    static JSONObject read(MainActivity activity) throws JSONException {
        return read(new AndroidSource(activity));
    }

    /** Narrow, read-only seam: no credentials, commands, network or app actions. */
    interface Source {
        long now();
        int sdk();
        String device(String field);
        Boolean permission(String permission);
        Boolean flag(String id);
    }

    static JSONObject read(Source source) throws JSONException {
        JSONObject result = new JSONObject().put("schema", 1).put("sampled_at_ms", source.now());
        int sdk = source.sdk();
        JSONObject device = new JSONObject().put("api", sdk);
        boolean missingDevice = false;
        for (String field : new String[]{"manufacturer", "model", "android"}) {
            String value = null;
            try { value = displayText(source.device(field)); } catch (RuntimeException ignored) {}
            device.put(field, value == null ? JSONObject.NULL : value);
            missingDevice |= value == null;
        }
        result.put("device", device);
        Checks checks = new Checks(source);
        checks.api("native_diagnostics", "普通手机状态接口", sdk >= 26,
                "内存、电池、存储与网络读数使用普通 Android 接口；具体硬件字段是否可读需实际采样。", "none");
        checks.api("thermal_api", "系统温控等级接口", sdk >= 29,
                sdk >= 29 ? "系统提供温控等级接口；本次未采样温控或温度。" : "此 Android 版本不提供温控等级接口；电池温度是独立读数。", "none");
        checks.permission("internet_permission", "本应用联网权限", Manifest.permission.INTERNET,
                "授予权限不证明网络或某个模型服务可达。", "app_settings");
        checks.permission("network_permission", "本应用网络状态权限", Manifest.permission.ACCESS_NETWORK_STATE,
                "用于读取本应用默认网络状态；本次未探测外部地址。", "app_settings");
        checks.permission("calendar_read", "系统日历读取权限", Manifest.permission.READ_CALENDAR,
                "仅日历查询需要；不影响内存、电池等普通诊断。", "app_settings");
        checks.permission("calendar_write", "系统日历写入权限", Manifest.permission.WRITE_CALENDAR,
                "仅明确确认的新建或改期需要；本次不读取或修改日历。", "app_settings");
        checks.permission("camera_permission", "相机权限", Manifest.permission.CAMERA,
                "仅扫码等相机功能需要；不影响普通手机状态查询。", "app_settings");
        if (sdk >= 33) checks.permission("notification_permission", "通知运行时权限", "android.permission.POST_NOTIFICATIONS",
                "影响通知显示；不代表前台 Agent 无法诊断。", "app_settings");
        else checks.add("notification_permission", "通知运行时权限", "not_applicable", null,
                "此 Android 版本没有独立的通知运行时权限；请看通知显示状态。", "none");
        checks.flag("notifications_enabled", "本应用通知显示", "影响提醒与通知；不决定前台普通诊断是否可用。", "app_settings");
        if (sdk >= 31) checks.flag("exact_alarms", "精确提醒系统许可", "仅精确提醒相关；未获准不影响普通诊断，也不表示所有提醒不可用。", "app_settings");
        else checks.add("exact_alarms", "精确提醒系统许可", "not_applicable", null,
                "此 Android 版本没有这项独立的精确提醒许可。", "none");
        checks.flag("battery_optimization_exempt", "本应用免电池优化", "未豁免可能影响后台存活；不能据此认定当前前台任务失败。", "app_settings");
        checks.flag("clock_accessibility_enabled", "本应用时钟辅助服务已启用", "仅支持系统时钟前台辅助功能；普通手机状态查询不依赖它。", "app_settings");
        checks.flag("clock_accessibility_connected", "本应用时钟辅助服务已绑定", "这是当前本应用服务连接事实；不代表一般跨应用自动操作能力。", "app_settings");
        checks.flag("device_locked", "设备凭据锁定", "锁定时不能进行需要解锁的截图或应用交接；本次不会解锁。", "none");
        checks.flag("keyguard_showing", "系统锁屏界面正在显示", "反映锁屏界面状态，与设备凭据锁定分别记录。", "none");
        checks.flag("user_unlocked", "当前用户资料已解锁", "只检查运行本应用的当前用户，不读取其他资料。", "none");
        checks.flag("managed_profile", "本应用位于工作资料", "来自当前用户的系统标志；关闭表示当前用户不是受管工作资料，不代表其他资料不存在。", "none");
        checks.flag("app_foreground", "本应用处于前台", "应用交接与诊断请求仍受各自的当前对话和前台规则约束。", "none");
        checks.flag("diagnostic_root_consent", "已记住手机诊断授权", "这是用户保存的允许选择，不证明系统已经授予 Root。", "diagnostic_settings");
        checks.flag("diagnostic_auto_screenshot", "已允许诊断截图自动回传", "这是当前有效的自动回传选择；仍须主动前台排查且遵守锁屏和安全窗口限制。", "diagnostic_settings");
        checks.flag("manual_shell_root_choice", "已保存手工 Shell 的 Root 选择", "与只读诊断授权分开保存；以前成功不保证现在仍有 Root。", "phone_shell_settings");
        Boolean remoteScope = checks.flag("remote_scope_authenticated", "存在当前已认证电脑范围", "仅报告有无当前范围，不输出服务器、账号或电脑标识。", "none");
        if (Boolean.TRUE.equals(remoteScope)) checks.flag("remote_requests_saved", "已保存当前电脑的手机请求开关",
                "这是保存的请求选择；请结合下面实际注册及接收状态。", "phone_shell_settings");
        else checks.add("remote_requests_saved", "已保存当前电脑的手机请求开关", remoteScope == null ? "unknown" : "not_applicable", null,
                "没有可核对的当前已认证电脑范围，未读取其他电脑的设置。", "none");
        checks.flag("remote_requested", "当前电脑请求开关已开启", "来自手机 Shell 的当前状态，仅核对当前认证范围。", "phone_shell_settings");
        checks.flag("remote_registered", "当前电脑已确认手机注册", "只有当前连接的注册成功回执才标是；断连或退后台会撤销当前注册。", "phone_shell_settings");
        checks.flag("remote_registering", "正在等待当前电脑注册回执", "来自当前待处理的注册请求；本次只读观察，不发注册请求。", "phone_shell_settings");
        checks.flag("remote_accepting", "当前手机可接收电脑请求", "按当前认证、注册、开关、前台和存活状态判断；仍需看忙碌状态，任意命令仍按原规则确认。", "phone_shell_settings");
        checks.flag("remote_busy", "手机 Shell 正忙或等待确认", "忙碌时不会并行接收另一条命令；不影响独立本机 Agent 的普通读数。", "none");
        checks.add("root_actual", "实际 Root 能力", "not_tested", null,
                "本次未运行 su 或任何命令；保存授权不能代替系统执行验证。", "diagnostic_settings");
        checks.add("model_service", "模型服务可用性", "not_tested", null,
                "本次未读取模型密钥或请求模型；需要时使用模型设置中的测试模型。", "none");
        result.put("checks", checks.rows).put("partial", missingDevice || checks.partial);
        return result;
    }

    static String format(JSONObject snapshot) {
        if (snapshot == null || snapshot.optInt("schema", -1) != 1) return "手机 Agent 自检：未获取有效的本机快照。";
        StringBuilder text = new StringBuilder("手机 Agent 自检 · ");
        long at = snapshot.optLong("sampled_at_ms", 0);
        text.append(at > 0 ? new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(at)) : "时间未获取");
        text.append("\n普通诊断：内存、电池、存储及本应用网络状态使用 Android 公共接口，不需要 Root 或连接电脑；具体字段可能因设备而缺失。");
        text.append("\n电脑请求：").append(remoteSummary(snapshot));
        text.append("\nRoot：").append("on".equals(checkState(snapshot, "diagnostic_root_consent")) ? "已保存诊断允许选择，实际 Root 仍未实测。" : "诊断允许选择未开启或未获取，实际 Root 未实测；普通诊断不以它为前提。");
        text.append("\n模型：本次未请求服务；模型问题可用模型设置中的测试模型。可选权限关闭不等于 Agent 不能诊断。");
        JSONObject device = snapshot.optJSONObject("device");
        if (device != null) text.append("\n设备：").append(display(device, "manufacturer")).append(' ')
                .append(display(device, "model")).append(" · Android ").append(display(device, "android"))
                .append("（API ").append(device.optInt("api", 0)).append('）');
        text.append("\n\n本机事实明细：");
        JSONArray checks = snapshot.optJSONArray("checks");
        if (checks != null) for (int i = 0; i < checks.length(); i++) {
            JSONObject row = checks.optJSONObject(i);
            if (row == null) continue;
            text.append("\n• ").append(row.optString("label", "检查项")).append("：").append(stateLabel(row.optString("state")));
            String detail = row.optString("detail", "");
            if (!detail.isEmpty()) text.append("。 ").append(detail);
        }
        if (snapshot.optBoolean("partial", false)) text.append("\n部分事实未获取，请按需在相关设置页核对后重新自检。");
        return text.toString();
    }

    private static String checkState(JSONObject snapshot, String id) {
        JSONArray rows = snapshot.optJSONArray("checks");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && id.equals(row.optString("id"))) return row.optString("state", "unknown");
        }
        return "unknown";
    }

    private static String remoteSummary(JSONObject snapshot) {
        String scope = checkState(snapshot, "remote_scope_authenticated");
        if ("off".equals(scope)) return "当前没有已认证且匹配的电脑连接，因此不能从电脑接收请求；不影响独立本机任务。";
        if (!"on".equals(scope)) return "当前连接状态未获取，请重新自检；不影响用普通本机入口查询。";
        if ("on".equals(checkState(snapshot, "remote_accepting"))) return "on".equals(checkState(snapshot, "remote_busy"))
                ? "已注册且接收条件满足，但手机 Shell 正忙或等待确认；本次不启动任何命令。"
                : "当前电脑已注册，手机当前可接收请求；操作仍遵守原有确认规则。";
        if ("on".equals(checkState(snapshot, "remote_registering"))) return "请求开关已开，正在等待电脑注册回执；尚未可接收。";
        if ("off".equals(checkState(snapshot, "remote_requested"))) return "当前电脑请求开关未开启，不能从电脑接收；本机任务可独立使用。";
        if ("off".equals(checkState(snapshot, "app_foreground"))) return "本应用不在前台，电脑请求已暂停；返回前台后可重新核对。";
        return "当前尚未满足接收条件；请核对电脑连接和手机请求开关，保存选择本身不代表注册成功。";
    }

    private static String display(JSONObject object, String field) {
        String value = object.isNull(field) ? null : displayText(object.optString(field, null));
        return value == null ? "未获取" : value;
    }

    private static String displayText(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        value = value.replaceAll("[\\p{Cntrl}]", " ").trim();
        return value.length() > 120 ? value.substring(0, 120) : value;
    }

    private static String stateLabel(String state) {
        switch (state) {
            case "supported": return "接口支持";
            case "unsupported": return "接口不支持";
            case "granted": return "已授予";
            case "denied": return "未授予";
            case "on": return "是";
            case "off": return "否";
            case "not_tested": return "未实测";
            case "not_applicable": return "不适用";
            default: return "未获取";
        }
    }

    private static final class Checks {
        final Source source;
        final JSONArray rows = new JSONArray();
        boolean partial;
        Checks(Source source) { this.source = source; }
        void add(String id, String label, String state, Object value, String detail, String action) throws JSONException {
            rows.put(new JSONObject().put("id", id).put("label", label).put("state", state)
                    .put("value", value == null ? JSONObject.NULL : value).put("detail", detail).put("action", action));
            partial |= "unknown".equals(state);
        }
        void api(String id, String label, boolean supported, String detail, String action) throws JSONException {
            add(id, label, supported ? "supported" : "unsupported", supported, detail, action);
        }
        void permission(String id, String label, String permission, String detail, String action) throws JSONException {
            Boolean value = null;
            try { value = source.permission(permission); } catch (RuntimeException ignored) {}
            add(id, label, value == null ? "unknown" : value ? "granted" : "denied", value, detail, action);
        }
        Boolean flag(String id, String label, String detail, String action) throws JSONException {
            Boolean value = null;
            try { value = source.flag(id); } catch (RuntimeException ignored) {}
            add(id, label, value == null ? "unknown" : value ? "on" : "off", value, detail, action);
            return value;
        }
    }

    private static final class AndroidSource implements Source {
        final MainActivity activity;
        final SharedPreferences preferences;
        final MainState main;
        AndroidSource(MainActivity activity) {
            this.activity = activity;
            preferences = activity.getPreferences(Activity.MODE_PRIVATE);
            main = mainState(activity);
        }
        public long now() { return System.currentTimeMillis(); }
        public int sdk() { return Build.VERSION.SDK_INT; }
        public String device(String field) {
            switch (field) {
                case "manufacturer": return Build.MANUFACTURER;
                case "model": return Build.MODEL;
                case "android": return Build.VERSION.RELEASE;
                default: throw new IllegalArgumentException("Unknown device field");
            }
        }
        public Boolean permission(String permission) {
            return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        }
        public Boolean flag(String id) {
            switch (id) {
                case "notifications_enabled": {
                    NotificationManager manager = activity.getSystemService(NotificationManager.class);
                    return manager == null ? null : manager.areNotificationsEnabled();
                }
                case "exact_alarms": {
                    AlarmManager manager = activity.getSystemService(AlarmManager.class);
                    return manager == null ? null : manager.canScheduleExactAlarms();
                }
                case "battery_optimization_exempt": {
                    PowerManager manager = activity.getSystemService(PowerManager.class);
                    return manager == null ? null : manager.isIgnoringBatteryOptimizations(activity.getPackageName());
                }
                case "clock_accessibility_enabled": return clockEnabled();
                case "clock_accessibility_connected": return OrganizerAccessibility.available();
                case "device_locked": {
                    KeyguardManager manager = activity.getSystemService(KeyguardManager.class);
                    return manager == null ? null : manager.isDeviceLocked();
                }
                case "keyguard_showing": {
                    KeyguardManager manager = activity.getSystemService(KeyguardManager.class);
                    return manager == null ? null : manager.isKeyguardLocked();
                }
                case "user_unlocked": {
                    UserManager manager = activity.getSystemService(UserManager.class);
                    return manager == null ? null : manager.isUserUnlocked();
                }
                case "managed_profile": {
                    UserManager manager = activity.getSystemService(UserManager.class);
                    return manager == null ? null : manager.isManagedProfile();
                }
                case "app_foreground": return main == null ? null : main.foreground;
                case "diagnostic_root_consent": return activity.remembersDiagnosticRoot();
                case "diagnostic_auto_screenshot": return activity.autoSendsDiagnosticScreenshot();
                case "manual_shell_root_choice": return preferences.getBoolean("phoneShellRoot", false);
                case "remote_scope_authenticated": return main == null || main.remote == null ? null : main.remote.scopeMatches;
                case "remote_requests_saved": return main == null || main.remote == null ? null : main.remote.saved;
                case "remote_requested": return main == null || main.remote == null ? null : main.remote.requested;
                case "remote_registered": return main == null || main.remote == null ? null : main.remote.registered;
                case "remote_registering": return main == null || main.remote == null ? null : main.remote.registering;
                case "remote_accepting": return main == null || main.remote == null ? null : main.remote.accepting;
                case "remote_busy": return main == null || main.remote == null ? null : main.remote.busy;
                default: throw new IllegalArgumentException("Unknown readiness flag");
            }
        }
        private Boolean clockEnabled() {
            AccessibilityManager manager = activity.getSystemService(AccessibilityManager.class);
            if (manager == null) return null;
            List<AccessibilityServiceInfo> services = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (services == null) return null;
            for (AccessibilityServiceInfo info : services) {
                ResolveInfo resolved = info.getResolveInfo();
                if (resolved != null && resolved.serviceInfo != null
                        && activity.getPackageName().equals(resolved.serviceInfo.packageName)
                        && OrganizerAccessibility.class.getName().equals(resolved.serviceInfo.name)) return true;
            }
            return false;
        }
    }

    private static final class MainState {
        final boolean foreground;
        final LocalShellUi.RemoteState remote;
        MainState(MainActivity activity) {
            foreground = activity.foreground;
            remote = activity.phoneShell == null ? null : activity.phoneShell.remoteState(activity.phoneShellConnectionScope());
        }
    }

    /** UI-owned state is copied on the UI thread; the worker has a bounded wait, never the UI. */
    private static MainState mainState(MainActivity activity) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try { return new MainState(activity); } catch (RuntimeException unavailable) { return null; }
        }
        AtomicReference<MainState> result = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(1);
        activity.runOnUiThread(() -> {
            try { result.set(new MainState(activity)); }
            catch (RuntimeException ignored) { /* Independent platform facts are still collected. */ }
            finally { ready.countDown(); }
        });
        try { return ready.await(1000, TimeUnit.MILLISECONDS) ? result.get() : null; }
        catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); return null; }
    }
}
