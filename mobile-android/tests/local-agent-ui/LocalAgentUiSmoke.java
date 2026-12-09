package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import org.json.JSONArray;
import org.json.JSONObject;

/** Fresh isolated-emulator acceptance. No relay, configured provider, Mika or application task. */
public final class LocalAgentUiSmoke extends Instrumentation {
    private String stage = "emulator_guard";
    private String recoveryMode;
    private String profileUpgrade;
    private int assertions;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        recoveryMode = args == null ? null : args.getString("recovery");
        profileUpgrade = args == null ? null : args.getString("profileUpgrade");
        start();
    }
    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            require(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Android SDK"), "isolated emulator required");
            Activity activity = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            require(!(Boolean) field(activity, "ready") && ((String) field(activity, "server")).isEmpty(), "fresh unconnected install required");
            Object local = field(activity, "localAgentUi");
            Object credentials = field(local, "credentials");
            if (profileUpgrade != null) {
                stage = "in_place_model_profile_upgrade_" + profileUpgrade;
                verifyProfileUpgrade(activity, local, credentials);
                report.putString("profileUpgrade", profileUpgrade);
                report.putString("installed_version",activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName);
                report.putBoolean("ok", true); report.putInt("assertions", assertions);
                finish(Activity.RESULT_OK, report); return;
            }
            if (recoveryMode != null) {
                verifyRecovery(activity, local, report);
                report.putBoolean("ok", true); report.putInt("assertions", assertions); finish(Activity.RESULT_OK, report); return;
            }
            require(method(credentials, "load").invoke(credentials) == null, "no real model configuration permitted");
            stage = "open_from_unconnected_home";
            ui(() -> {
                View entry = find(activity.getWindow().getDecorView(), "打开手机 Agent，无需连接电脑");
                require(entry != null && entry.isEnabled(), "offline entry visible"); entry.performClick(); return null;
            });
            Object chat = local;
            require(((Dialog) field(chat, "dialog")).isShowing(), "local chat opened");
            stage = "chat_actions_menu";
            Dialog actions = ui(() -> {
                View screen = ((Dialog) field(chat, "dialog")).getWindow().getDecorView();
                View tools = find(screen, "设备工具");
                require(tools != null && tools.isClickable() && tools.isShown(), "device tools accessible from the chat");
                Dialog menu = openChatActions(chat);
                View items = menu.getWindow().getDecorView();
                for (String label : new String[]{"新建", "对话", "打开手机任务中心", "打开本机消息队列", "技能与知识", "记忆与资料"})
                    require(findPrefix(items, label) != null, "named chat action available: " + label);
                return menu;
            });
            String initialId = (String) field(chat, "sessionId");
            Dialog conversation = (Dialog) field(chat, "dialog");
            awaitUi(() -> actions.getWindow().getDecorView().hasWindowFocus(), "chat menu receives window focus before back");
            require(getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
                    "system accepts back with the chat menu focused");
            awaitUi(() -> !actions.isShowing() && conversation.isShowing() && conversation.getWindow().getDecorView().hasWindowFocus(),
                    "back dismisses the menu and returns focus to the conversation");
            require(conversation == field(chat, "dialog") && initialId.equals(field(chat, "sessionId")), "back keeps the original conversation");
            ui(() -> {
                Dialog menu = openChatActions(chat);
                View newChat = find(menu.getWindow().getDecorView(), "新建");
                require(newChat != null && newChat.performClick(), "new local chat control works");
                require(!menu.isShowing() && !initialId.equals(field(chat, "sessionId")), "choosing new chat closes the menu and switches sessions");
                return null;
            });
            stage = "real_local_memory_without_model";
            ui(() -> {
                View screen = ((Dialog) field(chat, "dialog")).getWindow().getDecorView();
                View memoryPrompt = find(screen, "填入问题：可用内存");
                require(memoryPrompt != null && memoryPrompt.isShown() && memoryPrompt.performClick(), "empty chat offers a memory prompt");
                require("这台手机还剩多少内存".contentEquals(((EditText) field(chat, "input")).getText()),
                        "choosing a prompt creates an editable draft");
                require(!memoryPrompt.isShown() && !(Boolean) field(chat, "running") && ((JSONArray) field(chat, "transcript")).length() == 0,
                        "suggestions hide for an existing draft and wait for an explicit send");
                ((View) field(chat, "send")).performClick(); return null;
            });
            long deadline = SystemClock.uptimeMillis() + 10000;
            while (ui(() -> (Boolean) field(chat, "running")) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            waitForIdleSync();
            require(!(Boolean) field(chat, "running"), "sample finished");
            JSONArray transcript = (JSONArray) field(chat, "transcript");
            JSONObject reply = transcript.getJSONObject(transcript.length() - 1);
            require("assistant".equals(reply.getString("role")) && reply.getString("text").contains("运行内存：可用") && reply.getString("text").contains("GiB"), "actual device memory result rendered");
            require(((JSONArray) field(chat, "history")).length() == 2, "sample pair becomes local history");
            require(((EditText) field(chat, "input")).getText().toString().isEmpty(), "submitted draft cleared once");
            String savedId = (String) field(chat, "sessionId");
            stage = "reopen_persistent_conversation";
            ui(() -> { method(chat, "close").invoke(chat); return null; });
            Constructor<?> constructor = chat.getClass().getDeclaredConstructor(activity.getClass()); constructor.setAccessible(true);
            Object reopened = constructor.newInstance(activity);
            Field owner = activity.getClass().getDeclaredField("localAgentUi"); owner.setAccessible(true); owner.set(activity, reopened);
            ui(() -> { method(reopened, "open").invoke(reopened); return null; });
            require(savedId.equals(field(reopened, "sessionId")), "same local chat reopened");
            require(((JSONArray) field(reopened, "transcript")).length() == transcript.length(), "local messages restored");
            stage = "configuration_required_keeps_draft";
            ui(() -> {
                ((EditText) field(reopened, "input")).setText("帮我解释一下递归");
                ((View) field(reopened, "send")).performClick(); return null;
            });
            require(!(Boolean) field(reopened, "running"), "unconfigured free chat starts no runner");
            require("帮我解释一下递归".equals(((EditText) field(reopened, "input")).getText().toString()), "configuration prompt keeps draft");
            require(method(credentials, "load").invoke(credentials) == null, "opening form does not save credentials");
            stage = "share_draft_isolated_from_existing_chat";
            ui(() -> { method(reopened, "openWithDraft", String.class).invoke(reopened, "这是分享过来的文字"); return null; });
            require(!savedId.equals(field(reopened, "sessionId")), "sharing opens a distinct local chat");
            require("这是分享过来的文字".equals(((EditText) field(reopened, "input")).getText().toString()), "shared text remains editable");
            require(((JSONArray) field(reopened, "transcript")).length() == 0 && !(Boolean) field(reopened, "running"), "share never automatically sends");
            SharedPreferences prefs = activity.getSharedPreferences("local_agent_chats", 0);
            require("帮我解释一下递归".equals(new JSONObject(prefs.getString("chat:" + savedId, "{}")).getString("draft")), "previous draft retained");
            stage = "native_provider_settings_and_keystore";
            String[] labels = {"OpenAI 兼容", "OpenAI Responses", "Anthropic 原生", "Gemini 原生"};
            String[] providers = {"OPENAI_COMPATIBLE", "OPENAI_RESPONSES", "ANTHROPIC", "GEMINI"};
            String[] endpoints = {"https://openai-qa.invalid/v1", "https://responses-qa.invalid/v1", "https://anthropic-qa.invalid/v1", "https://generativelanguage.googleapis.com"};
            for (int i = 0; i < labels.length; i++) {
                final int choice = i;
                ui(() -> {
                    View header = ((Dialog) field(reopened, "dialog")).getWindow().getDecorView();
                    View model = findPrefix(header, choice == 0 ? "配置模型" : "模型设置，");
                    require(model != null && model.isShown() && model.performClick(), "model settings open directly from the chat header");
                    java.util.List<?> sheets = (java.util.List<?>) field(reopened, "sheets");
                    Object sheet = sheets.get(sheets.size() - 1);
                    Dialog settings = (Dialog) field(sheet, "dialog");
                    View decor = settings.getWindow().getDecorView();
                    View provider = find(decor, labels[choice]); require(provider != null, "explicit provider choice visible"); provider.performClick();
                    java.util.List<EditText> inputs = new java.util.ArrayList<>(); edits(decor, inputs);
                    require(inputs.size() == 4, "named model configuration fields");
                    inputs.get(0).setText("QA configuration");
                    inputs.get(1).setText(endpoints[choice]); inputs.get(2).setText("qa-model"); inputs.get(3).setText("qa-fake-key-never-sent");
                    find(decor, "保存模型").performClick();
                    require(!settings.isShowing(), "native provider save succeeded"); return null;
                });
                Object saved = method(credentials, "load").invoke(credentials);
                require(providers[i].equals(field(saved, "provider").toString()), "selected protocol persisted");
                require("qa-fake-key-never-sent".equals(field(saved, "apiKey")), "Android Keystore decrypts saved test key");
                require(field(saved, "endpoint").toString().startsWith(endpoints[i]), "endpoint normalized without redirecting provider");
            }
            stage = "select_and_remove_named_profiles";
            verifyProfileSwitch(reopened, credentials, endpoints[3]);
            ui(() -> {
                method(reopened, "openModelSettings").invoke(reopened);
                java.util.List<?> sheets = (java.util.List<?>) field(reopened, "sheets");
                Dialog settings = (Dialog) field(sheets.get(sheets.size()-1), "dialog");
                View clear = findPrefix(settings.getWindow().getDecorView(), "清除模型凭据");
                require(clear != null, "clear credentials control visible"); clear.performClick();
                confirmProfileRemoval(reopened); return null;
            });
            require(method(credentials, "load").invoke(credentials) == null, "test credentials removed through native action");
            stage = "visible_browser_entry_and_http_rejection";
            ui(() -> {
                View entry = find(((Dialog) field(reopened, "dialog")).getWindow().getDecorView(), "设备工具");
                require(entry != null, "device tools entry visible"); entry.performClick();
                java.util.List<?> sheets = (java.util.List<?>) field(reopened, "sheets");
                Dialog tools = (Dialog) field(sheets.get(sheets.size()-1), "dialog");
                View browser = findPrefix(tools.getWindow().getDecorView(), "浏览网页");
                require(browser != null, "visible browser action exists"); browser.performClick(); return null;
            });
            require(awaitNode("带回聊天") != null && awaitNode("书签") != null, "browser shows explicit return and bookmarks actions");
            AccessibilityNodeInfo address = awaitNode("网址或必应搜索词");
            require(address != null, "browser address input visible");
            Bundle value = new Bundle(); value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "http://fixture.invalid/");
            require(address.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value), "address entered through native field");
            require(awaitNode("打开").performAction(AccessibilityNodeInfo.ACTION_CLICK), "open action clicked");
            require(awaitNode("请输入完整的 HTTPS 地址。") != null, "non-HTTPS navigation rejected before loading");
            require(awaitNode("关闭").performAction(AccessibilityNodeInfo.ACTION_CLICK), "browser closed by user control");
            waitForIdleSync();
            require("这是分享过来的文字".equals(((EditText) field(reopened, "input")).getText().toString()), "opening browser does not replace current draft");
            stage = "native_encrypted_memory_and_explicit_selection";
            verifyMemory(activity, reopened, prefs);
            stage = "actual_image_read_to_draft_no_network";
            verifyImage(activity, reopened, prefs);
            stage = "actual_two_page_pdf_preview_and_manual_draft";
            verifyPdf(activity, reopened, prefs);
            ui(() -> { method(reopened, "close").invoke(reopened); return null; });
            report.putBoolean("ok", true); report.putInt("assertions", assertions);
            report.putString("scope", "offline UI; memory sample; four protocols/Keystore; encrypted memory; own PNG/PDF actual decode/preview; invalid endpoint failure retry; no remote model/task success");
            finish(Activity.RESULT_OK, report);
        } catch (Throwable failure) {
            report.putBoolean("ok", false); report.putString("stage", stage);
            if (failure instanceof CheckFailed) report.putString("check", failure.getMessage());
            if (failure.getStackTrace().length > 0) report.putString("location", failure.getStackTrace()[0].toString());
            report.putString("error", failure.getClass().getSimpleName()); report.putInt("assertions", assertions);
            finish(Activity.RESULT_CANCELED, report);
        }
    }
    private static final String RECOVERY_KEY = "isolated-recovery-fixture-only";

    private void verifyProfileUpgrade(Activity activity, Object local, Object credentials) throws Exception {
        final String secret = "qa-upgrade-token-never-sent";
        final String model = "qa-upgrade-model";
        final String chat = "qa-profile-upgrade";
        Class<?> type = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
        Object queue = field(local, "queue");
        SharedPreferences prefs = activity.getSharedPreferences("local_agent_model", 0);
        SharedPreferences upgrade = activity.getSharedPreferences("qa_model_upgrade", 0);
        if ("seed".equals(profileUpgrade)) {
            require(method(credentials, "load").invoke(credentials) == null, "fresh emulator credential slot");
            Constructor<?> constructor = type.getDeclaredConstructor(String.class, String.class, String.class);
            constructor.setAccessible(true);
            Object config = constructor.newInstance("https://profile-fixture.invalid", model, secret);
            method(credentials, "save", type).invoke(credentials, config);
            boolean legacy = prefs.contains("configuration");
            Object saved = method(credentials,"load").invoke(credentials);
            require(legacy || prefs.contains("profiles"), "previous application persisted encrypted configuration in its own format");
            require(upgrade.edit().putString("sourceVersion", activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName)
                    .putBoolean("legacy",legacy).putString("profileId",legacy?"legacy-model":(String)field(saved,"profileId")).commit(),"upgrade fixture identity recorded without credentials");
            method(queue, "enqueue", String.class, String.class, type, java.util.List.class, java.util.List.class)
                    .invoke(queue, chat, "QA queued before upgrade", legacy?config:saved, java.util.Collections.emptyList(), java.util.Collections.emptyList());
            return;
        }
        require("verify".equals(profileUpgrade), "recognized upgrade operation");
        Object saved = method(credentials, "load").invoke(credentials);
        require(saved != null && model.equals(field(saved, "model")) && secret.equals(field(saved, "apiKey")), "upgrade reads existing Android Keystore credentials");
        require(!upgrade.getString("sourceVersion","").isEmpty(),"actual previous installed version recorded");
        require(upgrade.getString("profileId","").equals(field(saved,"profileId")) && !prefs.contains("configuration"), "same migrated or named profile active after in-place install");
        Object roles = method(credentials, "snapshot").invoke(credentials);
        require("FOLLOW_MAIN".equals(field(roles, "visionMode").toString()), "pre-role configuration upgrades to follow-main without changing selection");
        Object vision = method(credentials, "loadVision").invoke(credentials);
        require(vision != null && field(saved, "profileId").equals(field(vision, "profileId")), "old model remains the default image model after upgrade");
        Object item = ((java.util.List<?>) method(queue, "list", String.class).invoke(queue, chat)).get(0);
        require((Boolean)method(item, "matches", type).invoke(item, saved), "queue written by previous APK recognizes the active profile after upgrade");
        Object other = method(saved, "withProfile", String.class).invoke(saved, "other-fixture");
        require(!(Boolean)method(item, "matches", type).invoke(item, other), "same route in another profile cannot claim the legacy message");
        require(!prefs.getAll().toString().contains(secret) && !prefs.getAll().toString().contains(model), "private Android preferences retain ciphertext only");
        method(queue, "remove", item.getClass()).invoke(queue, item);
        method(credentials, "clear").invoke(credentials);
        require(upgrade.edit().clear().commit(),"removed upgrade identity fixture");
        require(method(credentials, "load").invoke(credentials) == null, "removed owned upgrade fixture");
    }

    private void confirmProfileRemoval(Object local) throws Exception {
        View button = find(latest(local).getWindow().getDecorView(), "删除配置");
        require(button != null && button.performClick(), "confirm deletion of only the selected fixture profile");
    }

    private void verifyProfileSwitch(Object local, Object credentials, String endpoint) throws Exception {
        Object first = method(credentials, "load").invoke(credentials);
        String firstId = (String)field(first, "profileId");
        ui(() -> {
            method(local, "openModelSettings").invoke(local);
            tapAction(local, "管理模型配置");
            tapAction(local, "添加模型配置");
            find(latest(local).getWindow().getDecorView(), "Gemini 原生").performClick();
            java.util.List<EditText> inputs = new java.util.ArrayList<>();
            edits(latest(local).getWindow().getDecorView(), inputs);
            inputs.get(0).setText("QA second");
            inputs.get(1).setText(endpoint);
            inputs.get(2).setText("qa-model");
            inputs.get(3).setText("qa-other-account-key");
            tapAction(local, "保存模型");
            return null;
        });
        Object second = method(credentials, "load").invoke(credentials);
        require(!firstId.equals(field(second, "profileId")) && "qa-other-account-key".equals(field(second, "apiKey")),
                "new configuration selected with its own credential for the same model and service");
        ui(() -> {
            tapAction(local, "模型配置：QA configuration");
            tapAction(local, "使用这个配置");
            return null;
        });
        Object again = method(credentials, "load").invoke(credentials);
        require(firstId.equals(field(again, "profileId")) && "qa-fake-key-never-sent".equals(field(again, "apiKey")),
                "selecting first configuration brings back only that account's key");
        ui(() -> {
            tapAction(local, "模型配置：QA second");
            tapAction(local, "删除这项配置");
            confirmProfileRemoval(local);
            tapAction(local, "关闭");
            return null;
        });
        require(firstId.equals(field(method(credentials, "load").invoke(credentials), "profileId")),
                "removal of inactive configuration leaves selected account usable");
    }

    private void tapAction(Object local, String label) throws Exception {
        View decor = latest(local).getWindow().getDecorView();
        View button = findPrefix(decor, label);
        if (button == null) button = find(decor, label);
        require(button != null && button.performClick(), "press native configuration action " + label);
    }
    private static final String RECOVERY_ANSWER = "恢复后已使用保存的内存结果，并补查本机型号。";
    private void verifyRecovery(Activity activity, Object local, Bundle report) throws Exception {
        require("seed".equals(recoveryMode) || "verify".equals(recoveryMode) || "discard".equals(recoveryMode), "known recovery fixture mode required");
        Object credentials = field(local, "credentials"), checkpointStore = field(local, "checkpoints");
        Object config = method(credentials, "load").invoke(credentials);
        SharedPreferences fixturePrefs = activity.getSharedPreferences("local_agent_recovery_qa", 0);
        javax.net.ssl.SSLSocketFactory previous = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory();
        javax.net.ssl.SSLContext tls = recoveryTls();
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
        boolean keepSeed = false;
        String session = null;
        try {
            if ("seed".equals(recoveryMode)) require(config == null, "seed must not replace real credentials");
            else require(config != null && RECOVERY_KEY.equals(field(config, "apiKey")), "restore uses only own persisted fixture credentials");
            int port = config == null ? 0 : new java.net.URI(field(config, "endpoint").toString()).getPort();
            try (java.net.ServerSocket server = tls.getServerSocketFactory().createServerSocket()) {
                server.setReuseAddress(true); server.bind(new java.net.InetSocketAddress("127.0.0.1", port)); server.setSoTimeout(12000);
                if ("seed".equals(recoveryMode)) {
                    Class<?> type = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                    Constructor<?> constructor = type.getDeclaredConstructor(String.class, String.class, String.class); constructor.setAccessible(true);
                    config = constructor.newInstance("https://127.0.0.1:" + server.getLocalPort(), "recovery-fixture", RECOVERY_KEY);
                    method(credentials, "save", type).invoke(credentials, config);
                }
                ui(() -> {
                    find(activity.getWindow().getDecorView(), "打开手机 Agent，无需连接电脑").performClick();
                    if ("seed".equals(recoveryMode)) {
                        View newChat = find(openChatActions(local).getWindow().getDecorView(), "新建");
                        require(newChat != null && newChat.performClick(), "seed session created through the chat menu");
                    }
                    return null;
                });
                session = (String) field(local, "sessionId");
                if (!"seed".equals(recoveryMode)) {
                    require(session.equals(fixturePrefs.getString("session", "")), "same chat reopened after process restart");
                    Object recovery = field(local, "recovery");
                    require(recovery != null && ((Integer) field(recovery, "completedTools")) == 1, "one completed tool recovered from encrypted checkpoint");
                    require(((View) field(local, "recoveryPanel")).getVisibility() == View.VISIBLE, "recovery choice visibly presented");
                    require(!(Boolean) field(local, "running"), "restarting never automatically resumes");
                    server.setSoTimeout(350);
                    try (java.net.Socket unexpected = server.accept()) { throw new IllegalStateException("restart must not auto-contact model"); }
                    catch (java.net.SocketTimeoutException expected) { require(true, "no model request before explicit recovery choice"); }
                    server.setSoTimeout(12000);
                }
                if ("discard".equals(recoveryMode)) {
                    stage = "discard_recovery_without_request";
                    ui(() -> {
                        ((EditText) field(local, "input")).setText("保留这份新草稿");
                        ((View) field(local, "abandonTask")).performClick();
                        find(latest(local).getWindow().getDecorView(), "放弃任务").performClick(); return null;
                    });
                    server.setSoTimeout(800);
                    try (java.net.Socket unexpected = server.accept()) { throw new IllegalStateException("discard must not contact model"); }
                    catch (java.net.SocketTimeoutException expected) { require(true, "discard makes zero model requests"); }
                    require(method(checkpointStore, "load", String.class).invoke(checkpointStore, session) == null, "discard removes only task checkpoint");
                    require("保留这份新草稿".equals(((EditText) field(local, "input")).getText().toString()), "discard keeps new draft");
                    require(field(local, "recovery") == null && !(Boolean) field(local, "running"), "discard closes recovery without running");
                } else {
                    final boolean seed = "seed".equals(recoveryMode);
                    java.util.concurrent.atomic.AtomicReference<Throwable> fixtureFailure = new java.util.concurrent.atomic.AtomicReference<>();
                    Thread fixture = new Thread(() -> {
                        try { recoveryExchange(server, seed, 0); recoveryExchange(server, seed, 1); }
                        catch (Throwable error) { fixtureFailure.set(error); }
                    }, "local-agent-recovery-fixture"); fixture.start();
                    stage = seed ? "checkpoint_after_first_tool" : "resume_after_process_restart";
                    ui(() -> {
                        if (seed) {
                            ((EditText) field(local, "input")).setText("/排查 手机卡顿，先读取内存再核对型号");
                            ((View) field(local, "send")).performClick();
                        } else {
                            ((EditText) field(local, "input")).setText("恢复期间保留的新草稿");
                            ((View) field(local, "continueTask")).performClick();
                        }
                        return null;
                    });
                    fixture.join(28000);
                    if (fixtureFailure.get() != null) throw new IllegalStateException("recovery fixture", fixtureFailure.get());
                    require(!fixture.isAlive(), "expected local HTTPS exchanges completed");
                    long deadline = SystemClock.uptimeMillis() + 6000;
                    while (ui(() -> (Boolean) field(local, "running")) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
                    waitForIdleSync(); require(!(Boolean) field(local, "running"), "task stopped or completed after exchange");
                    if (seed) {
                        Object snapshot = method(checkpointStore, "load", String.class).invoke(checkpointStore, session);
                        require(snapshot != null && ((Integer) field(snapshot, "completedTools")) == 1, "actual completed tool durably checkpointed before failed model request");
                        require((Boolean) method(snapshot, "canResume").invoke(snapshot), "interrupted safe boundary can resume");
                        require(((View) field(local, "continueTask")).getVisibility() == View.VISIBLE, "continue control visible after failure");
                        byte[] encrypted = java.nio.file.Files.readAllBytes(new java.io.File(activity.getNoBackupFilesDir(), "local-agent-tasks/" + session + ".bin").toPath());
                        String stored = new String(encrypted, java.nio.charset.StandardCharsets.UTF_8);
                        require(!stored.contains("MemTotal") && !stored.contains("手机卡顿") && !stored.contains(RECOVERY_KEY), "actual Android checkpoint contains no plaintext tool result, question, or credential");
                        fixturePrefs.edit().putString("session", session).commit(); keepSeed = true;
                    } else {
                        JSONArray transcript = (JSONArray) field(local, "transcript");
                        require(RECOVERY_ANSWER.equals(transcript.getJSONObject(transcript.length()-1).optString("text")), "real resumed model reply displayed in same chat");
                        require(method(checkpointStore, "load", String.class).invoke(checkpointStore, session) == null, "completion persisted chat before removing checkpoint");
                        require(field(local, "recovery") == null, "recovery controls cleared after completed turn");
                        require("恢复期间保留的新草稿".equals(((EditText) field(local, "input")).getText().toString()), "continuation and completion preserve new draft");
                    }
                    report.putInt("https_requests", 2); report.putInt("new_device_reads", 1);
                }
            }
            report.putString("recovery", recoveryMode);
        } finally {
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(previous);
            if (!keepSeed) {
                Object saved = method(credentials, "load").invoke(credentials);
                if (saved != null && RECOVERY_KEY.equals(field(saved, "apiKey"))) method(credentials, "clear").invoke(credentials);
                if (session != null) method(checkpointStore, "discard", String.class).invoke(checkpointStore, session);
                fixturePrefs.edit().clear().commit();
            }
        }
    }
    private javax.net.ssl.SSLContext recoveryTls() throws Exception {
        java.security.KeyStore store = java.security.KeyStore.getInstance("PKCS12");
        char[] password = "fixture-only".toCharArray();
        try (java.io.InputStream input = getContext().getAssets().open("loopback-test.p12")) { store.load(input, password); }
        javax.net.ssl.KeyManagerFactory keys = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()); keys.init(store, password);
        final java.security.cert.X509Certificate certificate = (java.security.cert.X509Certificate) store.getCertificate("fixture");
        javax.net.ssl.X509TrustManager pinned = new javax.net.ssl.X509TrustManager() {
            public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String auth) throws java.security.cert.CertificateException { throw new java.security.cert.CertificateException(); }
            public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String auth) throws java.security.cert.CertificateException {
                if (chain.length != 1 || !certificate.equals(chain[0])) throw new java.security.cert.CertificateException();
            }
            public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[]{certificate}; }
        };
        javax.net.ssl.SSLContext result = javax.net.ssl.SSLContext.getInstance("TLS");
        result.init(keys.getKeyManagers(), new javax.net.ssl.TrustManager[]{pinned}, null); return result;
    }
    private void recoveryExchange(java.net.ServerSocket server, boolean seed, int round) throws Exception {
        try (java.net.Socket socket = server.accept()) {
            socket.setSoTimeout(7000);
            java.io.InputStream input = new java.io.BufferedInputStream(socket.getInputStream());
            require(httpLine(input).equals("POST /v1/chat/completions HTTP/1.1"), "fixed local chat completion endpoint used");
            int length = -1; boolean authorized = false;
            for (String header; !(header = httpLine(input)).isEmpty();) {
                String[] values = header.split(":", 2);
                if ("Content-Length".equalsIgnoreCase(values[0])) length = Integer.parseInt(values[1].trim());
                if ("Authorization".equalsIgnoreCase(values[0])) authorized = ("Bearer " + RECOVERY_KEY).equals(values[1].trim());
            }
            require(authorized && length > 0 && length < 240000, "only isolated fake credential and bounded body accepted");
            byte[] bytes = new byte[length]; new java.io.DataInputStream(input).readFully(bytes);
            JSONObject request = new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
            JSONArray messages = request.getJSONArray("messages");
            int firstResults = 0, secondResults = 0;
            for (int i = 0; i < messages.length(); i++) {
                JSONObject item = messages.getJSONObject(i);
                if (!"tool".equals(item.optString("role"))) continue;
                if ("recovery-first".equals(item.optString("tool_call_id"))) {
                    firstResults++; require(item.optString("content").matches("(?s).*MemTotal:\\s+[1-9][0-9]+ kB.*"), "real first device result retained");
                }
                if ("recovery-second".equals(item.optString("tool_call_id"))) {
                    secondResults++; require(item.optString("content").contains(Build.MODEL), "real second device result received");
                }
            }
            require(firstResults == (seed && round == 0 ? 0 : 1), "first completed tool result appears exactly once");
            require(secondResults == (!seed && round == 1 ? 1 : 0), "second tool only executed in continued task");
            boolean interrupted = seed && round == 1;
            JSONObject message = new JSONObject().put("role", "assistant").put("content", !seed && round == 1 ? RECOVERY_ANSWER : "");
            if (round == 0) {
                String query = seed ? "cat /proc/meminfo | head -n 1" : "getprop ro.product.model";
                message.put("tool_calls", new JSONArray().put(new JSONObject().put("id", seed ? "recovery-first" : "recovery-second").put("type", "function")
                        .put("function", new JSONObject().put("name", "read_diagnostic_query").put("arguments", new JSONObject().put("query", query).toString()))));
            }
            byte[] body = (interrupted ? "{\"error\":\"fixture interruption\"}" : new JSONObject().put("choices", new JSONArray().put(new JSONObject().put("message", message)
                    .put("finish_reason", round == 0 ? "tool_calls" : "stop"))).toString()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.io.OutputStream output = socket.getOutputStream();
            output.write(("HTTP/1.1 " + (interrupted ? "503 Service Unavailable" : "200 OK") + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            output.write(body); output.flush();
        }
    }
    private static String httpLine(java.io.InputStream input) throws Exception {
        java.io.ByteArrayOutputStream text = new java.io.ByteArrayOutputStream();
        for (;;) { int c = input.read(); if (c < 0) throw new java.io.EOFException(); if (c == 10) break; if (c != 13) text.write(c); if (text.size() > 8192) throw new java.io.IOException("HTTP fixture line too long"); }
        return text.toString("US-ASCII");
    }
    private void verifyMemory(Activity activity, Object local, SharedPreferences prefs) throws Exception {
        Object memoryUi = field(local, "memory");
        String title = "UI QA 记忆 " + SystemClock.uptimeMillis();
        String body = "QA_ONLY_PRIVATE_MEMORY_CONTENT";
        ui(() -> {
            View entry = findPrefix(openChatActions(local).getWindow().getDecorView(), "记忆与资料");
            require(entry != null, "native personal memory entry visible"); entry.performClick();
            View manager = findPrefix(latest(memoryUi).getWindow().getDecorView(), "管理记忆与资料");
            require(manager != null, "memory manager reachable from current chat"); manager.performClick();
            find(latest(memoryUi).getWindow().getDecorView(), "添加记忆或资料").performClick();
            java.util.List<EditText> inputs = new java.util.ArrayList<>(); edits(latest(memoryUi).getWindow().getDecorView(), inputs);
            require(inputs.size() == 3, "native memory title, content and optional search tags inputs");
            inputs.get(0).setText(title); inputs.get(1).setText(body);
            find(latest(memoryUi).getWindow().getDecorView(), "保存到本机").performClick();
            require(findPrefix(latest(memoryUi).getWindow().getDecorView(), "记忆 · " + title) != null, "memory saved through native editor");
            require(((java.util.Set<?>) field(local, "selectedMemory")).isEmpty(), "saving memory does not select or send it");
            find(latest(memoryUi).getWindow().getDecorView(), "返回选择").performClick();
            View choose = find(latest(memoryUi).getWindow().getDecorView(), "记忆 · " + title);
            require(choose != null, "saved memory offered for explicit selection"); choose.performClick();
            find(latest(memoryUi).getWindow().getDecorView(), "用于当前对话").performClick(); return null;
        });
        java.util.Set<?> selected = (java.util.Set<?>) field(local, "selectedMemory");
        require(selected.size() == 1, "explicit selection applies to current chat");
        JSONObject persisted = new JSONObject(prefs.getString("chat:" + field(local, "sessionId"), "{}"));
        require(persisted.getJSONArray("memory").length() == 1 && !persisted.toString().contains(body), "chat persists memory ID without decrypted content");
        byte[] encrypted = java.nio.file.Files.readAllBytes(new java.io.File(activity.getFilesDir(), "local-agent-memory/memory.bin").toPath());
        String storage = new String(encrypted, java.nio.charset.StandardCharsets.ISO_8859_1);
        require(!storage.contains(title) && !storage.contains(body), "actual Android Keystore file contains no plaintext title or body");
        Object library = field(memoryUi, "memory");
        String id = selected.iterator().next().toString();
        require(method(library, "context", java.util.Set.class).invoke(library, selected).toString().contains(body), "selected content decrypts through production context method");
        ui(() -> {
            method(memoryUi, "openManager").invoke(memoryUi);
            findPrefix(latest(memoryUi).getWindow().getDecorView(), "记忆 · " + title).performClick();
            findPrefix(latest(memoryUi).getWindow().getDecorView(), "忘记这条内容").performClick();
            find(latest(memoryUi).getWindow().getDecorView(), "忘记").performClick();
            method(memoryUi, "close").invoke(memoryUi); return null;
        });
        require(method(library, "context", java.util.Set.class).invoke(library, java.util.Collections.singleton(id)).toString().isEmpty(), "forget action excludes selected deleted memory on next request");
        require(!(Boolean) field(local, "running"), "memory management sends no model request");
    }
    private void verifyImage(Activity activity, Object local, SharedPreferences prefs) throws Exception {
        ContentValues details = new ContentValues();
        details.put(MediaStore.Images.Media.DISPLAY_NAME, "local-agent-ui-qa-" + SystemClock.uptimeMillis() + ".png");
        details.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        details.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AIAnywhereQa");
        details.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = activity.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, details);
        require(uri != null, "only a newly generated MediaStore test item created");
        try {
            Bitmap original = Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888); original.eraseColor(Color.rgb(24, 128, 64));
            try (java.io.OutputStream output = activity.getContentResolver().openOutputStream(uri)) {
                require(original.compress(Bitmap.CompressFormat.PNG, 100, output), "generated test PNG written");
            } finally { original.recycle(); }
            ContentValues published = new ContentValues(); published.put(MediaStore.Images.Media.IS_PENDING, 0);
            activity.getContentResolver().update(uri, published, null, null);
            ui(() -> {
                Field owner = local.getClass().getDeclaredField("imagePickerSession"); owner.setAccessible(true); owner.set(local, field(local, "sessionId"));
                require((Boolean) method(local, "onActivityResult", int.class, int.class, Intent.class)
                        .invoke(local, 0x2731, Activity.RESULT_OK, new Intent().setData(uri)), "image picker result routed to local chat"); return null;
            });
            long deadline = SystemClock.uptimeMillis() + 10000;
            while (ui(() -> field(local, "imageRead")) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            waitForIdleSync();
            Object selected = field(local, "selectedImage"); require(selected != null, "real content URI decoded into image draft");
            byte[] jpeg = (byte[]) field(((java.util.List<?>) field(selected, "images")).get(0), "jpeg");
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            require(bounds.outWidth == 1600 && bounds.outHeight == 800 && "image/jpeg".equals(bounds.outMimeType), "real PNG converted to bounded JPEG");
            require(jpeg.length <= 2 * 1024 * 1024, "output obeys image byte limit");
            require(((View) field(local, "imageRow")).getVisibility() == View.VISIBLE, "native preview visible before sending");
            require(!(Boolean) field(local, "running"), "selecting an image does not send it");
            String encoded = java.util.Base64.getEncoder().encodeToString(jpeg);
            require(!prefs.getString("chat:" + field(local, "sessionId"), "{}").contains(encoded), "unsent image bytes absent from persisted chat");
            java.io.File[] leftovers = activity.getCacheDir().listFiles((dir, name) -> name.startsWith("local-agent-photo-"));
            require(leftovers != null && leftovers.length == 0, "temporary source image cleaned after decode");
            ui(() -> {
                method(local, "onActivityResult", int.class, int.class, Intent.class).invoke(local, 0x2731, Activity.RESULT_CANCELED, null);
                require(field(local, "selectedImage") == selected, "canceling picker keeps prior image draft");
                View remove = find(((Dialog) field(local, "dialog")).getWindow().getDecorView(), "移除图片");
                require(remove != null, "native image remove action visible"); remove.performClick(); return null;
            });
            require(field(local, "selectedImage") == null && ((View) field(local, "imageRow")).getVisibility() == View.GONE, "remove action discards image and preview");
            stage = "real_invalid_endpoint_failure_preserves_only_unchanged_draft";
            ui(() -> {
                Field owner = local.getClass().getDeclaredField("imagePickerSession"); owner.setAccessible(true); owner.set(local, field(local, "sessionId"));
                method(local, "onActivityResult", int.class, int.class, Intent.class).invoke(local, 0x2731, Activity.RESULT_OK, new Intent().setData(uri)); return null;
            });
            deadline = SystemClock.uptimeMillis() + 10000;
            while (ui(() -> field(local, "imageRead")) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            verifyImageFailure(local);
        } finally {
            require(activity.getContentResolver().delete(uri, null, null) == 1, "own generated MediaStore item cleaned");
        }
    }
    private void verifyImageFailure(Object local) throws Exception {
        Object originalImage = field(local, "selectedImage");
        require(originalImage != null, "actual image available for failure retry check");
        ui(() -> {
            method(local, "openModelSettings").invoke(local);
            Dialog settings = latest(local); View decor = settings.getWindow().getDecorView();
            find(decor, "OpenAI 兼容").performClick();
            java.util.List<EditText> inputs = new java.util.ArrayList<>(); edits(decor, inputs);
            inputs.get(0).setText("QA failure");
            inputs.get(1).setText("https://local-agent-ui-failure.invalid/v1");
            inputs.get(2).setText("qa-no-service"); inputs.get(3).setText("qa-fake-key-never-sent");
            find(decor, "保存模型").performClick();
            ((EditText) field(local, "input")).setText("请描述这张测试图片");
            ((View) field(local, "send")).performClick(); return null;
        });
        waitForFailure(local);
        require(field(local, "selectedImage") == originalImage, "actual failed request restores same in-memory image");
        require("请描述这张测试图片".equals(((EditText) field(local, "input")).getText().toString()), "actual failed request restores original text");
        int afterFirst = ((JSONArray) field(local, "transcript")).length();
        SystemClock.sleep(150); waitForIdleSync();
        require(((JSONArray) field(local, "transcript")).length() == afterFirst, "failure callback records result once");
        ui(() -> {
            ((View) field(local, "send")).performClick();
            ((EditText) field(local, "input")).setText("这是一份新的未发送草稿"); return null;
        });
        waitForFailure(local);
        require("这是一份新的未发送草稿".equals(((EditText) field(local, "input")).getText().toString()), "late failure keeps newly edited draft");
        require(field(local, "selectedImage") == null, "late failure does not insert old image into new draft");
        ui(() -> {
            method(local, "openModelSettings").invoke(local);
            findPrefix(latest(local).getWindow().getDecorView(), "清除模型凭据").performClick();
            confirmProfileRemoval(local); return null;
        });
        require(method(field(local, "credentials"), "load").invoke(field(local, "credentials")) == null, "failure fixture credentials cleared");
    }
    private void waitForFailure(Object local) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 30000;
        while (ui(() -> (Boolean) field(local, "running")) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        waitForIdleSync();
        require(!(Boolean) field(local, "running"), "reserved invalid endpoint finishes with failure");
        JSONArray transcript = (JSONArray) field(local, "transcript");
        require("error".equals(transcript.getJSONObject(transcript.length()-1).optString("role")), "production failure rendered in conversation");
    }
    private void verifyPdf(Activity activity, Object local, SharedPreferences prefs) throws Exception {
        String draft = ((EditText) field(local, "input")).getText().toString();
        ui(() -> {
            method(local, "openTools").invoke(local);
            View entry = findPrefix(latest(local).getWindow().getDecorView(), "阅读 PDF");
            require(entry != null, "native PDF action visible"); entry.performClick(); return null;
        });
        long openedBy = SystemClock.uptimeMillis() + 10000;
        boolean pickerVisible = false;
        do {
            android.view.accessibility.AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            pickerVisible = root != null && String.valueOf(root.getPackageName()).endsWith(".documentsui");
            if (!pickerVisible) SystemClock.sleep(50);
        } while (!pickerVisible && SystemClock.uptimeMillis() < openedBy);
        require(pickerVisible, "system PDF picker is the foreground window before pressing Back");
        // DocumentsUI may remember a nested folder visited by an earlier picker. Back first climbs
        // that provider's directory tree. Wait for each actual window transition before another Back;
        // a cached accessibility root can outlive the picker and otherwise dismiss the chat beneath it.
        for (int step = 0; step < 12; step++) {
            if (ui(() -> (Boolean) field(activity, "foreground") || !(Boolean) field(field(local,"pdf"),"picking"))) break;
            android.view.accessibility.AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root == null || !String.valueOf(root.getPackageName()).endsWith(".documentsui")) break;
            try {
                getUiAutomation().executeAndWaitForEvent(
                        () -> require(getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK), "Android picker accepts Back"),
                        event -> event.getEventType() == android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                                || event.getEventType() == android.view.accessibility.AccessibilityEvent.TYPE_WINDOWS_CHANGED, 4000);
            } catch (java.util.concurrent.TimeoutException sameWindowFolderNavigation) {
                // Folder navigation can change contents without changing the DocumentsUI window.
            }
            getUiAutomation().waitForIdle(300, 4000);
        }
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (!ui(() -> (Boolean) field(activity, "foreground")) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        waitForIdleSync();
        require((Boolean) field(activity, "foreground"), "chat foreground after PDF picker cancel");
        require(field(local,"input") != null, "PDF cancel preserves the original chat dialog");
        require(draft.equals(((EditText) field(local, "input")).getText().toString()), "PDF picker cancel leaves draft unchanged");
        ContentValues details = new ContentValues();
        details.put(MediaStore.Downloads.DISPLAY_NAME, "local-agent-ui-qa-" + SystemClock.uptimeMillis() + ".pdf");
        details.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
        details.put(MediaStore.Downloads.RELATIVE_PATH, "Download/AIAnywhereQa");
        details.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details);
        require(uri != null, "only self-generated test PDF created");
        try {
            android.graphics.pdf.PdfDocument source = new android.graphics.pdf.PdfDocument();
            try {
                android.graphics.pdf.PdfDocument.Page first = source.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(800, 600, 1).create());
                first.getCanvas().drawColor(Color.WHITE); android.graphics.Paint paint = new android.graphics.Paint(); paint.setColor(Color.BLACK); paint.setTextSize(36);
                first.getCanvas().drawText("AI Anywhere generated QA page one", 30, 70, paint); source.finishPage(first);
                android.graphics.pdf.PdfDocument.Page second = source.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(800, 600, 2).create());
                Bitmap scanned = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888); scanned.eraseColor(Color.rgb(25, 60, 220));
                second.getCanvas().drawBitmap(scanned, null, new android.graphics.Rect(0, 0, 800, 600), null);
                source.finishPage(second); scanned.recycle();
                try (java.io.OutputStream output = activity.getContentResolver().openOutputStream(uri)) { source.writeTo(output); }
            } finally { source.close(); }
            ContentValues published = new ContentValues(); published.put(MediaStore.Downloads.IS_PENDING, 0); activity.getContentResolver().update(uri, published, null, null);
            Object pdf = field(local, "pdf");
            ui(() -> {
                Field picking = pdf.getClass().getDeclaredField("picking"); picking.setAccessible(true); picking.set(pdf, true);
                require((Boolean) method(local, "onActivityResult", int.class, int.class, Intent.class).invoke(local, 0x2732, Activity.RESULT_OK, new Intent().setData(uri)), "accepted test PDF routed through production activity result"); return null;
            });
            waitForPdf(pdf);
            require((Integer) field(field(pdf, "document"), "pageCount") == 2, "actual PdfRenderer recognizes both pages");
            require((Integer) field(pdf, "currentPage") == 0 && field(pdf, "rendered") != null, "first page preview rendered");
            require(field(local, "selectedImage") == null && !(Boolean) field(local, "running"), "preview alone neither attaches nor sends");
            ui(() -> { ((View) field(pdf, "next")).performClick(); return null; });
            waitForPdf(pdf);
            require((Integer) field(pdf, "currentPage") == 1, "next action renders second page");
            Object rendered = field(pdf, "rendered"); byte[] jpeg = (byte[]) field(rendered, "jpeg");
            Bitmap page = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length); int center = page.getPixel(page.getWidth()/2, page.getHeight()/2); page.recycle();
            require(Color.blue(center) > Color.red(center) + 100, "image-only PDF page actually rendered to JPEG");
            ui(() -> {
                ((View) field(pdf, "selectPage")).performClick();
                ((View) field(pdf, "previous")).performClick(); return null;
            });
            waitForPdf(pdf);
            Object firstPage = field(pdf, "rendered");
            ui(() -> {
                Dialog preview = (Dialog) field(field(pdf, "sheet"), "dialog");
                find(preview.getWindow().getDecorView(), "选中当前页").performClick();
                find(preview.getWindow().getDecorView(), "取消选中当前页").performClick();
                require("已选第 2 页".contentEquals(((TextView) field(pdf,"selectionLabel")).getText()), "deselection preserves remaining pages");
                find(preview.getWindow().getDecorView(), "选中当前页").performClick();
                require("已选第 1、2 页".contentEquals(((TextView) field(pdf,"selectionLabel")).getText()), "selection is in document order");
                find(preview.getWindow().getDecorView(), "将选中页加入草稿").performClick(); return null;
            });
            java.util.List<?> attached = (java.util.List<?>) field(field(local, "selectedImage"), "images");
            require(attached.size() == 2 && attached.get(0) == firstPage && attached.get(1) == rendered && field(pdf, "document") == null,
                    "both real images transferred in source page order and cached PDF closed");
            require(draft.equals(((EditText) field(local, "input")).getText().toString()) && !(Boolean) field(local, "running"), "chosen PDF page preserves existing text and stays unsent");
            require(!prefs.getString("chat:" + field(local, "sessionId"), "{}").contains(java.util.Base64.getEncoder().encodeToString(jpeg)), "PDF page image bytes absent from persisted chat");
            java.io.File[] leftovers = activity.getCacheDir().listFiles((dir, name) -> name.startsWith("local-agent-pdf-"));
            require(leftovers != null && leftovers.length == 0, "PDF temporary source deleted after accepting page");
        } finally { require(activity.getContentResolver().delete(uri, null, null) == 1, "own test PDF cleaned"); }
    }
    private void waitForPdf(Object pdf) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (ui(() -> field(pdf, "task")) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        waitForIdleSync(); require(field(pdf, "task") == null && field(pdf, "rendered") != null, "PDF render completed successfully");
    }
    static Dialog openChatActions(Object chat) throws Exception {
        View screen = ((Dialog) field(chat, "dialog")).getWindow().getDecorView();
        View more = find(screen, "更多操作");
        if (more == null || !more.isShown() || !more.performClick()) throw new CheckFailed("chat menu button unavailable");
        Dialog menu = latest(chat);
        if (!menu.isShowing()) throw new CheckFailed("chat menu did not open");
        return menu;
    }
    private static Dialog latest(Object owner) throws Exception {
        java.util.List<?> sheets = (java.util.List<?>) field(owner, "sheets");
        return (Dialog) field(sheets.get(sheets.size()-1), "dialog");
    }
    private static final class CheckFailed extends IllegalStateException { CheckFailed(String why) { super(why); } }
    private synchronized void require(boolean value, String why) { if (!value) throw new CheckFailed(why); assertions++; }
    private static Object field(Object object, String name) throws Exception { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object); }
    private static Method method(Object object, String name, Class<?>... args) throws Exception { Method method = object.getClass().getDeclaredMethod(name, args); method.setAccessible(true); return method; }
    private <T> T ui(Callable<T> action) throws Exception {
        Object[] value = new Object[1]; Exception[] error = new Exception[1];
        runOnMainSync(() -> { try { value[0] = action.call(); } catch (Exception failure) { error[0] = failure; } });
        if (error[0] != null) throw error[0];
        @SuppressWarnings("unchecked") T result = (T) value[0]; return result;
    }
    private void awaitUi(Callable<Boolean> condition, String description) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (!ui(condition) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
        require(ui(condition), description);
    }
    private static View find(View view, String label) {
        if (view.getContentDescription() != null && label.contentEquals(view.getContentDescription())) return view;
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View child = find(((ViewGroup) view).getChildAt(i), label); if (child != null) return child;
        }
        return null;
    }
    private static View findPrefix(View view, String label) {
        if (view.getContentDescription() != null && view.getContentDescription().toString().startsWith(label) && view.isClickable()) return view;
        if (view instanceof ViewGroup) for (int i=0;i<((ViewGroup)view).getChildCount();i++) {
            View match=findPrefix(((ViewGroup)view).getChildAt(i),label);if(match!=null)return match;
        }
        return null;
    }
    private static void edits(View view, java.util.List<EditText> result) {
        if(view instanceof EditText)result.add((EditText)view);
        else if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)edits(((ViewGroup)view).getChildAt(i),result);
    }
    private AccessibilityNodeInfo awaitNode(String label) {
        for(int attempt=0;attempt<20;attempt++) {
            AccessibilityNodeInfo node=findNode(getUiAutomation().getRootInActiveWindow(),label);
            if(node!=null)return node;
            SystemClock.sleep(100);
        }
        return null;
    }
    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node,String label) {
        if(node==null)return null;
        if((node.getText()!=null&&label.contentEquals(node.getText()))
                ||(node.getContentDescription()!=null&&label.contentEquals(node.getContentDescription()))
                ||(node.getHintText()!=null&&label.contentEquals(node.getHintText())))return node;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo match=findNode(node.getChild(i),label);if(match!=null)return match;}
        return null;
    }
}
