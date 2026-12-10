package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

/** Real VIEW+BROWSABLE handoff to a separate, domain-restricted synthetic receiver. */
public final class LocalAgentAppLinkSmoke extends Instrumentation {
    private static final String PACKAGE = HandoffFixtureProvider.PACKAGE;
    private static final String LABEL = HandoffFixtureProvider.LABEL;
    private static final String KEY = "isolated-app-link-model";
    private static final String URL =
            "https://"
                    + HandoffFixtureProvider.LINK_HOST
                    + "/fixture/open?q=%E4%BD%A0%E5%A5%BD&encoded=a%2Bb#part%202";
    private static final String UNICODE_URL =
            "https://" + HandoffFixtureProvider.LINK_HOST + "/fixture/中文?问题=你好&次序=2#第二节";
    private static final String NO_MATCH =
            "https://"
                    + HandoffFixtureProvider.LINK_HOST
                    + "/not-registered/page?q=synthetic#no-handler";
    private static final String DRAFT = "链接交接期间保留的独立草稿，未发送。";
    private static final String UPGRADE_PREFS = "qa_app_link_upgrade";
    private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
    private final Set<String> ownedChats = new LinkedHashSet<>(),
            ownedProfiles = new LinkedHashSet<>();
    private Activity activity;
    private Object chat, credentials;
    private SharedPreferences chats, upgrade;
    private Class<?> configType;
    private String mode, stage = "guard", nonce, previousChat;
    private ServerSocket server;
    private boolean keepUpgrade;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        mode = args == null ? "all" : args.getString("links", "all");
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        SSLSocketFactory oldTls = HttpsURLConnection.getDefaultSSLSocketFactory();
        try {
            LocalAgentCalendarSmoke.guard(this);
            activity =
                    startActivitySync(
                            new Intent(Intent.ACTION_MAIN)
                                    .setClassName(
                                            "local.ai.anywhere", "local.ai.anywhere.MainActivity")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = field(activity, "localAgentUi");
            credentials = field(chat, "credentials");
            configType =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.LocalAgentRunner$Config");
            chats = activity.getSharedPreferences("local_agent_chats", 0);
            upgrade = activity.getSharedPreferences(UPGRADE_PREFS, 0);
            previousChat = chats.getString("selected", "");
            check(
                    !(Boolean) field(activity, "ready")
                            && ((String) field(activity, "server")).isEmpty()
                            && profiles().isEmpty(),
                    "no account or real model configuration replaced");
            ui(
                    () -> {
                        method(chat, "open").invoke(chat);
                        return null;
                    });
            if ("seed".equals(mode) || "verify".equals(mode)) {
                upgrade(report);
            } else {
                check("all".equals(mode) || "resolve_probe".equals(mode), "known fixed test mode");
                SSLContext tls = ChatModelFixture.tls(getContext());
                HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
                server = tls.getServerSocketFactory().createServerSocket();
                server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
                server.setSoTimeout(20000);
                nonce = UUID.randomUUID().toString().replace("-", "");
                resetReceipt();
                Intent linkIntent =
                        new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(URL))
                                .addCategory(Intent.CATEGORY_BROWSABLE);
                report.putInt(
                        "global_view_matches",
                        activity.getPackageManager()
                                .queryIntentActivities(
                                        linkIntent,
                                        android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                                .size());
                report.putInt(
                        "exact_package_view_matches",
                        activity.getPackageManager()
                                .queryIntentActivities(
                                        new Intent(linkIntent).setPackage(PACKAGE),
                                        android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                                .size());
                report.putString(
                        "global_default_components",
                        resolvedComponents(
                                linkIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY));
                report.putString(
                        "global_all_components",
                        resolvedComponents(
                                linkIntent, android.content.pm.PackageManager.MATCH_ALL));
                report.putString(
                        "exact_package_components",
                        resolvedComponents(
                                new Intent(linkIntent).setPackage(PACKAGE),
                                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY));
                Constructor<?> appsConstructor =
                        activity.getClassLoader()
                                .loadClass("local.ai.anywhere.LocalAgentApps")
                                .getDeclaredConstructor(android.content.Context.class);
                appsConstructor.setAccessible(true);
                Object apps = appsConstructor.newInstance(activity);
                report.putString(
                        "production_link_search",
                        (String)
                                method(apps, "searchLink", String.class, String.class, int.class)
                                        .invoke(apps, PACKAGE, URL, 1));
                if (!"resolve_probe".equals(mode)) {
                    nativeOfflineCommand();
                    nativeEditorAndMultipleEntries();
                    addModel();
                    modelRound(true, false);
                    modelRound(false, false);
                    modelRound(false, true);
                    quiet("completed link rounds produce no background model requests");
                    report.putBoolean("exact_https_query_fragment_and_receiver", true);
                    report.putBoolean("real_view_browsable_current_user_only", true);
                    report.putBoolean("cancel_and_no_handler_zero_handoff", true);
                    report.putBoolean("native_command_and_multiple_entries", true);
                    report.putBoolean("unverified_domain_discovery_by_application_name", true);
                    report.putBoolean("model_uses_real_limited_handoff_receipt", true);
                }
            }
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            report.putString("stage", stage);
            for (int i = 0; error != null && i < 7; i++, error = error.getCause())
                report.putString("error_" + i, error.toString());
        } finally {
            try {
                cleanup();
            } catch (Exception error) {
                report.putBoolean("ok", false);
                report.putString("cleanup_error", error.toString());
            }
            if (server != null)
                try {
                    server.close();
                } catch (Exception ignored) {
                }
            HttpsURLConnection.setDefaultSSLSocketFactory(oldTls);
        }
        report.putString("links", mode);
        report.putInt("assertions", assertions.get());
        report.putInt("https_requests", requests.get());
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void upgrade(Bundle report) throws Exception {
        stage = "old_chat_and_unsent_draft_upgrade_" + mode;
        if ("seed".equals(mode)) {
            check(upgrade.getAll().isEmpty(), "upgrade ownership fixture initially empty");
            newChat();
            ui(
                    () -> {
                        ((EditText) field(chat, "input")).setText("/手机 内存");
                        check(
                                ((View) field(chat, "send")).performClick(),
                                "baseline app handles a real offline query");
                        ((EditText) field(chat, "input")).setText(DRAFT);
                        return null;
                    });
            waitFor(
                    () ->
                            !(Boolean) field(chat, "running")
                                    && ((JSONArray) field(chat, "transcript")).length() >= 2,
                    "baseline offline question and answer are complete");
            ui(
                    () -> {
                        check(
                                (Boolean) method(chat, "save", boolean.class).invoke(chat, true),
                                "baseline chat saved durably");
                        return null;
                    });
            check(
                    upgrade.edit()
                            .putString("id", (String) field(chat, "sessionId"))
                            .putString("previous", previousChat)
                            .putString("history", field(chat, "history").toString())
                            .putString("transcript", field(chat, "transcript").toString())
                            .putString(
                                    "source",
                                    activity.getPackageManager()
                                            .getPackageInfo(activity.getPackageName(), 0)
                                            .versionName)
                            .commit(),
                    "only owned baseline chat identity and synthetic content recorded");
            keepUpgrade = true;
            report.putBoolean("old_chat_draft_seeded", true);
        } else {
            String id = upgrade.getString("id", "");
            check(
                    id.matches("[a-f0-9-]{36}") && chats.contains("chat:" + id),
                    "exact upgrade fixture chat is present");
            ownedChats.add(id);
            previousChat = upgrade.getString("previous", "");
            ui(
                    () -> {
                        method(chat, "close").invoke(chat);
                        chats.edit().putString("selected", id).commit();
                        method(chat, "open").invoke(chat);
                        return null;
                    });
            check(
                    id.equals(field(chat, "sessionId")) && DRAFT.equals(draft()),
                    "same baseline conversation and unsent draft survive upgrade");
            check(
                    upgrade.getString("history", "").equals(field(chat, "history").toString())
                            && upgrade.getString("transcript", "")
                                    .equals(field(chat, "transcript").toString()),
                    "baseline local history and visible answer remain unchanged");
            check(
                    !(Boolean) field(chat, "running"),
                    "upgrade never automatically resends the old draft");
            report.putString("source_version", upgrade.getString("source", ""));
            report.putBoolean("old_chat_history_and_unsent_draft_preserved", true);
        }
        report.putString(
                "installed_version",
                activity.getPackageManager()
                        .getPackageInfo(activity.getPackageName(), 0)
                        .versionName);
    }

    private String resolvedComponents(Intent intent, int flags) {
        JSONArray values = new JSONArray();
        for (android.content.pm.ResolveInfo resolved :
                activity.getPackageManager().queryIntentActivities(intent, flags)) {
            android.content.pm.ActivityInfo target = resolved.activityInfo;
            if (target != null) values.put(target.packageName + "/" + target.name);
        }
        return values.toString();
    }

    private void nativeOfflineCommand() throws Exception {
        stage = "offline_chinese_link_command";
        newChat();
        resetReceipt();
        String before = field(chat, "history").toString();
        ui(
                () -> {
                    ((EditText) field(chat, "input")).setText("请用 " + PACKAGE + " 打开 " + URL);
                    check(
                            ((View) field(chat, "send")).performClick(),
                            "Chinese link command sent through normal composer");
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    return null;
                });
        waitNode("选择打开链接的应用", false);
        clickContains("选择应用：" + LABEL + "，" + PACKAGE);
        waitNode("确认打开链接", false);
        check(
                screen().contains(PACKAGE) && screen().contains(URL),
                "offline confirmation shows exact target and complete HTTPS link");
        check(receipt("status").getInt("count") == 0, "preview causes no external handoff");
        click("返回编辑");
        check(
                receipt("status").getInt("count") == 0,
                "returning to edit never launches the target");
        click("预览打开链接");
        waitNode("确认打开链接", false);
        click("在此应用打开链接");
        assertExternal(URL, HandoffFixtureActivity.class.getName());
        click("返回 AI Anywhere");
        waitFor(
                () -> "local.ai.anywhere".equals(activePackage()),
                "offline link returns to original chat");
        check(
                before.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
                "offline link and return preserve model history and new draft");
        quiet("Chinese offline link requires no configured model");
        resetReceipt();
        ui(
                () -> {
                    ((EditText) field(chat, "input")).setText("用 QA 接收器 打开 " + URL);
                    check(
                            ((View) field(chat, "send")).performClick(),
                            "offline lookup also accepts the application display name");
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    return null;
                });
        waitNode("选择打开链接的应用", false);
        check(
                waitNode("选择应用：" + LABEL + "，" + PACKAGE, true) != null,
                "normal app-name lookup discovers the unverified-domain receiver by declared"
                    + " filter");
        check(
                receipt("status").getInt("count") == 0,
                "app-name discovery does not launch without target confirmation");
        click("关闭");
        check(
                DRAFT.equals(draft()) && before.equals(field(chat, "history").toString()),
                "closing app-name lookup preserves history and the independently edited draft");
    }

    private void nativeEditorAndMultipleEntries() throws Exception {
        stage = "native_link_editor_multiple_entries";
        resetReceipt();
        receipt("enable_link_alias");
        try {
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");
            click("手机应用");
            setText("按应用名称或包名查找", PACKAGE);
            clickContains("选择应用：" + LABEL + "，" + PACKAGE);
            click("在此应用打开链接");
            setText("要打开的 HTTPS 链接", UNICODE_URL);
            click("预览打开链接");
            waitNode("选择链接打开入口", false);
            check(
                    receipt("status").getInt("count") == 0,
                    "choosing between matching handlers does not launch either");
            click("取消");
            check(
                    receipt("status").getInt("count") == 0,
                    "cancelled handler choice has zero handoffs");
            click("预览打开链接");
            clickContains("选择链接打开入口：" + HandoffFixtureProvider.LINK_LABEL);
            waitNode("确认打开链接", false);
            check(
                    screen().contains(UNICODE_URL) && screen().contains(PACKAGE),
                    "final native preview preserves Chinese URL query and fragment");
            click("在此应用打开链接");
            assertExternal(UNICODE_URL, HandoffFixtureProvider.LINK);
            click("返回 AI Anywhere");
            waitFor(
                    () -> "local.ai.anywhere".equals(activePackage()),
                    "chosen explicit handler returns normally");
            check(
                    DRAFT.equals(draft()),
                    "native app link selection preserves original composer draft");
        } finally {
            receipt("restore_link_alias");
        }
    }

    private void modelRound(boolean approved, boolean missing) throws Exception {
        stage =
                missing
                        ? "model_no_matching_handler"
                        : approved ? "model_confirm_link" : "model_decline_link";
        newChat();
        resetReceipt();
        String link = missing ? NO_MATCH : URL;
        String question = "隔离验收：请用指定 QA 应用打开给出的 HTTPS 链接。";
        String answer =
                missing
                        ? "QA 没有匹配接收入口，未打开其他应用。"
                        : approved ? "QA 系统已接受指定应用的链接交接，未确认页面内容或后续操作。" : "QA 已取消打开链接，没有外部操作。";
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread responder =
                new Thread(
                        () -> {
                            try {
                                for (int i = 0; i < 2; i++) {
                                    final int round = i;
                                    ChatModelFixture.exchange(
                                            server,
                                            KEY,
                                            request -> {
                                                requests.incrementAndGet();
                                                JSONArray messages =
                                                        request.getJSONArray("messages");
                                                JSONObject last =
                                                        messages.getJSONObject(
                                                                messages.length() - 1);
                                                if (round == 0) {
                                                    check(
                                                            question.equals(
                                                                    last.optString("content")),
                                                            "actual model receives current"
                                                                    + " question");
                                                    check(
                                                            request.getJSONArray("tools")
                                                                    .toString()
                                                                    .contains("open_app_link"),
                                                            "normal model schema includes targeted"
                                                                    + " link tool");
                                                    return tool(
                                                            "link-open",
                                                            "open_app_link",
                                                            new JSONObject()
                                                                    .put("package", PACKAGE)
                                                                    .put("url", link));
                                                }
                                                check(
                                                        "tool".equals(last.optString("role"))
                                                                && "link-open"
                                                                        .equals(
                                                                                last.optString(
                                                                                        "tool_call_id")),
                                                        "actual tool result is paired with its"
                                                                + " originating request");
                                                String result = last.getString("content");
                                                if (missing)
                                                    check(
                                                            (result.contains("没有")
                                                                            || result.contains(
                                                                                    "未找到")
                                                                            || result.contains(
                                                                                    "无法"))
                                                                    && !result.contains("系统已接受"),
                                                            "unmatched URL returns limited failure"
                                                                    + " instead of generic-browser"
                                                                    + " fallback");
                                                else if (approved)
                                                    check(
                                                            result.contains("系统已接受")
                                                                    && (result.contains("未确认")
                                                                            || result.contains(
                                                                                    "不代表")),
                                                            "model receipt distinguishes system"
                                                                    + " handoff from page load or"
                                                                    + " completed action");
                                                else
                                                    check(
                                                            result.contains("取消"),
                                                            "model receives actual user"
                                                                    + " cancellation");
                                                return message("assistant", answer);
                                            });
                                }
                            } catch (Throwable error) {
                                failure.set(error);
                            }
                        },
                        "app-link-model-fixture");
        responder.setDaemon(true);
        responder.start();
        ui(
                () -> {
                    ((EditText) field(chat, "input")).setText(question);
                    check(((View) field(chat, "send")).performClick(), "normal model send");
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    return null;
                });
        if (!missing) {
            waitFor(
                    () -> {
                        if (failure.get() != null)
                            throw new IllegalStateException(
                                    "HTTPS before confirmation", failure.get());
                        return screen().contains("手机 Agent")
                                && screen().contains(URL)
                                && screen().contains(PACKAGE);
                    },
                    "model link confirmation discloses exact package and entire URL");
            check(
                    receipt("status").getInt("count") == 0,
                    "model request cannot launch before confirmation");
            click(approved ? "继续" : "取消");
            if (approved) {
                assertExternal(URL, HandoffFixtureActivity.class.getName());
                click("返回 AI Anywhere");
            }
        }
        responder.join(30000);
        if (failure.get() != null)
            throw new IllegalStateException("actual link HTTPS", failure.get());
        check(!responder.isAlive(), "both real model POSTs completed");
        waitFor(
                () -> !(Boolean) field(chat, "running") && visibleAnswer(answer),
                "model continues with real link result in the original chat");
        if (!approved)
            check(
                    receipt("status").getInt("count") == 0
                            && "local.ai.anywhere".equals(activePackage()),
                    "cancelled or unmatched link opens no external application");
        check(DRAFT.equals(draft()), "model handoff and return preserve user draft");
    }

    private void assertExternal(String url, String component) throws Exception {
        waitFor(
                () -> PACKAGE.equals(activePackage()) && receipt("status").getBoolean("foreground"),
                "real separate receiver is the foreground application");
        Bundle value = receipt("status");
        check(
                value.getInt("count") == 1 && value.getInt("pid") != Process.myPid(),
                "one intent received in the independent app process");
        check(
                Intent.ACTION_VIEW.equals(value.getString("action"))
                        && value.getBoolean("browsable"),
                "actual VIEW and BROWSABLE category reach the receiver");
        check(
                url.equals(value.getString("uri")),
                "complete URL with query and fragment preserved exactly");
        check(
                (PACKAGE + "/" + component).equals(value.getString("component")),
                "exact selected explicit component receives link");
        check(
                Process.myUserHandle().toString().equals(value.getString("user")),
                "handoff remains within the current Android user");
        check(
                value.getString("text").isEmpty(),
                "link handoff does not become an implicit text share");
    }

    private void addModel() throws Exception {
        Constructor<?> constructor =
                configType.getDeclaredConstructor(String.class, String.class, String.class);
        constructor.setAccessible(true);
        Object config =
                constructor.newInstance(
                        "https://127.0.0.1:" + server.getLocalPort() + "/v1/chat/completions",
                        "qa-app-link",
                        KEY);
        Object profile =
                method(
                                credentials,
                                "saveProfile",
                                String.class,
                                String.class,
                                configType,
                                boolean.class)
                        .invoke(credentials, null, "QA 链接模型", config, true);
        ownedProfiles.add((String) field(profile, "id"));
    }

    private void newChat() throws Exception {
        ui(
                () -> {
                    method(chat, "newChat").invoke(chat);
                    return null;
                });
        check(
                ownedChats.add((String) field(chat, "sessionId")),
                "new fixture-owned conversation created");
    }

    private List<?> profiles() throws Exception {
        return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
    }

    private String draft() throws Exception {
        return ui(() -> ((EditText) field(chat, "input")).getText().toString());
    }

    private void resetReceipt() {
        check(receipt("begin").getInt("count") == 0, "test receiver observation begins empty");
    }

    private Bundle receipt(String command) {
        return getTargetContext()
                .getContentResolver()
                .call(HandoffFixtureProvider.URI, command, nonce, null);
    }

    private boolean visibleAnswer(String expected) throws Exception {
        JSONArray rows = (JSONArray) field(chat, "transcript");
        for (int i = 0; i < rows.length(); i++)
            if (expected.equals(rows.getJSONObject(i).optString("text"))) return true;
        return false;
    }

    private static JSONObject message(String role, String text) throws Exception {
        return new JSONObject().put("role", role).put("content", text);
    }

    private static JSONObject tool(String id, String name, JSONObject args) throws Exception {
        return message("assistant", "")
                .put(
                        "tool_calls",
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put("id", id)
                                                .put("type", "function")
                                                .put(
                                                        "function",
                                                        new JSONObject()
                                                                .put("name", name)
                                                                .put(
                                                                        "arguments",
                                                                        args.toString()))));
    }

    private void cleanup() throws Exception {
        if (chat != null)
            ui(
                    () -> {
                        method(chat, "close").invoke(chat);
                        return null;
                    });
        if (nonce != null) {
            Bundle clean = receipt("clear");
            check(
                    clean.getInt("count") == 0 && clean.getString("uri").isEmpty(),
                    "synthetic receiver URI and alias state cleared");
            check(
                    clean.getInt("link_alias_state")
                            == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    "optional link alias restored to its manifest-disabled default");
        }
        if (keepUpgrade) return;
        if (credentials != null && !ownedProfiles.isEmpty()) {
            for (Object profile : profiles())
                check(
                        ownedProfiles.contains(field(profile, "id"))
                                && KEY.equals(field(field(profile, "config"), "apiKey")),
                        "only owned synthetic model may be deleted");
            for (Object profile : new ArrayList<Object>(profiles()))
                method(credentials, "delete", String.class)
                        .invoke(credentials, field(profile, "id"));
        }
        if (chats != null && !ownedChats.isEmpty()) {
            for (String id : ownedChats)
                method(field(chat, "checkpoints"), "discard", String.class)
                        .invoke(field(chat, "checkpoints"), id);
            JSONArray index = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
            for (int i = 0; i < index.length(); i++)
                if (!ownedChats.contains(index.getString(i))) kept.put(index.get(i));
            SharedPreferences.Editor edit = chats.edit().putString("index", kept.toString());
            for (String id : ownedChats) edit.remove("chat:" + id);
            if (previousChat == null || previousChat.isEmpty()) edit.remove("selected");
            else edit.putString("selected", previousChat);
            check(edit.commit(), "only fixture chats removed and original selection restored");
            if (upgrade != null && ownedChats.contains(upgrade.getString("id", "")))
                check(upgrade.edit().clear().commit(), "upgrade ownership fixture removed");
        }
    }

    private void quiet(String why) throws Exception {
        server.setSoTimeout(350);
        try (Socket ignored = server.accept()) {
            throw new IllegalStateException("unexpected model request: " + why);
        } catch (SocketTimeoutException expected) {
            check(true, why);
        } finally {
            server.setSoTimeout(20000);
        }
    }

    private void setText(String label, String text) {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        check(
                waitNode(label, false).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args),
                "native text field edited");
    }

    private void click(String label) {
        click(label, false);
    }

    private void clickContains(String label) {
        click(label, true);
    }

    private void click(String label, boolean contains) {
        long until = SystemClock.elapsedRealtime() + 10000;
        int scrolls = 0;
        while (SystemClock.elapsedRealtime() < until) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow(),
                    node = find(root, label, contains);
            while (node != null) {
                if (node.isVisibleToUser()
                        && node.isClickable()
                        && node.isEnabled()
                        && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    assertions.incrementAndGet();
                    return;
                }
                node = node.getParent();
            }
            AccessibilityNodeInfo scroll = scrollable(root);
            if (scroll != null && scrolls++ < 4)
                scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            SystemClock.sleep(90);
        }
        throw new IllegalStateException("missing clickable control: " + label + "\n" + screen());
    }

    private AccessibilityNodeInfo waitNode(String label, boolean contains) {
        long until = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < until) {
            AccessibilityNodeInfo node =
                    find(getUiAutomation().getRootInActiveWindow(), label, contains);
            if (node != null) return node;
            SystemClock.sleep(60);
        }
        throw new IllegalStateException("missing native text: " + label);
    }

    private static AccessibilityNodeInfo find(
            AccessibilityNodeInfo root, String label, boolean contains) {
        ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
        if (root != null) pending.add(root);
        int count = 0;
        while (!pending.isEmpty() && count++ < 1600) {
            AccessibilityNodeInfo item = pending.remove();
            for (CharSequence text :
                    new CharSequence[] {item.getText(), item.getContentDescription()})
                if (text != null
                        && (contains
                                ? text.toString().contains(label)
                                : text.toString().equals(label))) return item;
            for (int i = 0; i < item.getChildCount(); i++) {
                AccessibilityNodeInfo child = item.getChild(i);
                if (child != null) pending.add(child);
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo scrollable(AccessibilityNodeInfo root) {
        if (root == null) return null;
        if (root.isScrollable() && "local.ai.anywhere".contentEquals(root.getPackageName()))
            return root;
        for (int i = 0; i < root.getChildCount(); i++) {
            AccessibilityNodeInfo found = scrollable(root.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private String screen() {
        StringBuilder text = new StringBuilder();
        ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root != null) pending.add(root);
        int count = 0;
        while (!pending.isEmpty() && count++ < 1600) {
            AccessibilityNodeInfo item = pending.remove();
            if (item.getText() != null) text.append(item.getText()).append('\n');
            if (item.getContentDescription() != null)
                text.append(item.getContentDescription()).append('\n');
            for (int i = 0; i < item.getChildCount(); i++) {
                AccessibilityNodeInfo child = item.getChild(i);
                if (child != null) pending.add(child);
            }
        }
        return text.toString();
    }

    private String activePackage() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return root == null || root.getPackageName() == null
                ? ""
                : root.getPackageName().toString();
    }

    private void waitFor(Callable<Boolean> condition, String why) throws Exception {
        long until = SystemClock.elapsedRealtime() + 14000;
        do {
            if (condition.call()) {
                check(true, why);
                return;
            }
            SystemClock.sleep(60);
        } while (SystemClock.elapsedRealtime() < until);
        throw new IllegalStateException("timeout: " + why);
    }

    private <T> T ui(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        runOnMainSync(
                () -> {
                    try {
                        result.set(action.call());
                    } catch (Exception error) {
                        failure.set(error);
                    }
                });
        if (failure.get() != null) throw failure.get();
        return result.get();
    }

    private void check(boolean condition, String why) {
        if (!condition) throw new IllegalStateException(why);
        assertions.incrementAndGet();
    }

    private static Object field(Object object, String name) throws Exception {
        Field value = object.getClass().getDeclaredField(name);
        value.setAccessible(true);
        return value.get(object);
    }

    private static Method method(Object object, String name, Class<?>... types) throws Exception {
        Method value = object.getClass().getDeclaredMethod(name, types);
        value.setAccessible(true);
        return value;
    }
}
