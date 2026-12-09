package local.ai.anywhere;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.UserHandle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/** A read from the selected profile's public package metadata. */
final class LocalAgentAppStatus {
    private static final Pattern COMMAND = Pattern.compile("^/应用状态(?:[\\s　]+(.*))?$", Pattern.DOTALL);

    static String packageArgument(String text) {
        if (text == null) return null;
        Matcher match = COMMAND.matcher(text.trim());
        if (!match.matches()) return null;
        return match.group(1) == null ? "" : match.group(1).trim();
    }

    static String offline(Context context, String packageName) throws JSONException {
        if (packageName.length() > 255 || !packageName.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*"))
            return "请输入 /应用状态 加完整包名，例如 /应用状态 local.ai.anywhere。可以先用 /应用 查包名。";
        return format(new JSONObject(read(context, packageName, "current")));
    }

    static String format(JSONObject result) throws JSONException {
        String profile = result.getString("profile");
        String target = result.getString("package") + " · " + (profile.equals("current") ? "当前资料" : "资料 " + profile);
        if (!result.getBoolean("ok")) return target + "\n" + result.getString("message");
        String version = result.isNull("version_code") ? result.getString("version_source")
                : (result.isNull("version_name") ? "" : result.getString("version_name") + " ") + "（版本代码 " + result.getLong("version_code") + "）";
        return target + "\n启用状态：" + (result.getBoolean("enabled") ? "已启用" : "已停用")
                + "\n系统暂停：" + (result.getBoolean("suspended") ? "是" : "否")
                + "\n目标 Android SDK：" + result.getInt("target_sdk") + "\n版本：" + version;
    }

    static String read(Context context, String packageName, String profile) throws JSONException {
        JSONObject result = new JSONObject().put("package", packageName).put("profile", profile);
        try {
            PackageInfo info = null;
            ApplicationInfo application;
            if (profile.equals("current")) {
                info = context.getPackageManager().getPackageInfo(packageName, 0);
                application = info.applicationInfo;
            } else {
                UserHandle user = LocalAgentApps.requireAvailableProfile(context, profile);
                LauncherApps launcher = context.getSystemService(LauncherApps.class);
                application = launcher.getApplicationInfo(packageName, 0, user);
            }
            if (application == null || !packageName.equals(application.packageName))
                return result.put("ok", false).put("message", "这份应用的状态不可用。").toString();
            return result.put("ok", true).put("enabled", application.enabled)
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
