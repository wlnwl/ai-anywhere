package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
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
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

/** Real signed Mika Provider plus a test-owned HTTPS model; never creates or executes a task. */
public final class LocalAgentMikaModelSmoke extends Instrumentation {
    private static final String MIKA = "com.wangzan101.mika.dev";
    private static final Uri URI = Uri.parse("content://" + MIKA + ".localread");
    private static final String ID = "34aa7234-6270-4a11-b33e-c01bac8a19f4";
    private static final String GOAL = "QA 本机只读历史：合成完成任务 34aa7234";
    private static final String MARK = "LOCAL_READ_FIXTURE_34AA7234";
    private static final String KEY = "isolated-mika-model-fixture";
    private static final String A = "QA Mika 接收模型 A", B = "QA Mika 接收模型 B";
    private static final String DRAFT = "Mika 模型读取验收保留的独立草稿";
    private static final String QUESTION = "Mika 最后一个任务怎么样？";
    private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
    private final Set<String> ownedChats = new LinkedHashSet<>(),
            ownedProfiles = new LinkedHashSet<>();
    private String stage = "guard", previousChat, profileA, profileB;
    private Activity activity;
    private Object chat, credentials, mikaUi, control, consent;
    private SharedPreferences chats, mikaPrefs;
    private Class<?> configType;
    private ServerSocket server;
    private boolean ownGrant;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        SSLSocketFactory previousTls = HttpsURLConnection.getDefaultSSLSocketFactory();
        try {
            LocalAgentCalendarSmoke.guard(this);
            SSLContext tls = ChatModelFixture.tls(getContext());
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            server = tls.getServerSocketFactory().createServerSocket();
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            server.setSoTimeout(20000);
            activity =
                    startActivitySync(
                            new Intent(Intent.ACTION_MAIN)
                                    .setClassName(
                                            "local.ai.anywhere", "local.ai.anywhere.MainActivity")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = field(activity, "localAgentUi");
            credentials = field(chat, "credentials");
            mikaUi = field(chat, "mikaUi");
            control = field(activity, "mikaControl");
            configType =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.LocalAgentRunner$Config");
            Constructor<?> consentConstructor =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.MikaTaskConsent")
                            .getDeclaredConstructor(Context.class);
            consentConstructor.setAccessible(true);
            consent = consentConstructor.newInstance(activity);
            chats = activity.getSharedPreferences("local_agent_chats", 0);
            mikaPrefs = activity.getSharedPreferences("mika_app_control", 0);
            previousChat = chats.getString("selected", "");
            check(
                    !(Boolean) field(activity, "ready")
                            && ((String) field(activity, "server")).isEmpty()
                            && profiles().isEmpty()
                            && grants().isEmpty(),
                    "no real account, models or remembered permissions replaced");
            check(
                    mikaPrefs.getAll().isEmpty()
                            || mikaPrefs.getAll().size() == 1
                                    && "disconnected"
                                            .equals(mikaPrefs.getString("connection_mode", "")),
                    "no existing Mika credential replaced");
            check(
                    !provider("metadata", null).getBoolean("ok"),
                    "fixture begins without Mika authorization");
            ui(
                    () -> {
                        method(chat, "open").invoke(chat);
                        return null;
                    });
            newChat();
            authorizeMika();
            checkFixtureUnchanged();

            stage = "no_model_natural_recent_and_latest";
            nativeQueries();
            report.putBoolean("no_model_natural_queries_and_explicit_import", true);
            profileA = addProfile(A, "qa-mika-a", true);
            profileB = addProfile(B, "qa-mika-b", false);

            stage = "real_list_read_model_reply_with_remembered_consent";
            runTurn(QUESTION, new ReadTask("QA 模型核对：" + MARK), "QA 模型核对：" + MARK, "始终允许此模型", A);
            check(
                    grants().size() == 1,
                    "remember choice writes exactly one model-recipient permission");
            String grantText =
                    activity.getSharedPreferences("mika_model_read_consent", 0)
                            .getString("grants", "");
            check(
                    !grantText.contains(KEY)
                            && !grantText.contains(MARK)
                            && !grantText.contains(GOAL),
                    "saved permission contains no key or task material");
            report.putBoolean("actual_provider_list_then_detail_then_model_answer", true);

            stage = "next_turn_and_history_read_exclude_prior_mika_material";
            runTurn(
                    "请只回答这条普通测试消息。",
                    (request, round) -> {
                        check(
                                !hasTool(request, "list_mika_tasks")
                                        && !hasTool(request, "read_mika_task"),
                                "unrelated next turn has no Mika task tools");
                        noMaterial(
                                request,
                                "ordinary next POST excludes old records and derived answer");
                        return message("assistant", "QA 普通消息答复");
                    },
                    "QA 普通消息答复",
                    null,
                    null);
            runTurn("请读取当前对话可以回顾的历史，核对普通测试消息。", new RecallWithoutMika(), "QA 历史隔离完成", null, null);

            stage = "remembered_same_model_across_chats";
            newChat();
            runTurn(QUESTION, new ReadTask("QA 已记住模型读取：" + MARK), "QA 已记住模型读取：" + MARK, null, null);
            check(
                    grants().size() == 1,
                    "a new query and chat reuse only the exact saved model permission");

            stage = "other_configuration_declined_once_no_disclosure";
            selectProfile(B);
            runTurn(QUESTION, new Declined(), "QA 本轮读取已取消", "取消", B);
            check(grants().size() == 1, "declining another model never adds its permission");
            selectProfile(A);

            stage = "actual_native_revocation_then_reprompt";
            openSettings();
            click("管理发送给模型的授权");
            waitFor(() -> screen().contains(A), "management identifies the exact saved recipient");
            click("撤销");
            waitFor(() -> grants().isEmpty(), "native revoke removes remembered permission");
            click("关闭");
            click("关闭");
            closeMika();
            runTurn(QUESTION, new ReadTask("QA 撤销后单次读取：" + MARK), "QA 撤销后单次读取：" + MARK, "仅这一次", A);
            check(grants().isEmpty(), "one-time approval after revoke is not silently remembered");
            report.putBoolean("remember_exact_model_switch_decline_revoke_and_reprompt", true);

            stage = "unrelated_fresh_chat_never_receives_records";
            newChat();
            runTurn(
                    "你好，请回复一个简短测试句子。",
                    (request, round) -> {
                        noMaterial(request, "unrelated fresh chat has no task data");
                        check(
                                !hasTool(request, "list_mika_tasks")
                                        && !hasTool(request, "read_mika_task"),
                                "Mika functions are absent without explicit query intent");
                        return message("assistant", "QA 无关问题正常回答");
                    },
                    "QA 无关问题正常回答",
                    null,
                    null);
            checkFixtureUnchanged();
            quiet("all completed conversations are idle");
            report.putBoolean("cross_turn_history_and_other_chat_boundaries", true);
            report.putBoolean("no_task_created_or_executed", true);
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
            HttpsURLConnection.setDefaultSSLSocketFactory(previousTls);
        }
        report.putInt("assertions", assertions.get());
        report.putInt("model_https_post_requests", requests.get());
        report.putInt("mika_http_post_requests", 0);
        report.putString("mika_transport", "real signed read-only ContentProvider, not HTTP");
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void authorizeMika() throws Exception {
        stage = "real_signed_mika_consent";
        openSettings();
        click("授权 Mika Dev 本机读取");
        waitFor(() -> MIKA.equals(activePackage()), "real Mika authorization is foreground");
        click("允许只读连接");
        ownGrant = true;
        waitFor(
                () ->
                        "local.ai.anywhere".equals(activePackage())
                                && "local_read".equals(mikaPrefs.getString("connection_mode", "")),
                "signed activity result and metadata select local read");
        click("关闭");
        check(provider("metadata", null).getBoolean("ok"), "real Provider confirms the grant");
    }

    private void nativeQueries() throws Exception {
        String history = field(chat, "history").toString();
        command("Mika 最近有哪些任务？");
        waitRead();
        click("查看 Mika 任务：" + ID);
        waitRead();
        check(detail().contains(MARK), "natural list opens the actual persisted final answer");
        check(
                !field(chat, "transcript").toString().contains(MARK),
                "preview alone does not import task material");
        click("保存到当前对话");
        waitFor(
                () -> field(chat, "transcript").toString().contains(MARK),
                "explicit save imports into original transcript");
        check(
                history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
                "no-model query and import leave model history and draft intact");
        closeMika();
        int before = ((JSONArray) field(chat, "transcript")).length();
        command("Mika 最后一个任务怎么样？");
        waitFor(
                () ->
                        !(Boolean) field(chat, "running")
                                && ((JSONArray) field(chat, "transcript")).length() >= before + 2,
                "natural latest query completes as a real local chat question and answer");
        JSONArray transcript = (JSONArray) field(chat, "transcript");
        boolean question = false, answer = false;
        for (int i = before; i < transcript.length(); i++) {
            JSONObject row = transcript.getJSONObject(i);
            question |=
                    "user".equals(row.optString("role"))
                            && row.optString("text").contains("Mika 最后一个任务怎么样");
            answer |= "mika".equals(row.optString("role")) && row.optString("text").contains(MARK);
        }
        check(question && answer, "latest result is the real Mika answer in the original chat");
        check(
                history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
                "local latest reply stays outside model history and preserves newly typed draft");
        String id = (String) field(chat, "sessionId");
        ui(
                () -> {
                    method(chat, "close").invoke(chat);
                    chats.edit().putString("selected", id).commit();
                    method(chat, "open").invoke(chat);
                    return null;
                });
        check(
                field(chat, "transcript").toString().contains(MARK)
                        && history.equals(field(chat, "history").toString()),
                "native Mika answer persists when reopening original chat without entering model"
                        + " history");
        quiet("native natural-language queries produce zero model requests");
    }

    private final class ReadTask implements Behavior {
        private final String answer;
        private String emittedId;

        ReadTask(String answer) {
            this.answer = answer;
        }

        public JSONObject respond(JSONObject request, int round) throws Exception {
            if (round == 0) {
                noMaterial(request, "initial model POST contains no undisclosed Mika record");
                check(
                        hasTool(request, "list_mika_tasks") && hasTool(request, "read_mika_task"),
                        "explicit query exposes only the two read tools");
                check(
                        request.getJSONArray("tools").length() == 2,
                        "Mika query cannot advertise task writes, Shell or unrelated device tools");
                return toolCall("mika-list", "list_mika_tasks", new JSONObject().put("cursor", ""));
            }
            JSONObject result = lastResult(request);
            check(result.getBoolean("ok"), "actual current-turn Mika tool succeeds");
            check(
                    "mika_public_task_history".equals(result.getString("source"))
                            && result.getString("notice").contains("没有继续"),
                    "actual receipt is explicitly read-only historical task data");
            if (round == 1) {
                JSONArray tasks = result.getJSONArray("tasks");
                check(tasks.length() == 1, "only the synthetic real persisted task is listed");
                JSONObject task = tasks.getJSONObject(0);
                emittedId = task.getString("task_id");
                check(
                        ID.equals(emittedId) && GOAL.equals(task.getString("goal")),
                        "model follows actual emitted task identity");
                check(
                        !result.toString().contains(MARK),
                        "list summary does not disclose full final answer");
                return toolCall(
                        "mika-detail",
                        "read_mika_task",
                        new JSONObject().put("task_id", emittedId));
            }
            check(round == 2, "list and detail require exactly three model POSTs");
            JSONObject task = result.getJSONObject("task");
            check(
                    emittedId.equals(task.getString("task_id"))
                            && task.getString("answer").contains(MARK),
                    "the model receives the exact real Provider answer");
            check(
                    !task.getBoolean("verified")
                            && task.getJSONArray("unconfirmed").toString().contains("未执行任何实际任务"),
                    "synthetic unverified outcome is preserved without claiming execution");
            return message("assistant", answer);
        }
    }

    private final class Declined implements Behavior {
        public JSONObject respond(JSONObject request, int round) throws Exception {
            noMaterial(request, "declined recipient receives no Mika record");
            if (round == 0)
                return toolCall(
                        "deny-first", "list_mika_tasks", new JSONObject().put("cursor", ""));
            JSONObject result = lastResult(request);
            check(
                    !result.getBoolean("ok") && "declined".equals(result.getString("code")),
                    "declined tool returns explicit refusal");
            if (round == 1)
                return toolCall(
                        "deny-again", "list_mika_tasks", new JSONObject().put("cursor", ""));
            check(round == 2, "same-turn repeat remains denied without a second prompt");
            return message("assistant", "QA 本轮读取已取消");
        }
    }

    private final class RecallWithoutMika implements Behavior {
        public JSONObject respond(JSONObject request, int round) throws Exception {
            noMaterial(
                    request,
                    "history read cannot reintroduce old Mika material or derived answers");
            if (round == 0) {
                check(
                        hasTool(request, "history_read"),
                        "ordinary completed text remains recallable");
                return toolCall(
                        "recall-list",
                        "history_read",
                        new JSONObject().put("turn", "").put("offset", "0"));
            }
            JSONObject result = lastResult(request);
            if (round == 1) {
                JSONArray turns = result.getJSONArray("turns");
                check(turns.length() >= 1, "ordinary text appears in history listing");
                JSONObject row = turns.getJSONObject(0);
                return toolCall(
                        "recall-body",
                        "history_read",
                        new JSONObject()
                                .put("turn", String.valueOf(row.getInt("turn")))
                                .put("offset", "0"));
            }
            check(
                    result.getString("text").contains("QA 普通消息答复"),
                    "history body preserves unrelated ordinary answer");
            return message("assistant", "QA 历史隔离完成");
        }
    }

    private interface Behavior {
        JSONObject respond(JSONObject request, int round) throws Exception;
    }

    private void runTurn(
            String question, Behavior behavior, String answer, String approval, String recipient)
            throws Exception {
        Object config = method(credentials, "load").invoke(credentials);
        String model = (String) field(config, "model"), token = (String) field(config, "apiKey");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger rounds = new AtomicInteger();
        Thread responder =
                new Thread(
                        () -> {
                            try {
                                final boolean[] done = {false};
                                while (!done[0]) {
                                    check(rounds.get() < 8, "bounded controlled model loop");
                                    ChatModelFixture.exchange(
                                            server,
                                            token,
                                            request -> {
                                                requests.incrementAndGet();
                                                check(
                                                        model.equals(request.getString("model")),
                                                        "actual request uses exact selected model");
                                                JSONObject reply =
                                                        behavior.respond(
                                                                request, rounds.getAndIncrement());
                                                done[0] = !reply.has("tool_calls");
                                                return reply;
                                            });
                                }
                            } catch (Throwable error) {
                                failure.set(error);
                            }
                        },
                        "mika-model-https");
        responder.setDaemon(true);
        responder.start();
        ui(
                () -> {
                    ((EditText) field(chat, "input")).setText(question);
                    check(((View) field(chat, "send")).performClick(), "normal native chat Send");
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    return null;
                });
        if (approval != null) {
            waitFor(
                    () -> {
                        if (failure.get() != null)
                            throw new IllegalStateException("HTTPS before consent", failure.get());
                        return screen().contains("允许本轮 Agent 读取 Mika 公开任务");
                    },
                    "current model disclosure asks for explicit consent");
            check(screen().contains(recipient), "consent names exact receiving model profile");
            click(approval);
            waitFor(
                    () -> !screen().contains("允许本轮 Agent 读取 Mika 公开任务"),
                    "accepted or declined consent page closes");
        }
        long deadline = SystemClock.elapsedRealtime() + 35000;
        while (responder.isAlive() && SystemClock.elapsedRealtime() < deadline) {
            if (screen().contains("允许本轮 Agent 读取 Mika 公开任务"))
                throw new IllegalStateException("unexpected or repeated model disclosure prompt");
            SystemClock.sleep(80);
        }
        if (failure.get() != null)
            throw new IllegalStateException("actual Mika model HTTPS", failure.get());
        check(!responder.isAlive(), "bounded model round trip completed");
        check(true, "no unexpected or repeated model disclosure prompt");
        waitFor(
                () -> !(Boolean) field(chat, "running") && visibleAnswer(answer),
                "final answer committed in original chat");
        check(DRAFT.equals(draft()), "model reads preserve independently edited draft");
    }

    private void noMaterial(JSONObject request, String why) {
        String wire = request.toString();
        check(!wire.contains(ID) && !wire.contains(GOAL) && !wire.contains(MARK), why);
    }

    private boolean visibleAnswer(String expected) throws Exception {
        JSONArray transcript = (JSONArray) field(chat, "transcript");
        for (int i = 0; i < transcript.length(); i++) {
            JSONObject row = transcript.getJSONObject(i);
            if ("assistant".equals(row.optString("role")) && expected.equals(row.optString("text")))
                return true;
        }
        return false;
    }

    private JSONObject lastResult(JSONObject request) throws Exception {
        JSONArray messages = request.getJSONArray("messages");
        JSONObject last = messages.getJSONObject(messages.length() - 1);
        check(
                "tool".equals(last.getString("role")),
                "next model request contains actual tool result");
        return new JSONObject(last.getString("content"));
    }

    private static boolean hasTool(JSONObject request, String name) throws Exception {
        JSONArray tools = request.optJSONArray("tools");
        if (tools != null)
            for (int i = 0; i < tools.length(); i++)
                if (name.equals(tools.getJSONObject(i).getJSONObject("function").getString("name")))
                    return true;
        return false;
    }

    private static JSONObject message(String role, String content) throws Exception {
        return new JSONObject().put("role", role).put("content", content);
    }

    private static JSONObject toolCall(String id, String name, JSONObject args) throws Exception {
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

    private void checkFixtureUnchanged() throws Exception {
        Bundle list = provider("list", "50");
        check(list.getBoolean("ok"), "actual signed Provider list is available");
        JSONObject data = new JSONObject(list.getString("json"));
        JSONArray tasks = data.getJSONArray("tasks");
        check(
                tasks.length() == 1 && ID.equals(tasks.getJSONObject(0).getString("task_id")),
                "exact isolated task remains the only real persisted record");
        Bundle detail = provider("get", ID);
        check(
                detail.getBoolean("ok") && detail.getString("json").contains(MARK),
                "real persisted answer remains unchanged");
    }

    private Bundle provider(String method, String arg) {
        return activity.getContentResolver().call(URI, method, arg, null);
    }

    private void openSettings() throws Exception {
        closeMika();
        ui(
                () -> {
                    method(control, "openHistorySettings").invoke(control);
                    return null;
                });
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
        if (mikaUi != null)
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
                                    Object sheet = field(mikaUi, "sheet");
                                    return sheet != null
                                            && ((Dialog) field(sheet, "dialog")).isShowing()
                                            && field(mikaUi, "reader") == null
                                            && field(mikaUi, "body") != null;
                                }),
                "native task read is complete in the current page");
    }

    private String detail() throws Exception {
        return ui(() -> ((TextView) field(mikaUi, "body")).getText().toString());
    }

    private String draft() throws Exception {
        return ui(() -> ((EditText) field(chat, "input")).getText().toString());
    }

    private List<?> profiles() throws Exception {
        return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
    }

    private List<?> grants() throws Exception {
        return (List<?>) method(consent, "list").invoke(consent);
    }

    private String addProfile(String name, String model, boolean active) throws Exception {
        Constructor<?> constructor =
                configType.getDeclaredConstructor(String.class, String.class, String.class);
        constructor.setAccessible(true);
        Object config =
                constructor.newInstance(
                        "https://127.0.0.1:" + server.getLocalPort() + "/v1/chat/completions",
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

    private void selectProfile(String name) throws Exception {
        ui(
                () -> {
                    method(field(chat, "modelProfiles"), "open")
                            .invoke(field(chat, "modelProfiles"));
                    return null;
                });
        click("模型配置：" + name);
        click("使用这个配置");
        ui(
                () -> {
                    method(field(chat, "modelProfiles"), "close")
                            .invoke(field(chat, "modelProfiles"));
                    return null;
                });
    }

    private void newChat() throws Exception {
        ui(
                () -> {
                    method(chat, "newChat").invoke(chat);
                    return null;
                });
        String id = (String) field(chat, "sessionId");
        check(ownedChats.add(id), "a distinct fixture chat is created");
    }

    private void cleanup() throws Exception {
        if (activity != null && ownGrant && provider("metadata", null).getBoolean("ok")) {
            ui(
                    () -> {
                        method(chat, "close").invoke(chat);
                        method(chat, "open").invoke(chat);
                        return null;
                    });
            openSettings();
            click("管理或撤销本机授权");
            waitFor(
                    () -> MIKA.equals(activePackage()),
                    "cleanup opens actual Mika grant management");
            click("撤销只读授权");
            waitFor(
                    () -> "local.ai.anywhere".equals(activePackage()),
                    "revocation returns to original caller");
            check(
                    !provider("metadata", null).getBoolean("ok"),
                    "only fixture-created Mika authorization revoked");
            click("断开本机只读连接");
            click("关闭");
        }
        if (consent != null && !ownedProfiles.isEmpty()) {
            Set<String> owners = new LinkedHashSet<>();
            for (Object profile : profiles())
                if (ownedProfiles.contains(field(profile, "id")))
                    owners.add(
                            (String)
                                    method(field(profile, "config"), "historyOwner")
                                            .invoke(field(profile, "config")));
            for (Object grant : grants())
                check(
                        owners.contains(field(grant, "id")),
                        "only synthetic model grants may be cleaned");
            for (Object grant : new ArrayList<Object>(grants()))
                method(consent, "revoke", String.class).invoke(consent, field(grant, "id"));
        }
        if (chat != null)
            ui(
                    () -> {
                        method(chat, "close").invoke(chat);
                        return null;
                    });
        if (chat != null)
            for (String id : ownedChats)
                method(field(chat, "checkpoints"), "discard", String.class)
                        .invoke(field(chat, "checkpoints"), id);
        if (credentials != null && !ownedProfiles.isEmpty()) {
            for (Object profile : profiles())
                check(
                        ownedProfiles.contains(field(profile, "id"))
                                && (KEY + "-" + field(field(profile, "config"), "model"))
                                        .equals(field(field(profile, "config"), "apiKey")),
                        "cleanup owns every synthetic model profile");
            for (Object profile : new ArrayList<Object>(profiles()))
                method(credentials, "delete", String.class)
                        .invoke(credentials, field(profile, "id"));
        }
        if (chats != null && !ownedChats.isEmpty()) {
            JSONArray index = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
            for (int i = 0; i < index.length(); i++)
                if (!ownedChats.contains(index.getString(i))) kept.put(index.get(i));
            SharedPreferences.Editor edit = chats.edit().putString("index", kept.toString());
            for (String id : ownedChats) edit.remove("chat:" + id);
            if (previousChat == null || previousChat.isEmpty()) edit.remove("selected");
            else edit.putString("selected", previousChat);
            check(edit.commit(), "only owned chats removed and prior selection restored");
        }
    }

    private void quiet(String why) throws Exception {
        server.setSoTimeout(350);
        try (Socket ignored = server.accept()) {
            throw new IllegalStateException("unexpected model connection: " + why);
        } catch (SocketTimeoutException expected) {
            check(true, why);
        } finally {
            server.setSoTimeout(20000);
        }
    }

    private void click(String label) {
        LocalAgentCalendarSmoke.click(this, label);
        assertions.incrementAndGet();
    }

    private String activePackage() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return root == null || root.getPackageName() == null
                ? ""
                : root.getPackageName().toString();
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

    private void waitFor(Callable<Boolean> predicate, String why) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 14000;
        do {
            if (predicate.call()) {
                check(true, why);
                return;
            }
            SystemClock.sleep(60);
        } while (SystemClock.elapsedRealtime() < deadline);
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

    private void check(boolean value, String why) {
        if (!value) throw new IllegalStateException(why);
        assertions.incrementAndGet();
    }

    private static Object field(Object owner, String name) throws Exception {
        Field value = owner.getClass().getDeclaredField(name);
        value.setAccessible(true);
        return value.get(owner);
    }

    private static Method method(Object owner, String name, Class<?>... args) throws Exception {
        Method value = owner.getClass().getDeclaredMethod(name, args);
        value.setAccessible(true);
        return value;
    }
}
