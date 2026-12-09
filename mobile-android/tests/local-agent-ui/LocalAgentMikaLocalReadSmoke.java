package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Actual signed applications and Binder identity; only synthetic legacy credentials are created.
 */
public final class LocalAgentMikaLocalReadSmoke extends Instrumentation {
    private static final String MIKA = "com.wangzan101.mika.dev";
    private static final Uri URI = Uri.parse("content://" + MIKA + ".localread");
    private static final String TOKEN = "mika_local_read_qa_only_0123456789abcdef0123456789";
    private static final String FIXTURE = "qa_mika_local_read_fixture";
    private static final String DRAFT = "真实本机只读配对验收保留的合成草稿";
    private static final String RECORD_ID = "34aa7234-6270-4a11-b33e-c01bac8a19f4";
    private static final String RECORD_GOAL = "QA 本机只读历史：合成完成任务 34aa7234";
    private static final String RECORD_ANSWER =
            "QA 合成答复：这是一条由隔离测试写入的已完成记录；没有执行手机操作、Shell 或模型。标记 LOCAL_READ_FIXTURE_34AA7234。";
    private String mode, stage = "guard", chatId, previousChat;
    private int assertions, providerCalls;
    private Activity activity;
    private Object chat, mikaUi, credentials, control;
    private SharedPreferences prefs, fixture, chats;
    private Trap trap;
    private boolean owned, keep;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        mode = args == null ? "seed" : args.getString("localRead", "seed");
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        try {
            LocalAgentCalendarSmoke.guard(this);
            check(
                    mode.equals("seed")
                            || mode.equals("verify")
                            || mode.equals("cleanup")
                            || mode.equals("record")
                            || mode.equals("empty")
                            || mode.equals("legacy_seed")
                            || mode.equals("legacy_verify"),
                    "known fixed fixture phase");
            activity =
                    startActivitySync(
                            new Intent(Intent.ACTION_MAIN)
                                    .setClassName(
                                            "local.ai.anywhere", "local.ai.anywhere.MainActivity")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = field(activity, "localAgentUi");
            mikaUi = field(chat, "mikaUi");
            control = field(activity, "mikaControl");
            Constructor<?> constructor =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.MikaCredentials")
                            .getDeclaredConstructor(Context.class);
            constructor.setAccessible(true);
            credentials = constructor.newInstance(activity);
            prefs = activity.getSharedPreferences("mika_app_control", 0);
            fixture = activity.getSharedPreferences(FIXTURE, 0);
            chats = activity.getSharedPreferences("local_agent_chats", 0);
            check(
                    !(Boolean) field(activity, "ready")
                            && ((String) field(activity, "server")).isEmpty()
                            && method(field(chat, "credentials"), "load")
                                            .invoke(field(chat, "credentials"))
                                    == null,
                    "no account or configured model in dedicated fixture");
            int mikaUid = activity.getPackageManager().getApplicationInfo(MIKA, 0).uid;
            check(mikaUid != android.os.Process.myUid(), "Mika is a distinct real application UID");
            if (mode.startsWith("legacy_")) legacyUpgrade(report);
            else if (mode.equals("record")) realRecord(report);
            else if (mode.equals("seed") || mode.equals("empty")) {
                seed(report);
                if (mode.equals("empty")) {
                    keep = false;
                    report.putBoolean("post_cleanup_empty_history", true);
                }
            } else if (mode.equals("verify")) verify(report);
            else {
                chatId = fixture.getString("chat", "");
                previousChat = fixture.getString("previous", "");
                assertOwned();
                owned = true;
                trap = new Trap(fixture.getInt("port", 0));
                ui(
                        () -> {
                            chats.edit().putString("selected", chatId).commit();
                            method(chat, "open").invoke(chat);
                            return null;
                        });
            }
            check(
                    trap.requests.get() == (mode.startsWith("legacy_") ? 1 : 0),
                    "only explicit legacy-upgrade verification may contact the HTTP fixture");
            report.putBoolean("separate_real_application_uids", true);
            if (!mode.startsWith("legacy_"))
                report.putBoolean("no_http_fallback_or_task_write", true);
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            report.putString("stage", stage);
            for (int i = 0; error != null && i < 6; i++, error = error.getCause())
                report.putString("error_" + i, error.toString());
        } finally {
            try {
                if (owned && !keep) cleanup();
                else if (chat != null)
                    ui(
                            () -> {
                                method(chat, "close").invoke(chat);
                                return null;
                            });
            } catch (Exception error) {
                report.putBoolean("ok", false);
                report.putString("cleanup_error", error.toString());
            }
            if (trap != null) trap.close();
        }
        report.putString("localRead", mode);
        report.putInt("assertions", assertions);
        report.putInt("direct_provider_calls", providerCalls);
        report.putInt("legacy_http_connections", trap == null ? 0 : trap.requests.get());
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void legacyUpgrade(Bundle report) throws Exception {
        stage = "legacy_http_real_upgrade";
        if (mode.equals("legacy_seed")) {
            check(
                    safeEmpty(prefs.getAll()) && fixture.getAll().isEmpty(),
                    "legacy upgrade fixture starts without user credentials");
            // A controlled rollback may retain the newer app's harmless disconnected choice.
            // Use the baseline app's real clear method before creating its old-format fixture.
            if (prefs.contains("connection_mode")) method(credentials, "clear").invoke(credentials);
            trap = new Trap(0, true);
            method(credentials, "save", int.class, String.class, boolean.class)
                    .invoke(credentials, trap.server.getLocalPort(), TOKEN, true);
            check(
                    !prefs.contains("connection_mode"),
                    "baseline old application stores legacy token without a mode field");
            check(
                    fixture.edit()
                            .putBoolean("legacy", true)
                            .putInt("port", trap.server.getLocalPort())
                            .putString("cipher", prefs.getString("token", ""))
                            .commit(),
                    "legacy fixture provenance is private and durable");
            owned = true;
        } else {
            check(
                    fixture.getBoolean("legacy", false),
                    "only previously seeded legacy upgrade fixture is reused");
            assertLegacyOwned();
            owned = true;
            trap = new Trap(fixture.getInt("port", 0), true);
            check(
                    !prefs.contains("connection_mode"),
                    "upgrade preserves original no-mode legacy settings until explicit choice");
            check(
                    "LEGACY".equals(method(credentials, "mode").invoke(credentials).toString()),
                    "new app interprets old saved token as legacy");
        }
        Object settings = ui(() -> method(control, "openHistorySettings").invoke(control));
        click("验证已保存的连接");
        waitFor(
                () -> screen().contains("已连接 Mika"),
                "native verification uses the original retained legacy HTTP token");
        check(
                trap.acceptedMetadata.get() == 1 && trap.requests.get() == 1,
                "one authenticated read-only GET and zero POST during real upgrade");
        ui(
                () -> {
                    method(settings, "dismiss").invoke(settings);
                    return null;
                });
        if (mode.equals("legacy_seed")) keep = true;
        report.putString(
                "installed_version",
                activity.getPackageManager().getPackageInfo("local.ai.anywhere", 0).versionName);
        report.putInt("legacy_metadata_get_requests", trap.acceptedMetadata.get());
        report.putBoolean("old_http_configuration_verified", true);
    }

    private void realRecord(Bundle report) throws Exception {
        stage = "real_provider_completed_record";
        check(
                safeEmpty(prefs.getAll()) && fixture.getAll().isEmpty(),
                "record fixture does not replace existing connection");
        checkDenied(
                call("metadata", null, null), "record consent starts without prior authorization");
        previousChat = chats.getString("selected", "");
        ui(
                () -> {
                    method(chat, "open").invoke(chat);
                    method(chat, "newChat").invoke(chat);
                    return null;
                });
        chatId = (String) field(chat, "sessionId");
        owned = true;
        command("/Mika");
        waitRead();
        click("连接设置");
        trap = new Trap(0);
        method(credentials, "save", int.class, String.class, boolean.class)
                .invoke(credentials, trap.server.getLocalPort(), TOKEN, true);
        check(
                fixture.edit()
                        .putString("chat", chatId)
                        .putString("previous", previousChat)
                        .putInt("port", trap.server.getLocalPort())
                        .putString("cipher", prefs.getString("token", ""))
                        .commit(),
                "synthetic record client credentials privately owned");
        click("授权 Mika Dev 本机读取");
        awaitMika();
        click("允许只读连接");
        awaitReturn();
        waitFor(
                () -> "local_read".equals(prefs.getString("connection_mode", "")),
                "record browsing receives actual local consent");
        click("关闭");
        waitRead();
        Object listing = field(mikaUi, "listing");
        check(
                listing != null && ((java.util.List<?>) field(listing, "tasks")).size() == 1,
                "real persisted fixture is the sole public task");
        Object item = ((java.util.List<?>) field(listing, "tasks")).get(0);
        check(
                RECORD_ID.equals(field(item, "id")) && RECORD_GOAL.equals(field(item, "goal")),
                "real Provider list matches the exact isolated task identity");
        String history = field(chat, "history").toString();
        check(
                !field(chat, "transcript").toString().contains("LOCAL_READ_FIXTURE_34AA7234"),
                "task answer is not automatically imported by list");
        click("查看 Mika 任务：" + RECORD_ID);
        waitRead();
        String detail = ((TextView) field(mikaUi, "body")).getText().toString();
        check(
                detail.contains(RECORD_ID)
                        && detail.contains(RECORD_GOAL)
                        && detail.contains(RECORD_ANSWER),
                "normal detail page reads the exact real Provider final answer");
        check(
                detail.contains("未执行任何实际任务"),
                "synthetic unconfirmed status is not presented as a performed action");
        check(
                history.equals(field(chat, "history").toString())
                        && !field(chat, "transcript")
                                .toString()
                                .contains("LOCAL_READ_FIXTURE_34AA7234"),
                "preview alone does not alter transcript or model history");
        click("保存到当前对话");
        waitFor(
                () -> field(chat, "transcript").toString().contains("LOCAL_READ_FIXTURE_34AA7234"),
                "explicit save imports the real task answer into the original chat");
        check(
                history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
                "saved read-only result remains outside model history and preserves draft");
        check(
                chatId.equals(field(chat, "sessionId")),
                "result is delivered only to its original chat");
        report.putBoolean("real_persisted_synthetic_task_read", true);
        report.putBoolean("explicit_save_only_original_chat", true);
        report.putBoolean("synthetic_record_did_not_execute_a_task", true);
    }

    private void assertLegacyOwned() throws Exception {
        check(
                fixture.getInt("port", 0) >= 1024
                        && fixture.getInt("port", 0) == prefs.getInt("port", -1)
                        && fixture.getString("cipher", "").equals(prefs.getString("token", ""))
                        && TOKEN.equals(method(credentials, "token").invoke(credentials)),
                "exact private fake legacy credential ownership is required");
    }

    private void seed(Bundle report) throws Exception {
        check(
                safeEmpty(prefs.getAll()) && fixture.getAll().isEmpty(),
                "fixture does not replace existing credentials or test ownership");
        checkDenied(call("metadata", null, null), "before consent there is no local grant");
        previousChat = chats.getString("selected", "");
        ui(
                () -> {
                    method(chat, "open").invoke(chat);
                    method(chat, "newChat").invoke(chat);
                    return null;
                });
        chatId = (String) field(chat, "sessionId");
        owned = true;
        command("/Mika");
        waitRead();
        click("连接设置");
        trap = new Trap(0);
        method(credentials, "save", int.class, String.class, boolean.class)
                .invoke(credentials, trap.server.getLocalPort(), TOKEN, true);
        check(
                fixture.edit()
                        .putString("chat", chatId)
                        .putString("previous", previousChat)
                        .putInt("port", trap.server.getLocalPort())
                        .putString("cipher", prefs.getString("token", ""))
                        .commit(),
                "only synthetic fixture ownership is persisted privately");
        Map<String, ?> before = prefs.getAll();
        stage = "cancel_real_authorization";
        click("授权 Mika Dev 本机读取");
        awaitMika();
        node("允许本机只读连接？");
        click("取消");
        awaitReturn();
        check(
                before.equals(prefs.getAll()),
                "cancel leaves old connection and encrypted token unchanged");
        checkDenied(call("metadata", null, null), "cancel grants no metadata access");

        stage = "confirm_real_authorization";
        click("授权 Mika Dev 本机读取");
        awaitMika();
        node("允许本机只读连接？");
        check(
                screen().contains("AI Anywhere"),
                "real Mika consent identifies the requesting application");
        click("允许只读连接");
        awaitReturn();
        waitFor(
                () -> "local_read".equals(prefs.getString("connection_mode", "")),
                "successful nonce-bound result selects local read");
        check(
                before.get("token").equals(prefs.getString("token", "")),
                "local grant does not replace or expose legacy token");
        click("验证已保存的连接");
        waitFor(
                () -> screen().contains("已连接 Mika Dev · 本机只读 · 接口 v1"),
                "actual native metadata verification");
        readOnlyChecks(report);
        click("关闭");
        waitRead();
        check(field(mikaUi, "listing") != null, "normal chat task list uses real local Provider");
        check(
                ((java.util.List<?>) field(field(mikaUi, "listing"), "tasks")).isEmpty(),
                "real dedicated Mika has an empty public task list");
        String history = field(chat, "history").toString();
        closeMika();
        stage = "readonly_clock_not_submission";
        command("/Mika 查看闹钟");
        waitFor(
                () -> screen().contains("本机连接仅允许读取"),
                "local mode explains that creating clock tasks is not authorized");
        check(
                !screen().contains("交给 Mika"),
                "read-only connection offers no task submission button");
        click("返回对话");
        closeMika();
        check(
                history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
                "pairing and task browsing preserve original draft and model history");
        ui(
                () -> {
                    method(chat, "save").invoke(chat);
                    return null;
                });
        check(
                trap.requests.get() == 0,
                "confirmation and read-only clock refusal never use saved legacy HTTP");
        keep = true;
        report.putBoolean("cancel_does_not_grant_or_change_old_connection", true);
        report.putBoolean("real_consent_metadata_and_empty_list", true);
        if (mode.equals("seed")) report.putBoolean("seed_ready_for_both_process_restarts", true);
    }

    private void verify(Bundle report) throws Exception {
        chatId = fixture.getString("chat", "");
        previousChat = fixture.getString("previous", "");
        assertOwned();
        owned = true;
        trap = new Trap(fixture.getInt("port", 0));
        check(
                "local_read".equals(prefs.getString("connection_mode", "")),
                "connection choice survives process restart");
        check(chats.contains("chat:" + chatId), "owned original chat survives restart");
        ui(
                () -> {
                    chats.edit().putString("selected", chatId).commit();
                    method(chat, "open").invoke(chat);
                    return null;
                });
        check(
                chatId.equals(field(chat, "sessionId")) && DRAFT.equals(draft()),
                "same original chat and draft restored");
        String history = field(chat, "history").toString();
        stage = "read_after_both_process_restarts";
        readOnlyChecks(report);
        command("/Mika 任务");
        waitRead();
        check(
                field(mikaUi, "listing") != null,
                "normal native list works after Mika and caller process restart");
        click("连接设置");

        stage = "explicit_disconnect_preserves_grant_without_fallback";
        click("断开本机只读连接");
        waitFor(
                () -> "disconnected".equals(prefs.getString("connection_mode", "")),
                "explicit local disconnect is persisted");
        check(
                call("metadata", null, null).getBoolean("ok"),
                "disconnect does not falsely revoke the separate Mika authorization");
        click("验证已保存的连接");
        waitFor(
                () -> screen().contains("尚未选择 Mika 连接"),
                "disconnected state does not silently reuse retained token");
        click("管理或撤销本机授权");
        awaitMika();
        node("撤销只读授权");
        click("返回 AI Anywhere");
        awaitReturn();
        waitFor(
                () -> "local_read".equals(prefs.getString("connection_mode", "")),
                "explicit authorized return reconnects only local mode");

        stage = "revoke_in_real_mika";
        click("管理或撤销本机授权");
        awaitMika();
        node("撤销只读授权");
        click("撤销只读授权");
        awaitReturn();
        checkDenied(call("metadata", null, null), "revocation immediately blocks metadata");
        checkDenied(call("list", "20", null), "revocation immediately blocks task list");
        check(
                "local_read".equals(prefs.getString("connection_mode", "")),
                "revoke does not change selected channel to old token");
        click("验证已保存的连接");
        waitFor(
                () -> screen().contains("Mika 本机读取未获授权或已被撤销，请重新授权。"),
                "native check reports revoked access");
        click("关闭");
        waitRead();
        check(
                field(mikaUi, "listing") == null,
                "revoked task page has no stale successful listing");
        check(
                history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
                "restart/revoke keeps model history and composer isolated");
        report.putBoolean("grant_persists_across_both_process_restarts", true);
        report.putBoolean("disconnect_distinct_from_revoke", true);
        report.putBoolean("real_revoke_blocks_read_without_legacy_fallback", true);
    }

    private void readOnlyChecks(Bundle report) throws Exception {
        Bundle metadata = call("metadata", null, null);
        check(
                metadata.getBoolean("ok") && metadata.getInt("status") == 200,
                "real Provider returns metadata only after consent");
        JSONObject parsed = new JSONObject(metadata.getString("json"));
        check(
                parsed.getInt("api_version") == 1
                        && "local_read_only".equals(parsed.getString("access"))
                        && parsed.getJSONArray("capabilities").length() == 1
                        && "tasks_read".equals(parsed.getJSONArray("capabilities").getString(0)),
                "real public metadata retains protocol v1 shape");
        Bundle listing = call("list", "20", null);
        check(
                listing.getBoolean("ok") && listing.getInt("status") == 200,
                "real Provider task listing succeeds");
        check(
                new JSONObject(listing.getString("json")).getJSONArray("tasks").length() == 0,
                "only empty synthetic emulator task history is used");
        Bundle unknown = call("get", "11111111-1111-4111-8111-111111111111", null);
        check(
                !unknown.getBoolean("ok") && unknown.getInt("status") == 404,
                "fixed read of a missing synthetic task does not create it");
        for (String method : new String[] {"create", "cancel", "retry", "delete", "POST"})
            checkDenied(
                    call(method, null, null),
                    "write-like methods are not available on the fixed Provider");
        Bundle extras = new Bundle();
        extras.putBoolean("retry", true);
        checkDenied(call("metadata", null, extras), "metadata rejects arbitrary extras");
        check(
                new JSONObject(call("list", "20", null).getString("json"))
                                .getJSONArray("tasks")
                                .length()
                        == 0,
                "no task appeared before or after rejected mutation attempts");
        report.putBoolean("fixed_methods_only_no_tasks_created", true);
    }

    private Bundle call(String method, String arg, Bundle extras) {
        providerCalls++;
        return activity.getContentResolver().call(URI, method, arg, extras);
    }

    private void checkDenied(Bundle result, String why) {
        check(result != null && !result.getBoolean("ok") && result.getInt("status") >= 400, why);
    }

    private void assertOwned() throws Exception {
        check(
                !chatId.isEmpty()
                        && fixture.getInt("port", 0) >= 1024
                        && fixture.getInt("port", 0) == prefs.getInt("port", -1)
                        && fixture.getString("cipher", "").equals(prefs.getString("token", ""))
                        && TOKEN.equals(method(credentials, "token").invoke(credentials)),
                "cleanup or restart can touch only exact private synthetic credentials");
    }

    private void cleanup() throws Exception {
        if (fixture != null && fixture.getBoolean("legacy", false)) {
            assertLegacyOwned();
            method(credentials, "clear").invoke(credentials);
            check(
                    safeEmpty(prefs.getAll()),
                    "production clear removes upgrade fixture credentials");
            check(fixture.edit().clear().commit(), "private legacy upgrade fixture removed");
            return;
        }
        if (activity != null
                && fixture != null
                && fixture.contains("cipher")
                && call("metadata", null, null).getBoolean("ok")) {
            // The initial seed proved no grant existed; only this fixture's own consent is revoked.
            command("/Mika");
            waitRead();
            click("连接设置");
            click("管理或撤销本机授权");
            awaitMika();
            click("撤销只读授权");
            awaitReturn();
            checkDenied(
                    call("metadata", null, null),
                    "failure cleanup revokes only its own earlier explicit grant");
        }
        if (chat != null)
            ui(
                    () -> {
                        method(chat, "close").invoke(chat);
                        return null;
                    });
        if (fixture != null && fixture.contains("cipher")) {
            assertOwned();
            method(credentials, "clear").invoke(credentials);
            // This fixture may finish while local mode is selected; disconnect is a separate user
            // choice.
            if (!safeEmpty(prefs.getAll())) {
                Class<?> type =
                        activity.getClassLoader()
                                .loadClass("local.ai.anywhere.MikaCredentials$Mode");
                @SuppressWarnings({"rawtypes", "unchecked"})
                Object disconnected = Enum.valueOf((Class) type, "DISCONNECTED");
                method(credentials, "select", type).invoke(credentials, disconnected);
            }
            check(
                    safeEmpty(prefs.getAll()),
                    "production clear and explicit disconnect remove synthetic legacy credentials");
            check(fixture.edit().clear().commit(), "private fixture ownership removed");
        }
        if (chats != null && chatId != null) {
            JSONArray index = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
            for (int i = 0; i < index.length(); i++)
                if (!chatId.equals(index.getString(i))) kept.put(index.get(i));
            SharedPreferences.Editor edit =
                    chats.edit().remove("chat:" + chatId).putString("index", kept.toString());
            if (previousChat == null || previousChat.isEmpty()) edit.remove("selected");
            else edit.putString("selected", previousChat);
            check(
                    edit.commit(),
                    "only owned pairing chat removed and previous chat selection restored");
        }
    }

    private void command(String text) throws Exception {
        closeMika();
        ui(
                () -> {
                    ((EditText) field(chat, "input")).setText(text);
                    ((View) field(chat, "send")).performClick();
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    return null;
                });
    }

    private void closeMika() throws Exception {
        ui(
                () -> {
                    method(mikaUi, "close").invoke(mikaUi);
                    return null;
                });
    }

    private void waitRead() throws Exception {
        waitFor(
                () ->
                        ui(
                                () -> {
                                    Object page = field(mikaUi, "sheet");
                                    return page != null
                                            && ((android.app.Dialog) field(page, "dialog"))
                                                    .isShowing()
                                            && field(mikaUi, "reader") == null
                                            && field(mikaUi, "body") != null;
                                }),
                "native task list read completes");
    }

    private String draft() throws Exception {
        return ((EditText) field(chat, "input")).getText().toString();
    }

    private void awaitMika() throws Exception {
        waitFor(() -> MIKA.equals(activePackage()), "real Mika authorization is foreground");
    }

    private void awaitReturn() throws Exception {
        waitFor(
                () ->
                        "local.ai.anywhere".equals(activePackage())
                                && (Boolean) field(activity, "foreground"),
                "authorization returns to the original caller");
    }

    private String activePackage() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return root == null || root.getPackageName() == null
                ? ""
                : root.getPackageName().toString();
    }

    private void click(String text) {
        LocalAgentCalendarSmoke.click(this, text);
        assertions++;
    }

    private void node(String text) throws Exception {
        waitFor(() -> screen().contains(text), "native text: " + text);
    }

    private String screen() {
        StringBuilder text = new StringBuilder();
        ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root != null) pending.add(root);
        int count = 0;
        while (!pending.isEmpty() && count++ < 1500) {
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

    private static boolean safeEmpty(Map<String, ?> saved) {
        return saved.isEmpty()
                || saved.size() == 1 && "disconnected".equals(saved.get("connection_mode"));
    }

    private void waitFor(Callable<Boolean> condition, String why) throws Exception {
        long until = SystemClock.elapsedRealtime() + 12000;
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
        AtomicReference<Exception> error = new AtomicReference<>();
        runOnMainSync(
                () -> {
                    try {
                        result.set(action.call());
                    } catch (Exception failed) {
                        error.set(failed);
                    }
                });
        if (error.get() != null) throw error.get();
        return result.get();
    }

    private void check(boolean value, String why) {
        if (!value) throw new IllegalStateException(why);
        assertions++;
    }

    private static Object field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private static Method method(Object owner, String name, Class<?>... parameters)
            throws Exception {
        Method m = owner.getClass().getDeclaredMethod(name, parameters);
        m.setAccessible(true);
        return m;
    }

    private static final class Trap implements AutoCloseable {
        final ServerSocket server;
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger acceptedMetadata = new AtomicInteger();
        volatile boolean closed;

        Trap(int port) throws IOException {
            this(port, false);
        }

        Trap(int port, boolean allowMetadata) throws IOException {
            server = new ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"));
            server.setSoTimeout(200);
            Thread thread =
                    new Thread(
                            () -> {
                                while (!closed)
                                    try (Socket socket = server.accept()) {
                                        requests.incrementAndGet();
                                        socket.setSoTimeout(3000);
                                        String body = "", status = "403 Forbidden";
                                        if (allowMetadata) {
                                            java.io.BufferedReader input =
                                                    new java.io.BufferedReader(
                                                            new java.io.InputStreamReader(
                                                                    socket.getInputStream(),
                                                                    java.nio.charset
                                                                            .StandardCharsets
                                                                            .US_ASCII));
                                            boolean
                                                    valid =
                                                            "GET /api/v1 HTTP/1.1"
                                                                    .equals(input.readLine()),
                                                    authorized = false;
                                            for (int i = 0; i < 50; i++) {
                                                String line = input.readLine();
                                                if (line == null || line.isEmpty()) break;
                                                if (line.equals("Authorization: Bearer " + TOKEN))
                                                    authorized = true;
                                            }
                                            if (valid && authorized) {
                                                acceptedMetadata.incrementAndGet();
                                                status = "200 OK";
                                                body =
                                                        "{\"api_version\":1,\"capabilities\":[\"tasks_read\"]}";
                                            }
                                        }
                                        byte[] data =
                                                body.getBytes(
                                                        java.nio.charset.StandardCharsets.US_ASCII);
                                        socket.getOutputStream()
                                                .write(
                                                        ("HTTP/1.1 "
                                                                        + status
                                                                        + "\r\n"
                                                                        + "Content-Type:"
                                                                        + " application/json\r\n"
                                                                        + "Content-Length: "
                                                                        + data.length
                                                                        + "\r\n"
                                                                        + "Connection:"
                                                                        + " close\r\n\r\n")
                                                                .getBytes(
                                                                        java.nio.charset
                                                                                .StandardCharsets
                                                                                .US_ASCII));
                                        socket.getOutputStream().write(data);
                                    } catch (SocketTimeoutException expected) {
                                    } catch (IOException failure) {
                                        if (!closed) requests.incrementAndGet();
                                    }
                            },
                            "forbidden-legacy-http-trap");
            thread.setDaemon(true);
            thread.start();
        }

        public void close() {
            closed = true;
            try {
                server.close();
            } catch (IOException ignored) {
            }
        }
    }
}
