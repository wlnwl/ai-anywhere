package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Synthetic loopback Mika history; the sole permitted POST is one explicitly confirmed clock
 * fixture.
 */
public final class LocalAgentMikaHistorySmoke extends Instrumentation {
    private static final String TOKEN = "mika_history_qa_only_0123456789abcdef0123456789",
            PRIVATE = "QA_PRIVATE_UNDISPLAYED_FIELD";
    private static final String DONE = "11111111-1111-4111-8111-111111111111",
            UNCERTAIN = "22222222-2222-4222-8222-222222222222",
            FAILED = "33333333-3333-4333-8333-333333333333",
            MISSING = "44444444-4444-4444-8444-444444444444",
            WAITING = "55555555-5555-4555-8555-555555555555";
    private static final String RICH =
            "虚构任务答复：已整理三项记录。\n一、中文与 emoji：你好 📝\n二、保留多行与标点。\n三、这里只是测试历史，没有操作任何应用。";
    private static final String UPDATE = "更新后的虚构最终答复",
            DRAFT = "浏览 Mika 历史时保留的手机草稿",
            PENDING = "QA 不得被 Mika 历史开始执行的待办",
            GOAL = "打开系统时钟并查看闹钟列表。";
    private final AtomicInteger assertions = new AtomicInteger();
    private String stage = "guard", ownerSession;
    private Activity activity;
    private Object chat, modelCredentials, mikaCredentials, mikaUi, queue;
    private Fixture fixture;
    private String credentialMode;
    private String fixtureCipher;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        credentialMode = args == null ? null : args.getString("credentials");
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        boolean owned = false;
        try {
            LocalAgentCalendarSmoke.guard(this);
            if (credentialMode != null) {
                probeCredentials(report);
                report.putBoolean("ok", true);
                return;
            }
            activity =
                    startActivitySync(
                            new Intent(Intent.ACTION_MAIN)
                                    .setClassName(
                                            "local.ai.anywhere", "local.ai.anywhere.MainActivity")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = field(activity, "localAgentUi");
            modelCredentials = field(chat, "credentials");
            mikaCredentials = construct("MikaCredentials", Context.class, activity);
            check(
                    !(Boolean) field(activity, "ready")
                            && ((String) field(activity, "server")).isEmpty()
                            && method(modelCredentials, "load").invoke(modelCredentials) == null
                            && clearedCredentials(activity.getSharedPreferences("mika_app_control", 0).getAll()),
                    "isolated target has no account, model or actual Mika token");
            fixture = new Fixture();
            fixture.start();
            long usage = usage();
            onMain(
                    () -> {
                        method(chat, "open").invoke(chat);
                        method(chat, "newChat").invoke(chat);
                    });
            ownerSession = (String) field(chat, "sessionId");
            mikaUi = field(chat, "mikaUi");
            queue = construct("LocalAgentQueue", Context.class, activity);
            Class<?> config =
                    activity.getClassLoader()
                            .loadClass("local.ai.anywhere.LocalAgentRunner$Config");
            method(queue, "enqueue", String.class, String.class, config, List.class, List.class)
                    .invoke(
                            queue,
                            ownerSession,
                            PENDING,
                            null,
                            Collections.emptyList(),
                            Collections.emptyList());
            stage = "unconfigured_entry";
            command("/Mika");
            waitRead();
            check(
                    screen().contains("连接") && fixture.gets.get() == 0,
                    "unconfigured task entry explains connection without GET, POST or model");
            closeMika();
            method(mikaCredentials, "save", int.class, String.class, boolean.class)
                    .invoke(mikaCredentials, fixture.server.getLocalPort(), TOKEN, false);
            owned = true;
            fixtureCipher = activity.getSharedPreferences("mika_app_control", 0)
                    .getString("token", "");
            check(
                    !activity.getSharedPreferences("mika_app_control", 0)
                            .getAll()
                            .toString()
                            .contains(TOKEN),
                    "fixture token is encrypted by actual Android Keystore");
            stage = "read_refresh_save_original_chat";
            command("/Mika 任务");
            waitList();
            check(
                    screen().contains("最近最多 20")
                            && (screen().contains("不是全部") || screen().contains("不包括全部")),
                    "public task history scope disclosed");
            int listGets = fixture.gets.get();
            click("刷新任务列表");
            waitList();
            check(fixture.gets.get() == listGets + 1, "explicit list refresh makes one GET");
            onMain(() -> ((EditText) field(chat, "input")).setText(DRAFT));
            String history = field(chat, "history").toString(),
                    transcript = field(chat, "transcript").toString();
            select(DONE);
            String first = detail();
            check(
                    first.contains(RICH) && first.contains("Mika 报告核验通过"),
                    "real GET detail renders full rich answer and reported verification");
            check(
                    !first.contains(PRIVATE) && !first.contains(TOKEN),
                    "unknown raw fields and credential never rendered");
            check(
                    transcript.equals(field(chat, "transcript").toString()),
                    "selecting a remote task alone never saves it to chat");
            fixture.updated = true;
            int details = fixture.details.get();
            click("刷新任务");
            waitRead();
            check(
                    detail().contains(UPDATE) && fixture.details.get() == details + 1,
                    "explicit detail refresh fetches latest answer once");
            String saved = detail();
            click("保存到当前对话");
            waitFor(
                    () -> field(chat, "transcript").toString().contains(UPDATE),
                    "explicit preview saved to original chat");
            check(
                    history.equals(field(chat, "history").toString())
                            && ownerSession.equals(field(chat, "sessionId"))
                            && DRAFT.contentEquals(((EditText) field(chat, "input")).getText()),
                    "import does not change model history, owner or draft");
            checkQueue();
            int rows = ((JSONArray) field(chat, "transcript")).length();
            check(!node("已保存到当前对话").isEnabled(), "same preview cannot be saved twice");
            closeMika();
            check(
                    ((JSONArray) field(chat, "transcript")).length() == rows && hasReceipt(saved),
                    "exact preview is stored as one local Mika receipt");
            visibility(saved, history);
            onMain(
                    () -> {
                        method(chat, "close").invoke(chat);
                        method(chat, "open").invoke(chat);
                    });
            check(
                    hasReceipt(saved) && ownerSession.equals(field(chat, "sessionId")),
                    "explicitly saved result survives reopening same chat");
            stage = "uncertain_failed_and_waiting_results";
            inspect(UNCERTAIN, "未能核实全部结果", "仍未确认的事项", true);
            inspect(FAILED, "失败原因", "失败不代表此前操作均未发生", true);
            inspect(MISSING, "接口未提供核验结果", "不能视为已核实", false);
            inspect(WAITING, "Mika 当前追问", "没有提交回答或批准操作", false);
            check(
                    history.equals(field(chat, "history").toString()),
                    "all selected remote result types stay out of model context");
            checkQueue();
            stage = "service_and_response_rejections";
            errors();
            stage = "abandoned_owner_late_result";
            abandon();
            stage = "explicit_clock_preview_and_single_submit";
            clock();
            fixture.healthy();
            check(
                    fixture.posts.get() == 1
                            && fixture.forbidden.get() == 0
                            && fixture.leaks.get() == 0,
                    "only one authorized fixture creation; no cancel, arbitrary target or redirect"
                        + " request");
            check(
                    method(modelCredentials, "load").invoke(modelCredentials) == null
                            && usage() == usage,
                    "Mika viewing and explicit clock handoff never configure or call a model");
            report.putBoolean("explicit_preview_only_save", true);
            report.putBoolean("rich_uncertain_failed_waiting_results", true);
            report.putBoolean("history_draft_queue_isolated", true);
            report.putBoolean("late_owner_result_ignored", true);
            report.putBoolean("error_bodies_and_redirects_not_exposed", true);
            report.putBoolean("single_explicit_clock_post", true);
            report.putBoolean("no_model_requests", true);
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            report.putString("stage", stage);
            if (fixture != null && fixture.failure.get() != null)
                report.putString("fixture_error", fixture.failure.get().toString());
            for (int i = 0; error != null && i < 5; i++, error = error.getCause())
                report.putString("error_" + i, error.toString());
        } finally {
            try {
                if (mikaUi != null) onMain(() -> method(mikaUi, "close").invoke(mikaUi));
                if (queue != null && ownerSession != null) {
                    List<?> items = items();
                    for (Object ignored : new ArrayList<Object>(items)) {
                        List<?> latest = items();
                        if (!latest.isEmpty())
                            method(queue, "remove", latest.get(0).getClass())
                                    .invoke(queue, latest.get(0));
                    }
                    check(items().isEmpty(), "only own pending fixture removed");
                }
                if (owned) {
                    SharedPreferences prefs = activity.getSharedPreferences("mika_app_control", 0);
                    check(fixtureCipher.equals(prefs.getString("token", ""))
                                    && prefs.getInt("port", -1) == fixture.server.getLocalPort(),
                            "cleanup still owns the exact synthetic credential record");
                    method(mikaCredentials, "clear").invoke(mikaCredentials);
                    check(clearedCredentials(prefs.getAll()), "production clear removes credentials and leaves only explicit disconnected mode");
                    report.putBoolean(
                            "fixture_credentials_cleared",
                            "".equals(method(mikaCredentials, "token").invoke(mikaCredentials)));
                }
            } catch (Exception error) {
                report.putBoolean("ok", false);
                report.putString("cleanup_error", error.toString());
            }
            if (fixture != null) {
                fixture.close();
                report.putInt("get_requests", fixture.gets.get());
                report.putInt("post_requests", fixture.posts.get());
                report.putInt("http_requests", fixture.gets.get() + fixture.posts.get());
            }
            if (credentialMode != null) {
                report.putInt("assertions", assertions.get());
                finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED,
                        report);
            }
        }
        report.putInt("assertions", assertions.get());
        if (credentialMode == null)
            finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    /** Read-only verification after the runner force-stops the previous process. */
    private void probeCredentials(Bundle report) throws Exception {
        check("verify_clear".equals(credentialMode), "recognized read-only cleanup verification");
        Context target = getTargetContext();
        SharedPreferences prefs = target.getSharedPreferences("mika_app_control", 0);
        Map<String, ?> stored = prefs.getAll();
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        boolean alias = keys.containsAlias("ai-anywhere.mika-token.v1");
        report.putString("credential_keys", new java.util.TreeSet<>(stored.keySet()).toString());
        report.putBoolean("credential_alias_present", alias);
        check(clearedCredentials(stored), "production clear persists across force-stop and fresh process");
        check(!alias, "production clear removes only its dedicated token key");
    }

    private void inspect(String id, String first, String second, boolean save) throws Exception {
        command("/Mika");
        waitList();
        select(id);
        String text = detail();
        check(
                text.contains(first) && text.contains(second),
                "task status and uncertainty correctly rendered for " + id);
        check(!text.contains(PRIVATE), "unrecognized raw result excluded");
        if (save) {
            click("保存到当前对话");
            waitFor(() -> hasReceipt(text), "explicit status result saved locally");
        }
        closeMika();
    }

    private void errors() throws Exception {
        for (Mode mode :
                new Mode[] {
                    Mode.AUTH401,
                    Mode.AUTH403,
                    Mode.SERVER500,
                    Mode.HTML,
                    Mode.JSON,
                    Mode.REDIRECT,
                    Mode.OVERSIZE
                }) {
            fixture.mode = mode;
            int before = fixture.posts.get();
            command("/Mika");
            waitRead();
            String text = screen();
            check(
                    text.contains("尚未取得任务列表"),
                    "rejected list is not presented as fetched history: " + mode);
            check(
                    !text.contains(PRIVATE) && !text.contains(TOKEN),
                    "service error body not echoed: " + mode);
            check(fixture.posts.get() == before, "read rejection cannot create a task");
            fixture.healthy();
            closeMika();
        }
        for (Mode mode : new Mode[] {Mode.BAD_STATUS, Mode.MISMATCH}) {
            fixture.mode = Mode.NORMAL;
            command("/Mika");
            waitList();
            fixture.mode = mode;
            click("查看 Mika 任务：" + DONE);
            waitRead();
            check(
                    detail().contains("本次详情未能读取") && !node("保存到当前对话").isEnabled(),
                    "invalid detail cannot be imported: " + mode);
            closeMika();
        }
        fixture.mode = Mode.NORMAL;
    }

    private void abandon() throws Exception {
        fixture.mode = Mode.LATE;
        fixture.gate = new CountDownLatch(1);
        fixture.arrived = new CountDownLatch(1);
        int beforeRows = ((JSONArray) field(chat, "transcript")).length();
        command("/Mika");
        check(
                fixture.arrived.await(8, TimeUnit.SECONDS),
                "actual delayed list GET reached fixture");
        onMain(
                () -> {
                    method(chat, "close").invoke(chat);
                    method(chat, "open").invoke(chat);
                    method(chat, "newChat").invoke(chat);
                    ((EditText) field(chat, "input")).setText(DRAFT);
                });
        String replacement = (String) field(chat, "sessionId"),
                history = field(chat, "history").toString(),
                transcript = field(chat, "transcript").toString();
        fixture.gate.countDown();
        waitFor(
                () -> fixture.lateFinished,
                "late server response completes or observes closed socket");
        SystemClock.sleep(180);
        check(
                !ownerSession.equals(replacement)
                        && history.equals(field(chat, "history").toString())
                        && transcript.equals(field(chat, "transcript").toString())
                        && DRAFT.contentEquals(((EditText) field(chat, "input")).getText()),
                "late history cannot append to replacement chat or overwrite draft");
        check(field(mikaUi, "sheet") == null, "old history surface is closed");
        check(beforeRows > 0, "abandon fixture had saved source-chat records");
        fixture.mode = Mode.NORMAL;
    }

    private void clock() throws Exception {
        int gets = fixture.gets.get();
        for (String[] preview :
                new String[][] {
                    {"/Mika 倒计时 10 分钟", "在系统时钟中设置 600 秒倒计时。"},
                    {"/Mika 闹钟 07:30", "在系统时钟中设置一个本地时间 07:30 的一次性闹钟。"},
                    {"/Mika 查看闹钟", GOAL}
                }) {
            command(preview[0]);
            node("交给 Mika");
            check(
                    screen().contains(preview[1])
                            && fixture.posts.get() == 0
                            && fixture.gets.get() == gets,
                    "fixed clock goal is fully previewed before any request");
            click("取消");
            check(fixture.posts.get() == 0, "cancelled preview submits nothing");
        }
        command("/Mika 查看闹钟 然后发消息给别人");
        node("请到 Mika 创建任务");
        check(
                fixture.posts.get() == 0 && fixture.gets.get() == gets,
                "extra free-form target is not submitted or interpreted by a model");
        click("返回对话");
        command("/Mika 查看闹钟");
        node("交给 Mika");
        fixture.allowStart = true;
        click("交给 Mika");
        waitFor(() -> fixture.posts.get() == 1, "explicit fixed task POST received");
        node("查看任务答复");
        String history = field(chat, "history").toString();
        onMain(() -> ((EditText) field(chat, "input")).setText(DRAFT));
        fixture.allowStart = false;
        click("查看任务答复");
        waitRead();
        check(
                detail().contains("虚构时钟任务最终结果") && detail().contains(fixture.createdId),
                "direct terminal action GET reads same created task UUID without first loading"
                    + " list");
        click("保存到当前对话");
        waitFor(
                () -> field(chat, "transcript").toString().contains("虚构时钟任务最终结果"),
                "same task status and final result explicitly imported");
        check(
                history.equals(field(chat, "history").toString())
                        && DRAFT.contentEquals(((EditText) field(chat, "input")).getText()),
                "created task result does not alter model history or draft");
        closeMika();
    }

    private void visibility(String text, String history) throws Exception {
        boolean full = (Boolean) method(activity, "showFullProcess").invoke(activity);
        int before = fixture.gets.get();
        for (boolean value : new boolean[] {false, true}) {
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");
            click("Agent 执行过程");
            click(value ? "full · 完整过程" : "summary · 摘要");
            onMain(
                    () ->
                            check(
                                    rendered((View) field(chat, "rows")).contains(text),
                                    "saved Mika result remains visible in summary/full"));
        }
        if (!full) {
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");
            click("Agent 执行过程");
            click("summary · 摘要");
        }
        check(
                history.equals(field(chat, "history").toString()) && fixture.gets.get() == before,
                "display preference starts no Mika GET or model request");
    }

    private void command(String text) throws Exception {
        onMain(
                () -> {
                    ((EditText) field(chat, "input")).setText(text);
                    check(
                            ((View) field(chat, "send")).performClick(),
                            "normal no-model chat command");
                });
    }

    private void waitList() throws Exception {
        waitRead();
        node("查看 Mika 任务：" + DONE);
    }

    private void waitRead() throws Exception {
        waitFor(
                () -> field(mikaUi, "reader") == null && field(mikaUi, "sheet") != null,
                "Mika read completed");
        fixture.healthy();
    }

    private static boolean clearedCredentials(Map<String, ?> stored) {
        return stored.isEmpty() || stored.size() == 1 && "disconnected".equals(stored.get("connection_mode"));
    }

    private void select(String id) throws Exception {
        click("查看 Mika 任务：" + id);
        waitRead();
        check(detail().contains(id), "detail belongs to clicked public task");
    }

    private String detail() throws Exception {
        return ((TextView) field(mikaUi, "body")).getText().toString();
    }

    private void closeMika() throws Exception {
        onMain(() -> method(mikaUi, "close").invoke(mikaUi));
    }

    private void checkQueue() throws Exception {
        List<?> items = items();
        check(
                items.size() == 1
                        && PENDING.equals(field(items.get(0), "text"))
                        && "PENDING".equals(field(items.get(0), "state").toString()),
                "existing queue remains pending and unchanged");
    }

    private List<?> items() throws Exception {
        return (List<?>) method(queue, "list", String.class).invoke(queue, ownerSession);
    }

    private boolean hasReceipt(String text) throws Exception {
        JSONArray rows = (JSONArray) field(chat, "transcript");
        int count = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if ("mika".equals(row.optString("role")) && text.equals(row.optString("text"))) count++;
        }
        return count == 1;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private long usage() throws Exception {
        Object ledger = field(chat, "usageLedger");
        Class range =
                activity.getClassLoader()
                        .loadClass("local.ai.anywhere.LocalAgentUsageLedger$Range");
        Object report = method(ledger, "report", range).invoke(ledger, Enum.valueOf(range, "ALL"));
        return (Long) field(field(report, "total"), "requests");
    }

    private enum Mode {
        NORMAL,
        AUTH401,
        AUTH403,
        SERVER500,
        HTML,
        JSON,
        REDIRECT,
        OVERSIZE,
        BAD_STATUS,
        MISMATCH,
        LATE
    }

    private final class Fixture implements AutoCloseable {
        final ServerSocket server;
        final AtomicInteger gets = new AtomicInteger(),
                posts = new AtomicInteger(),
                details = new AtomicInteger(),
                forbidden = new AtomicInteger(),
                leaks = new AtomicInteger();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        volatile Mode mode = Mode.NORMAL;
        volatile boolean updated, allowStart, closed, lateFinished;
        volatile String createdId;
        CountDownLatch arrived, gate;
        Thread thread;

        Fixture() throws Exception {
            server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
            server.setSoTimeout(300);
        }

        void start() {
            thread =
                    new Thread(
                            () -> {
                                while (!closed)
                                    try {
                                        serve(server.accept());
                                    } catch (SocketTimeoutException expected) {
                                    } catch (Throwable error) {
                                        if (!closed) failure.compareAndSet(null, error);
                                    }
                            },
                            "mika-history-fixture");
            thread.setDaemon(true);
            thread.start();
        }

        void serve(Socket socket) throws Exception {
            try (Socket own = socket) {
                own.setSoTimeout(8000);
                InputStream input = new BufferedInputStream(own.getInputStream());
                String[] request = line(input).split(" ");
                check(request.length == 3, "valid fixture HTTP line");
                Map<String, String> headers = new HashMap<>();
                for (String row; !(row = line(input)).isEmpty(); ) {
                    String[] pair = row.split(":", 2);
                    headers.put(pair[0].toLowerCase(java.util.Locale.ROOT), pair[1].trim());
                }
                check(
                        ("Bearer " + TOKEN).equals(headers.get("authorization"))
                                && !headers.containsKey("origin"),
                        "Mika fixture uses saved bearer, no browser origin");
                String path = request[1];
                Mode current = mode;
                int status = 200;
                String mime = "application/json", body;
                if ("POST".equals(request[0])) {
                    posts.incrementAndGet();
                    if (!allowStart || posts.get() != 1 || !path.equals("/api/v1/tasks")) {
                        forbidden.incrementAndGet();
                        throw new IllegalStateException("unexpected mutation requested");
                    }
                    int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
                    check(length > 0 && length < 8192, "bounded task JSON");
                    byte[] bytes = new byte[length];
                    new DataInputStream(input).readFully(bytes);
                    JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                    check(
                            json.length() == 2 && GOAL.equals(json.getString("goal")),
                            "single submitted fixed canonical goal");
                    createdId = json.getString("request_id");
                    check(
                            UUID.fromString(createdId).toString().equals(createdId),
                            "created request id is canonical UUID");
                    body = task(createdId).put("status", "running").toString();
                    status = 201;
                } else {
                    check(
                            "GET".equals(request[0]),
                            "only history GET outside explicit clock submission");
                    gets.incrementAndGet();
                    check(
                            !headers.containsKey("content-length")
                                    || "0".equals(headers.get("content-length")),
                            "GET carries no goal or mutation body");
                    if (path.equals("/leak")) {
                        leaks.incrementAndGet();
                        throw new IllegalStateException("Mika redirect was followed");
                    }
                    if (path.equals("/api/v1/tasks?limit=20")) {
                        JSONArray tasks = new JSONArray();
                        for (String id : new String[] {DONE, UNCERTAIN, FAILED, MISSING, WAITING})
                            tasks.put(task(id));
                        if (createdId != null) tasks.put(task(createdId));
                        body =
                                new JSONObject()
                                        .put("tasks", tasks)
                                        .put("raw_private", PRIVATE)
                                        .toString();
                    } else {
                        check(path.startsWith("/api/v1/tasks/"), "fixed public Mika GET endpoint");
                        String id = path.substring("/api/v1/tasks/".length());
                        details.incrementAndGet();
                        body = task(current == Mode.MISMATCH ? UNCERTAIN : id).toString();
                        if (current == Mode.BAD_STATUS)
                            body = task(id).put("status", "invented-private-state").toString();
                    }
                    if (current == Mode.AUTH401) {
                        status = 401;
                        body = PRIVATE + TOKEN;
                    }
                    if (current == Mode.AUTH403) {
                        status = 403;
                        body = PRIVATE + TOKEN;
                    }
                    if (current == Mode.SERVER500) {
                        status = 500;
                        body = PRIVATE + TOKEN;
                    }
                    if (current == Mode.HTML) {
                        mime = "text/html";
                        body = PRIVATE + TOKEN;
                    }
                    if (current == Mode.JSON) body = "not-json " + PRIVATE;
                    if (current == Mode.OVERSIZE) {
                        char[] large = new char[262145];
                        java.util.Arrays.fill(large, 'x');
                        body = new String(large);
                    }
                    if (current == Mode.REDIRECT) {
                        status = 302;
                        body = "{}";
                    }
                }
                if (current == Mode.LATE) {
                    arrived.countDown();
                    check(
                            gate.await(10, TimeUnit.SECONDS),
                            "late response released by owner-close fixture");
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                OutputStream output = own.getOutputStream();
                try {
                    output.write(
                            ("HTTP/1.1 "
                                            + status
                                            + " Fixture\r\nContent-Type: "
                                            + mime
                                            + "\r\nContent-Length: "
                                            + bytes.length
                                            + "\r\n"
                                            + (current == Mode.REDIRECT
                                                    ? "Location: http://127.0.0.1:"
                                                            + server.getLocalPort()
                                                            + "/leak\r\n"
                                                    : "")
                                            + "Connection: close\r\n\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
                    output.write(bytes);
                    output.flush();
                } catch (IOException expectedClosed) {
                    if (current != Mode.LATE && current != Mode.OVERSIZE) throw expectedClosed;
                } finally {
                    if (current == Mode.LATE) lateFinished = true;
                }
            }
        }

        JSONObject task(String id) throws Exception {
            JSONObject task =
                    new JSONObject()
                            .put("task_id", id)
                            .put("conversation", "mcp-" + id)
                            .put("goal", id.equals(createdId) ? GOAL : "虚构任务 " + id.substring(0, 8))
                            .put("started_at_ms", 1700000000000L)
                            .put("status", "done")
                            .put(
                                    "answer",
                                    id.equals(createdId)
                                            ? "虚构时钟任务最终结果"
                                            : updated ? UPDATE + "\n" + RICH : RICH)
                            .put("verified", true)
                            .put("raw_private", PRIVATE);
            if (id.equals(UNCERTAIN))
                task.put("verified", false)
                        .put("verification_note", "没有足够证据核验全部结果")
                        .put("unconfirmed", new JSONArray().put("虚构事项仍需本人确认"));
            if (id.equals(FAILED))
                task.put("status", "failed")
                        .put("reason", "虚构执行环境不满足")
                        .put("failure_kind", "environment");
            if (id.equals(MISSING)) task.remove("verified");
            if (id.equals(WAITING))
                task.put("status", "waiting_for_answer")
                        .put("answerable", true)
                        .put("question", "这是虚构追问，是否继续？")
                        .put("options", new JSONArray().put("仅预览，不作答"));
            return task;
        }

        void healthy() {
            if (failure.get() != null)
                throw new IllegalStateException("Mika HTTP fixture", failure.get());
        }

        public void close() {
            closed = true;
            if (gate != null) gate.countDown();
            try {
                server.close();
            } catch (IOException ignored) {
            }
            try {
                thread.join(1200);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int value; (value = input.read()) >= 0; ) {
            if (value == '\n') return out.toString("US-ASCII");
            if (value != '\r') out.write(value);
            if (out.size() > 8192) throw new IOException("oversized request line");
        }
        throw new EOFException();
    }

    private String screen() throws Exception {
        AtomicReference<String> text = new AtomicReference<>("");
        onMain(
                () -> {
                    Object sheet = field(mikaUi, "sheet");
                    if (sheet != null)
                        text.set(
                                rendered(
                                        ((Dialog) field(sheet, "dialog"))
                                                .getWindow()
                                                .getDecorView()));
                });
        return text.get();
    }

    private static void append(AccessibilityNodeInfo node, StringBuilder out) {
        if (node == null) return;
        if (node.getText() != null) out.append(node.getText()).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) append(node.getChild(i), out);
    }

    private void click(String label) throws Exception {
        long until = SystemClock.elapsedRealtime() + 12000;
        int scrolls = 0;
        while (SystemClock.elapsedRealtime() < until) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow(),
                    hit = find(root, label);
            while (hit != null) {
                if (hit.isVisibleToUser()
                        && hit.isEnabled()
                        && hit.isClickable()
                        && hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                hit = hit.getParent();
            }
            AccessibilityNodeInfo scroll = scroll(root);
            if (scroll != null && scrolls++ < 8)
                scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            SystemClock.sleep(70);
        }
        throw new IllegalStateException("missing actionable " + label);
    }

    private AccessibilityNodeInfo node(String label) throws Exception {
        AtomicReference<AccessibilityNodeInfo> found = new AtomicReference<>();
        waitFor(
                () -> {
                    found.set(find(getUiAutomation().getRootInActiveWindow(), label));
                    return found.get() != null;
                },
                "visible " + label);
        return found.get();
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String label) {
        if (node == null) return null;
        if (label.contentEquals(node.getText() == null ? "" : node.getText())
                || label.contentEquals(
                        node.getContentDescription() == null ? "" : node.getContentDescription()))
            return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = find(node.getChild(i), label);
            if (hit != null) return hit;
        }
        return null;
    }

    private static AccessibilityNodeInfo scroll(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable() && "local.ai.anywhere".contentEquals(node.getPackageName()))
            return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = scroll(node.getChild(i));
            if (hit != null) return hit;
        }
        return null;
    }

    private static String rendered(View view) {
        StringBuilder out = new StringBuilder();
        if (view instanceof TextView) out.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                out.append(rendered(((ViewGroup) view).getChildAt(i)));
        return out.toString();
    }

    private interface Work {
        void run() throws Exception;
    }

    private interface Condition {
        boolean get() throws Exception;
    }

    private void onMain(Work work) throws Exception {
        AtomicReference<Exception> failure = new AtomicReference<>();
        runOnMainSync(
                () -> {
                    try {
                        work.run();
                    } catch (Exception error) {
                        failure.set(error);
                    }
                });
        if (failure.get() != null) throw failure.get();
    }

    private void waitFor(Condition condition, String reason) throws Exception {
        long until = SystemClock.elapsedRealtime() + 13000;
        while (SystemClock.elapsedRealtime() < until) {
            if (condition.get()) return;
            SystemClock.sleep(60);
        }
        throw new IllegalStateException(reason);
    }

    private Object construct(String name, Class<?> type, Object arg) throws Exception {
        Class<?> source = activity.getClassLoader().loadClass("local.ai.anywhere." + name);
        Constructor<?> ctor = source.getDeclaredConstructor(type);
        ctor.setAccessible(true);
        return ctor.newInstance(arg);
    }

    private static Object field(Object owner, String name) throws Exception {
        Field result = owner.getClass().getDeclaredField(name);
        result.setAccessible(true);
        return result.get(owner);
    }

    private static Method method(Object owner, String name, Class<?>... types) throws Exception {
        Method result = owner.getClass().getDeclaredMethod(name, types);
        result.setAccessible(true);
        return result;
    }

    private void check(boolean value, String reason) {
        assertions.incrementAndGet();
        if (!value) throw new IllegalStateException(reason);
    }
}
