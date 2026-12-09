package local.ai.anywhere;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure interpretation tests: no Activity, permissions prompts, processes, or network. */
public final class LocalAgentReadinessTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        schema(); permissionStates(); apiLevels(); independence(); untested(); remoteStatus(); formatting();
        System.out.println("LocalAgentReadinessTest passed (" + checks + " checks)");
    }

    private static void schema() throws Exception {
        Fake source = new Fake();
        JSONObject value = LocalAgentReadiness.read(source);
        check(value.getInt("schema") == 1 && value.getLong("sampled_at_ms") == source.now(), "schema and real sample time");
        check(!value.getBoolean("partial"), "known facts complete even with intentionally untested capabilities");
        check(value.getJSONObject("device").getString("model").equals("Test handset"), "model is public device data");
        Set<String> ids = new HashSet<>();
        Set<String> states = new HashSet<>(Arrays.asList("supported", "unsupported", "granted", "denied", "on", "off", "not_tested", "unknown", "not_applicable"));
        Set<String> actions = new HashSet<>(Arrays.asList("none", "app_settings", "diagnostic_settings", "phone_shell_settings"));
        JSONArray rows = value.getJSONArray("checks");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            check(ids.add(row.getString("id")), "stable unique row id " + row.getString("id"));
            check(states.contains(row.getString("state")) && actions.contains(row.getString("action")), "bounded UI enums " + i);
            check(row.has("value") && !row.getString("label").isEmpty() && !row.getString("detail").isEmpty(), "explicit value and explanation " + i);
        }
        check(value.toString().length() < 15000, "whole structured response fits tool boundary");
        check(source.flagCalls.get("remote_requests_saved") == 1, "current scope saved preference read once");
        check(source.forbidden == 0, "no unknown capability or credential requests");
        check(!value.toString().toLowerCase(java.util.Locale.ROOT).contains("mika"), "independent readiness has no external app package, settings or dependency");
    }

    private static void permissionStates() throws Exception {
        for (Boolean allowed : new Boolean[]{true, false, null}) {
            Fake source = new Fake(); source.permission = allowed;
            JSONObject value = LocalAgentReadiness.read(source);
            for (String id : new String[]{"internet_permission", "network_permission", "calendar_read", "calendar_write", "camera_permission", "notification_permission"}) {
                JSONObject row = row(value, id);
                check(row.getString("state").equals(allowed == null ? "unknown" : allowed ? "granted" : "denied"), "permissions don't become inferred capability " + id + "/" + allowed);
                check(allowed == null ? row.isNull("value") : row.getBoolean("value") == allowed, "null and denied distinguish " + id);
            }
            check(value.getBoolean("partial") == (allowed == null), "known denied permissions not partial");
            check(LocalAgentReadiness.format(value).contains("可选权限关闭不等于 Agent 不能诊断"), "optional denial not global failure");
        }
        Fake failed = new Fake(); failed.throwPermissions = true;
        String body = LocalAgentReadiness.read(failed).toString();
        check(!body.contains("credential-secret") && body.contains("unknown"), "permission exception never leaked");
    }

    private static void apiLevels() throws Exception {
        for (int api : new int[]{26, 28, 29, 30, 31, 32, 33, 35}) {
            Fake source = new Fake(); source.api = api;
            JSONObject value = LocalAgentReadiness.read(source);
            check(state(value, "native_diagnostics").equals("supported"), "ordinary public API on minSDK " + api);
            check(state(value, "thermal_api").equals(api >= 29 ? "supported" : "unsupported"), "thermal API gate " + api);
            check(state(value, "notification_permission").equals(api >= 33 ? "granted" : "not_applicable"), "runtime notification gate " + api);
            check(state(value, "exact_alarms").equals(api >= 31 ? "on" : "not_applicable"), "exact alarm permission gate " + api);
            check(source.flagCalls.containsKey("exact_alarms") == (api >= 31), "new API never called on old Android " + api);
            check(source.permissions.contains("android.permission.POST_NOTIFICATIONS") == (api >= 33), "nonexistent permission not reported denied " + api);
            check(!value.getBoolean("partial"), "known unsupported is not unreadable " + api);
        }
    }

    private static void independence() throws Exception {
        for (String failedId : new String[]{"notifications_enabled", "exact_alarms", "battery_optimization_exempt", "clock_accessibility_enabled", "device_locked", "user_unlocked", "managed_profile", "diagnostic_root_consent"}) {
            Fake source = new Fake(); source.failFlag = failedId;
            JSONObject value = LocalAgentReadiness.read(source);
            check(state(value, failedId).equals("unknown") && row(value, failedId).isNull("value"), "isolated read failure " + failedId);
            check(value.getBoolean("partial") && state(value, "network_permission").equals("granted"), "other permission survives " + failedId);
            check(!value.toString().contains("credential-secret"), "fixed failure text " + failedId);
        }
        Fake missing = new Fake(); missing.flags.put("keyguard_showing", null);
        check(state(LocalAgentReadiness.read(missing), "keyguard_showing").equals("unknown"), "missing system service remains unknown");
        Fake device = new Fake(); device.deviceMissing = true;
        JSONObject value = LocalAgentReadiness.read(device);
        check(value.getJSONObject("device").isNull("model") && value.getBoolean("partial"), "missing device field explicit");
        check(!LocalAgentReadiness.format(value).contains("null"), "human format never prints JSON null");
        Fake scope = new Fake(); scope.flags.put("remote_scope_authenticated", false);
        value = LocalAgentReadiness.read(scope);
        check(state(value, "remote_requests_saved").equals("not_applicable") && !scope.flagCalls.containsKey("remote_requests_saved"), "no authenticated scope means no other account preference reads");
        scope = new Fake(); scope.failFlag = "remote_scope_authenticated";
        value = LocalAgentReadiness.read(scope);
        check(state(value, "remote_requests_saved").equals("unknown") && !scope.flagCalls.containsKey("remote_requests_saved"), "unknown scope cannot leak other scope preferences");
    }

    private static void untested() throws Exception {
        for (boolean on : new boolean[]{true, false}) {
            Fake source = new Fake(); source.defaultFlag = on;
            JSONObject value = LocalAgentReadiness.read(source);
            for (String id : new String[]{"root_actual", "model_service"}) {
                JSONObject row = row(value, id);
                check(row.getString("state").equals("not_tested") && row.isNull("value"), "saved choice never asserts actual capability " + id + "/" + on);
                check(!source.flagCalls.containsKey(id), "untested capability never invoked " + id);
            }
            check(state(value, "diagnostic_root_consent").equals(on ? "on" : "off"), "saved consent separate from system Root");
            check(state(value, "manual_shell_root_choice").equals(on ? "on" : "off"), "manual shell preference separate");
            check(LocalAgentReadiness.format(value).contains("未运行 su 或任何命令"), "Root test boundary visible");
        }
        Fake flags = new Fake(); flags.flags.put("clock_accessibility_enabled", true); flags.flags.put("clock_accessibility_connected", false);
        JSONObject value = LocalAgentReadiness.read(flags);
        check(state(value, "clock_accessibility_enabled").equals("on") && state(value, "clock_accessibility_connected").equals("off"), "enabled but unbound kept distinct");
        flags.flags.put("device_locked", false); flags.flags.put("keyguard_showing", true); flags.flags.put("user_unlocked", true);
        value = LocalAgentReadiness.read(flags);
        check(!row(value, "device_locked").getBoolean("value") && row(value, "keyguard_showing").getBoolean("value") && row(value, "user_unlocked").getBoolean("value"), "nonsecure lockscreen vs credentials vs user storage kept distinct");
    }

    private static void formatting() throws Exception {
        Fake source = new Fake();
        String body = LocalAgentReadiness.format(LocalAgentReadiness.read(source));
        check(body.startsWith("手机 Agent 自检 · "), "stable native heading");
        check(body.contains("不需要 Root 或连接电脑") && body.contains("模型设置中的测试模型"), "untested service boundary and real follow-up");
        check(!body.contains("全部就绪") && !body.contains("Root 已可用"), "no global readiness guess");
        check(LocalAgentReadiness.format(null).contains("未获取有效"), "missing snapshot readable");
        check(LocalAgentReadiness.format(new JSONObject().put("schema", 999)).contains("未获取有效"), "unsupported snapshot readable");
        source.longDevice = true;
        JSONObject bounded = LocalAgentReadiness.read(source);
        check(bounded.getJSONObject("device").getString("model").length() == 120 && !bounded.getJSONObject("device").getString("model").contains("\n"), "public device text bounded and single line");
        check(bounded.toString().length() < 15000, "large public labels cannot exceed tool envelope");
    }

    private static void remoteStatus() throws Exception {
        for (String expected : new String[]{null, "", "scope-new", "scope-same"}) {
            for (boolean authenticated : new boolean[]{true, false}) {
                check(LocalShellUi.sameAuthenticatedScope(expected, "scope-same", authenticated)
                        == (authenticated && "scope-same".equals(expected)), "only same nonempty authenticated scope is visible");
            }
        }
        check(!LocalShellUi.sameAuthenticatedScope("scope-same", null, true), "missing registration scope cannot match");
        Fake source = new Fake();
        source.flags.put("remote_scope_authenticated", false);
        check(LocalAgentReadiness.format(LocalAgentReadiness.read(source)).contains("没有已认证且匹配的电脑连接"), "no computer does not block independent tasks");
        source.flags.put("remote_scope_authenticated", true);
        source.flags.put("remote_accepting", false);
        source.flags.put("remote_registering", true);
        check(LocalAgentReadiness.format(LocalAgentReadiness.read(source)).contains("正在等待电脑注册回执"), "pending response differs from accepting");
        source.flags.put("remote_registering", false);
        source.flags.put("remote_requested", false);
        check(LocalAgentReadiness.format(LocalAgentReadiness.read(source)).contains("当前电脑请求开关未开启"), "saved preference not confused with current request choice");
        source.flags.put("remote_requested", true);
        source.flags.put("app_foreground", false);
        check(LocalAgentReadiness.format(LocalAgentReadiness.read(source)).contains("本应用不在前台"), "background pause is explicit");
        source.flags.put("app_foreground", true);
        source.flags.put("remote_accepting", true);
        source.flags.put("remote_busy", true);
        check(LocalAgentReadiness.format(LocalAgentReadiness.read(source)).contains("但手机 Shell 正忙或等待确认"), "slot busy differs from registered");
        source.flags.put("remote_busy", false);
        String text = LocalAgentReadiness.format(LocalAgentReadiness.read(source));
        check(text.contains("手机当前可接收请求") && !text.contains("scope-same"), "actual current acceptance without identity disclosure");
        source.failFlag = "remote_accepting";
        check(state(LocalAgentReadiness.read(source), "remote_accepting").equals("unknown"), "UI state read timeout must not become permission denial");
    }

    private static JSONObject row(JSONObject result, String id) throws Exception {
        JSONArray rows = result.getJSONArray("checks");
        for (int i = 0; i < rows.length(); i++) if (id.equals(rows.getJSONObject(i).getString("id"))) return rows.getJSONObject(i);
        throw new AssertionError("Missing row " + id);
    }
    private static String state(JSONObject result, String id) throws Exception { return row(result, id).getString("state"); }
    private static void check(boolean pass, String message) { checks++; if (!pass) throw new AssertionError(message); }

    private static final class Fake implements LocalAgentReadiness.Source {
        int api = 35, forbidden;
        Boolean permission = true;
        boolean defaultFlag = true, throwPermissions, deviceMissing, longDevice;
        String failFlag;
        final Map<String, Boolean> flags = new HashMap<>();
        final Map<String, Integer> flagCalls = new HashMap<>();
        final Set<String> permissions = new HashSet<>();
        final Set<String> known = new HashSet<>(Arrays.asList("notifications_enabled", "exact_alarms", "battery_optimization_exempt", "clock_accessibility_enabled", "clock_accessibility_connected", "device_locked", "keyguard_showing", "user_unlocked", "managed_profile", "app_foreground", "diagnostic_root_consent", "diagnostic_auto_screenshot", "manual_shell_root_choice", "remote_scope_authenticated", "remote_requests_saved", "remote_requested", "remote_registered", "remote_registering", "remote_accepting", "remote_busy"));
        public long now() { return 1800000000123L; }
        public int sdk() { return api; }
        public String device(String field) {
            if ("model".equals(field)) {
                if (deviceMissing) return null;
                if (longDevice) { char[] data = new char[1000]; Arrays.fill(data, 'x'); return "\n" + new String(data); }
                return "Test handset";
            }
            return "manufacturer".equals(field) ? "Test maker" : "15";
        }
        public Boolean permission(String name) {
            permissions.add(name);
            if (throwPermissions) throw new SecurityException("credential-secret");
            return permission;
        }
        public Boolean flag(String id) {
            if (!known.contains(id)) { forbidden++; throw new AssertionError("unexpected probe " + id); }
            flagCalls.put(id, flagCalls.containsKey(id) ? flagCalls.get(id) + 1 : 1);
            if (id.equals(failFlag)) throw new SecurityException("credential-secret");
            return flags.containsKey(id) ? flags.get(id) : defaultFlag;
        }

    }
}
