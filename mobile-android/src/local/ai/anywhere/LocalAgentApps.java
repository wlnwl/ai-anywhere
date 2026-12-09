package local.ai.anywhere;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.LauncherUserInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Visible launcher apps. A prepared handoff always rechecks its exact profile before opening. */
final class LocalAgentApps {
    static final int PAGE_SIZE = 20, MAX_QUERY_CHARS = 120, MAX_SHARE_CHARS = 10000, MAX_URL_CHARS = 2048;
    static final int MAX_JSON_CHARS = 15000;
    private static final String CURRENT = "current";
    private final Backend backend;
    private String snapshotQuery;
    private boolean snapshotIncludesProfiles;
    private List<String> searchPages;
    private String linkQuery, linkUrl;
    private List<String> linkPages;
    private List<Target> linkCandidates;
    private final Map<String, List<Target>> exactLinkCandidates = new LinkedHashMap<>();
    private final Map<String, Group> entrySnapshots = new LinkedHashMap<>();

    LocalAgentApps(Context context) { this(new AndroidBackend(context)); }
    LocalAgentApps(Backend backend) { this.backend = backend; }

    synchronized String search(String query, int page) throws JSONException { return search(query, page, false); }

    /** Same normalized query and scope use one immutable snapshot, including entry pagination. */
    synchronized String search(String query, int page, boolean includeProfiles) throws JSONException {
        if (query == null || query.length() > MAX_QUERY_CHARS || controls(query, false))
            throw new IllegalArgumentException("搜索词须为不超过 " + MAX_QUERY_CHARS + " 个字符的应用显示名或包名片段。");
        checkPage(page);
        String normalized = query.trim().toLowerCase(Locale.ROOT);
        if (searchPages == null || !normalized.equals(snapshotQuery) || snapshotIncludesProfiles != includeProfiles) {
            List<Profile> profiles = includeProfiles ? backend.profiles() : Collections.singletonList(backend.currentProfile());
            Map<String, Group> groups = new LinkedHashMap<>(); JSONArray profileInfo = new JSONArray();
            for (Profile profile : profiles) {
                String failure = profile.reason;
                if (profile.available) {
                    try {
                        for (Target target : available(backend.launchers(null, profile), null)) {
                            String key = key(target.packageName, profile.id);
                            Group group = groups.get(key);
                            if (group == null) { group = new Group(profile, target.packageName); groups.put(key, group); }
                            group.entries.add(target);
                        }
                    } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
                        failure = "系统未允许读取此资料的应用，或资料状态已变化。";
                    }
                }
                profileInfo.put(new JSONObject().put("profile", profile.id).put("label", profile.label)
                        .put("current", profile.current).put("available", profile.available && failure.isEmpty()).put("reason", failure));
            }
            List<Group> matches = new ArrayList<>();
            for (Group group : groups.values()) {
                boolean match = group.packageName.toLowerCase(Locale.ROOT).contains(normalized);
                for (Target target : group.entries) match |= target.label.toLowerCase(Locale.ROOT).contains(normalized);
                if (match) matches.add(group);
            }
            matches.sort(Comparator.comparing((Group group) -> group.entries.get(0).label.toLowerCase(Locale.ROOT))
                    .thenComparing(group -> group.entries.get(0).label).thenComparing(group -> group.packageName).thenComparing(group -> group.profile.id));
            List<JSONObject> rows = new ArrayList<>(); Map<String, Group> nextEntries = new LinkedHashMap<>();
            for (Group group : matches) {
                group.pages = entryPages(group);
                JSONObject first = new JSONObject(group.pages.get(0));
                rows.add(group.metadata().put("label", safeLabel(group.entries.get(0).label, group.packageName))
                        .put("can_share", group.profile.current).put("activities", first.getJSONArray("activities"))
                        .put("activities_total", group.entries.size()).put("next_activities_page", first.get("next_page")));
                nextEntries.put(key(group.packageName, group.profile.id), group);
            }
            JSONObject base = new JSONObject().put("profiles", profileInfo)
                    .put("profile_notice", "只列系统提供的可访问资料；系统未提供的资料不可见。暂停或锁定的资料不能打开。")
                    .put("scope", includeProfiles ? "当前资料及系统允许访问的其他资料中可用的桌面应用；不是所有已安装包。" : "当前资料、系统允许查询且具有可用桌面入口的应用；不是所有已安装包。")
                    .put("snapshot", "同一搜索按本次快照分页；新搜索或新一轮会重新查询。入口另可按 next_activities_page 分页。");
            List<String> nextPages = paginate(base, "apps", rows, MAX_JSON_CHARS);
            searchPages = nextPages; entrySnapshots.clear(); entrySnapshots.putAll(nextEntries);
            snapshotQuery = normalized; snapshotIncludesProfiles = includeProfiles;
        }
        return page(searchPages, page);
    }

    synchronized String activities(String packageName, String profileId, int page) throws JSONException {
        String exact = exactPackage(packageName); String id = profileId(profileId); checkPage(page);
        Group group = entrySnapshots.get(key(exact, id));
        if (group == null) {
            Profile profile = requireProfile(id); group = new Group(profile, exact);
            group.entries.addAll(available(backend.launchers(exact, profile), exact));
            if (group.entries.isEmpty()) throw noEntry();
            group.pages = entryPages(group); entrySnapshots.put(key(exact, id), group);
        }
        return page(group.pages, page);
    }

    /** Current-profile handlers for this exact URL, including visible apps without a launcher. */
    synchronized String searchLink(String query, String url, int page) throws JSONException {
        if (query == null || query.length() > MAX_QUERY_CHARS || controls(query, false))
            throw new IllegalArgumentException("应用搜索词无效。");
        String link = httpsLink(url); checkPage(page);
        String normalized = query.trim().toLowerCase(Locale.ROOT);
        if (!link.equals(linkUrl)) {
            linkCandidates = null; exactLinkCandidates.clear(); linkPages = null; linkUrl = link;
        }
        if (linkPages == null || !normalized.equals(linkQuery)) {
            Profile profile = requireProfile(CURRENT);
            Map<String, Group> groups = new LinkedHashMap<>();
            for (Target target : linkCandidates(query.trim(), link)) {
                Group group = groups.get(target.packageName);
                if (group == null) { group = new Group(profile, target.packageName); groups.put(target.packageName, group); }
                group.entries.add(target);
            }
            List<JSONObject> rows = new ArrayList<>();
            for (Group group : groups.values()) {
                boolean match = group.packageName.toLowerCase(Locale.ROOT).contains(normalized);
                for (Target target : group.entries) match |= target.label.toLowerCase(Locale.ROOT).contains(normalized);
                if (!match) continue;
                JSONObject entries = new JSONObject(entryPages(group).get(0));
                rows.add(group.metadata().put("label", safeLabel(group.entries.get(0).label, group.packageName))
                        .put("can_share", false).put("activities", entries.getJSONArray("activities"))
                        .put("activities_total", group.entries.size()).put("activities_preview_only", !entries.isNull("next_page"))
                        .put("activities_notice", "打开前会重新查询这条链接的完整入口，由用户在本应用内选择；桌面入口分页不适用于链接。"));
            }
            linkPages = paginate(new JSONObject().put("scope", "当前资料中实际声明可处理这条 HTTPS 链接的可见应用；不要求桌面入口。"), "apps", rows, MAX_JSON_CHARS);
            linkQuery = normalized; linkUrl = link;
        }
        return page(linkPages, page);
    }

    private List<Target> linkCandidates(String query, String url) {
        // A named package can resolve even when a generic web query selects only the browser.
        if (query.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+")) {
            List<Target> exact = exactLinkCandidates.get(query);
            if (exact == null) {
                exact = available(backend.links(query, url), query); exactLinkCandidates.put(query, exact);
            }
            if (!exact.isEmpty()) return exact;
        }
        // Search terms and pages only filter this URL's snapshot, not repeatedly query Android.
        if (linkCandidates == null) linkCandidates = available(backend.links(null, url), null);
        return linkCandidates;
    }

    Prepared launch(String packageName) { return launch(packageName, CURRENT, ""); }
    /** Shared by the legacy in-app picker; exact label/package, never another profile. */
    List<Target> currentEntries(String exactName) {
        requireProfile(CURRENT);
        List<Target> entries = available(backend.launchers(null), null);
        if (exactName != null) {
            if (exactName.length() > MAX_QUERY_CHARS || controls(exactName, false))
                throw new IllegalArgumentException("应用显示名或包名须不超过 " + MAX_QUERY_CHARS + " 个字符。");
            String normalized = exactName.trim().toLowerCase(Locale.ROOT);
            entries.removeIf(target -> !target.label.toLowerCase(Locale.ROOT).equals(normalized)
                    && !target.packageName.toLowerCase(Locale.ROOT).equals(normalized));
        }
        return Collections.unmodifiableList(entries);
    }
    Prepared launch(String packageName, String profileId, String component) {
        return prepareApp(Kind.LAUNCH, packageName, profileId, component);
    }
    Prepared details(String packageName, String profileId, String component) {
        return prepareApp(Kind.DETAILS, packageName, profileId, component);
    }
    private Prepared prepareApp(Kind kind, String packageName, String profileId, String component) {
        String exact = exactPackage(packageName); Profile profile = requireProfile(profileId(profileId));
        List<Target> entries = available(backend.launchers(exact, profile), exact);
        if (component == null) throw new IllegalArgumentException("入口可为空字符串，或使用 activities 返回的 component。");
        if (!component.isEmpty()) entries.removeIf(target -> !target.component().equals(component));
        if (entries.isEmpty()) throw noEntry();
        if (!profile.current && kind == Kind.LAUNCH && entries.size() > 1)
            throw new IllegalArgumentException("该资料中的应用有多个入口；请先用 list_app_entries 分页列出入口，再使用所选 component 打开。");
        return prepare(kind, exact, "", profile, entries);
    }
    Prepared share(String packageName, String text) { return share(packageName, text, CURRENT); }
    Prepared openLink(String packageName, String url) {
        String exact = exactPackage(packageName), link = httpsLink(url);
        Profile profile = requireProfile(CURRENT);
        List<Target> entries = available(backend.links(exact, link), exact);
        if (entries.isEmpty()) throw noLinkEntry();
        return prepare(Kind.LINK, exact, link, profile, entries);
    }
    Prepared share(String packageName, String text, String profileId) {
        String exact = exactPackage(packageName); String id = profileId(profileId);
        if (!CURRENT.equals(id)) throw new IllegalArgumentException("文字草稿仅支持交给当前资料的应用；不能跨资料分享，也不会改交当前资料的同名应用。");
        Profile profile = requireProfile(id);
        if (text == null || text.trim().isEmpty() || text.length() > MAX_SHARE_CHARS || controls(text, true))
            throw new IllegalArgumentException("分享草稿须为 1 至 " + MAX_SHARE_CHARS + " 个可显示字符，可含换行和制表符。");
        List<Target> entries = available(backend.shares(exact), exact);
        if (entries.isEmpty()) throw new IllegalArgumentException("当前资料的这个精确包名没有可用的 text/plain 草稿入口；没有交给其他应用或资料。");
        return prepare(Kind.SHARE, exact, text, profile, entries);
    }

    private Prepared prepare(Kind kind, String exact, String text, Profile profile, List<Target> entries) {
        Plan plan = new Plan(kind, exact, text, profile, entries);
        String target = safeLabel(entries.get(0).label, exact) + "（" + exact + "）\n所属资料：" + profile.label + "（" + profile.id + "）";
        boolean chooser = kind != Kind.DETAILS && entries.size() > 1;
        String detail = kind == Kind.LAUNCH ? "打开指定应用：" + target
                : kind == Kind.DETAILS ? "打开此应用的系统应用详情：" + target
                : kind == Kind.LINK ? "在指定应用中打开 HTTPS 链接：" + target + "\n只向当前资料的这个应用交接链接，不读取页面或代为执行页面内操作。\n\n原文链接：\n" + text
                : "将以下纯文字草稿交给指定应用：" + target + "\n不会代替你点击发送或发布。\n\n分享内容：\n" + text;
        if (chooser) detail += "\n\n该应用有多个可用入口，请在本应用内选择当前资料的具体入口；选择前不会交接。";
        String accepted = chooser ? "已展示当前资料入口选项，尚未交接。"
                : kind == Kind.LAUNCH ? "系统已接受打开指定资料中此应用的请求。"
                : kind == Kind.DETAILS ? "系统已接受打开指定资料中此应用详情的请求；没有修改应用设置。"
                : kind == Kind.LINK ? "系统已接受在当前资料指定应用中打开 HTTPS 链接的请求；未读取页面内容，也未确认页面加载或后续操作。"
                : "系统已接受将文字草稿交给当前资料指定应用的请求；未确认发送或发布，没有代为点击发送。";
        return new Prepared(backend.intent(plan), detail, accepted, this, plan);
    }
    private Prepared select(Plan plan, String component) {
        boolean offered = false;
        for (Target target : plan.targets) offered |= target.component().equals(component);
        if (!offered) throw new IllegalArgumentException("请使用本次已展示的入口；不能改用其他包或资料的入口。");
        Profile profile = requireProfile(plan.profile.id);
        List<Target> entries = targets(plan, profile);
        entries.removeIf(target -> !target.component().equals(component));
        if (entries.isEmpty()) throw plan.kind == Kind.LINK ? noLinkEntry() : noEntry();
        return prepare(plan.kind, plan.packageName, plan.text, profile, entries);
    }
    private void open(Activity activity, Plan plan) {
        if (plan.kind != Kind.DETAILS && plan.targets.size() > 1)
            throw new IllegalArgumentException("此应用有多个入口，请先在本应用内选择一个具体入口；尚未交接。");
        Profile fresh = requireProfile(plan.profile.id);
        List<Target> now = targets(plan, fresh);
        Set<String> actual = new HashSet<>(); for (Target target : now) actual.add(target.component());
        for (Target expected : plan.targets) if (!actual.contains(expected.component()))
            throw new IllegalArgumentException("该资料或应用入口在确认后已变化；请重新查询并确认。没有打开其他资料的副本。");
        backend.open(activity, plan);
    }
    private List<Target> targets(Plan plan, Profile profile) {
        return available(plan.kind == Kind.LINK ? backend.links(plan.packageName, plan.text)
                : plan.kind == Kind.SHARE ? backend.shares(plan.packageName) : backend.launchers(plan.packageName, profile), plan.packageName);
    }
    private Profile requireProfile(String id) {
        if (CURRENT.equals(id)) return requireAvailable(backend.currentProfile());
        for (Profile profile : backend.profiles()) if (id.equals(profile.id)) return requireAvailable(profile);
        throw new IllegalArgumentException("系统不再提供这个资料；它可能已移除或不可访问。没有改用当前资料。");
    }
    private static Profile requireAvailable(Profile profile) {
        if (!profile.available) throw new IllegalArgumentException(profile.reason.isEmpty() ? "此资料当前不可用，请在系统中检查资料状态。" : profile.reason);
        return profile;
    }

    static final class Prepared {
        final Intent intent; final String detail, acceptedMessage; final List<Entry> entries;
        private final LocalAgentApps owner; private final Plan plan;
        Prepared(Intent intent, String detail, String acceptedMessage, LocalAgentApps owner, Plan plan) {
            this.intent = intent; this.detail = detail; this.acceptedMessage = acceptedMessage; this.owner = owner; this.plan = plan;
            List<Entry> choices = new ArrayList<>();
            for (Target target : plan.targets) choices.add(new Entry(safeLabel(target.label, target.packageName), target.component()));
            entries = Collections.unmodifiableList(choices);
        }
        boolean requiresSelection() { return plan.kind != Kind.DETAILS && entries.size() > 1; }
        Prepared select(String component) { return owner.select(plan, component); }
        void open(Activity activity) { owner.open(activity, plan); }
    }
    static final class Entry {
        final String label, component;
        Entry(String label, String component) { this.label = label; this.component = component; }
    }
    enum Kind { LAUNCH, SHARE, DETAILS, LINK }
    static final class Plan {
        final Kind kind; final String packageName, text; final Profile profile; final List<Target> targets;
        Plan(Kind kind, String packageName, String text, Profile profile, List<Target> targets) {
            this.kind = kind; this.packageName = packageName; this.text = text; this.profile = profile;
            this.targets = Collections.unmodifiableList(new ArrayList<>(targets));
        }
    }
    static final class Profile {
        final String id, label, reason; final boolean current, available;
        Profile(String id, String label, boolean current, boolean available, String reason) {
            this.id = id; this.label = safeLabel(label, id); this.current = current; this.available = available; this.reason = reason;
        }
        static Profile current() { return new Profile(CURRENT, "当前资料", true, true, ""); }
    }
    static final class Target {
        final String label, packageName, activity; final boolean appEnabled, activityEnabled, exported, permitted;
        Target(String label, String packageName, String activity, boolean appEnabled, boolean activityEnabled, boolean exported, boolean permitted) {
            this.label = label == null || label.isEmpty() ? packageName : label; this.packageName = packageName; this.activity = activity;
            this.appEnabled = appEnabled; this.activityEnabled = activityEnabled; this.exported = exported; this.permitted = permitted;
        }
        String component() { return packageName + "/" + activity; }
    }
    interface Backend {
        List<Target> launchers(String exactPackageOrNull);
        List<Target> shares(String exactPackage);
        default List<Target> links(String exactPackageOrNull, String url) { return Collections.emptyList(); }
        Intent intent(Plan plan);
        default Profile currentProfile() { return Profile.current(); }
        default List<Profile> profiles() { return Collections.singletonList(currentProfile()); }
        default List<Target> launchers(String exact, Profile profile) { return profile.current ? launchers(exact) : Collections.emptyList(); }
        default void open(Activity activity, Plan plan) { activity.startActivity(intent(plan)); }
    }
    private static final class Group {
        final Profile profile; final String packageName; final List<Target> entries = new ArrayList<>(); List<String> pages;
        Group(Profile profile, String packageName) { this.profile = profile; this.packageName = packageName; }
        JSONObject metadata() throws JSONException {
            return new JSONObject().put("package", packageName).put("profile", profile.id).put("profile_label", profile.label).put("current_profile", profile.current);
        }
    }
    private static List<String> entryPages(Group group) throws JSONException {
        List<JSONObject> rows = new ArrayList<>();
        for (Target entry : group.entries) rows.add(new JSONObject().put("label", safeLabel(entry.label, entry.packageName)).put("component", entry.component()));
        // Leave room for one complete entry page nested in a search row plus profile metadata.
        return paginate(group.metadata(), "activities", rows, 9000);
    }
    private static List<String> paginate(JSONObject base, String array, List<JSONObject> rows, int maxChars) throws JSONException {
        List<String> result = new ArrayList<>(); int offset = 0;
        do {
            JSONArray batch = new JSONArray(); int count = 0;
            while (offset + count < rows.size() && count < PAGE_SIZE) {
                JSONArray candidate = new JSONArray(batch.toString()).put(rows.get(offset + count));
                if (pageJson(base, array, candidate, result.size() + 1, rows.size(), true).length() > maxChars) break;
                batch = candidate; count++;
            }
            if (count == 0 && offset < rows.size()) throw new IllegalArgumentException("单条应用信息超过安全输出长度，请缩小查询范围。");
            offset += count;
            String value = pageJson(base, array, batch, result.size() + 1, rows.size(), offset < rows.size());
            if (value.length() > maxChars) throw new IllegalArgumentException("资料信息超过安全输出长度，请仅查询当前资料。");
            result.add(value);
        } while (offset < rows.size());
        return Collections.unmodifiableList(result);
    }
    private static String pageJson(JSONObject base, String array, JSONArray rows, int page, int total, boolean more) throws JSONException {
        return new JSONObject(base.toString()).put(array, rows).put("page", page).put("total", total)
                .put("next_page", more ? Integer.valueOf(page + 1) : JSONObject.NULL).toString();
    }
    private static String page(List<String> pages, int page) {
        checkPage(page); if (page > pages.size()) throw new IllegalArgumentException("页码超出当前快照，请使用返回的 next_page 或重新搜索。");
        return pages.get(page - 1);
    }
    private static void checkPage(int page) { if (page < 1) throw new IllegalArgumentException("页码从 1 开始，请使用返回的 next_page。"); }
    private static String key(String pkg, String profile) { return profile + ":" + pkg; }
    private static IllegalArgumentException noEntry() { return new IllegalArgumentException("未找到这个精确包名和资料中可用的桌面入口，请重新查询；没有打开其他资料的副本。"); }
    private static IllegalArgumentException noLinkEntry() { return new IllegalArgumentException("当前资料的这个精确包名没有可用的 HTTPS 链接入口；没有交给其他应用、浏览器或资料。"); }
    static String httpsLink(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_URL_CHARS || controls(value, false)
                || value.matches("(?s).*[\\p{Cf}\\p{Zl}\\p{Zp}].*"))
            throw new IllegalArgumentException("请提供不超过 " + MAX_URL_CHARS + " 字符的完整 HTTPS 链接。");
        try {
            java.net.URI uri = new java.net.URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty()
                    || uri.getRawUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535)
                throw new IllegalArgumentException("链接须为 HTTPS，具有有效主机且不含内嵌账号；不能指定 Intent、组件或其他协议。");
            return value;
        } catch (java.net.URISyntaxException invalid) { throw new IllegalArgumentException("HTTPS 链接格式无效，请核对原文。"); }
    }
    private static String profileId(String value) {
        if (CURRENT.equals(value) || value != null && value.matches("serial:(0|[1-9][0-9]{0,18})")) return value;
        throw new IllegalArgumentException("请使用查询返回的 profile；当前资料为 current，其他资料须使用系统提供的 serial 标识。");
    }
    private static List<Target> available(List<Target> source, String exactPackage) {
        List<Target> selected = new ArrayList<>(); Set<String> components = new HashSet<>();
        for (Target target : source) {
            if (target == null || target.packageName == null || target.activity == null || target.activity.isEmpty()
                    || "android.app.AppDetailsActivity".equals(target.activity)
                    || !target.appEnabled || !target.activityEnabled || !target.exported || !target.permitted
                    || exactPackage != null && !exactPackage.equals(target.packageName)) continue;
            selected.add(target);
        }
        selected.sort(Comparator.comparing((Target target) -> target.label.toLowerCase(Locale.ROOT))
                .thenComparing(target -> target.label).thenComparing(target -> target.packageName).thenComparing(target -> target.activity));
        selected.removeIf(target -> !components.add(target.component())); return selected;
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
    static String profileLabel(String id, boolean current, boolean knownManaged, String systemBadgedLabel) {
        if (current) return knownManaged ? "当前资料（工作资料）" : "当前资料";
        String label = knownManaged ? "工作资料" : safeLabel(systemBadgedLabel, "关联资料");
        return label + " · " + id.substring(7);
    }
    private static boolean controls(String value, boolean text) {
        for (int i = 0; i < value.length(); i++) { char c = value.charAt(i);
            if (Character.isISOControl(c) && !(text && (c == '\n' || c == '\r' || c == '\t'))) return true; }
        return false;
    }

    /** Shared with read-only app status: never constructs a guessed UserHandle. */
    static UserHandle requireAvailableProfile(Context context, String profile) { return new AndroidBackend(context).userFor(profileId(profile)); }

    /** Internal file handoff shares the same current-profile enabled/exported/permission filters. */
    static List<Target> currentFileTargets(Context context, Intent request) {
        return available(new AndroidBackend(context).resolve(request, PackageManager.MATCH_DEFAULT_ONLY), request.getPackage());
    }

    private static final class AndroidBackend implements Backend {
        private final Context context; private final PackageManager packages; private final LauncherApps launcher; private final UserManager users;
        AndroidBackend(Context context) {
            this.context = context; packages = context.getPackageManager();
            launcher = context.getSystemService(LauncherApps.class); users = context.getSystemService(UserManager.class);
        }
        public Profile currentProfile() { return profile(Process.myUserHandle(), CURRENT, true); }
        public List<Profile> profiles() {
            List<Profile> result = new ArrayList<>(); result.add(currentProfile());
            if (launcher == null || users == null) return result;
            for (UserHandle user : launcher.getProfiles()) {
                if (Process.myUserHandle().equals(user)) continue;
                long serial = users.getSerialNumberForUser(user); if (serial < 0) continue;
                result.add(profile(user, "serial:" + serial, false));
            }
            result.sort(Comparator.comparing((Profile profile) -> !profile.current).thenComparing(profile -> profile.id));
            return result;
        }
        private Profile profile(UserHandle user, String id, boolean current) {
            String reason = "";
            try {
                if (users == null) reason = "系统未提供资料状态，暂不能确认可用性。";
                else if (users.isQuietModeEnabled(user)) reason = "此资料已暂停，请先在系统中启用资料，再重新查询。";
                else if (!users.isUserUnlocked(user)) reason = "此资料尚未解锁，请先在系统中解锁，再重新查询。";
            } catch (SecurityException unavailable) { reason = "系统未允许访问此资料状态。"; }
            boolean managed = false; String badged = "关联资料";
            try {
                if (current && users != null) managed = users.isManagedProfile();
                else if (Build.VERSION.SDK_INT >= 35 && launcher != null) {
                    LauncherUserInfo info = launcher.getLauncherUserInfo(user);
                    managed = info != null && UserManager.USER_TYPE_PROFILE_MANAGED.equals(info.getUserType());
                }
                if (!current && !managed) {
                    CharSequence label = packages.getUserBadgedLabel("关联资料", user);
                    if (label != null) badged = label.toString();
                }
            } catch (SecurityException | IllegalArgumentException inaccessible) {
                // A label is only presentation. Do not infer a type by parsing localized text.
            }
            return new Profile(id, profileLabel(id, current, managed, badged), current, reason.isEmpty(), reason);
        }
        private UserHandle userFor(String id) {
            if (CURRENT.equals(id)) { requireAvailable(currentProfile()); return Process.myUserHandle(); }
            if (launcher != null && users != null) for (UserHandle user : launcher.getProfiles()) {
                if (Process.myUserHandle().equals(user)) continue;
                long serial = users.getSerialNumberForUser(user);
                if (serial >= 0 && id.equals("serial:" + serial)) { requireAvailable(profile(user, id, false)); return user; }
            }
            throw new IllegalArgumentException("系统不再提供这个资料；没有改用当前资料的应用。");
        }
        public List<Target> launchers(String exact) {
            Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            if (exact != null) intent.setPackage(exact); return resolve(intent, 0);
        }
        public List<Target> launchers(String exact, Profile profile) {
            if (profile.current) return launchers(exact);
            UserHandle user = userFor(profile.id); List<Target> result = new ArrayList<>();
            List<LauncherActivityInfo> activities = launcher.getActivityList(exact, user);
            if (activities == null) return result;
            for (LauncherActivityInfo info : activities) {
                ComponentName component = info.getComponentName(); ApplicationInfo app = info.getApplicationInfo();
                if (!user.equals(info.getUser()) || component == null || app == null) continue;
                boolean exported = true, permission = true;
                // Before API 31 no public cross-profile ActivityInfo accessor exists. LauncherApps
                // still checks export/permission at startMainActivity; never query the current copy.
                if (Build.VERSION.SDK_INT >= 31) {
                    ActivityInfo activity = info.getActivityInfo(); exported = activity.exported;
                    permission = activity.permission == null || activity.permission.isEmpty()
                            || context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED;
                }
                boolean installed = (app.flags & ApplicationInfo.FLAG_INSTALLED) != 0;
                boolean enabled = installed && (app.flags & ApplicationInfo.FLAG_SUSPENDED) == 0 && launcher.isPackageEnabled(component.getPackageName(), user);
                result.add(new Target(String.valueOf(info.getLabel()), component.getPackageName(), component.getClassName(), enabled,
                        launcher.isActivityEnabled(component, user), exported, permission));
            }
            return result;
        }
        public List<Target> shares(String exact) { return resolve(new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(exact), PackageManager.MATCH_DEFAULT_ONLY); }
        public List<Target> links(String exact, String url) {
            Intent request = linkIntent(url);
            if (exact != null) return resolve(request.setPackage(exact), PackageManager.MATCH_DEFAULT_ONLY);
            // Android 12 applies domain-approval routing to generic DEFAULT_ONLY web queries.
            // Discover visible candidates first; then verify DEFAULT handlers within each package.
            List<Target> result = new ArrayList<>(); Set<String> seen = new HashSet<>();
            for (Target candidate : available(resolve(request, PackageManager.MATCH_ALL), null)) {
                if (seen.add(candidate.packageName)) result.addAll(available(resolve(
                        linkIntent(url).setPackage(candidate.packageName), PackageManager.MATCH_DEFAULT_ONLY), candidate.packageName));
            }
            return result;
        }
        private static Intent linkIntent(String url) {
            return new Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE);
        }
        private List<Target> resolve(Intent intent, int flags) {
            List<Target> result = new ArrayList<>();
            for (ResolveInfo resolved : packages.queryIntentActivities(intent, flags)) {
                ActivityInfo activity = resolved.activityInfo;
                if (activity == null || activity.applicationInfo == null || activity.packageName == null || activity.name == null) continue;
                ApplicationInfo app = activity.applicationInfo;
                try {
                    boolean appEnabled = enabled(app.enabled, packages.getApplicationEnabledSetting(activity.packageName)) && (app.flags & ApplicationInfo.FLAG_SUSPENDED) == 0;
                    boolean activityEnabled = enabled(activity.enabled, packages.getComponentEnabledSetting(new ComponentName(activity.packageName, activity.name)));
                    boolean permission = activity.permission == null || activity.permission.isEmpty() || context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED;
                    CharSequence label = resolved.loadLabel(packages);
                    result.add(new Target(label == null ? activity.packageName : label.toString(), activity.packageName, activity.name, appEnabled, activityEnabled, activity.exported, permission));
                } catch (IllegalArgumentException removedDuringQuery) { /* Removed during resolution: no longer a target. */ }
            }
            return result;
        }
        private static boolean enabled(boolean manifest, int setting) {
            return setting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || setting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && manifest;
        }
        public Intent intent(Plan plan) {
            if (!plan.profile.current) return null;
            if (plan.kind == Kind.DETAILS) return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", plan.packageName, null));
            if (plan.targets.size() != 1) return null; // The owner selects inside the app, with its own cancellation lifecycle.
            Intent request = plan.kind == Kind.LAUNCH ? new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    : plan.kind == Kind.LINK ? linkIntent(plan.text)
                    : new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, plan.text);
            request.setPackage(plan.packageName);
            return request.setComponent(new ComponentName(plan.packageName, plan.targets.get(0).activity));
        }
        public void open(Activity activity, Plan plan) {
            UserHandle user = userFor(plan.profile.id);
            if (plan.profile.current) { activity.startActivity(intent(plan)); return; }
            ComponentName component = new ComponentName(plan.packageName, plan.targets.get(0).activity);
            if (plan.kind == Kind.LAUNCH) launcher.startMainActivity(component, user, null, null);
            else if (plan.kind == Kind.DETAILS) launcher.startAppDetailsActivity(component, user, null, null);
            else throw new IllegalArgumentException("不能跨资料分享文字。");
        }
    }
}
