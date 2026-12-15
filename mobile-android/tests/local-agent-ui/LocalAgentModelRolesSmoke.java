package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

/**
 * Native role selection and actual image/PDF routing, using only generated content and pinned TLS.
 */
public final class LocalAgentModelRolesSmoke extends Instrumentation {
    private static final String PREFS = "local_agent_roles_qa";
    private static final String KEY = "isolated-model-roles-fixture-key";
    private static final String MAIN = "role-main-a",
            VISION = "role-vision-b",
            OTHER = "role-main-c",
            GEMINI = "role-vision-g";
    private static final String MAIN_NAME = "QA 主 A",
            VISION_NAME = "QA 视觉 B",
            OTHER_NAME = "QA 主 C",
            GEMINI_NAME = "QA 视觉 G";
    private static final String ACTIVE_ROW = "模型配置：" + MAIN_NAME + "，当前使用";
    private static final String SIGNATURE = "qa-vision-only-private-signature";
    private static final String GEMINI_SIGNATURE = "qa-gemini-only-private-signature";
    private static final String DRAFT = "模型分工测试保留的独立草稿";
    private static final String RECOVERY = "QA 视觉配置恢复点", QUEUED = "QA 重启后的文字队列";
    private static final String RECOVERED = "QA 视觉恢复完成", QUEUE_DONE = "QA 队列重启完成";
    private final AtomicInteger assertions = new AtomicInteger();
    private final Set<String> ownedProfiles = new LinkedHashSet<>();
    private String mode = "all", stage = "guard", mainId, visionId, otherId, session;
    private Activity activity;
    private Object chat, credentials;
    private Class<?> configType, visionMode;
    private SharedPreferences fixturePrefs;
    private Fixture fixture;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        if (args != null) mode = args.getString("roles", "all");
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        SSLSocketFactory original = HttpsURLConnection.getDefaultSSLSocketFactory();
        boolean keepSeed = false;
        try {
            boolean device = DeviceQa.isolated(this);
            if (device) check("files".equals(mode) || "picker".equals(mode) || "settings".equals(mode), "device fixture required");
            else LocalAgentCalendarSmoke.guard(this);
            check(
                    device || "all".equals(mode) || "seed".equals(mode) || "verify".equals(mode),
                    "known role QA mode");
            fixturePrefs = getTargetContext().getSharedPreferences(PREFS, 0);
            SSLContext tls = ChatModelFixture.tls(getContext());
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            int port = "verify".equals(mode) ? fixturePrefs.getInt("port", 0) : 0;
            if ("verify".equals(mode)) check(port > 1024, "only recorded own fixture may resume");
            fixture = new Fixture(tls, port);
            fixture.start(); // Observe any erroneous automatic startup request before the Activity
            // exists.
            activity = device ? DeviceQa.launch(this, false)
                    : startActivitySync(
                            new Intent(Intent.ACTION_MAIN)
                                    .setClassName(
                                            "local.ai.anywhere", "local.ai.anywhere.MainActivity")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = field(activity, "localAgentUi");
            credentials = field(chat, "credentials");
            configType =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.LocalAgentRunner$Config");
            visionMode =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.LocalAgentCredentials$VisionMode");
            check(
                    !(Boolean) field(activity, "ready")
                            && ((String) field(activity, "server")).isEmpty(),
                    "isolated app has no connected real account");
            if ("verify".equals(mode)) {
                restoreOwnedFixture();
                verifyRestart();
                report.putBoolean("restart_roles_queue_checkpoint", true);
            } else {
                check(
                        profiles().isEmpty() && fixturePrefs.getAll().isEmpty(),
                        "never replace an existing model or an unfinished role fixture");
                check("FOLLOW_MAIN".equals(roleMode()), "old/default role follows the main model");
                mainId = addProfile(MAIN_NAME, MAIN, false, true);
                visionId = addProfile(VISION_NAME, VISION, true, false);
                if ("all".equals(mode)) {
                    otherId = addProfile(OTHER_NAME, OTHER, false, false);
                    addProfile(GEMINI_NAME, GEMINI, false, false);
                }
                ui(
                        () -> {
                            method(chat, "open").invoke(chat);
                            method(chat, "newChat").invoke(chat);
                            return null;
                        });
                session = (String) field(chat, "sessionId");
                if (device && "settings".equals(mode)) {
                    verifySettings(report);
                } else if (device) {
                    verifyDeviceFiles(report);
                } else if ("seed".equals(mode)) {
                    chooseRoles(null, "使用独立配置", VISION_NAME, true);
                    seedCheckpointAndQueue();
                    check(
                            fixturePrefs
                                    .edit()
                                    .putInt("port", fixture.server.getLocalPort())
                                    .putString("main", mainId)
                                    .putString("vision", visionId)
                                    .putString("session", session)
                                    .commit(),
                            "owned restart fixture metadata persisted");
                    quiet("seeding a checkpoint and pending queue never sends");
                    keepSeed = true;
                    report.putBoolean("restart_fixture_seeded", true);
                } else {
                    verifyRouting();
                    report.putBoolean("native_role_save_cancel", true);
                    report.putBoolean("image_pdf_vision_tool_round_trip", true);
                    report.putBoolean("text_main_without_old_image_or_signature", true);
                    report.putBoolean("off_and_deleted_profile_preserve_draft", true);
                    report.putBoolean("changed_main_keeps_explicit_vision", true);
                    report.putBoolean("text_queue_uses_main", true);
                }
            }
            fixture.healthy();
            check(fixture.steps.isEmpty(), "all expected actual requests completed");
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            report.putString("stage", stage);
            if (fixture != null && fixture.failure.get() != null)
                report.putString("fixture_error", fixture.failure.get().toString());
            for (int i = 0; error != null && i < 5; i++, error = error.getCause())
                report.putString("error_" + i, error.toString());
        } finally {
            if (!keepSeed)
                try {
                    cleanup();
                } catch (Exception error) {
                    report.putBoolean("ok", false);
                    report.putString("cleanup_error", error.toString());
                }
            if (fixture != null) {
                fixture.close();
                report.putInt("https_requests", fixture.requests.get());
                report.putInt("main_a_requests", fixture.mainRequests.get());
                report.putInt("vision_b_requests", fixture.visionRequests.get());
                report.putInt("main_c_requests", fixture.otherRequests.get());
                report.putInt("gemini_requests", fixture.geminiRequests.get());
            }
            HttpsURLConnection.setDefaultSSLSocketFactory(original);
        }
        report.putString("roles", mode);
        report.putInt("assertions", assertions.get());
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void verifyRouting() throws Exception {
        stage = "role_form_cancel_then_save";
        setDraft(DRAFT);
        chooseRoles(null, "使用独立配置", VISION_NAME, false);
        check(
                "FOLLOW_MAIN".equals(roleMode()) && DRAFT.equals(draft()),
                "cancel leaves role and chat draft unchanged");
        chooseRoles(null, "使用独立配置", VISION_NAME, true);
        check(
                "PROFILE".equals(roleMode()) && visionId.equals(visionProfile()),
                "explicit native Save selects B");
        quiet("changing role assignments is a local operation");
        stage = "plain_text_main_a";
        expect(MAIN, "QA 第一条普通文字", 0, "", true, false);
        expect(MAIN, "QA 第一条普通文字", 0, "QA 主模型首轮", false, true);
        send("QA 第一条普通文字", "QA 主模型首轮");
        stage = "selected_image_vision_b_and_actual_tool";
        attachImage();
        check(
                ((TextView) field(chat, "attachmentLabel")).getText().toString().contains(VISION_NAME)
                        && ((TextView) field(chat, "attachmentLabel"))
                                .getText()
                                .toString()
                                .contains(VISION),
                "selected attachment visibly names the exact visual recipient before Send");
        expect(VISION, "QA 请看这张合成图片", 1, "", true, false);
        expect(VISION, "QA 请看这张合成图片", 1, "QA 视觉和时钟工具完成", false, true);
        send("QA 请看这张合成图片", "QA 视觉和时钟工具完成");
        check(
                field(chat, "selectedAttachment") == null,
                "successful image turn consumes only its draft attachment");
        stage = "next_text_returns_to_a";
        expect(MAIN, "QA 下一条只发普通文字", 0, "QA 已回主模型", false, false);
        send("QA 下一条只发普通文字", "QA 已回主模型");
        stage = "two_real_pdf_pages_to_b";
        attachPdf();
        expect(VISION, "QA 请看这两页合成文档", 2, "QA 两页文档完成", false, false);
        send("QA 请看这两页合成文档", "QA 两页文档完成");
        stage = "pending_text_queue_uses_main";
        queueMessage("QA 视觉分工后的文字待办", method(credentials, "load").invoke(credentials));
        setDraft(DRAFT);
        expect(MAIN, "QA 视觉分工后的文字待办", 0, "QA 主模型队列完成", false, false);
        startQueue("QA 主模型队列完成");
        check(DRAFT.equals(draft()), "queue preserves the separate unsent composer draft");
        stage = "completed_foreign_tool_history_to_gemini_and_back";
        chooseRoles(null, "使用独立配置", GEMINI_NAME, true);
        attachImage();
        expect(GEMINI, "QA 请用另一原生协议看图", 1, "", true, false);
        expect(GEMINI, "QA 请用另一原生协议看图", 1, "QA Gemini 图文工具完成", false, true);
        send("QA 请用另一原生协议看图", "QA Gemini 图文工具完成");
        expect(MAIN, "QA Gemini 后继续普通文字", 0, "QA Gemini 后回到主模型", false, false);
        send("QA Gemini 后继续普通文字", "QA Gemini 后回到主模型");
        stage = "change_main_without_changing_visual_target";
        chooseRoles(OTHER_NAME, "使用独立配置", VISION_NAME, true);
        expect(OTHER, "QA 更换后的普通文字", 0, "QA 新主模型完成", false, false);
        send("QA 更换后的普通文字", "QA 新主模型完成");
        attachImage();
        expect(VISION, "QA 更换主模型后仍发视觉配置", 1, "QA 视觉配置仍正确", false, false);
        send("QA 更换主模型后仍发视觉配置", "QA 视觉配置仍正确");
        stage = "off_preserves_unsent_image_and_text";
        attachImage();
        setDraft(DRAFT);
        Object image = field(chat, "selectedAttachment");
        String history = field(chat, "history").toString();
        chooseRoles(null, "关闭图片与 PDF", null, true);
        check(
                ((TextView) field(chat, "attachmentLabel")).getText().toString().contains("关闭"),
                "existing attachment visibly changes to disabled before Send");
        clickSend();
        quiet("OFF rejects image transmission");
        check(
                image == field(chat, "selectedAttachment")
                        && DRAFT.equals(draft())
                        && history.equals(field(chat, "history").toString()),
                "OFF retains attachment, draft and history");
        stage = "deleted_visual_profile_never_falls_back";
        chooseRoles(null, "使用独立配置", VISION_NAME, true);
        check(
                ((TextView) field(chat, "attachmentLabel")).getText().toString().contains(VISION_NAME)
                        && ((TextView) field(chat, "attachmentLabel"))
                                .getText()
                                .toString()
                                .contains(VISION),
                "re-enabling the visual role updates the unsent attachment recipient");
        ui(
                () -> {
                    method(field(chat, "modelProfiles"), "open")
                            .invoke(field(chat, "modelProfiles"));
                    return null;
                });
        click("模型配置：" + VISION_NAME);
        click("删除这项配置");
        click("删除配置");
        closeModels();
        check(
                "OFF".equals(roleMode())
                        && method(credentials, "loadVision").invoke(credentials) == null,
                "deleting dedicated profile atomically disables image routing");
        clickSend();
        quiet("deleted visual target does not silently use main");
        check(
                image == field(chat, "selectedAttachment") && DRAFT.equals(draft()),
                "deleted target keeps retry draft");
        stage = "explicit_follow_main_restores_image_use";
        chooseRoles(null, "使用主模型", null, true);
        quiet("re-enabling follows main only after another explicit Send");
        expect(OTHER, DRAFT, 1, "QA 显式主模型图文完成", false, false);
        send(DRAFT, "QA 显式主模型图文完成");
        check(
                fixture.requests.get() == 13,
                "exact routing request count with zero blocked attempts");
    }

    private void restoreOwnedFixture() throws Exception {
        mainId = fixturePrefs.getString("main", "");
        visionId = fixturePrefs.getString("vision", "");
        session = fixturePrefs.getString("session", "");
        check(
                !mainId.isEmpty() && !visionId.isEmpty() && !session.isEmpty(),
                "recorded restart ownership required");
        for (Object profile : profiles()) {
            String id = (String) field(profile, "id");
            Object config = field(profile, "config");
            check(
                    (id.equals(mainId) || id.equals(visionId))
                            && (KEY + "-" + field(config, "model")).equals(field(config, "apiKey")),
                    "restart only loads owned synthetic profiles");
            ownedProfiles.add(id);
        }
        check(ownedProfiles.size() == 2, "both seeded profiles survived process death");
    }

    private void seedCheckpointAndQueue() throws Exception {
        chooseRoles(VISION_NAME, "使用独立配置", VISION_NAME, true);
        Object visual = method(credentials, "loadVision").invoke(credentials);
        Object checkpoints = field(chat, "checkpoints");
        Class<?> snapshot =
                activity.getClassLoader()
                        .loadClass("local.ai.anywhere.LocalAgentCheckpoint$Snapshot");
        Method save =
                method(
                        checkpoints,
                        "save",
                        snapshot,
                        JSONArray.class,
                        String.class,
                        String.class,
                        String.class,
                        int.class,
                        int.class,
                        int.class,
                        String.class);
        Object point =
                method(checkpoints, "begin", String.class, String.class, configType)
                        .invoke(checkpoints, session, RECOVERY, visual);
        JSONArray history =
                new JSONArray().put(new JSONObject().put("role", "user").put("content", RECOVERY));
        point = save.invoke(checkpoints, point, history, "READY", "", "", 1, 0, 0, "");
        history.put(
                new JSONObject()
                        .put("role", "assistant")
                        .put("content", "")
                        .put(
                                "tool_calls",
                                new JSONArray()
                                        .put(
                                                new JSONObject()
                                                        .put("id", "role-recovery-clock")
                                                        .put("type", "function")
                                                        .put(
                                                                "function",
                                                                new JSONObject()
                                                                        .put("name", "read_clock")
                                                                        .put("arguments", "{}")))));
        point =
                save.invoke(
                        checkpoints,
                        point,
                        history,
                        "TOOL_RUNNING",
                        "read_clock",
                        "role-recovery-clock",
                        1,
                        1,
                        0,
                        "");
        history.put(
                new JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", "role-recovery-clock")
                        .put("content", java.time.ZonedDateTime.now().toString()));
        save.invoke(checkpoints, point, history, "TOOL_DONE", "", "", 1, 1, 1, "");
        chooseRoles(MAIN_NAME, "使用独立配置", VISION_NAME, true);
        queueMessage(QUEUED, method(credentials, "load").invoke(credentials));
        ui(
                () -> {
                    method(chat, "addRow", String.class, String.class)
                            .invoke(chat, "user", RECOVERY);
                    ((JSONObject) field(chat, "session")).put("pending", true);
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    method(chat, "save").invoke(chat);
                    return null;
                });
        check(
                "PROFILE".equals(roleMode()) && visionId.equals(visionProfile()),
                "seed persisted independent visual role");
    }

    private void verifyRestart() throws Exception {
        stage = "restored_roles_no_auto_request";
        check(
                "PROFILE".equals(roleMode())
                        && visionId.equals(visionProfile())
                        && mainId.equals(
                                field(
                                        method(credentials, "load").invoke(credentials),
                                        "profileId")),
                "main and visual assignments persisted independently across force-stop");
        ui(
                () -> {
                    method(chat, "open").invoke(chat);
                    return null;
                });
        waitFor(
                () -> session.equals(field(chat, "sessionId")) && field(chat, "recovery") != null,
                "original chat and genuine encrypted checkpoint reopened");
        quiet("opening restored conversation never executes checkpoint or queue");
        check(DRAFT.equals(draft()) && queueItems().size() == 1, "draft and pending queue persist");
        stage = "visual_role_does_not_authorize_old_main_checkpoint";
        ui(
                () -> {
                    check(
                            ((View) field(chat, "continueTask")).performClick(),
                            "attempt old-main checkpoint continue");
                    return null;
                });
        quiet("a profile assigned only to vision cannot resume an old main-model task");
        check(
                field(chat, "recovery") != null
                        && !(Boolean) field(chat, "running")
                        && DRAFT.equals(draft()),
                "wrong current main keeps checkpoint and draft without HTTP");
        chooseRoles(VISION_NAME, "使用独立配置", VISION_NAME, true);
        stage = "explicit_original_main_checkpoint_resume";
        expect(VISION, RECOVERY, 0, RECOVERED, false, true);
        ui(
                () -> {
                    check(
                            ((View) field(chat, "continueTask")).performClick(),
                            "explicit checkpoint continue");
                    return null;
                });
        completed(RECOVERED);
        check(DRAFT.equals(draft()), "visual checkpoint resume preserves independent draft");
        stage = "restored_text_queue_still_main";
        chooseRoles(MAIN_NAME, "使用独立配置", VISION_NAME, true);
        expect(MAIN, QUEUED, 0, QUEUE_DONE, false, false);
        startQueue(QUEUE_DONE);
        check(
                DRAFT.equals(draft()) && queueItems().isEmpty(),
                "restored text queue commits exactly once");
        check(
                fixture.requests.get() == 2,
                "restart required two explicit actions and two HTTP requests");
    }

    private void chooseRoles(String main, String modeLabel, String visual, boolean save)
            throws Exception {
        ui(
                () -> {
                    method(chat, "openModelSettings").invoke(chat);
                    return null;
                });
        click("模型分工");
        if (main != null) {
            click("选择主模型");
            click("主模型配置：" + main);
        }
        click(modeLabel);
        if (visual != null) {
            click("选择图片与 PDF 配置");
            click("图片与 PDF 配置：" + visual);
        }
        click(save ? "保存分工" : "取消");
        closeModels();
    }

    private String addProfile(String name, String model, boolean anthropic, boolean active)
            throws Exception {
        Class<?> provider =
                activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Provider");
        Constructor<?> constructor =
                configType.getDeclaredConstructor(
                        provider, String.class, String.class, String.class);
        constructor.setAccessible(true);
        Object config =
                constructor.newInstance(
                        enumValue(
                                provider,
                                GEMINI.equals(model)
                                        ? "GEMINI"
                                        : anthropic ? "ANTHROPIC" : "OPENAI_COMPATIBLE"),
                        "https://127.0.0.1:"
                                + fixture.server.getLocalPort()
                                + (GEMINI.equals(model)
                                        ? "/v1beta/models/" + GEMINI + ":generateContent"
                                        : anthropic ? "/v1/messages" : "/v1/chat/completions"),
                        model,
                        KEY + "-" + model);
        Object profile =
                method(
                                credentials,
                                "saveProfile",
                                String.class,
                                String.class,
                                configType,
                                boolean.class)
                        .invoke(credentials, null, name, config, active);
        String id = (String) field(profile, "id");
        ownedProfiles.add(id);
        return id;
    }

    private void verifySettings(Bundle report) throws Exception {
        stage = "model_settings_open_close";
        setDraft("切换设置后保留的草稿");
        ArrayList<Long> chatOpens = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            ui(() -> {
                method(chat, "close").invoke(chat);
                long start = SystemClock.elapsedRealtimeNanos();
                method(chat, "open").invoke(chat);
                chatOpens.add((SystemClock.elapsedRealtimeNanos() - start) / 1000);
                return null;
            });
            waitFor(() -> ui(() -> {
                TextView entry = (TextView) field(chat, "modelButton");
                return entry.hasWindowFocus() && MAIN_NAME.contentEquals(entry.getText());
            }), "current model restored on chat entry");
        }
        report.putString("chatOpenUs", chatOpens.toString());
        verifyChatEntryWithoutKey(report);
        View button = (View) field(chat, "modelButton");
        Object profiles = field(chat, "modelProfiles");
        List<?> owned = (List<?>) field(profiles, "owned");
        ArrayList<Long> opens = new ArrayList<>(), times = new ArrayList<>();
        ArrayList<Long> clicks = new ArrayList<>(), firstRows = new ArrayList<>(), channelsReady = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            AtomicLong firstRowUs = new AtomicLong();
            AtomicLong channelUs = new AtomicLong();
            long start = SystemClock.elapsedRealtimeNanos();
            View panel = ui(() -> {
                long clickStart = SystemClock.elapsedRealtimeNanos();
                boolean handled = button.performClick();
                clicks.add((SystemClock.elapsedRealtimeNanos() - clickStart) / 1000);
                check(handled, "open model settings");
                View root = (View) field(owned.get(0), "panel");
                // Sample on frame boundaries, independently of the instrumentation polling interval.
                root.postOnAnimation(new Runnable() {
                    public void run() {
                        if (!root.isAttachedToWindow()) return;
                        long elapsed = SystemClock.elapsedRealtimeNanos() - clickStart;
                        if (channelUs.get() == 0 && channelReady(root)) channelUs.set(elapsed / 1000);
                        if (activeRowReady(root)) firstRowUs.set(elapsed / 1000);
                        else if (elapsed < TimeUnit.SECONDS.toNanos(15)) root.postOnAnimation(this);
                    }
                });
                return root;
            });
            waitForIdleSync();
            waitFor(() -> ui(panel::hasWindowFocus), "settings got focus");
            opens.add((SystemClock.elapsedRealtimeNanos() - start) / 1000000);
            waitFor(() -> firstRowUs.get() > 0, "active model row is interactive");
            check(channelUs.get() > 0, "relay entry available by the time the profile list is ready");
            channelsReady.add(channelUs.get());
            firstRows.add(firstRowUs.get());
            ui(() -> ((View) field(owned.get(0), "secondary")).performClick());
            waitFor(() -> ui(button::hasWindowFocus), "chat regained focus");
        }
        report.putString("openMs", opens.toString());
        report.putString("clickUs", clicks.toString());
        report.putString("firstRowUs", firstRows.toString());
        report.putString("channelUs", channelsReady.toString());
        verifyBlockedRead(report, button, profiles, owned);
        stage = "model_settings_search";
        // Supply only a model-list response. No credentials or network for the simulated relay.
        Object relay = field(activity, "localAgentRelay");
        JSONArray channels = new JSONArray();
        for (int i = 0; i < 2; i++) {
            JSONArray models = new JSONArray();
            for (int n = 0; n < 32; n++) models.put("demo-" + n);
            channels.put(new JSONObject().put("id", i == 0 ? "pc-model:qa" : "qa-api")
                    .put("name", i == 0 ? "演示电脑" : "演示通道").put("provider", i == 0 ? "antigravity" : "codex")
                    .put("protocol", "OPENAI_COMPATIBLE").put("online", i == 0).put("models", models));
        }
        try {
            View root = simulatedPicker(profiles, relay, owned, channels);
            EditText search = (EditText) ui(() -> find(root, "搜索 AI Anywhere 模型"));
            String[] queries = {"d","de","dem","demo","demo-","demo-3","demo-31","none","电脑","通道",""};
            for (int pass = 0; pass < 3; pass++) {
                for (String q : queries) {
                    long duration = ui(() -> {
                        long start = SystemClock.elapsedRealtimeNanos();
                        search.setText(q);
                        return (SystemClock.elapsedRealtimeNanos() - start) / 1000;
                    });
                    times.add(duration);
                    waitForIdleSync();
                    ui(() -> {
                        check(visible(root, "演示电脑 · demo-31") == "演示电脑 demo-31 antigravity".contains(q),
                                "filtered computer model");
                        check(visible(root, "演示通道 · demo-31") == "演示通道 demo-31 codex".contains(q),
                                "filtered API model");
                        check(visible(root, "没有匹配的模型，请清空搜索词重试。") == q.equals("none"), "empty filter");
                        return null;
                    });
                }
            }
            report.putString("filterUs", times.toString());
            Collections.sort(times);
            report.putLong("medianUs", times.get(times.size() / 2));
            report.putLong("p95Us", times.get((int) Math.ceil(times.size() * .95) - 1));
            DeviceQa.capture(this, root, "model-settings");
            report.putBoolean("agyAlias", ui(() -> {
                search.setText("AGY");
                boolean match = visible(root, "演示电脑 · demo-31") && !visible(root, "演示通道 · demo-31");
                search.setText("antigravity");
                check(visible(root, "演示电脑 · demo-31"), "provider name remains searchable");
                search.setText("");
                return match;
            }));
            check(report.getBoolean("agyAlias"), "agy finds a computer with a custom name");
            stage = "model_switch";
            method(credentials, "setVision", visionMode, String.class)
                    .invoke(credentials, enumValue(visionMode, "PROFILE"), visionId);
            ArrayList<Long> switches = new ArrayList<>(), ready = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                View content = i == 0 ? root : simulatedPicker(profiles, relay, owned, channels);
                String model = "demo-" + (i % 2);
                String title = "演示电脑 · " + model;
                AtomicLong readyUs = new AtomicLong();
                switches.add(ui(() -> {
                    View card = clickableParent(find(content, title));
                    check(card.isEnabled() && !clickableParent(find(content, "演示通道 · " + model)).isEnabled(),
                            "online and offline models");
                    long start = SystemClock.elapsedRealtimeNanos();
                    check(card.performClick(), "choose computer model");
                    long elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1000;
                    button.postOnAnimation(new Runnable() {
                        public void run() {
                            if (!button.isAttachedToWindow()) return;
                            long time = SystemClock.elapsedRealtimeNanos() - start;
                            if (button.hasWindowFocus() && title.contentEquals(((TextView) button).getText()))
                                readyUs.set(time / 1000);
                            else if (time < TimeUnit.SECONDS.toNanos(15)) button.postOnAnimation(this);
                        }
                    });
                    return elapsed;
                }));
                waitFor(() -> readyUs.get() > 0, "selection reflected in chat header");
                ready.add(readyUs.get());
                check(profiles().size() == (i == 0 ? 3 : 4) && visionId.equals(visionProfile()),
                        "profile reuse keeps separate vision assignment");
            }
            report.putString("switchUs", switches.toString());
            report.putString("switchReadyUs", ready.toString());
            verifySlowSwitch(report, profiles, relay, owned, channels, button);
        } finally {
            ui(() -> {
                method(profiles, "close").invoke(profiles);
                method(relay, "forgetAccount").invoke(relay);
                return null;
            });
            for (Object profile : profiles()) {
                Object config = field(profile, "config");
                if ("https://example.invalid".equals(method(config, "relayOrigin").invoke(config))
                        && "pc-model:qa".equals(method(config, "relayChannelId").invoke(config))) {
                    method(credentials, "delete", String.class).invoke(credentials, field(profile, "id"));
                }
            }
            method(credentials, "setRoles", String.class, visionMode, String.class)
                    .invoke(credentials, mainId, enumValue(visionMode, "FOLLOW_MAIN"), "");
        }
        check("切换设置后保留的草稿".equals(draft()) && fixture.requests.get() == 0, "no draft loss or inference");
    }

    private void verifyChatEntryWithoutKey(Bundle report) throws Exception {
        stage = "model_chat_blocked_read";
        ui(() -> { method(chat, "close").invoke(chat); return null; });
        // While the encrypted store is busy the chat must open and close normally.
        synchronized (field(credentials, "LOCK")) {
            FutureTask<Void> reopen = new FutureTask<>(() -> {
                method(chat, "open").invoke(chat);
                Dialog first = (Dialog) field(chat, "dialog");
                check(first.isShowing(), "chat opens while its model label is pending");
                method(chat, "close").invoke(chat);
                method(chat, "open").invoke(chat);
                check(!first.isShowing() && ((Dialog) field(chat, "dialog")).isShowing(),
                        "close and reopen while the key is unavailable");
                check(!((View) field(chat, "attachButton")).isEnabled(), "no attachment routed before the new profile is ready");
                return null;
            });
            activity.runOnUiThread(reopen);
            reopen.get(1500, TimeUnit.MILLISECONDS);
        }
        waitFor(() -> ui(() -> {
            TextView button = (TextView) field(chat, "modelButton");
            return button.hasWindowFocus() && MAIN_NAME.contentEquals(button.getText())
                    && ((View) field(chat, "attachButton")).isEnabled();
        }), "reopened chat has its actual model and attachment button");
        report.putBoolean("blockedChatRecovery", true);
    }

    private void verifySlowSwitch(Bundle report, Object profiles, Object relay, List<?> owned,
                                  JSONArray channels, View button) throws Exception {
        stage = "model_switch_blocked_write";
        View root = simulatedPicker(profiles, relay, owned, channels);
        synchronized (field(credentials, "LOCK")) {
            FutureTask<Void> choose = new FutureTask<>(() -> {
                check(clickableParent(find(root, "演示电脑 · demo-0")).performClick(), "tap while storage is busy");
                check(root.isShown() && (Boolean) field(profiles, "switching"), "switch does not block UI or dismiss early");
                clickableParent(find(root, "演示电脑 · demo-2")).performClick();
                return null;
            });
            activity.runOnUiThread(choose);
            choose.get(1500, TimeUnit.MILLISECONDS);
        }
        waitFor(() -> ui(() -> button.hasWindowFocus() &&
                "演示电脑 · demo-0".contentEquals(((TextView) button).getText())), "first tap wins");
        check(profiles().size() == 4 && "demo-0".equals(field(method(credentials, "load").invoke(credentials), "model")),
                "no duplicate writes on rapid taps");
        report.putBoolean("blockedSwitchRecovery", true);
    }

    private View simulatedPicker(Object profiles, Object relay, List<?> owned, JSONArray channels) throws Exception {
        View root = ui(() -> {
            method(relay, "authenticated", String.class, String.class).invoke(relay, "test", "https://example.invalid");
            method(profiles, "openRelayPicker").invoke(profiles);
            Map<?, ?> pending = (Map<?, ?>) field(relay, "pendingLists");
            check(pending.size() == 1, "one model list request");
            method(relay, "event", JSONObject.class).invoke(relay, new JSONObject()
                    .put("requestId", pending.keySet().iterator().next()).put("ok", true)
                    .put("data", new JSONObject().put("channels", channels)));
            return (View) field(owned.get(0), "content");
        });
        waitFor(() -> ui(() -> root.hasWindowFocus() && find(root, "演示通道 · demo-31") != null),
                "both channel groups ready");
        return root;
    }

    private static View clickableParent(View v) {
        while (!v.isClickable() && v.getParent() instanceof View) v = (View) v.getParent();
        return v;
    }

    private static boolean channelReady(View panel) {
        View label = find(panel, "AI Anywhere 模型通道");
        if (label == null) return false;
        View row = clickableParent(label);
        return row.isShown() && row.hasWindowFocus() && row.isLaidOut() && row.isClickable() && row.isEnabled();
    }

    private static boolean activeRowReady(View panel) {
        View row = find(panel, ACTIVE_ROW);
        return row != null && row.hasWindowFocus() && row.isShown() && row.isLaidOut()
                && row.isEnabled() && row.isClickable();
    }

    private void verifyBlockedRead(Bundle report, View button, Object profiles, List<?> owned) throws Exception {
        try {
            profiles.getClass().getDeclaredField("reading");
        } catch (NoSuchFieldException baseline) {
            return; // 0.9.8 reads synchronously. Never hold its credential lock on this path.
        }
        stage = "model_settings_blocked_read";
        waitFor(() -> ui(button::hasWindowFocus), "chat focused before stalled read");
        Object first, next;
        // A bounded get releases LOCK even if a regression tries to decrypt on the main thread.
        synchronized (field(credentials, "LOCK")) {
            FutureTask<Object> open = new FutureTask<>(() -> {
                check(button.performClick() && owned.size() == 1, "open while credentials are locked");
                Object page = owned.get(0);
                check(button.performClick() && owned.size() == 1 && owned.get(0) == page
                        && field(profiles, "reading") == page, "double tap keeps one pending sheet");
                return page;
            });
            activity.runOnUiThread(open);
            first = open.get(1500, TimeUnit.MILLISECONDS);
            View close = (View) field(first, "secondary");
            FutureTask<Object> reopen = new FutureTask<>(() -> {
                boolean ready = channelReady((View) field(first, "panel"));
                report.putBoolean("channelDuringRead", ready);
                if (report.getBoolean("blockedChatRecovery")) check(ready, "model channel entry waits for the keystore");
                check(field(profiles, "reading") == first && close.isEnabled() && close.performClick()
                        && !((Dialog) field(first, "dialog")).isShowing(), "close before read finishes");
                check(button.performClick() && owned.size() == 1, "reopen before read finishes");
                Object page = owned.get(0);
                check(page != first && field(profiles, "reading") == page
                        && find((View) field(page, "panel"), ACTIVE_ROW) == null, "fresh pending sheet");
                return page;
            });
            activity.runOnUiThread(new Runnable() {
                public void run() {
                    if (reopen.isDone()) return;
                    if (close.isShown() && close.hasWindowFocus() && close.isLaidOut()) reopen.run();
                    else close.postOnAnimation(this);
                }
            });
            try {
                next = reopen.get(1500, TimeUnit.MILLISECONDS);
            } finally {
                reopen.cancel(false);
            }
        }
        waitFor(() -> ui(() -> field(profiles, "reading") == null && owned.size() == 1
                && owned.get(0) == next && activeRowReady((View) field(next, "panel"))),
                "only the reopened model page becomes interactive");
        ui(() -> {
            check(find((View) field(first, "panel"), ACTIVE_ROW) == null, "old sheet never populated");
            check(((View) field(next, "secondary")).performClick(), "close reopened sheet");
            return null;
        });
        waitFor(() -> ui(() -> owned.isEmpty() && field(profiles, "reading") == null
                && button.hasWindowFocus()), "no pending sheet or lost chat focus");
        report.putBoolean("blockedReadRecovery", true);
    }

    private static boolean visible(View root, String label) {
        View v = find(root, label);
        return v != null && v.isShown();
    }

    private void verifyDeviceFiles(Bundle report) throws Exception {
        View composer = (View) field(chat, "composer");
        stage = "plus_png";
        attachImage();
        DeviceQa.capture(this, composer, "image-preview");
        expect(MAIN, "检查合成图片", 1, "收到一张绿色图片", false, false);
        send("检查合成图片", "收到一张绿色图片");
        report.putBoolean("image_received", true);
        stage = "plus_pdf";
        attachPdf();
        DeviceQa.capture(this, composer, "pdf-preview");
        expect(MAIN, "检查合成文档", 2, "收到两页，第一页蓝色，第二页红色", false, false);
        send("检查合成文档", "收到两页，第一页蓝色，第二页红色");
        report.putBoolean("two_pdf_pages_received", true);
        stage = "no_stale_image";
        expect(MAIN, "下一条仅文字", 0, "收到文字，没有附件", false, false);
        send("下一条仅文字", "收到文字，没有附件");
        check(fixture.requests.get() == 3 && field(chat, "selectedAttachment") == null,
                "exactly one request per send and no retained attachment");
        waitForIdleSync();
        DeviceQa.capture(this, composer, "files-received");
    }

    private void pickFromComposer(Uri uri, int pages, String filename) throws Exception {
        ActivityMonitor picker = null;
        if ("picker".equals(mode)) {
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            check(activity.getContentResolver().update(uri, ready, null, null) == 1, "fixture ready");
        } else {
            android.content.IntentFilter filter = new android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            filter.addDataType("*/*");
            picker = addMonitor(filter, new ActivityResult(Activity.RESULT_OK, new Intent().setData(uri)), true);
        }
        try {
            ui(() -> {
                View button = (View) field(chat, "attachButton");
                check(button.isShown() && button.isEnabled() && button.performClick(), "attachment button");
                return null;
            });
            if (picker == null) waitFor(() -> selectOwnDocument(filename), "system picker did not show the generated file");
            else check(picker.getHits() == 1, "composer opened exactly one file picker");
            waitFor(() -> field(chat, "attachmentRead") == null && field(chat, "selectedAttachment") != null,
                    "attachment decoded from picker result");
            waitForIdleSync();
            Object selected = field(chat, "selectedAttachment");
            check(((List<?>) field(selected, "images")).size() == pages && !(Boolean) field(chat, "running"),
                    "expected pages selected, no unsolicited send");
        } finally {
            if (picker != null) removeMonitor(picker);
        }
    }

    private boolean selectOwnDocument(String filename) {
        android.view.accessibility.AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null || !String.valueOf(root.getPackageName()).endsWith(".documentsui")) return false;
        for (android.view.accessibility.AccessibilityNodeInfo item : root.findAccessibilityNodeInfosByText(filename)) {
            if (!filename.contentEquals(String.valueOf(item.getText()))) continue;
            while (item != null && !item.isClickable()) item = item.getParent();
            if (item != null) return item.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    private void attachImage() throws Exception {
        ContentValues values = new ContentValues();
        values.put(
                MediaStore.Images.Media.DISPLAY_NAME,
                "qa-model-role-" + SystemClock.uptimeMillis() + ".png");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (DeviceQa.isolated(this)) values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AIAnywhereQa");
        Uri uri =
                activity.getContentResolver()
                        .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        check(uri != null, "owned synthetic image created");
        try {
            Bitmap bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.GREEN);
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                check(
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out),
                        "synthetic PNG encoded");
            } finally {
                bitmap.recycle();
            }
            if (DeviceQa.isolated(this)) {
                pickFromComposer(uri, 1, values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME));
                return;
            }
            ui(
                    () -> {
                        setField(chat, "attachmentPickerSession", field(chat, "sessionId"));
                        check(
                                (Boolean)
                                        method(
                                                        chat,
                                                        "onActivityResult",
                                                        int.class,
                                                        int.class,
                                                        Intent.class)
                                                .invoke(
                                                        chat,
                                                        0x2731,
                                                        Activity.RESULT_OK,
                                                        new Intent().setData(uri)),
                                "real image result accepted");
                        return null;
                    });
            waitFor(
                    () -> field(chat, "attachmentRead") == null && field(chat, "selectedAttachment") != null,
                    "actual content URI decoded into an unsent image draft");
            check(!(Boolean) field(chat, "running"), "selecting image alone does not send");
        } finally {
            check(
                    activity.getContentResolver().delete(uri, null, null) == 1,
                    "own image fixture removed");
        }
    }

    private void attachPdf() throws Exception {
        ContentValues values = new ContentValues();
        values.put(
                MediaStore.Downloads.DISPLAY_NAME,
                "qa-model-role-" + SystemClock.uptimeMillis() + ".pdf");
        values.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
        if (DeviceQa.isolated(this)) values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        values.put(MediaStore.Downloads.RELATIVE_PATH, "Download/AIAnywhereQa");
        Uri uri =
                activity.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        check(uri != null, "owned synthetic two-page PDF created");
        try {
            PdfDocument pdf = new PdfDocument();
            try {
                for (int i = 0; i < 2; i++) {
                    PdfDocument.Page page =
                            pdf.startPage(
                                    new PdfDocument.PageInfo.Builder(240, 180, i + 1).create());
                    page.getCanvas().drawColor(i == 0 ? Color.BLUE : Color.RED);
                    pdf.finishPage(page);
                }
                try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                    pdf.writeTo(out);
                }
            } finally {
                pdf.close();
            }
            if (DeviceQa.isolated(this)) {
                pickFromComposer(uri, 2, values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME));
                return;
            }
            // The ordinary tool entry constructs the dialog owner. Return only our generated URI;
            // page rendering, selection, and adding the attachment use production native controls.
            Dialog owner = (Dialog) field(chat, "dialog");
            ui(
                    () -> {
                        method(chat, "openPdf").invoke(chat);
                        return null;
                    });
            Object reader = field(chat, "pdf");
            waitFor(this::pickerFocused, "actual Android PDF picker visible");
            // Never send another Back to the chat while the picker is returning its result.
            for (int i = 0; i < 12 && pickerFocused(); i++) {
                try {
                    getUiAutomation()
                            .executeAndWaitForEvent(
                                    () ->
                                            getUiAutomation()
                                                    .performGlobalAction(
                                                            android.accessibilityservice
                                                                    .AccessibilityService
                                                                    .GLOBAL_ACTION_BACK),
                                    event ->
                                            event.getEventType()
                                                            == android.view.accessibility
                                                                    .AccessibilityEvent
                                                                    .TYPE_WINDOWS_CHANGED
                                                    || event.getEventType()
                                                            == android.view.accessibility
                                                                    .AccessibilityEvent
                                                                    .TYPE_WINDOW_STATE_CHANGED,
                                    2500);
                } catch (java.util.concurrent.TimeoutException folderNavigation) {
                }
                getUiAutomation().waitForIdle(250, 3500);
            }
            waitFor(() -> ui(() -> owner.getWindow().getDecorView().hasWindowFocus()
                            && !(Boolean) field(reader, "picking")),
                    "system picker finished and returned focus to the chat");
            ui(
                    () -> {
                        setField(reader, "picking", true);
                        method(chat, "onActivityResult", int.class, int.class, Intent.class)
                                .invoke(
                                        chat,
                                        0x2732,
                                        Activity.RESULT_OK,
                                        new Intent().setData(uri));
                        return null;
                    });
            waitFor(
                    () -> field(reader, "task") == null && field(reader, "rendered") != null,
                    "first actual PDF page rendered");
            ui(
                    () -> {
                        ((View) field(reader, "selectPage")).performClick();
                        ((View) field(reader, "next")).performClick();
                        return null;
                    });
            waitFor(
                    () ->
                            field(reader, "task") == null
                                    && (Integer) field(reader, "currentPage") == 1,
                    "second actual PDF page rendered");
            ui(
                    () -> {
                        ((View) field(reader, "selectPage")).performClick();
                        Dialog dialog = (Dialog) field(field(reader, "sheet"), "dialog");
                        check(
                                find(dialog.getWindow().getDecorView(), "将选中页加入草稿").performClick(),
                                "native explicit two-page attachment action");
                        return null;
                    });
            Object selected = field(chat, "selectedAttachment");
            check(
                    selected != null && ((List<?>) field(selected, "images")).size() == 2
                            && field(reader, "document") == null,
                    "two rendered images attached and PDF source closed");
        } finally {
            check(
                    activity.getContentResolver().delete(uri, null, null) == 1,
                    "own PDF fixture removed");
        }
    }

    private boolean pickerFocused() throws Exception {
        android.view.accessibility.AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return root != null && String.valueOf(root.getPackageName()).endsWith(".documentsui")
                && ui(() -> !(Boolean) field(activity, "foreground"));
    }

    private void queueMessage(String text, Object config) throws Exception {
        Object queue = field(chat, "queue");
        method(queue, "enqueue", String.class, String.class, configType, List.class, List.class)
                .invoke(
                        queue,
                        session,
                        text,
                        config,
                        Collections.emptyList(),
                        Collections.emptyList());
    }

    private List<?> queueItems() throws Exception {
        return (List<?>)
                method(field(chat, "queue"), "list", String.class)
                        .invoke(field(chat, "queue"), session);
    }

    private void startQueue(String answer) throws Exception {
        ui(
                () -> {
                    method(field(chat, "queueUi"), "open").invoke(field(chat, "queueUi"));
                    return null;
                });
        LocalAgentCalendarSmoke.click(this, "开始顺序执行");
        completed(answer);
        waitFor(() -> queueItems().isEmpty(), "queue receipt acknowledged after chat commit");
    }

    private void send(String text, String answer) throws Exception {
        setDraft(text);
        clickSend();
        completed(answer);
    }

    private void clickSend() throws Exception {
        ui(
                () -> {
                    check(((View) field(chat, "send")).performClick(), "normal chat Send action");
                    return null;
                });
    }

    private void completed(String answer) throws Exception {
        waitFor(
                () ->
                        !(Boolean) field(chat, "running")
                                && field(chat, "transcript").toString().contains(answer),
                "normal chat result: " + answer);
        fixture.healthy();
    }

    private void expect(
            String model,
            String text,
            int images,
            String answer,
            boolean tool,
            boolean toolResult) {
        fixture.steps.add(new Step(model, text, images, answer, tool, toolResult));
    }

    private void quiet(String why) throws Exception {
        int count = fixture.requests.get();
        SystemClock.sleep(350);
        fixture.healthy();
        check(count == fixture.requests.get(), why);
    }

    private void setDraft(String text) throws Exception {
        ui(
                () -> {
                    ((EditText) field(chat, "input")).setText(text);
                    return null;
                });
    }

    private String draft() throws Exception {
        return ((EditText) field(chat, "input")).getText().toString();
    }

    private List<?> profiles() throws Exception {
        return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
    }

    private String roleMode() throws Exception {
        return field(method(credentials, "snapshot").invoke(credentials), "visionMode").toString();
    }

    private String visionProfile() throws Exception {
        return (String)
                field(method(credentials, "snapshot").invoke(credentials), "visionProfileId");
    }

    private void closeModels() throws Exception {
        ui(
                () -> {
                    method(field(chat, "modelProfiles"), "close")
                            .invoke(field(chat, "modelProfiles"));
                    return null;
                });
    }

    private void cleanup() throws Exception {
        if (credentials == null || ownedProfiles.isEmpty()) return;
        if (chat != null)
            ui(
                    () -> {
                        method(chat, "close").invoke(chat);
                        return null;
                    });
        for (Object profile : profiles()) {
            Object config = field(profile, "config");
            check(
                    ownedProfiles.contains(field(profile, "id"))
                            && (KEY + "-" + field(config, "model")).equals(field(config, "apiKey")),
                    "cleanup owns every fixture profile");
        }
        method(credentials, "setVision", visionMode, String.class)
                .invoke(credentials, enumValue(visionMode, "FOLLOW_MAIN"), "");
        if (session != null)
            for (Object ignored : new ArrayList<Object>(queueItems())) {
                List<?> latest = queueItems();
                if (!latest.isEmpty())
                    method(field(chat, "queue"), "remove", latest.get(0).getClass())
                            .invoke(field(chat, "queue"), latest.get(0));
            }
        if (session != null)
            method(field(chat, "center"), "discard", String.class)
                    .invoke(field(chat, "center"), session);
        for (Object profile : new ArrayList<Object>(profiles()))
            method(credentials, "delete", String.class).invoke(credentials, field(profile, "id"));
        check(
                profiles().isEmpty() && method(credentials, "load").invoke(credentials) == null,
                "only owned profiles removed");
        check(fixturePrefs.edit().clear().commit(), "owned restart metadata removed");
    }

    private void click(String label) throws Exception {
        waitFor(
                () ->
                        ui(
                                () -> {
                                    List<?> sheets = (List<?>) field(chat, "sheets");
                                    for (int i = sheets.size() - 1; i >= 0; i--) {
                                        Object item = sheets.get(i);
                                        Dialog dialog = (Dialog) field(item, "dialog");
                                        if (!dialog.isShowing()) continue;
                                        View view = find(dialog.getWindow().getDecorView(), label);
                                        if (view != null && view.isEnabled()) {
                                            while (!view.isClickable()
                                                    && view.getParent() instanceof View)
                                                view = (View) view.getParent();
                                            if (view.isClickable()) {
                                                boolean handled = view.performClick();
                                                if (handled
                                                        || view instanceof RadioButton
                                                                && ((RadioButton) view).isChecked())
                                                    return true;
                                            }
                                        }
                                        return false; // Never activate an obscured editor below its
                                        // role/picker overlay.
                                    }
                                    return false;
                                }),
                "native model control: " + label);
    }

    private static View find(View view, String label) {
        if (label.contentEquals(
                        view.getContentDescription() == null ? "" : view.getContentDescription())
                || view instanceof TextView && label.contentEquals(((TextView) view).getText()))
            return view;
        if (view instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                View found = find(((ViewGroup) view).getChildAt(i), label);
                if (found != null) return found;
            }
        return null;
    }

    private void waitFor(Callable<Boolean> predicate, String why) throws Exception {
        long end = SystemClock.elapsedRealtime() + 15000;
        do {
            if (fixture != null) fixture.healthy();
            if (predicate.call()) {
                check(true, why);
                return;
            }
            SystemClock.sleep(60);
        } while (SystemClock.elapsedRealtime() < end);
        throw new IllegalStateException("timeout: " + why);
    }

    private <T> T ui(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        runOnMainSync(
                () -> {
                    try {
                        result.set(action.call());
                    } catch (Exception caught) {
                        error.set(caught);
                    }
                });
        if (error.get() != null) throw error.get();
        return result.get();
    }

    private void check(boolean value, String why) {
        if (!value) throw new IllegalStateException(why);
        assertions.incrementAndGet();
    }

    private static Object field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private static void setField(Object owner, String name, Object value) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(owner, value);
    }

    private static Method method(Object owner, String name, Class<?>... args) throws Exception {
        Method m = owner.getClass().getDeclaredMethod(name, args);
        m.setAccessible(true);
        return m;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object enumValue(Class type, String name) {
        return Enum.valueOf(type, name);
    }

    private static final class Step {
        final String model, text, answer;
        final int images;
        final boolean tool, toolResult;

        Step(
                String model,
                String text,
                int images,
                String answer,
                boolean tool,
                boolean toolResult) {
            this.model = model;
            this.text = text;
            this.images = images;
            this.answer = answer;
            this.tool = tool;
            this.toolResult = toolResult;
        }
    }

    private final class Fixture implements AutoCloseable {
        final ServerSocket server;
        final ConcurrentLinkedQueue<Step> steps = new ConcurrentLinkedQueue<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final AtomicInteger requests = new AtomicInteger(),
                mainRequests = new AtomicInteger(),
                visionRequests = new AtomicInteger(),
                otherRequests = new AtomicInteger(),
                geminiRequests = new AtomicInteger();
        volatile boolean closed;

        Fixture(SSLContext tls, int port) throws Exception {
            server = tls.getServerSocketFactory().createServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port));
            server.setSoTimeout(350);
        }

        void start() {
            Thread thread =
                    new Thread(
                            () -> {
                                while (!closed)
                                    try (Socket socket = server.accept()) {
                                        serve(socket);
                                    } catch (SocketTimeoutException idle) {
                                    } catch (Throwable error) {
                                        if (!closed) failure.compareAndSet(null, error);
                                    }
                            },
                            "model-role-https-fixture");
            thread.setDaemon(true);
            thread.start();
        }

        void serve(Socket socket) throws Exception {
            socket.setSoTimeout(10000);
            InputStream input = new BufferedInputStream(socket.getInputStream());
            String path = line(input);
            Map<String, String> headers = new HashMap<>();
            for (String row; !(row = line(input)).isEmpty(); ) {
                String[] pair = row.split(":", 2);
                headers.put(pair[0].toLowerCase(java.util.Locale.ROOT), pair[1].trim());
            }
            int length = Integer.parseInt(headers.get("content-length"));
            check(length > 0 && length < 2000000, "bounded actual model payload");
            byte[] bytes = new byte[length];
            new DataInputStream(input).readFully(bytes);
            JSONObject request = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            requests.incrementAndGet();
            Step step = steps.poll();
            check(step != null, "unexpected automatic model request");
            boolean visual = VISION.equals(step.model);
            boolean gemini = GEMINI.equals(step.model);
            check(
                    path.equals(
                            gemini
                                    ? "POST /v1beta/models/" + GEMINI + ":generateContent HTTP/1.1"
                                    : visual
                                            ? "POST /v1/messages HTTP/1.1"
                                            : "POST /v1/chat/completions HTTP/1.1"),
                    "request routed to assigned provider path");
            if (!gemini)
                check(
                        step.model.equals(request.getString("model")),
                        "request has assigned exact model ID");
            String expectedKey = KEY + "-" + step.model;
            check(
                    (gemini
                            ? expectedKey.equals(headers.get("x-goog-api-key"))
                            : visual
                                    ? expectedKey.equals(headers.get("x-api-key"))
                                    : ("Bearer " + expectedKey)
                                            .equals(headers.get("authorization"))),
                    "assigned provider authentication header");
            if (gemini) geminiRequests.incrementAndGet();
            else if (visual) visionRequests.incrementAndGet();
            else if (MAIN.equals(step.model)) mainRequests.incrementAndGet();
            else otherRequests.incrementAndGet();
            JSONArray messages = request.getJSONArray(gemini ? "contents" : "messages");
            check(
                    messages.toString().contains(step.text),
                    "current user question present in actual request");
            check(
                    countImages(messages) == step.images,
                    "only current selected image/page count reaches model");
            List<Integer> colors = new ArrayList<>();
            imageColors(messages, colors);
            check(
                    colors.size() == step.images,
                    "all image blocks contain real decodable JPEG payloads");
            if (colors.size() == 1)
                check(
                        Color.green(colors.get(0)) > 180,
                        "single generated green image reaches the chosen model");
            if (colors.size() == 2)
                check(
                        Color.blue(colors.get(0)) > 180 && Color.red(colors.get(1)) > 180,
                        "real PDF page pixels reach model in selected document order");
            if (!visual)
                check(
                        !request.toString().contains(SIGNATURE)
                                && !request.toString().contains("_localAnthropic"),
                        "main receives no visual provider private signature");
            if (!gemini)
                check(
                        !request.toString().contains(GEMINI_SIGNATURE)
                                && !request.toString().contains("_localGemini"),
                        "other providers never receive Gemini signed data");
            if (step.toolResult) {
                check(
                        messages.toString()
                                        .contains(
                                                gemini
                                                        ? "functionResponse"
                                                        : visual
                                                                ? "tool_result"
                                                                : "\"role\":\"tool\"")
                                && messages.toString().contains("clock"),
                        "actual prior tool receipt returned to visual provider");
                if (gemini)
                    check(
                            messages.toString().contains(GEMINI_SIGNATURE),
                            "same Gemini turn retains only its own thought signature");
                if (visual && !"verify".equals(mode))
                    check(
                            messages.toString().contains(SIGNATURE),
                            "same visual turn keeps its own signed content");
            }
            JSONObject response;
            if (gemini) {
                JSONArray parts = new JSONArray();
                if (step.tool)
                    parts.put(
                            new JSONObject()
                                    .put("thoughtSignature", GEMINI_SIGNATURE)
                                    .put(
                                            "functionCall",
                                            new JSONObject()
                                                    .put("name", "read_clock")
                                                    .put("id", "role-gemini-clock")
                                                    .put("args", new JSONObject())));
                else parts.put(new JSONObject().put("text", step.answer));
                response =
                        new JSONObject()
                                .put(
                                        "candidates",
                                        new JSONArray()
                                                .put(
                                                        new JSONObject()
                                                                .put("finishReason", "STOP")
                                                                .put(
                                                                        "content",
                                                                        new JSONObject()
                                                                                .put(
                                                                                        "role",
                                                                                        "model")
                                                                                .put(
                                                                                        "parts",
                                                                                        parts))))
                                .put(
                                        "usageMetadata",
                                        new JSONObject()
                                                .put("promptTokenCount", 5)
                                                .put("candidatesTokenCount", 2));
            } else if (visual) {
                JSONArray content = new JSONArray();
                if (step.tool) {
                    content.put(
                            new JSONObject()
                                    .put("type", "thinking")
                                    .put("thinking", "synthetic role QA")
                                    .put("signature", SIGNATURE));
                    content.put(
                            new JSONObject()
                                    .put("type", "tool_use")
                                    .put("id", "role-live-clock")
                                    .put("name", "read_clock")
                                    .put("input", new JSONObject()));
                } else content.put(new JSONObject().put("type", "text").put("text", step.answer));
                response =
                        new JSONObject()
                                .put("type", "message")
                                .put("role", "assistant")
                                .put("content", content)
                                .put("stop_reason", step.tool ? "tool_use" : "end_turn")
                                .put(
                                        "usage",
                                        new JSONObject()
                                                .put("input_tokens", 5)
                                                .put("output_tokens", 2));
            } else {
                JSONObject message =
                        new JSONObject().put("role", "assistant").put("content", step.answer);
                if (step.tool)
                    message.put(
                            "tool_calls",
                            new JSONArray()
                                    .put(
                                            new JSONObject()
                                                    .put("id", "role-main-clock")
                                                    .put("type", "function")
                                                    .put(
                                                            "function",
                                                            new JSONObject()
                                                                    .put("name", "read_clock")
                                                                    .put("arguments", "{}"))));
                response =
                        new JSONObject()
                                .put(
                                        "choices",
                                        new JSONArray()
                                                .put(
                                                        new JSONObject()
                                                                .put(
                                                                        "finish_reason",
                                                                        step.tool
                                                                                ? "tool_calls"
                                                                                : "stop")
                                                                .put("message", message)))
                                .put(
                                        "usage",
                                        new JSONObject()
                                                .put("prompt_tokens", 5)
                                                .put("completion_tokens", 2));
            }
            byte[] body = response.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                                    + body.length
                                    + "\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        }

        int countImages(Object value) throws Exception {
            int count = 0;
            if (value instanceof JSONObject) {
                JSONObject object = (JSONObject) value;
                String type = object.optString("type");
                if ("image".equals(type) || "image_url".equals(type)) count++;
                if (object.has("inlineData")) count++;
                java.util.Iterator<String> names = object.keys();
                while (names.hasNext()) count += countImages(object.get(names.next()));
            } else if (value instanceof JSONArray)
                for (int i = 0; i < ((JSONArray) value).length(); i++)
                    count += countImages(((JSONArray) value).get(i));
            return count;
        }

        void imageColors(Object value, List<Integer> colors) throws Exception {
            if (value instanceof JSONObject) {
                JSONObject object = (JSONObject) value;
                String type = object.optString("type");
                String encoded = null;
                if (object.has("inlineData"))
                    encoded = object.getJSONObject("inlineData").getString("data");
                if ("image".equals(type))
                    encoded = object.getJSONObject("source").getString("data");
                if ("image_url".equals(type)) {
                    String url = object.getJSONObject("image_url").getString("url");
                    check(
                            url.startsWith("data:image/jpeg;base64,"),
                            "OpenAI receives bounded JPEG inline data");
                    encoded = url.substring("data:image/jpeg;base64,".length());
                }
                if (encoded != null) {
                    byte[] bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
                    Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    check(image != null, "image wire bytes decode successfully");
                    colors.add(image.getPixel(image.getWidth() / 2, image.getHeight() / 2));
                    image.recycle();
                }
                java.util.Iterator<String> names = object.keys();
                while (names.hasNext()) imageColors(object.get(names.next()), colors);
            } else if (value instanceof JSONArray) {
                for (int i = 0; i < ((JSONArray) value).length(); i++)
                    imageColors(((JSONArray) value).get(i), colors);
            }
        }

        String line(InputStream input) throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (; ; ) {
                int next = input.read();
                if (next < 0) throw new EOFException();
                if (next == '\n') return out.toString("US-ASCII");
                if (next != '\r') out.write(next);
                if (out.size() > 8192) throw new IllegalStateException("fixture header too large");
            }
        }

        void healthy() throws Exception {
            if (failure.get() != null)
                throw new Exception("role HTTPS fixture failed", failure.get());
        }

        public void close() {
            closed = true;
            try {
                server.close();
            } catch (Exception ignored) {
            }
        }
    }
}
