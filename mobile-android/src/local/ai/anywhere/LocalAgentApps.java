package local.ai.anywhere;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Visible apps for the current Android user. Prepares system intents; never starts or sends them itself. */
final class LocalAgentApps {
    static final int PAGE_SIZE = 20, MAX_QUERY_CHARS = 120, MAX_SHARE_CHARS = 10000;
    private final Backend backend;
    private String snapshotQuery;
    private List<Target> snapshot;

    LocalAgentApps(Context context) { this(new AndroidBackend(context)); }
    LocalAgentApps(Backend backend) { this.backend = backend; }

    /** One query snapshot per instance; a new query or a new turn/instance refreshes discovery. */
    synchronized String search(String query, int page) throws JSONException {
        if (query == null || query.length() > MAX_QUERY_CHARS || controls(query, false)) throw new IllegalArgumentException("搜索词须为不超过 " + MAX_QUERY_CHARS + " 个字符的应用显示名或包名片段。");
        if (page < 1) throw new IllegalArgumentException("页码从 1 开始，请使用返回的 next_page。");
        String normalized = query.trim().toLowerCase(Locale.ROOT);
        if (snapshot == null || !normalized.equals(snapshotQuery)) {
            List<Target> visible = available(backend.launchers(null), null);
            List<Target> matches = new ArrayList<>(); Set<String> packages = new HashSet<>();
            for (Target target : visible) {
                if (!(target.label.toLowerCase(Locale.ROOT).contains(normalized) || target.packageName.toLowerCase(Locale.ROOT).contains(normalized))) continue;
                if (packages.add(target.packageName)) matches.add(target);
            }
            snapshot = Collections.unmodifiableList(matches); snapshotQuery = normalized;
        }
        long start = ((long) page - 1) * PAGE_SIZE;
        if (start >= snapshot.size() && !(page == 1 && snapshot.isEmpty())) throw new IllegalArgumentException("页码超出当前查询结果，请使用 next_page 或重新搜索。");
        int end = (int) Math.min(start + PAGE_SIZE, snapshot.size()); JSONArray apps = new JSONArray();
        for (int i = (int) start; i < end; i++) {
            Target target = snapshot.get(i);
            apps.put(new JSONObject().put("label", safeLabel(target.label, target.packageName)).put("package", target.packageName));
        }
        return new JSONObject().put("apps", apps).put("page", page).put("total", snapshot.size())
                .put("next_page", end < snapshot.size() ? Integer.valueOf(page + 1) : JSONObject.NULL)
                .put("scope", "当前用户、系统允许本应用查询且具有可用桌面入口的应用；不是所有已安装包。")
                .put("snapshot", "同一搜索按本次快照分页；新搜索或新一轮会重新查询。")
                .toString();
    }

    Prepared launch(String packageName) {
        String exact = exactPackage(packageName);
        List<Target> entries = available(backend.launchers(exact), exact);
        if (entries.isEmpty()) throw new IllegalArgumentException("未找到这个精确包名的可见、启用且允许打开的桌面入口。请重新查询应用列表。");
        return prepare(Kind.LAUNCH, exact, "", entries);
    }

    Prepared share(String packageName, String text) {
        String exact = exactPackage(packageName);
        if (text == null || text.trim().isEmpty() || text.length() > MAX_SHARE_CHARS || controls(text, true))
            throw new IllegalArgumentException("分享草稿须为 1 至 " + MAX_SHARE_CHARS + " 个可显示字符，可含换行和制表符。");
        List<Target> entries = available(backend.shares(exact), exact);
        if (entries.isEmpty()) throw new IllegalArgumentException("这个精确包名没有可见、启用且允许接收 text/plain 草稿的入口；没有交给其他应用。");
        return prepare(Kind.SHARE, exact, text, entries);
    }

    private Prepared prepare(Kind kind, String packageName, String text, List<Target> entries) {
        Plan plan = new Plan(kind, packageName, text, entries);
        String target = safeLabel(entries.get(0).label, packageName) + "（" + packageName + "）";
        boolean chooser = entries.size() > 1;
        String detail = kind == Kind.LAUNCH ? "打开指定应用：" + target
                : "将以下纯文字草稿交给指定应用：" + target + "\n不会代替你点击发送或发布。\n\n分享内容：\n" + text;
        if (chooser) detail += "\n\n该应用有多个可用入口，下一步由你在系统选择器中选择。";
        String accepted = chooser
                ? "系统已打开该应用的入口选择器；尚未确认你选中了入口，未代为发送或发布。"
                : kind == Kind.LAUNCH ? "系统已接受打开指定应用的请求。"
                : "系统已接受将文字草稿交给指定应用的请求；未确认发送或发布，没有代为点击发送。";
        return new Prepared(backend.intent(plan), detail, accepted);
    }

    static final class Prepared {
        final Intent intent;
        final String detail, acceptedMessage;
        Prepared(Intent intent, String detail, String acceptedMessage) { this.intent = intent; this.detail = detail; this.acceptedMessage = acceptedMessage; }
    }
    enum Kind { LAUNCH, SHARE }
    static final class Plan {
        final Kind kind; final String packageName, text; final List<Target> targets;
        Plan(Kind kind, String packageName, String text, List<Target> targets) {
            this.kind = kind; this.packageName = packageName; this.text = text;
            this.targets = Collections.unmodifiableList(new ArrayList<>(targets));
        }
    }
    static final class Target {
        final String label, packageName, activity;
        final boolean appEnabled, activityEnabled, exported, permitted;
        Target(String label, String packageName, String activity, boolean appEnabled, boolean activityEnabled, boolean exported, boolean permitted) {
            this.label = label == null || label.isEmpty() ? packageName : label;
            this.packageName = packageName; this.activity = activity; this.appEnabled = appEnabled;
            this.activityEnabled = activityEnabled; this.exported = exported; this.permitted = permitted;
        }
    }
    interface Backend {
        List<Target> launchers(String exactPackageOrNull);
        List<Target> shares(String exactPackage);
        Intent intent(Plan plan);
    }

    private static List<Target> available(List<Target> source, String exactPackage) {
        List<Target> selected = new ArrayList<>(); Set<String> components = new HashSet<>();
        for (Target target : source) {
            if (target == null || target.packageName == null || target.activity == null || target.activity.isEmpty()
                    || !target.appEnabled || !target.activityEnabled || !target.exported || !target.permitted
                    || exactPackage != null && !exactPackage.equals(target.packageName)) continue;
            selected.add(target);
        }
        selected.sort(Comparator.comparing((Target target) -> target.label.toLowerCase(Locale.ROOT))
                .thenComparing(target -> target.label).thenComparing(target -> target.packageName).thenComparing(target -> target.activity));
        // Dedupe after ordering: even repeated filters with different labels have a stable winner.
        selected.removeIf(target -> !components.add(target.packageName + "/" + target.activity));
        return selected;
    }
    private static String exactPackage(String value) {
        if (value == null || value.length() > 255 || !value.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*"))
            throw new IllegalArgumentException("请使用查询结果中的完整精确包名，不支持片段、组件名、网址或通配符。");
        return value;
    }
    private static String safeLabel(String label, String fallback) {
        String value = label == null || label.isEmpty() ? fallback : label;
        value = value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ");
        return value.length() > 180 ? value.substring(0, 180) + "…" : value;
    }
    private static boolean controls(String value, boolean text) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) && !(text && (c == '\n' || c == '\r' || c == '\t'))) return true;
        }
        return false;
    }

    private static final class AndroidBackend implements Backend {
        private final Context context;
        private final PackageManager packages;
        AndroidBackend(Context context) { this.context = context; packages = context.getPackageManager(); }
        public List<Target> launchers(String exact) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            if (exact != null) intent.setPackage(exact);
            return resolve(intent, 0);
        }
        public List<Target> shares(String exact) {
            return resolve(new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(exact), PackageManager.MATCH_DEFAULT_ONLY);
        }
        private List<Target> resolve(Intent intent, int flags) {
            List<Target> result = new ArrayList<>();
            for (ResolveInfo resolved : packages.queryIntentActivities(intent, flags)) {
                ActivityInfo activity = resolved.activityInfo;
                if (activity == null || activity.applicationInfo == null || activity.packageName == null || activity.name == null) continue;
                ApplicationInfo app = activity.applicationInfo;
                try {
                    boolean appEnabled = enabled(app.enabled, packages.getApplicationEnabledSetting(activity.packageName))
                            && (app.flags & ApplicationInfo.FLAG_SUSPENDED) == 0;
                    boolean activityEnabled = enabled(activity.enabled, packages.getComponentEnabledSetting(new ComponentName(activity.packageName, activity.name)));
                    boolean permission = activity.permission == null || activity.permission.isEmpty()
                            || context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED;
                    CharSequence label = resolved.loadLabel(packages);
                    result.add(new Target(label == null ? activity.packageName : label.toString(), activity.packageName, activity.name,
                            appEnabled, activityEnabled, activity.exported, permission));
                } catch (IllegalArgumentException removedDuringQuery) {
                    // An app can be removed while resolving its enabled state. It is no longer an available target.
                }
            }
            return result;
        }
        private static boolean enabled(boolean manifest, int setting) {
            return setting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || setting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && manifest;
        }
        public Intent intent(Plan plan) {
            Intent request;
            if (plan.kind == Kind.LAUNCH) request = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            else request = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, plan.text);
            request.setPackage(plan.packageName);
            if (plan.targets.size() == 1) return request.setComponent(new ComponentName(plan.packageName, plan.targets.get(0).activity));
            // Let the system resolve every currently usable entry in this exact package. Supplying an
            // initial-intents array would truncate large target lists on some Android releases.
            return Intent.createChooser(request, "选择此应用的入口");
        }
    }
}
