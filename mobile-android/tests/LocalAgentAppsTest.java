package local.ai.anywhere;

import android.content.Intent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** JVM tests the discovery/selection plans. Real Android intents are verified by separate device QA. */
public final class LocalAgentAppsTest {
    private static int checks;
    interface Action { void run() throws Exception; }
    public static void main(String[] ignored) throws Exception {
        discover(); paging(); launch(); share(); limits();
        System.out.println("LocalAgentAppsTest: " + checks + " checks passed (stable snapshots, exact-package plans, visibility/enabled/export filters, text draft boundaries; no device claim)");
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
        check(backend.latest().targets.size() == 2 && backend.latest().targets.stream().allMatch(t -> t.packageName.equals("example.clock")), "chooser only contains vetted components from exact package");
        check(multiple.detail.contains("多个") && multiple.acceptedMessage.contains("选择器") && multiple.acceptedMessage.contains("尚未确认"), "chooser receipt never claims target opened");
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
        check(backend.latest().targets.size() == 2 && multiple.acceptedMessage.contains("选择器"), "multiple share entries keep only permitted exact-package handlers");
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
        check(backend.latest().targets.size() == 33 && many.acceptedMessage.contains("选择器"), "many targets delegated to the system without an artificial entry cap");
        backend.launchers.clear();
        for (int i = 0; i < 20; i++) backend.launchers.add(target(repeat('"', 1000), "example.p" + i, "Main"));
        String json = new LocalAgentApps(backend).search("", 1);
        check(json.length() < 15000 && new JSONObject(json).getJSONArray("apps").length() == 20, "bounded escaped labels preserve complete JSON");
        backend.launchers.clear(); backend.launchers.add(target("Title\nFake consent\u202E", "example.safe", "Main"));
        LocalAgentApps clean = new LocalAgentApps(backend); String detail = clean.launch("example.safe").detail;
        check(!detail.contains("\nFake consent") && !detail.contains("\u202E"), "provider label cannot inject confirmation control characters");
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
    static final class Fake implements LocalAgentApps.Backend {
        final List<LocalAgentApps.Target> launchers = new ArrayList<>(), shares = new ArrayList<>();
        final List<String> exactLaunches = new ArrayList<>(), exactShares = new ArrayList<>();
        final List<LocalAgentApps.Plan> plans = new ArrayList<>(); int enumerations;
        public List<LocalAgentApps.Target> launchers(String exact) { if (exact == null) enumerations++; else exactLaunches.add(exact); return new ArrayList<>(launchers); }
        public List<LocalAgentApps.Target> shares(String exact) { exactShares.add(exact); return new ArrayList<>(shares); }
        public Intent intent(LocalAgentApps.Plan plan) { plans.add(plan); return null; }
        LocalAgentApps.Plan latest() { return plans.get(plans.size() - 1); }
    }
}
