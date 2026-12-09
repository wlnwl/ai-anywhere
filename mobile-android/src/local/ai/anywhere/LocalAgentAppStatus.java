package local.ai.anywhere;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.Build;
import android.os.UserHandle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A read from the selected profile's public package metadata. */
final class LocalAgentAppStatus {
    private static final Pattern COMMAND = Pattern.compile("^/应用(?:状态|权限)(?:[\\s　]+(.*))?$", Pattern.DOTALL);
    private static final Pattern PERMISSION_QUERY = Pattern.compile("^(?:请)?查看([^\\r\\n]{1,120})的应用权限[。？?]?$|^([^\\r\\n]{1,120})申请了哪些权限[。？?]?$");

    static String packageArgument(String text) {
        if (text == null) return null;
        Matcher match = COMMAND.matcher(text.trim());
        if (match.matches()) return match.group(1) == null ? "" : match.group(1).trim();
        Matcher natural = PERMISSION_QUERY.matcher(text.trim());
        if (!natural.matches()) return null;
        return (natural.group(1) == null ? natural.group(2) : natural.group(1)).trim();
    }

    static String offline(Context context, String target) throws JSONException {
        if (target.isEmpty() || target.length() > 255 || target.matches("(?s).*[\\p{Cc}\\p{Cf}].*"))
            return "请输入应用名称或包名，例如 /应用权限 AI Anywhere。";
        if (target.equals("android") || target.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+"))
            return format(new JSONObject(read(context, target, "current")));
        // Unusual single-segment packages are legal. Prefer the exact installed package before a label search.
        if (target.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            JSONObject exact = new JSONObject(read(context, target, "current"));
            if (exact.getBoolean("ok")) return format(exact);
        }
        if (target.length() > LocalAgentApps.MAX_QUERY_CHARS) return "应用名称最多可输入 " + LocalAgentApps.MAX_QUERY_CHARS + " 个字符。";
        JSONObject page = new JSONObject(new LocalAgentApps(context).search(target, 1));
        JSONArray hits = page.getJSONArray("apps");
        if (page.getInt("total") == 1 && target.equalsIgnoreCase(hits.getJSONObject(0).getString("label")))
            return format(new JSONObject(read(context, hits.getJSONObject(0).getString("package"), "current")));
        if (hits.length() == 0) return "当前资料未找到匹配的可启动应用。也可以输入 /应用权限 加完整包名。";
        return LocalAgentAppQuery.format(page) + "\n\n请用 /应用权限 加要查看的完整包名。";
    }

    static String format(JSONObject result) throws JSONException {
        String profile = result.getString("profile");
        String target = result.getString("package") + " · " + (profile.equals("current") ? "当前资料" : "资料 " + profile);
        if (!result.getBoolean("ok")) return target + "\n" + result.getString("message");
        String version = result.isNull("version_code") ? result.getString("version_source")
                : (result.isNull("version_name") ? "" : result.getString("version_name") + " ") + "（版本代码 " + result.getLong("version_code") + "）";
        return target + "\n启用状态：" + (result.getBoolean("enabled") ? "已启用" : "已停用")
                + "\n系统暂停：" + (result.getBoolean("suspended") ? "是" : "否")
                + "\n目标 Android SDK：" + result.getInt("target_sdk") + "\n版本：" + version
                + formatPermissions(result);
    }

    private static String formatPermissions(JSONObject result) throws JSONException {
        if (!result.has("runtime_permissions")) return "";
        JSONArray list = result.optJSONArray("runtime_permissions");
        if (list == null) return "\n运行时权限：这份资料未提供权限明细。";
        if (list.length() == 0) return "\n运行时权限：系统未列出此应用请求的 Android 运行时权限。";
        StringBuilder lines = new StringBuilder("\nAndroid 运行时权限（系统授予标志）");
        for (int i = 0; i < list.length(); i++) {
            JSONObject row = list.getJSONObject(i);
            String status = row.isNull("granted") ? "未提供" : row.getBoolean("granted") ? "已授予" : "未授予";
            lines.append('\n').append(row.getString("label")).append(" · ").append(status);
        }
        return lines.append("\n系统可能另有前台使用、单次授权或选定内容等限制。").toString();
    }

    static JSONObject permissionRow(String name, String label, int[] flags, int index) throws JSONException {
        Object granted = flags == null || index >= flags.length ? JSONObject.NULL
                : (flags[index] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
        return new JSONObject().put("permission", name).put("label", label).put("granted", granted);
    }

    private static JSONArray runtimePermissions(PackageManager packages, PackageInfo info) throws JSONException {
        JSONArray rows = new JSONArray();
        if (info.requestedPermissions == null) return rows;
        for (int i = 0; i < info.requestedPermissions.length; i++) {
            String name = info.requestedPermissions[i];
            if (name == null || !name.startsWith("android.permission.")) continue;
            try {
                PermissionInfo permission = packages.getPermissionInfo(name, 0);
                if ((permission.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) != PermissionInfo.PROTECTION_DANGEROUS
                        || !"android".equals(permission.packageName)) continue;
                CharSequence label = permission.loadLabel(packages);
                rows.put(permissionRow(name, label == null ? name : label.toString(), info.requestedPermissionsFlags, i));
            } catch (PackageManager.NameNotFoundException notDefinedOnThisDevice) {
                // An APK can request a permission introduced on a newer Android release.
            }
        }
        return rows;
    }

    static String read(Context context, String packageName, String profile) throws JSONException {
        JSONObject result = new JSONObject().put("package", packageName).put("profile", profile);
        try {
            PackageInfo info = null;
            ApplicationInfo application;
            if (profile.equals("current")) {
                info = context.getPackageManager().getPackageInfo(packageName, PackageManager.GET_PERMISSIONS);
                application = info.applicationInfo;
            } else {
                UserHandle user = LocalAgentApps.requireAvailableProfile(context, profile);
                LauncherApps launcher = context.getSystemService(LauncherApps.class);
                application = launcher.getApplicationInfo(packageName, 0, user);
            }
            if (application == null || !packageName.equals(application.packageName))
                return result.put("ok", false).put("message", "这份应用的状态不可用。").toString();
            Object permissions = JSONObject.NULL;
            if (info != null) {
                try { permissions = runtimePermissions(context.getPackageManager(), info); }
                catch (SecurityException restricted) { /* Package metadata can be visible without permission detail. */ }
            }
            return result.put("ok", true).put("enabled", application.enabled)
                    .put("runtime_permissions", permissions)
                    .put("suspended", (application.flags & ApplicationInfo.FLAG_SUSPENDED) != 0)
                    .put("target_sdk", application.targetSdkVersion)
                    .put("version_name", info == null || info.versionName == null ? JSONObject.NULL : info.versionName)
                    .put("version_code", info == null ? JSONObject.NULL : Long.valueOf(Build.VERSION.SDK_INT >= 28
                            ? info.getLongVersionCode() : info.versionCode & 0xffffffffL))
                    .put("version_source", info == null ? "该资料的应用信息接口未提供版本号。" : "当前资料 PackageManager")
                    .toString();
        } catch (PackageManager.NameNotFoundException | SecurityException | IllegalStateException | IllegalArgumentException inaccessible) {
            return result.put("ok", false).put("message", "无法读取这份应用。请核对包名、资料状态以及系统允许访问的范围。").toString();
        }
    }
}
