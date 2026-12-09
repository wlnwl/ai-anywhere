package local.ai.anywhere;

import android.content.Intent;
import android.app.Activity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** JVM tests the discovery/selection plans. Real Android intents are verified by separate device QA. */
public final class LocalAgentAppsTest {
    private static int checks;
    interface Action { void run() throws Exception; }
    public static void main(String[] ignored) throws Exception {
        discover(); paging(); launch(); share(); limits(); profiles(); profileHandoffs(); entryPaging(); profileLabels(); explicitChoices(); links(); permissionStatus();
        System.out.println("LocalAgentAppsTest: " + checks + " checks passed (profile-bound plans, no fallback, stable bounded pagination, current-profile launch/share regression; no device claim)");
    }
    private static void permissionStatus() throws Exception {
        check("AI Anywhere".equals(LocalAgentAppStatus.packageArgument("AI Anywhere申请了哪些权限？"))
                && "微信".equals(LocalAgentAppStatus.packageArgument("请查看微信的应用权限。")),
                "device permission questions accept an exact app name");
        check("local.ai.anywhere".equals(LocalAgentAppStatus.packageArgument("/应用权限 local.ai.anywhere"))
                && LocalAgentAppStatus.packageArgument("帮我设计一个应用权限页面") == null,
                "permission shortcut and unrelated requests stay separate");
        int[] flags = {android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED | 0x1000, 0x1000};
        JSONObject allowed = LocalAgentAppStatus.permissionRow("android.permission.CAMERA", "相机", flags, 0);
        JSONObject denied = LocalAgentAppStatus.permissionRow("android.permission.RECORD_AUDIO", "麦克风", flags, 1);
        JSONObject unknown = LocalAgentAppStatus.permissionRow("android.permission.READ_CALENDAR", "日历", flags, 2);
        check(allowed.getBoolean("granted") && !denied.getBoolean("granted"), "only the Android granted bit decides permission status");
        check(unknown.isNull("granted") && LocalAgentAppStatus.permissionRow("p", "P", null, 0).isNull("granted"),
                "missing or short flags remain unknown");
        JSONObject result = new JSONObject().put("ok", true).put("profile", "current").put("package", "example.qa")
                .put("version_name", "1").put("version_code", 2).put("enabled", true).put("suspended", false).put("target_sdk", 33);
        check(!LocalAgentAppStatus.format(result).contains("运行时权限"), "older receipts still format");
        result.put("runtime_permissions", new JSONArray().put(allowed).put(denied).put(unknown));
        String display = LocalAgentAppStatus.format(result);
        check(display.contains("相机 · 已授予") && display.contains("麦克风 · 未授予") && display.contains("日历 · 未提供"),
                "human-readable tuples retain granted, denied and unknown");
        result.put("runtime_permissions", new JSONArray());
        check(LocalAgentAppStatus.format(result).contains("系统未列出"), "no declared runtime permissions");
        result.put("profile", "other").put("runtime_permissions", JSONObject.NULL);
        check(LocalAgentAppStatus.format(result).contains("未提供权限明细"), "unavailable profile metadata is distinct from empty");
    }
    private static void discover() throws Exception {
        Fake backend = new Fake();
        backend.launchers.add(target("Calendar", "example.calendar", "Main"));
        backend.launchers.add(target("Clock", "example.clock", "Main"));
        backend.launchers.add(target("Clock alarms", "example.clock", "Alarms"));
        backend.launchers.add(target("Clock", "example.clock", "Main"));
        backend.launchers.add(target("日历", "example.chinese", "Main"));
        backend.launchers.add(target("Bad app", "example.app_disabled", "Main", false, true, true, true));
        backend.launchers.add(target("Bad activity", "example.activity_disabled", "Main", true, false, true, true));
        backend.launchers.add(target("Private", "example.private", "Main", true, true, false, true));
        backend.launchers.add(target("Protected", "example.protected", "Main", true, true, true, false));
        LocalAgentApps apps = new LocalAgentApps(backend);
        JSONObject all = new JSONObject(apps.search("", 1));
        check(all.getInt("total") == 3 && all.getJSONArray("apps").length() == 3, "one result per usable package");
        check(all.getJSONArray("apps").getJSONObject(0).getString("label").equals("Calendar"), "deterministic label order");
        check(backend.plans.isEmpty(), "discovery never constructs or launches activity");
        check(new JSONObject(apps.search("cLoCk", 1)).getInt("total") == 1, "label query ignores case");
        JSONObject alias = new JSONObject(apps.search("alarms", 1));
        check(alias.getJSONArray("apps").getJSONObject(0).getString("package").equals("example.clock"), "additional launcher display names remain discoverable");
        check(new JSONObject(apps.search("EXAMPLE.CHI", 1)).getInt("total") == 1, "package substring ignores case");
        check(new JSONObject(apps.search("日历", 1)).getInt("total") == 1, "Unicode display name searched");
        JSONObject none = new JSONObject(apps.search("missing", 1));
        check(none.getInt("total") == 0 && none.isNull("next_page") && none.getInt("page") == 1, "empty results explicitly terminal");
        reject(() -> apps.search("missing", 2), "out of range empty page rejected");
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            backend.launchers.add(target("IMAGE", "example.images", "Main"));
            check(new JSONObject(apps.search("image", 1)).getInt("total") == 1, "search normalization independent of device Turkish locale");
        } finally { Locale.setDefault(previous); }
        Collections.reverse(backend.launchers);
        String reverse = new LocalAgentApps(backend).search("clock", 1);
        check(reverse.equals(new LocalAgentApps(backend).search("clock", 1)), "new enumeration has reproducible ordering");
        backend.launchers.add(target("A duplicate filter", "example.clock", "Main"));
        String before = new LocalAgentApps(backend).search("", 1); Collections.reverse(backend.launchers);
        check(before.equals(new LocalAgentApps(backend).search("", 1)), "duplicate-filter winner independent of PackageManager order");
    }
    private static void paging() throws Exception {
        Fake backend = new Fake();
        for (int i = 0; i < 45; i++) backend.launchers.add(target(String.format(Locale.ROOT, "App %02d", i), "example.app" + i, "Main"));
        LocalAgentApps apps = new LocalAgentApps(backend);
        JSONObject first = new JSONObject(apps.search("app", 1));
        check(first.getInt("total") == 45 && first.getJSONArray("apps").length() == 20 && first.getInt("next_page") == 2, "page starts at one with bounded size");
        backend.launchers.add(target("App changed", "example.new", "Main")); backend.launchers.remove(0);
        JSONObject second = new JSONObject(apps.search(" APP ", 2));
        check(second.getJSONArray("apps").getJSONObject(0).getString("label").equals("App 20") && backend.enumerations == 1, "same normalized query uses stable snapshot without another enumeration");
        JSONObject third = new JSONObject(apps.search("app", 3));
        check(third.getJSONArray("apps").length() == 5 && third.isNull("next_page"), "last page exact remainder");
        check(new JSONObject(apps.search("app", 1)).getJSONArray("apps").getJSONObject(0).getString("label").equals("App 00"), "going back retains query snapshot despite removal");
        check(backend.enumerations == 1, "page navigation never repeats PackageManager query");
        apps.search("changed", 1); check(backend.enumerations == 2, "new query refreshes snapshot");
        apps.search("app", 1); check(backend.enumerations == 3, "returning after another query starts a new snapshot");
        new LocalAgentApps(backend).search("app", 1); check(backend.enumerations == 4, "new turn instance refreshes even same query");
        reject(() -> apps.search("app", 0), "zero page rejected");
        reject(() -> apps.search("app", -1), "negative page rejected");
        reject(() -> apps.search("app", Integer.MAX_VALUE), "page arithmetic cannot overflow into a valid index");
    }
    private static void launch() throws Exception {
        Fake backend = new Fake(); backend.launchers.add(target("Clock", "example.clock", "Main"));
        LocalAgentApps apps = new LocalAgentApps(backend); apps.search("clock", 1);
        LocalAgentApps.Prepared one = apps.launch("example.clock"); LocalAgentApps.Plan plan = backend.latest();
        check(plan.kind == LocalAgentApps.Kind.LAUNCH && plan.packageName.equals("example.clock") && plan.text.isEmpty(), "launch plan exact package with no payload");
        check(plan.targets.size() == 1 && one.acceptedMessage.contains("已接受") && !one.acceptedMessage.contains("选择器"), "single target reports only accepted launch");
        check(one.detail.contains("Clock") && one.detail.contains("example.clock"), "confirmation identifies exact package");
        check(backend.exactLaunches.equals(Arrays.asList("example.clock")), "launch resolves fresh exact-package entries");
        backend.launchers.add(target("Clock alarms", "example.clock", "Alarms"));
        backend.launchers.add(target("Foreign", "example.other", "Main"));
        backend.launchers.add(target("Private", "example.clock", "Private", true, true, false, true));
        LocalAgentApps.Prepared multiple = apps.launch("example.clock");
        check(backend.latest().targets.size() == 2 && backend.latest().targets.stream().allMatch(t -> t.packageName.equals("example.clock")), "choices only contain vetted components from exact package");
        check(multiple.requiresSelection() && multiple.detail.contains("本应用内") && multiple.acceptedMessage.contains("尚未交接"), "choice receipt never claims target opened");
        backend.launchers.clear(); reject(() -> apps.launch("example.clock"), "uninstalled app not trusted from prior search snapshot");
        check(backend.plans.size() == 2, "failed refresh creates no launch plan");
        for (String invalid : new String[]{"", "example.*", "clock Main", "example.clock/Main", "https://example.clock", ".clock", "example..clock", "example.clock "})
            reject(() -> apps.launch(invalid), "exact package rejects fragment syntax " + invalid);
    }
    private static void share() throws Exception {
        Fake backend = new Fake(); backend.shares.add(target("Share draft", "example.target", "Receive"));
        LocalAgentApps apps = new LocalAgentApps(backend); String text = "Original draft\n第二行\twith quotes \" and emoji 😊";
        LocalAgentApps.Prepared one = apps.share("example.target", text); LocalAgentApps.Plan plan = backend.latest();
        check(plan.kind == LocalAgentApps.Kind.SHARE && plan.text.equals(text) && plan.packageName.equals("example.target"), "exact plain-text draft preserved");
        check(one.detail.endsWith(text) && one.detail.contains("不会代替"), "full original text presented in confirmation");
        check(one.acceptedMessage.contains("草稿") && one.acceptedMessage.contains("未确认发送"), "acceptance is not a delivery claim");
        check(backend.enumerations == 0 && backend.exactShares.equals(Arrays.asList("example.target")), "share-only visible app can receive without launcher; no general discovery");
        backend.shares.add(target("Receive notes", "example.target", "Notes"));
        backend.shares.add(target("Foreign share", "example.foreign", "Receive"));
        backend.shares.add(target("Permission protected", "example.target", "Protected", true, true, true, false));
        LocalAgentApps.Prepared multiple = apps.share("example.target", text);
        check(backend.latest().targets.size() == 2 && multiple.requiresSelection() && multiple.acceptedMessage.contains("尚未交接"), "multiple share entries keep only permitted exact-package handlers");
        try { backend.latest().targets.add(target("Injected", "example.other", "Main")); throw new AssertionError("mutable plan"); }
        catch (UnsupportedOperationException expected) { checks++; }
        backend.shares.clear(); reject(() -> apps.share("example.target", text), "no handlers never falls back to another application");
        for (String invalid : new String[]{null, "", " \n\t ", "a\0b", "a\u001bb", repeat('x', LocalAgentApps.MAX_SHARE_CHARS + 1)})
            reject(() -> apps.share("example.target", invalid), "invalid text rejected before system intent");
        backend.shares.add(target("Share", "example.target", "Receive")); apps.share("example.target", repeat('x', LocalAgentApps.MAX_SHARE_CHARS));
        check(backend.latest().text.length() == 10000, "Mika maximum share text accepted intact");
    }
    private static void limits() throws Exception {
        Fake backend = new Fake(); LocalAgentApps apps = new LocalAgentApps(backend);
        for (String query : new String[]{null, repeat('x', LocalAgentApps.MAX_QUERY_CHARS + 1), "name\nother", "name\0other"}) reject(() -> apps.search(query, 1), "query boundary rejected");
        check(new JSONObject(apps.search(repeat('x', 120), 1)).getInt("total") == 0, "Mika maximum search length accepted");
        for (int i = 0; i < 33; i++) backend.launchers.add(target("entry" + i, "example.many", "A" + i));
        LocalAgentApps.Prepared many = apps.launch("example.many");
        check(backend.latest().targets.size() == 33 && many.entries.size() == 33 && many.requiresSelection(), "all targets available to the app-owned selector without an artificial entry cap");
        backend.launchers.clear();
        for (int i = 0; i < 20; i++) backend.launchers.add(target(repeat('"', 1000), "example.p" + i, "Main"));
        String json = new LocalAgentApps(backend).search("", 1);
        check(json.length() <= 15000 && new JSONObject(json).getJSONArray("apps").length() > 0 && new JSONObject(json).getInt("total") == 20, "bounded escaped labels preserve complete JSON with dynamic pagination");
        backend.launchers.clear(); backend.launchers.add(target("Title\nFake consent\u202E", "example.safe", "Main"));
        LocalAgentApps clean = new LocalAgentApps(backend); String detail = clean.launch("example.safe").detail;
        check(!detail.contains("\nFake consent") && !detail.contains("\u202E"), "provider label cannot inject confirmation control characters");
    }
    private static void profiles() throws Exception {
        ProfileFake backend = profileFake(); LocalAgentApps apps = new LocalAgentApps(backend);
        JSONObject current = new JSONObject(apps.search("", 1));
        check(current.getInt("total") == 1 && backend.otherReads == 0, "default scope never enumerates another profile");
        JSONObject own = current.getJSONArray("apps").getJSONObject(0);
        check(own.getString("profile").equals("current") && own.getBoolean("current_profile") && own.getBoolean("can_share"), "current profile includes explicit identity and sharing capability");
        check(own.getString("profile_label").equals("当前资料") && !current.toString().contains("个人"), "caller profile is not assumed to be personal");
        JSONObject both = new JSONObject(apps.search("", 1, true));
        check(both.getInt("total") == 2 && backend.otherReads == 1, "same package in two profiles remains two copies");
        JSONObject work = row(both.getJSONArray("apps"), "serial:7");
        check(!work.getBoolean("current_profile") && !work.getBoolean("can_share"), "other profile cannot share");
        check(work.getJSONArray("activities").length() == 2 && work.getInt("activities_total") == 2 && work.isNull("next_activities_page"), "all available aliases exposed as explicit choices");
        String component = work.getJSONArray("activities").getJSONObject(0).getString("component");
        check(component.startsWith("example.same/"), "component is a package-bound opaque returned value");
        check(both.getJSONArray("profiles").length() == 3 && !both.getJSONArray("profiles").getJSONObject(2).getBoolean("available"), "paused visible profile reported without app enumeration");
        check(both.getString("profile_notice").contains("系统未提供"), "invisible profiles are explicitly outside discovery");
        backend.other.get("serial:7").clear();
        check(apps.search("", 1, true).equals(both.toString()) && backend.otherReads == 1, "profile and entry snapshot stable across install changes");
        check(new JSONObject(apps.search("same", 1, true)).getInt("total") == 1 && backend.otherReads == 2, "new query refreshes other profile");
        backend.other.get("serial:7").add(target("Synthetic", "example.synthetic", "android.app.AppDetailsActivity"));
        check(new JSONObject(new LocalAgentApps(backend).search("", 1, true)).getInt("total") == 1, "synthetic app-details entry is not advertised as a runnable app");
        backend.other.get("serial:7").add(target("Hidden", "example.private", "Main", true, true, false, true));
        backend.other.get("serial:7").add(target("Suspended", "example.suspended", "Main", false, true, true, true));
        check(new JSONObject(new LocalAgentApps(backend).search("", 1, true)).getInt("total") == 1, "other profile applies enabled/export filtering");
        backend.failOtherRead = true;
        JSONObject denied = new JSONObject(new LocalAgentApps(backend).search("", 1, true));
        check(denied.getInt("total") == 1 && !denied.getJSONArray("profiles").getJSONObject(1).getBoolean("available"), "a denied profile does not hide current apps and reports failure");
    }
    private static void profileHandoffs() throws Exception {
        ProfileFake backend = profileFake(); LocalAgentApps apps = new LocalAgentApps(backend);
        reject(() -> apps.launch("example.same", "serial:7", ""), "other profile ambiguous entry never picks first");
        check(backend.plans.isEmpty() && backend.opens.isEmpty(), "ambiguous target never creates or runs action");
        LocalAgentApps.Prepared prepared = apps.launch("example.same", "serial:7", "example.same/WorkMain");
        check(backend.latest().profile.id.equals("serial:7") && backend.latest().targets.get(0).activity.equals("WorkMain"), "explicit other entry bound to selected profile");
        check(prepared.detail.contains("serial:7") && prepared.detail.contains("工作资料") && !prepared.acceptedMessage.contains("选择器"), "confirmation identifies profile and exact choice");
        check(backend.opens.isEmpty(), "preparation alone never starts app"); prepared.open(null);
        check(backend.opens.size() == 1 && backend.opens.get(0).profile.id.equals("serial:7"), "confirmed handoff stays on correct profile");
        reject(() -> apps.launch("example.same", "serial:7", "example.same/CurrentMain"), "current copy component cannot satisfy other profile choice");
        reject(() -> apps.launch("example.same", "serial:7", "foreign.package/WorkMain"), "foreign component cannot satisfy exact package");
        reject(() -> apps.launch("example.same", "serial:7", null), "null component rejected instead of implicit first");
        for (String id : new String[]{null, "", "7", "serial:-1", "serial:07", "serial:1/other", "current "})
            reject(() -> apps.launch("example.same", id, ""), "invalid or guessed profile syntax rejected");
        reject(() -> apps.launch("example.same", "serial:100", ""), "non-visible valid serial refused");
        reject(() -> apps.launch("example.same", "serial:8", ""), "paused profile refused");
        int sharesBefore = backend.exactShares.size();
        reject(() -> apps.share("example.same", "private draft", "serial:7"), "cross-profile share explicitly refused");
        check(backend.exactShares.size() == sharesBefore, "cross-profile share never even resolves current handlers");
        LocalAgentApps.Prepared detail = apps.details("example.same", "serial:7", "");
        check(backend.latest().kind == LocalAgentApps.Kind.DETAILS && !detail.detail.contains("多个") && detail.acceptedMessage.contains("没有修改"), "package details needs no arbitrary activity choice");
        detail.open(null); check(backend.opens.get(1).kind == LocalAgentApps.Kind.DETAILS && backend.opens.get(1).profile.id.equals("serial:7"), "details stays in selected profile");
        LocalAgentApps.Prepared local = apps.launch("example.same");
        check(local.detail.contains("当前资料"), "legacy launch explicitly names current profile");
        backend.shares.add(target("Share", "example.same", "Receive"));
        check(apps.share("example.same", "draft").detail.contains("当前资料"), "legacy share explicitly names current profile");
        check(apps.details("example.same", "current", "").detail.contains("系统应用详情"), "current profile supports system app details");
        backend.profileList.set(1, new LocalAgentApps.Profile("serial:7", "工作资料", false, false, "此资料已暂停"));
        int before = backend.opens.size(); reject(() -> prepared.open(null), "pause after confirmation blocks exact handoff");
        check(backend.opens.size() == before, "pause produces no fallback to current copy");
        backend.profileList.set(1, workProfile()); backend.other.get("serial:7").clear();
        reject(() -> prepared.open(null), "uninstalled other app after confirmation cannot open current copy");
        check(backend.opens.size() == before, "uninstall produces no action");
        backend.profileList.remove(1); reject(() -> detail.open(null), "removed profile after confirmation refuses details");
        check(backend.opens.size() == before, "removed profile never falls back");
        backend.profileList.add(workProfile()); backend.other.get("serial:7").add(target("Single", "example.same", "WorkOnly"));
        LocalAgentApps.Prepared only = apps.launch("example.same", "serial:7", ""); only.open(null);
        check(backend.opens.get(before).targets.get(0).activity.equals("WorkOnly"), "unique other-profile entry opens without component");
        backend.launchers.clear(); reject(() -> local.open(null), "current profile also rechecked after preview");
    }
    private static void entryPaging() throws Exception {
        ProfileFake backend = profileFake(); backend.other.get("serial:7").clear();
        for (int i = 0; i < 137; i++) backend.other.get("serial:7").add(target(repeat('"', 180), "example.same", "example.same." + repeat('X', 450) + i));
        LocalAgentApps apps = new LocalAgentApps(backend);
        JSONObject first = new JSONObject(apps.search("", 1, true));
        check(first.toString().length() <= 15000, "search includes bounded whole entry page and profile metadata");
        JSONObject work = row(first.getJSONArray("apps"), "serial:7");
        check(work.getInt("activities_total") == 137 && work.getInt("next_activities_page") == 2, "large activity list has explicit continuation rather than truncation");
        java.util.Set<String> seen = new java.util.HashSet<>(); int page = 1, reads = backend.otherReads;
        while (true) {
            String raw = apps.activities("example.same", "serial:7", page); JSONObject response = new JSONObject(raw);
            check(raw.length() <= 15000 && response.getInt("total") == 137 && response.getInt("page") == page, "entry page whole JSON is bounded with true total");
            check(response.getString("package").equals("example.same") && response.getString("profile").equals("serial:7") && !response.getBoolean("current_profile"), "entry page carries exact profile/package metadata");
            JSONArray entries = response.getJSONArray("activities");
            for (int i = 0; i < entries.length(); i++) check(seen.add(entries.getJSONObject(i).getString("component")), "activity appears exactly once across stable pages");
            if (response.isNull("next_page")) break; page = response.getInt("next_page");
        }
        check(seen.size() == 137 && backend.otherReads == reads, "every activity accessible without repeated enumeration");
        backend.other.get("serial:7").clear();
        check(new JSONObject(apps.activities("example.same", "serial:7", 1)).getInt("total") == 137, "entry navigation retains snapshot after removal");
        reject(() -> apps.activities("example.same", "serial:7", 0), "entry zero page rejected");
        reject(() -> apps.activities("example.same", "serial:7", Integer.MAX_VALUE), "entry huge page rejected");
        reject(() -> new LocalAgentApps(backend).activities("example.same", "serial:7", 1), "new entry query sees removal");
        ProfileFake largerBackend = profileFake();
        for (int i = 0; i < 50; i++) largerBackend.other.get("serial:7").add(target(repeat('"', 500), "example.other" + i, "Main"));
        LocalAgentApps largerApps = new LocalAgentApps(largerBackend); page = 1; int found = 0;
        while (true) {
            String raw = largerApps.search("", page, true); JSONObject response = new JSONObject(raw);
            check(raw.length() <= 15000, "every large search page stays below runner limit"); found += response.getJSONArray("apps").length();
            if (response.isNull("next_page")) break; page = response.getInt("next_page");
        }
        check(found == 52 && largerBackend.otherReads == 1, "dynamic paging preserves all profile/package rows without rescan");
    }
    private static JSONObject row(JSONArray rows, String profile) throws Exception {
        for (int i = 0; i < rows.length(); i++) if (rows.getJSONObject(i).getString("profile").equals(profile)) return rows.getJSONObject(i);
        throw new AssertionError("missing profile row " + profile);
    }
    private static void profileLabels() {
        check(LocalAgentApps.profileLabel("current", true, false, "wrong").equals("当前资料"), "current caller does not assume personal profile");
        check(LocalAgentApps.profileLabel("current", true, true, "").equals("当前资料（工作资料）"), "known managed caller remains clearly current");
        check(LocalAgentApps.profileLabel("serial:7", false, true, "unrelated").equals("工作资料 · 7"), "public managed type yields explicit work label");
        check(LocalAgentApps.profileLabel("serial:7", false, false, "关联资料 (Work)").equals("关联资料 (Work) · 7"), "older system badged label displayed without parsing localized type");
        check(LocalAgentApps.profileLabel("serial:7", false, false, null).equals("关联资料 · 7"), "unknown type fallback does not invent work identity");
        check(!LocalAgentApps.profileLabel("serial:7", false, false, "label\nnew\u202E").contains("\u202E"), "system profile labels have no bidi controls");
    }
    private static void explicitChoices() throws Exception {
        ProfileFake backend = profileFake(); backend.launchers.add(target("Other current entry", "example.same", "OtherCurrent"));
        LocalAgentApps apps = new LocalAgentApps(backend); LocalAgentApps.Prepared choices = apps.launch("example.same");
        check(choices.requiresSelection() && choices.entries.size() == 2, "current multi-entry launch requires an in-app explicit selection");
        check(choices.entries.get(0).component.startsWith("example.same/"), "selection includes stable component identity");
        reject(() -> choices.open(null), "unselected current multi-entry launch cannot use a system chooser");
        check(backend.opens.isEmpty(), "display or cancellation before selection performs no handoff");
        reject(() -> choices.select("example.same/WorkMain"), "other profile component cannot be selected from current choices");
        reject(() -> choices.select("foreign.package/OtherCurrent"), "selection cannot change package");
        backend.launchers.add(target("New after preview", "example.same", "NewCurrent"));
        reject(() -> choices.select("example.same/NewCurrent"), "new unseen entry requires a fresh preview");
        LocalAgentApps.Prepared selected = choices.select("example.same/OtherCurrent");
        check(!selected.requiresSelection() && selected.entries.size() == 1 && selected.entries.get(0).component.equals("example.same/OtherCurrent"), "selected result is single explicit component");
        check(backend.opens.isEmpty(), "select only prepares and never starts implicitly"); selected.open(null);
        check(backend.opens.size() == 1 && backend.opens.get(0).profile.current && backend.opens.get(0).targets.get(0).activity.equals("OtherCurrent"), "launch executes exactly selected current component");
        backend.launchers.removeIf(target -> target.activity.equals("OtherCurrent"));
        reject(() -> selected.open(null), "selected component disappearance before execution is rejected");
        reject(() -> choices.select("example.same/OtherCurrent"), "choice disappearance before selection is rejected");
        check(backend.opens.size() == 1, "removed entry does not open another current or work copy");
        backend.shares.add(target("Receive A", "example.same", "ReceiveA")); backend.shares.add(target("Receive B", "example.same", "ReceiveB"));
        String text = "draft\nkept intact"; LocalAgentApps.Prepared share = apps.share("example.same", text);
        reject(() -> share.open(null), "multi-entry share cannot invoke a cross-profile system chooser");
        LocalAgentApps.Prepared shareB = share.select("example.same/ReceiveB");
        check(!shareB.requiresSelection() && shareB.detail.endsWith(text), "share selection preserves full confirmed text"); shareB.open(null);
        LocalAgentApps.Plan shared = backend.opens.get(1);
        check(shared.profile.current && shared.targets.size() == 1 && shared.targets.get(0).activity.equals("ReceiveB") && shared.text.equals(text), "share handoff stays on exact selected current component with original draft");
        check(!shareB.acceptedMessage.contains("已展示") && shareB.acceptedMessage.contains("未确认发送"), "selected share receipt reports actual handoff, never delivery");
        try { choices.entries.clear(); throw new AssertionError("mutable choices"); } catch (UnsupportedOperationException expected) { checks++; }
        check(apps.currentEntries(null).size() == 2 && apps.currentEntries(null).stream().allMatch(target -> !target.activity.startsWith("Work")), "legacy picker uses vetted current entries only");
        check(apps.currentEntries(" SAME ").size() == 1 && apps.currentEntries("EXAMPLE.SAME").size() == 2, "legacy exact name matches case-insensitive label or whole package");
        check(apps.currentEntries("sam").isEmpty(), "legacy exact name never selects a substring match");
        reject(() -> apps.currentEntries("name\nother"), "legacy exact name validates query controls");
    }
    private static LocalAgentApps.Profile workProfile() { return new LocalAgentApps.Profile("serial:7", "工作资料", false, true, ""); }
    private static void links() throws Exception {
        ProfileFake backend = profileFake();
        String url = "https://links.example.test/fixture/a%20b?query=hello%26world#fragment";
        backend.links.add(target("Link only", "example.link", "Link"));
        backend.links.add(target("Foreign", "example.foreign", "ForeignLink"));
        backend.links.add(target("Private", "example.link", "Private", true, true, false, true));
        backend.links.add(target("Disabled", "example.link", "Disabled", true, false, true, true));
        backend.links.add(target("Disabled app", "example.disabled", "Main", false, true, true, true));
        backend.links.add(target("Protected", "example.link", "Protected", true, true, true, false));
        LocalAgentApps apps = new LocalAgentApps(backend);
        LocalAgentApps.Prepared prepared = apps.openLink("example.link", url);
        LocalAgentApps.Plan plan = backend.latest();
        check(plan.kind == LocalAgentApps.Kind.LINK && plan.profile.current && plan.packageName.equals("example.link"), "link uses exact current package");
        check(plan.text.equals(url) && plan.targets.size() == 1 && plan.targets.get(0).activity.equals("Link"), "full original URL and vetted URL handler retained");
        check(backend.exactLaunches.isEmpty() && backend.exactShares.isEmpty() && backend.otherReads == 0, "link does not require launcher or inspect other profiles");
        check(backend.opens.isEmpty(), "link preparation does not launch");
        check(prepared.detail.contains("当前资料") && prepared.detail.contains("example.link") && prepared.detail.endsWith(url), "preview shows target and full original URL");
        prepared.open(null);
        check(backend.opens.size() == 1 && backend.opens.get(0).text.equals(url) && backend.linkUrls.size() == 2, "confirmed handoff rechecks exact URL before explicit start");
        check(prepared.acceptedMessage.contains("未读取页面") && !prepared.acceptedMessage.contains(url), "receipt contains no page data or needless URL copy");
        reject(() -> apps.openLink("example.same", url), "launcher does not imply a matching HTTPS handler");
        reject(() -> apps.openLink("example.link/Link", url), "model cannot pass component instead of package");
        backend.links.add(target("Link second", "example.link", "Second"));
        LocalAgentApps.Prepared choices = apps.openLink("example.link", url);
        check(choices.requiresSelection() && choices.entries.size() == 2 && choices.intent == null, "multiple link handlers require in-app choice");
        int before = backend.opens.size(); reject(() -> choices.open(null), "no system cross-profile chooser or first-handler fallback");
        reject(() -> choices.select("example.foreign/ForeignLink"), "cannot select another app handler");
        LocalAgentApps.Prepared second = choices.select("example.link/Second");
        check(!second.requiresSelection() && backend.opens.size() == before, "selection alone does not start");
        second.open(null); check(backend.opens.get(before).targets.get(0).activity.equals("Second"), "exact chosen handler opens");
        backend.links.removeIf(target -> target.activity.equals("Second"));
        before = backend.opens.size(); reject(() -> second.open(null), "removed or no-longer-matching handler rejected after preview");
        check(backend.opens.size() == before, "handler change does not open a different handler");

        for (String invalid : new String[]{null, "", "http://example.test", "intent://example.test/#Intent;scheme=https;end", "javascript:alert(1)", "content://example.test/x", "file:///a", "https:relative", "https:///missing", "https://user:pass@example.test/x", " https://example.test", "https://example.test/ ", "https://example.test/\nother", "https://example.test/\u202Ehidden", "https://example.test:0", "https://example.test:65536", "https://example.test/%xx", "https://example.test/" + repeat('x', 2048)}) {
            int reads = backend.linkUrls.size(); reject(() -> apps.openLink("example.link", invalid), "unsafe link rejected at boundary");
            check(backend.linkUrls.size() == reads, "invalid link never queries Android resolution");
        }
        for (String valid : new String[]{"https://example.test", "HTTPS://example.test/a", "https://[::1]:443/", "https://example.test/a?x=%0A#anchor", url})
            check(LocalAgentApps.httpsLink(valid).equals(valid), "valid HTTPS original text preserved");

        backend.links.clear(); backend.linkUrls.clear();
        for (int i = 0; i < 45; i++) backend.links.add(target(String.format(Locale.ROOT, "Link %02d", i), "example.link" + i, "Handle"));
        LocalAgentApps discovery = new LocalAgentApps(backend);
        JSONObject first = new JSONObject(discovery.searchLink("LINK", url, 1));
        check(first.getInt("total") == 45 && first.getJSONArray("apps").length() == 20 && first.getInt("next_page") == 2, "URL-specific discovery pages real matching packages");
        check(backend.linkUrls.size() == 1 && backend.linkPackages.get(backend.linkPackages.size() - 1) == null, "link discovery only one current-user URL query");
        backend.links.clear();
        check(new JSONObject(discovery.searchLink(" link ", url, 2)).getJSONArray("apps").length() == 20 && backend.linkUrls.size() == 1, "same normalized query and URL keep stable snapshot");
        check(new JSONObject(discovery.searchLink("link", url, 3)).getJSONArray("apps").length() == 5, "link pagination loses no final items");
        check(new JSONObject(discovery.searchLink("Link 23", url, 1)).getInt("total") == 1 && backend.linkUrls.size() == 1,
                "changing name search filters one URL snapshot without another Android enumeration");
        check(new JSONObject(discovery.searchLink("link", url, 3)).getJSONArray("apps").length() == 5 && backend.linkUrls.size() == 1,
                "returning to an earlier name keeps stable URL candidates and pagination");
        check(new JSONObject(discovery.searchLink("link", "https://other.example.test/", 1)).getInt("total") == 0 && backend.linkUrls.size() == 2, "different URL never reuses old handler snapshot");
        reject(() -> new LocalAgentApps(backend).openLink("example.link0", url), "stale search result cannot open removed handler");

        Fake domainFiltered = new Fake() {
            @Override public List<LocalAgentApps.Target> links(String exact, String link) {
                linkPackages.add(exact); linkUrls.add(link);
                return Collections.singletonList(exact != null && exact.equals("example.unverified")
                        ? target("Unverified link app", "example.unverified", "Handle")
                        : target("Browser", "example.browser", "Browser"));
            }
        };
        LocalAgentApps direct = new LocalAgentApps(domainFiltered);
        JSONObject exact = new JSONObject(direct.searchLink("example.unverified", url, 1));
        check(exact.getInt("total") == 1 && exact.getJSONArray("apps").getJSONObject(0).getString("package").equals("example.unverified"),
                "exact package search survives generic web domain filtering");
        check(domainFiltered.linkPackages.equals(Collections.singletonList("example.unverified")),
                "known exact package is queried directly without enumerating generic browser candidates");
        direct.searchLink("example.unverified", url, 1);
        check(domainFiltered.linkUrls.size() == 1, "repeat exact package result is cached for this URL");
        check(new JSONObject(direct.searchLink("browser", url, 1)).getInt("total") == 1 && domainFiltered.linkUrls.size() == 2,
                "name search creates the URL candidate snapshot only once when needed");
        direct.searchLink("example.unverified", url, 1);
        check(domainFiltered.linkUrls.size() == 2, "switching back to known exact package reuses its URL result");
        JSONObject missing = new JSONObject(direct.searchLink("example.missing", url, 1));
        check(missing.getInt("total") == 0 && domainFiltered.linkUrls.size() == 3,
                "foreign results from missing exact package do not become a browser fallback");
        direct.searchLink("example.unverified", "https://other.example.test/", 1);
        check(domainFiltered.linkUrls.size() == 4, "a different URL rechecks exact package matching");
    }
    private static ProfileFake profileFake() {
        ProfileFake backend = new ProfileFake();
        backend.profileList.add(LocalAgentApps.Profile.current()); backend.profileList.add(workProfile());
        backend.profileList.add(new LocalAgentApps.Profile("serial:8", "暂停资料", false, false, "此资料已暂停"));
        backend.launchers.add(target("Same", "example.same", "CurrentMain"));
        backend.other.put("serial:7", new ArrayList<>(Arrays.asList(target("Same", "example.same", "WorkMain"), target("Same extra", "example.same", "WorkExtra"))));
        return backend;
    }
    private static LocalAgentApps.Target target(String label, String pkg, String activity) { return target(label, pkg, activity, true, true, true, true); }
    private static LocalAgentApps.Target target(String label, String pkg, String activity, boolean app, boolean enabled, boolean exported, boolean permission) {
        return new LocalAgentApps.Target(label, pkg, activity, app, enabled, exported, permission);
    }
    private static String repeat(char c, int count) { char[] chars = new char[count]; Arrays.fill(chars, c); return new String(chars); }
    private static void reject(Action action, String name) throws Exception {
        try { action.run(); throw new AssertionError(name); } catch (IllegalArgumentException expected) { checks++; }
    }
    private static void check(boolean condition, String name) { if (!condition) throw new AssertionError(name); checks++; }
    static class Fake implements LocalAgentApps.Backend {
        final List<LocalAgentApps.Target> launchers = new ArrayList<>(), shares = new ArrayList<>(), links = new ArrayList<>();
        final List<String> exactLaunches = new ArrayList<>(), exactShares = new ArrayList<>();
        final List<String> linkPackages = new ArrayList<>(), linkUrls = new ArrayList<>();
        final List<LocalAgentApps.Plan> plans = new ArrayList<>(); int enumerations;
        public List<LocalAgentApps.Target> launchers(String exact) { if (exact == null) enumerations++; else exactLaunches.add(exact); return new ArrayList<>(launchers); }
        public List<LocalAgentApps.Target> shares(String exact) { exactShares.add(exact); return new ArrayList<>(shares); }
        public List<LocalAgentApps.Target> links(String exact, String url) { linkPackages.add(exact); linkUrls.add(url); return new ArrayList<>(links); }
        public Intent intent(LocalAgentApps.Plan plan) { plans.add(plan); return null; }
        LocalAgentApps.Plan latest() { return plans.get(plans.size() - 1); }
    }
    static final class ProfileFake extends Fake {
        final List<LocalAgentApps.Profile> profileList = new ArrayList<>();
        final Map<String, List<LocalAgentApps.Target>> other = new LinkedHashMap<>();
        final List<LocalAgentApps.Plan> opens = new ArrayList<>(); int otherReads; boolean failOtherRead;
        public List<LocalAgentApps.Profile> profiles() { return new ArrayList<>(profileList); }
        public List<LocalAgentApps.Target> launchers(String exact, LocalAgentApps.Profile profile) {
            if (profile.current) return launchers(exact); otherReads++;
            if (failOtherRead) throw new SecurityException("test denied");
            return new ArrayList<>(other.getOrDefault(profile.id, Collections.emptyList()));
        }
        public void open(Activity activity, LocalAgentApps.Plan plan) { opens.add(plan); }
    }
}
