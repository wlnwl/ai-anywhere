package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InterruptedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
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

/** Actual compression, paged history tool recovery and owner boundaries on a dedicated emulator. */
public final class LocalAgentHistoryRecallSmoke extends Instrumentation {
    private static final String KEY = "isolated-history-recall-key";
    private static final String A = "history-profile-a",
            B = "history-profile-b",
            EDITED = "history-profile-a-edited";
    private static final String A_NAME = "QA 历史配置 A", B_NAME = "QA 历史配置 B";
    private static final String TOOL_MARK = "QA_TOOL_MIDDLE_7c472ec11a";
    private static final String ANSWER_MARK = "QA_ANSWER_MIDDLE_e3f608a702";
    private static final String UNREAD_MARK = "QA_UNREAD_AUTHORIZED_MIDDLE_95318814";
    private static final String LEGACY_MARK = "QA_UNSTAMPED_MIDDLE_53b26e6c";
    private static final String FOREIGN_MARK = "QA_OTHER_PROFILE_MIDDLE_4af0419d";
    private static final String SYSTEM_MARK = "QA_PRIVATE_SYSTEM_cbb14064";
    private static final String OTHER_CHAT = "QA_OTHER_CHAT_ONLY_2b0f320e";
    private static final String NATIVE_MARK = "QA_NATIVE_METADATA_ONLY_57f39333";
    private static final String ARG_MARK = "QA_TOOL_ARGUMENT_ONLY_80b0616f";
    private static final String QUESTION = "QA 请查找旧问题 65 的历史原文，找回其中两处中段核对标记，只报告原文，不执行旧工具。";
    private static final String ANSWER = "QA 历史原文核对：" + TOOL_MARK + " / " + ANSWER_MARK;
    private static final String RESUME_Q = "QA 恢复后只查询旧问题 65 的历史工具原文。";
    private static final String RESUME_A = "QA 恢复取回：" + TOOL_MARK;
    private static final String OLD_CLOCK = "2001-02-03T04:05:06Z";
    private static final String DRAFT = "历史读取验收保留的独立草稿";
    private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
    private final Set<String> ownedChats = new LinkedHashSet<>(),
            ownedProfiles = new LinkedHashSet<>();
    private String stage = "guard", primary, previousSelection, mainId, secondId, targetQuestion;
    private Activity activity;
    private Object chat, credentials, oldDispatcher;
    private Class<?> configType;
    private SharedPreferences chats;
    private ServerSocket server;
    private JSONArray original;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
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
            configType =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.LocalAgentRunner$Config");
            chats = activity.getSharedPreferences("local_agent_chats", 0);
            previousSelection = chats.getString("selected", "");
            check(
                    !(Boolean) field(activity, "ready")
                            && ((String) field(activity, "server")).isEmpty()
                            && profiles().isEmpty(),
                    "isolated fixture never replaces real account or model configuration");
            mainId = addProfile(A_NAME, A, true);
            secondId = addProfile(B_NAME, B, false);
            ui(
                    () -> {
                        method(chat, "open").invoke(chat);
                        return null;
                    });
            primary = newChat();
            original = historyFixture();
            String other = newChat();
            JSONArray unrelated =
                    new JSONArray()
                            .put(
                                    message("user", "QA 独立对话问题")
                                            .put("_localHistoryOwner", owner(config(mainId))))
                            .put(message("assistant", OTHER_CHAT));
            setHistory(unrelated);
            reopen(primary);
            setHistory(original);
            check(
                    !primary.equals(other)
                            && original.length() > 160
                            && original.toString().length() > 170000,
                    "same ContextSmoke long-history fixture and distinct real local chat prepared");
            quiet("local setup and selection do not request a model");

            stage = "real_compression_then_paged_history_recall";
            Recall recall = new Recall(true, ANSWER);
            int firstNewRow = ((JSONArray) field(chat, "transcript")).length();
            int mainRequests = runTurn(QUESTION, recall, ANSWER, false);
            check(
                    recall.listPages >= 2 && recall.bodyPages >= 2,
                    "model follows actual list and body pagination");
            check(
                    recall.text.toString().contains(TOOL_MARK)
                            && recall.text.toString().contains(ANSWER_MARK),
                    "both markers absent from first POST are recovered only from historical text"
                            + " pages");
            report.putInt("recall_list_pages", recall.listPages);
            report.putInt("recall_body_pages", recall.bodyPages);
            report.putInt("recall_https_requests", mainRequests);
            report.putInt("first_request_chars", recall.firstChars);
            assertOriginalPreserved();
            JSONArray displayed = new JSONObject(chats.getString("chat:" + primary, "{}")).getJSONArray("transcript");
            int receipts = 0;
            boolean answered = false;
            for (int i = firstNewRow; i < displayed.length(); i++) {
                JSONObject row = displayed.getJSONObject(i);
                String text = row.optString("text");
                // Only the requested final quote should contain the markers, not the raw tool pages.
                if ("assistant".equals(row.optString("role")) && ANSWER.equals(text)) answered = true;
                else check(!text.contains(TOOL_MARK) && !text.contains(ANSWER_MARK),
                        "raw historical page was copied into the transcript");
                if ("tool".equals(row.optString("role")) && text.contains("已回读本机历史")) receipts++;
            }
            check(answered, "requested quote absent from the final answer");
            check(receipts == recall.listPages + recall.bodyPages, "history receipt count differs from pages read");
            assertOnlyNewHistoryTools((JSONArray) field(chat, "history"), QUESTION);
            assertClosedDispatcher();

            stage = "different_profile_only_reads_its_own_completed_turn";
            selectProfile(B_NAME);
            String bQuestion = "QA 新配置先建立自己的已完成轮次。", bAnswer = "QA 新配置自己的答复";
            runTurn(
                    bQuestion,
                    (request, round) -> {
                        check(
                                !hasHistoryTool(request),
                                "new configuration cannot advertise another profile's full"
                                        + " history");
                        return message("assistant", bAnswer);
                    },
                    bAnswer,
                    false);
            runTurn(
                    "QA 只核对当前配置可以回读的一轮。",
                    new Behavior() {
                        int step;

                        public JSONObject respond(JSONObject request, int round) throws Exception {
                            if (step++ == 0) {
                                check(
                                        hasHistoryTool(request),
                                        "new configuration may read its own newly completed turn");
                                return historyCall("b-list", "", "0");
                            }
                            JSONObject result = lastHistoryResult(request);
                            check(
                                    !result.toString().contains(TOOL_MARK)
                                            && !result.toString().contains(ANSWER_MARK),
                                    "B history result excludes A source even if ordinary visible"
                                            + " answers were shared");
                            if (step == 2) {
                                check(
                                        result.getInt("total_turns") == 1
                                                && result.getJSONArray("turns").length() == 1,
                                        "B history lists exactly its single owned turn");
                                JSONObject row = result.getJSONArray("turns").getJSONObject(0);
                                check(
                                        bQuestion.equals(row.getString("question")),
                                        "B list contains its own question");
                                return historyCall(
                                        "b-read", String.valueOf(row.getInt("turn")), "0");
                            }
                            check(
                                    result.getString("text").contains(bQuestion)
                                            && result.getString("text").contains(bAnswer),
                                    "B body returns only the selected owned text");
                            return message("assistant", "QA 配置隔离核对完成");
                        }
                    },
                    "QA 配置隔离核对完成",
                    false);
            assertClosedDispatcher();

            stage = "explicit_checkpoint_resume_gets_fresh_authorized_history";
            selectProfile(A_NAME);
            seedRecovery();
            reopen(primary);
            quiet("reopening an encrypted checkpoint does not resume it");
            Recall resumed = new Recall(false, RESUME_A);
            int resumedRequests = runTurn(RESUME_Q, resumed, RESUME_A, true);
            check(
                    resumed.text.toString().contains(TOOL_MARK),
                    "explicit recovery can read authorized original text");
            report.putInt("resume_https_requests", resumedRequests);
            check(DRAFT.equals(draft()), "history recovery preserves independent composer draft");
            assertOnlyNewHistoryTools((JSONArray) field(chat, "history"), RESUME_Q);

            stage = "completed_recovery_remains_one_readable_turn";
            runTurn(
                    "QA 核对刚恢复完成任务的原问题、保存的时钟回执和最终答复。",
                    new Behavior() {
                        int step;

                        public JSONObject respond(JSONObject request, int round) throws Exception {
                            if (step++ == 0) return historyCall("after-resume-list", "", "0");
                            JSONObject result = lastHistoryResult(request);
                            if (step == 2) {
                                JSONObject first = result.getJSONArray("turns").getJSONObject(0);
                                check(
                                        RESUME_Q.equals(first.getString("question")),
                                        "manual continuation is still grouped under the original"
                                                + " question");
                                return historyCall(
                                        "after-resume-body",
                                        String.valueOf(first.getInt("turn")),
                                        "0");
                            }
                            String text = result.getString("text");
                            check(
                                    text.contains(RESUME_Q)
                                            && text.contains(OLD_CLOCK)
                                            && text.contains(RESUME_A),
                                    "completed resumed source contains original question, saved"
                                            + " result and final answer together");
                            check(
                                    !text.contains("tool-prefix-")
                                            && !text.contains("answer-head-"),
                                    "old history_read result pages do not become a new historical"
                                            + " source");
                            return message("assistant", "QA 恢复完成轮次回查正确");
                        }
                    },
                    "QA 恢复完成轮次回查正确",
                    false);
            report.putBoolean("completed_recovery_can_be_read_as_one_turn", true);

            stage = "same_profile_changed_model_does_not_reuse_old_owner";
            Object edited = newConfig(EDITED);
            method(
                            credentials,
                            "saveProfile",
                            String.class,
                            String.class,
                            configType,
                            boolean.class)
                    .invoke(credentials, mainId, A_NAME, edited, true);
            runTurn(
                    "QA 同一配置改模型后只处理新问题。",
                    (request, round) -> {
                        check(
                                !hasHistoryTool(request),
                                "same profile ID with changed model cannot read the previous"
                                        + " identity");
                        return message("assistant", "QA 修改模型后的边界正确");
                    },
                    "QA 修改模型后的边界正确",
                    false);

            stage = "new_chat_has_no_other_chat_history";
            newChat();
            runTurn(
                    "QA 新对话只回答这个新问题。",
                    (request, round) -> {
                        check(
                                !hasHistoryTool(request)
                                        && !request.toString().contains(TOOL_MARK)
                                        && !request.toString().contains(ANSWER_MARK),
                                "new chat has neither old source nor history capability");
                        return message("assistant", "QA 新对话边界正确");
                    },
                    "QA 新对话边界正确",
                    false);
            assertClosedDispatcher();
            quiet("all completed historical queries are idle");
            report.putBoolean("real_compression_then_original_text_recovered", true);
            report.putBoolean("private_system_foreign_legacy_and_other_chat_excluded", true);
            report.putBoolean("normal_user_owner_stamp_verified", true);
            report.putBoolean("profile_model_resume_new_chat_boundaries", true);
            report.putBoolean("old_dispatcher_cannot_read_new_turn", true);
            report.putBoolean("no_original_tool_replay", true);
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            report.putString("stage", stage);
            for (int i = 0; error != null && i < 6; i++, error = error.getCause())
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
        report.putInt("https_requests", requests.get());
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private final class Recall implements Behavior {
        final boolean initial;
        final String answer;
        final StringBuilder text = new StringBuilder();
        int listPages, bodyPages, firstChars, selectedTurn, requestedOffset, totalChars = -1;
        boolean body;

        Recall(boolean initial, String answer) {
            this.initial = initial;
            this.answer = answer;
        }

        public JSONObject respond(JSONObject request, int round) throws Exception {
            JSONArray messages = request.getJSONArray("messages");
            if (round == 0) {
                check(
                        hasHistoryTool(request),
                        "actual selected model receives history_read capability");
                firstChars = messages.toString().length();
                if (initial) {
                    check(
                            messages.toString().contains("[较早上下文已压缩]")
                                    && firstChars < original.toString().length() * 0.8,
                            "first real POST materially compresses the long original history");
                    check(
                            !messages.toString().contains(TOOL_MARK)
                                    && !messages.toString().contains(ANSWER_MARK),
                            "unique tool and assistant middle markers are absent from the actual"
                                    + " first POST");
                    oldDispatcher = field(field(chat, "tools"), "turnTools");
                    check(
                            oldDispatcher != null,
                            "actual Runner owns a per-turn history dispatcher");
                } else {
                    check(
                            messages.toString().contains(OLD_CLOCK),
                            "resume retains the recorded old clock result without replay");
                }
                return historyCall(prefix() + "list-0", "", "0");
            }
            JSONObject result = lastHistoryResult(request);
            check(
                    result.getInt("offset") == requestedOffset,
                    "history response belongs to the exact requested page");
            if (!body) {
                listPages++;
                JSONArray turns = result.getJSONArray("turns");
                check(turns.length() <= 20, "bounded history list page");
                if (initial)
                    check(
                            result.getInt("total_turns") == 98,
                            "unstamped and foreign-owned turns are excluded");
                for (int i = 0; i < turns.length(); i++) {
                    JSONObject item = turns.getJSONObject(i);
                    check(
                            !item.getString("question").startsWith("QA 旧问题 55：")
                                    && !item.getString("question").startsWith("QA 旧问题 75："),
                            "list excludes unowned old questions");
                    if (targetQuestion.equals(item.getString("question")))
                        selectedTurn = item.getInt("turn");
                }
                if (selectedTurn == 0) {
                    check(
                            !result.isNull("next_offset"),
                            "target remains discoverable through returned list cursor");
                    int next = result.getInt("next_offset");
                    check(next > requestedOffset, "list pagination advances");
                    requestedOffset = next;
                    return historyCall(prefix() + "list-" + listPages, "", String.valueOf(next));
                }
                body = true;
                requestedOffset = 0;
                return historyCall(prefix() + "body-0", String.valueOf(selectedTurn), "0");
            }
            bodyPages++;
            check(
                    result.getInt("turn") == selectedTurn,
                    "body stays on the selected historical turn");
            if (totalChars < 0) totalChars = result.getInt("total_chars");
            check(
                    totalChars == result.getInt("total_chars"),
                    "immutable text size remains stable during pagination");
            String page = result.getString("text");
            check(page.length() <= 8000, "bounded plain-text historical page");
            text.append(page);
            if (!initial && text.toString().contains(TOOL_MARK))
                return message("assistant", answer);
            if (!result.isNull("next_offset")) {
                int next = result.getInt("next_offset");
                check(
                        next == requestedOffset + page.length(),
                        "body cursor follows actual returned UTF-16 text length");
                requestedOffset = next;
                return historyCall(
                        prefix() + "body-" + bodyPages,
                        String.valueOf(selectedTurn),
                        String.valueOf(next));
            }
            check(
                    text.length() == totalChars
                            && text.toString().contains(TOOL_MARK)
                            && text.toString().contains(ANSWER_MARK),
                    "all original selected-turn text assembled from actual pages");
            return message("assistant", answer);
        }

        private String prefix() {
            return initial ? "recall-" : "resume-history-";
        }
    }

    private JSONArray historyFixture() throws Exception {
        JSONArray base = LocalAgentContextSmoke.historyFixture();
        Object a = config(mainId);
        String own = owner(a);
        Object foreign =
                method(a, "withProfile", String.class).invoke(a, "qa-unselected-history-profile");
        String other = owner(foreign);
        int turn = -1;
        JSONArray result =
                new JSONArray()
                        .put(
                                message(
                                        "system",
                                        (String) field(chat, "MEMORY_MARKER") + SYSTEM_MARK));
        for (int i = 0; i < base.length(); i++) {
            JSONObject row = base.getJSONObject(i);
            if ("user".equals(row.optString("role"))) {
                turn++;
                if (turn != 55) row.put("_localHistoryOwner", turn == 75 ? other : own);
                if (turn == 65) targetQuestion = row.getString("content");
            }
            if (turn == 65 && "tool".equals(row.optString("role")))
                row.put(
                        "content",
                        repeat("tool-prefix-", 500) + TOOL_MARK + repeat("tool-tail-", 600));
            if (turn == 65 && row.has("tool_calls"))
                row.getJSONArray("tool_calls")
                        .getJSONObject(0)
                        .getJSONObject("function")
                        .put("arguments", new JSONObject().put("qa", ARG_MARK).toString());
            if ("assistant".equals(row.optString("role")) && !row.has("tool_calls")) {
                if (turn == 65)
                    row.put(
                                    "content",
                                    repeat("answer-head-", 450)
                                            + ANSWER_MARK
                                            + repeat("answer-tail-", 400))
                            .put("_localAnthropic", new JSONObject().put("secret", NATIVE_MARK));
                if (turn == 35 || turn == 55 || turn == 75)
                    row.put(
                            "content",
                            repeat("boundary-head-", 500)
                                    + (turn == 35
                                            ? UNREAD_MARK
                                            : turn == 55 ? LEGACY_MARK : FOREIGN_MARK)
                                    + repeat("boundary-tail-", 500));
            }
            result.put(row);
        }
        return result;
    }

    private void assertOriginalPreserved() throws Exception {
        JSONArray saved =
                new JSONObject(chats.getString("chat:" + primary, "{}")).getJSONArray("history");
        int at = 0;
        for (int i = 0; i < original.length(); i++) {
            JSONObject row = original.getJSONObject(i);
            if ("system".equals(row.optString("role"))) continue;
            check(
                    row.toString().equals(saved.getJSONObject(at++).toString()),
                    "original non-system source row remains byte-equivalent locally");
        }
        check(
                saved.toString().contains(TOOL_MARK) && saved.toString().contains(ANSWER_MARK),
                "compression never replaces the saved original text");
    }

    private void assertOnlyNewHistoryTools(JSONArray history, String question) throws Exception {
        boolean current = false;
        int tools = 0;
        for (int i = 0; i < history.length(); i++) {
            JSONObject row = history.getJSONObject(i);
            if ("user".equals(row.optString("role")) && question.equals(row.optString("content"))) {
                current = true;
                continue;
            }
            if (!current) continue;
            JSONArray calls = row.optJSONArray("tool_calls");
            if (calls != null)
                for (int j = 0; j < calls.length(); j++) {
                    JSONObject call = calls.getJSONObject(j);
                    if (!"resume-clock-sentinel".equals(call.getString("id"))) {
                        check(
                                "history_read"
                                        .equals(call.getJSONObject("function").getString("name")),
                                "new tool dispatches are history reads, never replay of original"
                                        + " tools");
                        tools++;
                    }
                }
            if ("resume-clock-sentinel".equals(row.optString("tool_call_id")))
                check(
                        OLD_CLOCK.equals(row.getString("content")),
                        "saved clock sentinel was not executed again");
        }
        check(tools > 0, "actual history tool results committed through normal Runner");
    }

    private void seedRecovery() throws Exception {
        Object store = field(chat, "checkpoints"), current = config(mainId);
        Class<?> snapshot =
                activity.getClassLoader()
                        .loadClass("local.ai.anywhere.LocalAgentCheckpoint$Snapshot");
        Method save =
                method(
                        store,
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
        JSONArray messages = new JSONArray(field(chat, "history").toString());
        messages.put(message("user", RESUME_Q).put("_localHistoryOwner", owner(current)));
        Object point =
                method(store, "begin", String.class, String.class, configType)
                        .invoke(store, primary, RESUME_Q, current);
        point = save.invoke(store, point, messages, "READY", "", "", 0, 0, 0, "");
        messages.put(toolCall("resume-clock-sentinel", "read_clock", new JSONObject()));
        point =
                save.invoke(
                        store,
                        point,
                        messages,
                        "TOOL_RUNNING",
                        "read_clock",
                        "resume-clock-sentinel",
                        1,
                        1,
                        0,
                        "");
        messages.put(
                new JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", "resume-clock-sentinel")
                        .put("content", OLD_CLOCK));
        save.invoke(store, point, messages, "TOOL_DONE", "", "", 1, 1, 1, "");
        ui(
                () -> {
                    method(chat, "addRow", String.class, String.class)
                            .invoke(chat, "user", RESUME_Q);
                    ((JSONObject) field(chat, "session")).put("pending", true);
                    ((EditText) field(chat, "input")).setText(DRAFT);
                    method(chat, "save").invoke(chat);
                    return null;
                });
    }

    private interface Behavior {
        JSONObject respond(JSONObject request, int round) throws Exception;
    }

    private int runTurn(String question, Behavior behavior, String expected, boolean resume)
            throws Exception {
        Object current = method(credentials, "load").invoke(credentials);
        String model = (String) field(current, "model"),
                token = (String) field(current, "apiKey"),
                stamp = owner(current);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger rounds = new AtomicInteger();
        Thread responder =
                new Thread(
                        () -> {
                            try {
                                final boolean[] finished = {false};
                                while (!finished[0]) {
                                    check(
                                            rounds.get() < 8,
                                            "controlled conversation obeys real eight-round cap");
                                    ChatModelFixture.exchange(
                                            server,
                                            token,
                                            request -> {
                                                int round = rounds.getAndIncrement();
                                                requests.incrementAndGet();
                                                check(
                                                        model.equals(request.getString("model")),
                                                        "actual request uses selected exact model");
                                                String wire = request.toString();
                                                for (String hidden :
                                                        new String[] {
                                                            SYSTEM_MARK,
                                                            OTHER_CHAT,
                                                            FOREIGN_MARK,
                                                            LEGACY_MARK,
                                                            UNREAD_MARK,
                                                            NATIVE_MARK,
                                                            "_localHistoryOwner"
                                                        })
                                                    check(
                                                            !wire.contains(hidden),
                                                            "unread private or out-of-scope source"
                                                                + " never appears on actual wire");
                                                check(
                                                        request.getJSONArray("messages")
                                                                .toString()
                                                                .contains(question),
                                                        "current question survives actual request"
                                                                + " preparation");
                                                JSONObject reply = behavior.respond(request, round);
                                                finished[0] = !reply.has("tool_calls");
                                                return reply;
                                            });
                                }
                            } catch (Throwable error) {
                                failure.set(error);
                            }
                        },
                        "history-recall-https");
        responder.setDaemon(true);
        responder.start();
        ui(
                () -> {
                    if (resume)
                        check(
                                ((View) field(chat, "continueTask")).performClick(),
                                "explicit real checkpoint continue");
                    else {
                        ((EditText) field(chat, "input")).setText(question);
                        check(
                                ((View) field(chat, "send")).performClick(),
                                "normal native chat Send");
                    }
                    return null;
                });
        responder.join(45000);
        if (failure.get() != null)
            throw new IllegalStateException("actual history HTTPS fixture", failure.get());
        check(!responder.isAlive(), "all actual HTTP exchanges completed");
        waitFor(
                () -> !(Boolean) field(chat, "running") && hasVisibleAnswer(expected),
                "final answer delivered through original chat UI");
        JSONArray history = (JSONArray) field(chat, "history");
        boolean found = false;
        for (int i = 0; i < history.length(); i++) {
            JSONObject row = history.getJSONObject(i);
            if ("user".equals(row.optString("role")) && question.equals(row.optString("content"))) {
                check(
                        stamp.equals(row.optString("_localHistoryOwner")),
                        "normal user row has production exact-configuration owner stamp");
                found = true;
            }
        }
        check(found, "current question persisted locally");
        return rounds.get();
    }

    private boolean hasVisibleAnswer(String expected) throws Exception {
        JSONArray transcript = (JSONArray) field(chat, "transcript");
        for (int i = 0; i < transcript.length(); i++) {
            JSONObject row = transcript.getJSONObject(i);
            if ("assistant".equals(row.optString("role")) && expected.equals(row.optString("text")))
                return true;
        }
        return false;
    }

    private JSONObject lastHistoryResult(JSONObject request) throws Exception {
        JSONArray messages = request.getJSONArray("messages");
        JSONObject last = messages.getJSONObject(messages.length() - 1);
        check(
                "tool".equals(last.getString("role")),
                "model receives actual tool result before next reasoning step");
        String text = last.getString("content");
        check(text.length() <= 15000, "history JSON fits tool boundary");
        JSONObject result = new JSONObject(text);
        check(
                result.getBoolean("historical")
                        && "current_conversation_history".equals(result.getString("source"))
                        && result.getString("notice").contains("不是当前设备状态"),
                "history results explicitly distinguish old records from current device state");
        for (String excluded :
                new String[] {
                    SYSTEM_MARK,
                    OTHER_CHAT,
                    NATIVE_MARK,
                    ARG_MARK,
                    LEGACY_MARK,
                    FOREIGN_MARK,
                    UNREAD_MARK
                })
            check(
                    !text.contains(excluded),
                    "tool result contains only selected permitted plain historical text");
        return result;
    }

    private static boolean hasHistoryTool(JSONObject request) throws Exception {
        JSONArray tools = request.optJSONArray("tools");
        if (tools != null)
            for (int i = 0; i < tools.length(); i++)
                if ("history_read"
                        .equals(tools.getJSONObject(i).getJSONObject("function").getString("name")))
                    return true;
        return false;
    }

    private static JSONObject historyCall(String id, String turn, String offset) throws Exception {
        return toolCall(
                id, "history_read", new JSONObject().put("turn", turn).put("offset", offset));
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

    private void assertClosedDispatcher() throws Exception {
        check(
                oldDispatcher != null
                        && ((JSONArray) method(oldDispatcher, "definitions").invoke(oldDispatcher))
                                        .length()
                                == 0,
                "old completed dispatcher cannot advertise a later turn's history");
        Class<?> cancellation =
                activity.getClassLoader()
                        .loadClass("local.ai.anywhere.LocalAgentRunner$Cancellation");
        Object token =
                Proxy.newProxyInstance(
                        cancellation.getClassLoader(),
                        new Class<?>[] {cancellation},
                        (proxy, method, args) ->
                                "isCancelled".equals(method.getName()) ? false : null);
        boolean rejected = false;
        try {
            method(oldDispatcher, "execute", String.class, JSONObject.class, cancellation)
                    .invoke(
                            oldDispatcher,
                            "history_read",
                            new JSONObject().put("turn", "1").put("offset", "0"),
                            token);
        } catch (InvocationTargetException error) {
            rejected = error.getCause() instanceof InterruptedIOException;
        }
        check(
                rejected,
                "old closed dispatcher refuses historical data rather than rebinding to current"
                        + " chat");
    }

    private String addProfile(String name, String model, boolean active) throws Exception {
        Object profile =
                method(
                                credentials,
                                "saveProfile",
                                String.class,
                                String.class,
                                configType,
                                boolean.class)
                        .invoke(credentials, null, name, newConfig(model), active);
        String id = (String) field(profile, "id");
        ownedProfiles.add(id);
        return id;
    }

    private Object newConfig(String model) throws Exception {
        Constructor<?> constructor =
                configType.getDeclaredConstructor(String.class, String.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(
                "https://127.0.0.1:" + server.getLocalPort() + "/v1/chat/completions",
                model,
                KEY + "-" + model);
    }

    private Object config(String id) throws Exception {
        return method(credentials, "load", String.class).invoke(credentials, id);
    }

    private String owner(Object config) throws Exception {
        return (String) method(config, "historyOwner").invoke(config);
    }

    private List<?> profiles() throws Exception {
        return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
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

    private String newChat() throws Exception {
        ui(
                () -> {
                    method(chat, "newChat").invoke(chat);
                    return null;
                });
        String id = (String) field(chat, "sessionId");
        check(
                !ownedChats.contains(id),
                "fixture creates a distinct chat instead of replacing another");
        ownedChats.add(id);
        return id;
    }

    private void reopen(String id) throws Exception {
        ui(
                () -> {
                    method(chat, "close").invoke(chat);
                    chats.edit().putString("selected", id).commit();
                    method(chat, "open").invoke(chat);
                    return null;
                });
        check(id.equals(field(chat, "sessionId")), "exact original local chat reopened");
    }

    private void setHistory(JSONArray history) throws Exception {
        JSONArray transcript = new JSONArray();
        for (int i = 0; i < history.length(); i++) {
            JSONObject row = history.getJSONObject(i);
            if (!"system".equals(row.optString("role"))
                    && !"tool".equals(row.optString("role"))
                    && !row.has("tool_calls"))
                transcript.put(
                        new JSONObject()
                                .put("role", row.getString("role"))
                                .put("text", row.optString("content")));
        }
        ui(
                () -> {
                    setField(chat, "history", new JSONArray(history.toString()));
                    setField(chat, "transcript", transcript);
                    method(chat, "save").invoke(chat);
                    method(chat, "render").invoke(chat);
                    return null;
                });
    }

    private void cleanup() throws Exception {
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
            for (Object profile : profiles()) {
                Object config = field(profile, "config");
                check(
                        ownedProfiles.contains(field(profile, "id"))
                                && (KEY + "-" + field(config, "model"))
                                        .equals(field(config, "apiKey")),
                        "cleanup owns every synthetic model profile");
            }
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
            if (previousSelection == null || previousSelection.isEmpty()) edit.remove("selected");
            else edit.putString("selected", previousSelection);
            check(
                    edit.commit(),
                    "only owned synthetic chats removed and original selection restored");
        }
    }

    private void quiet(String why) throws Exception {
        server.setSoTimeout(350);
        try (Socket unexpected = server.accept()) {
            throw new IllegalStateException("unexpected model connection: " + why);
        } catch (SocketTimeoutException expected) {
            check(true, why);
        } finally {
            server.setSoTimeout(20000);
        }
    }

    private void click(String label) throws Exception {
        waitFor(
                () ->
                        ui(
                                () -> {
                                    List<?> sheets = (List<?>) field(chat, "sheets");
                                    for (int i = sheets.size() - 1; i >= 0; i--) {
                                        Dialog dialog = (Dialog) field(sheets.get(i), "dialog");
                                        if (!dialog.isShowing()) continue;
                                        View view = find(dialog.getWindow().getDecorView(), label);
                                        if (view != null) {
                                            while (!view.isClickable()
                                                    && view.getParent() instanceof View)
                                                view = (View) view.getParent();
                                            return view.isEnabled()
                                                    && view.isClickable()
                                                    && view.performClick();
                                        }
                                        return false;
                                    }
                                    return false;
                                }),
                "native profile control: " + label);
    }

    private static View find(View root, String label) {
        if (label.contentEquals(
                        root.getContentDescription() == null ? "" : root.getContentDescription())
                || root instanceof TextView && label.contentEquals(((TextView) root).getText()))
            return root;
        if (root instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
                View found = find(((ViewGroup) root).getChildAt(i), label);
                if (found != null) return found;
            }
        return null;
    }

    private String draft() throws Exception {
        return ((EditText) field(chat, "input")).getText().toString();
    }

    private void waitFor(Callable<Boolean> predicate, String why) throws Exception {
        long until = SystemClock.elapsedRealtime() + 12000;
        do {
            if (predicate.call()) {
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

    private void check(boolean value, String why) {
        if (!value) throw new IllegalStateException(why);
        assertions.incrementAndGet();
    }

    private static JSONObject message(String role, String content) throws Exception {
        return new JSONObject().put("role", role).put("content", content);
    }

    private static String repeat(String value, int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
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
}
