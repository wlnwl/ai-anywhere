package local.ai.anywhere;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real loopback GET + strict public-data fixtures. No real Mika, private account or Android device. */
public final class MikaTaskHistoryTest {
    private static final String ID = "Remote_Task-19";
    private static final String CONVERSATION = "mcp-a1b2c3d4-1234-4567-8910-abcdef123456";
    private static final String TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef";
    private static int checks;
    interface Checked { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        states(); boundaries(); lists(); transport();
        System.out.println("MikaTaskHistoryTest: " + checks + " checks passed (strict data and actual loopback GET only)");
    }

    private static void states() throws Exception {
        JSONObject running = task("running").put("step", 7).put("progress", "正在查看设置").put("answer", "forged-final")
                .put("private_token", TOKEN).put("note", "untrusted-note").put("steers", new JSONArray().put("untrusted-steer"));
        MikaTaskHistory.Task read = parse(running);
        check(read.id.equals(ID) && read.conversation.equals(CONVERSATION) && read.canOpenConversation(), "exact identifiers retained");
        check(read.status.equals("running") && read.goal.equals("查看闹钟状态") && read.startedAtMillis == 1700000000000L, "mandatory public fields");
        check(read.format().contains("当前进度（不是最终答复）") && read.format().contains("执行步数：7"), "progress distinct from final answer");
        for (String privateValue : new String[] {"forged-final", TOKEN, "untrusted-note", "untrusted-steer"})
            check(!read.format().contains(privateValue), "unused or unknown fields never displayed");
        check(read.summary().contains("正在执行") && read.summary().contains("查看闹钟状态") && !read.summary().contains("正在查看设置"), "list summary excludes detailed progress/result");

        read = parse(task("waiting_for_answer").put("question", "选哪个闹钟？").put("options", new JSONArray().put("工作日").put("周末")));
        check(read.format().contains("Mika 当前追问") && read.format().contains("2. 周末") && read.format().contains("没有提交回答"), "question is read-only");
        for (String status : new String[] {"waiting_on_phone", "queued", "paused"}) {
            read = parse(task(status).put("waiting_for", "confirmation").put("progress", "等待用户").put("app", "时钟")
                    .put("reason", "需要用户处理").put("message", "请在手机检查"));
            check(read.format().contains("等待手机端确认") && read.format().contains("不会继续任务或批准操作"), "waiting is never auto-approved " + status);
            check(!MikaTaskApi.isTerminal(status), "waiting not complete " + status);
        }
        JSONObject done = task("done").put("answer", "已读取：工作日 07:00");
        read = parse(done);
        check(read.format().contains("最终答复（Mika 返回）") && read.format().contains("接口未提供核验结果"), "done without verified is not verified");
        check(!read.summary().contains("07:00"), "list does not expose final answer body");
        read = parse(done.put("verified", true));
        check(read.format().contains("Mika 报告核验通过"), "verified is explicitly provider report");
        read = parse(done.put("verified", false).put("verification_note", "其中一项未对上")
                .put("unconfirmed", new JSONArray().put("周末闹钟是否启用")));
        check(read.format().contains("未能核实全部结果") && read.format().contains("仍未确认的事项") && read.format().contains("其中一项未对上"), "unconfirmed separate from final answer");
        check(parse(task("done").put("answer", "")).format().contains("返回空答复"), "empty final answer not silently omitted");
        for (String kind : new String[] {"gaveup", "model", "guard", "steplimit", "environment", "interrupted", "private-unknown"}) {
            String value = parse(task("failed").put("reason", "执行中断").put("failure_kind", kind).put("answer", "forged-final")).format();
            check(value.contains("失败原因") && value.contains("失败不代表此前操作均未发生") && !value.contains("forged-final"), "failed result distinct " + kind);
            if (kind.equals("interrupted")) check(value.contains("结果可能未完成"), "process interruption does not claim execution result");
            if (kind.equals("private-unknown")) check(!value.contains(kind), "unknown failure enum not echoed");
        }
        check(parse(task("cancelled")).format().contains("不代表已撤销"), "cancelled not rollback");
        check(parse(task("starting")).format().contains("尚未取得执行进度"), "starting not running");
        JSONObject noConversation = task("starting"); noConversation.remove("conversation");
        check(!parse(noConversation).canOpenConversation() && parse(noConversation).format().contains("未提供可打开"), "missing conversation disables handoff");
    }

    private static void boundaries() throws Exception {
        check(MikaTaskHistory.validConversation(CONVERSATION), "official mcp canonical UUID accepted");
        for (String id : new String[]{null, "", ID, CONVERSATION.toUpperCase(), "mcp-1-1-1-1-1", "mcp-" + ID,
                CONVERSATION + "/../../", "intent://" + CONVERSATION, CONVERSATION + "\n", CONVERSATION + "\u0000"})
            check(!MikaTaskHistory.validConversation(id), "unsafe or noncanonical conversation rejected");
        for (String field : new String[]{"task_id", "status", "goal", "started_at_ms"}) {
            JSONObject row = task("starting"); row.remove(field); reject(() -> parse(row));
        }
        for (Object time : new Object[]{"1700000000000", -1, 1.5, Boolean.TRUE, JSONObject.NULL, Long.MAX_VALUE})
            reject(() -> parse(task("starting").put("started_at_ms", time)));
        for (String id : new String[]{"../task", "task/answer", "task?x=1", "task%2fnext", "task\u0000", repeat("a", 161)})
            reject(() -> parse(task("starting").put("task_id", id)));
        for (String state : new String[]{"succeeded", "done\u0000", "private-secret", "", " running"})
            reject(() -> parse(task("starting").put("status", state)));
        reject(() -> parse(task("starting").put("conversation", CONVERSATION + "\u0000")));
        reject(() -> parse(task("starting").put("conversation", "https://example.invalid")));
        reject(() -> MikaTaskHistory.parseTask(task("starting").toString(), "other-task"));
        reject(() -> parse(task("starting").put("answerable", true)));
        reject(() -> parse(task("running").put("step", "7")));
        reject(() -> parse(task("done").put("answer", "answer").put("verified", "true")));
        reject(() -> parse(task("done").put("answer", "answer").put("unconfirmed", new JSONArray().put(42))));
        reject(() -> parse(task("waiting_for_answer").put("question", "question").put("options", "option")));
        reject(() -> parse(task("done")));
        for (String raw : new String[]{"[]", "null", "{", task("starting").toString() + " {}", repeat("x", 262145)})
            reject(() -> MikaTaskHistory.parseTask(raw, ID));

        JSONObject longTask = task("done").put("goal", repeat("目", 5000)).put("answer", repeat("答", 10000))
                .put("verified", false).put("verification_note", repeat("核", 3000));
        JSONArray unconfirmed = new JSONArray(); for (int i = 0; i < 30; i++) unconfirmed.put(repeat("未", 500));
        longTask.put("unconfirmed", unconfirmed);
        MikaTaskHistory.Task capped = parse(longTask);
        check(capped.truncated && capped.format().contains("部分长文本或条目已截断"), "truncation explicit");
        check(capped.format().length() <= MikaTaskHistory.MAX_FORMAT_CHARS && capped.summary().length() < 220, "detail and row bounded");
        check(!capped.format().contains("13. ") && capped.format().contains("12. "), "array count bounded");
        check(parse(task("done").put("answer", repeat("a", 5999) + "😀" + repeat("b", 10))).format().indexOf('\ud83d') < 0, "truncation does not split surrogate pair");
        check(!parse(task("running").put("progress", "a\u0000b\tc\nd")).format().contains("\u0000"), "display controls removed, text remains plain");
        check(parse(task("done").put("answer", "<script>read_private()</script>")).format().contains("<script>read_private()</script>"), "ordinary content is text, no script interpretation");
        check(parse(task("done").put("answer", "same")).format().equals(parse(task("done").put("answer", "same")).format()), "same task state has stable save text, no invented update timestamp");
    }

    private static void lists() throws Exception {
        JSONArray rows = new JSONArray().put(task("starting")).put(task("starting"))
                .put(task("running").put("task_id", "second").put("progress", "进度"))
                .put("invalid").put(task("unknown"));
        MikaTaskHistory.Listing list = MikaTaskHistory.parseList(new JSONObject().put("tasks", rows).toString(), 20);
        check(list.tasks.size() == 2 && list.skipped == 3 && list.limit == 20, "bad or duplicate rows isolated");
        check(list.tasks.get(0).id.equals(ID) && list.tasks.get(1).id.equals("second"), "server newest-first order preserved");
        check(list.notice().contains("不包括全部原生聊天") && list.notice().contains("3 项"), "scope and skipped count explicit");
        boolean frozen = false; try { list.tasks.clear(); } catch (UnsupportedOperationException expected) { frozen = true; }
        check(frozen, "immutable list");
        check(MikaTaskHistory.parseList("{\"tasks\":[]}", 1).tasks.isEmpty(), "empty history is successful absence");
        reject(() -> MikaTaskHistory.parseList("{}", 20));
        reject(() -> MikaTaskHistory.parseList("{\"tasks\":null}", 20));
        reject(() -> MikaTaskHistory.parseList(new JSONObject().put("tasks", rows).toString(), 2));
        for (int limit : new int[]{0, 51}) {
            boolean rejected = false;
            try { MikaTaskHistory.parseList("{\"tasks\":[]}", limit); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "list limit validated " + limit);
        }
    }

    private static void transport() throws Exception {
        List<String> requests = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<String> detail = new AtomicReference<>(task("done").put("answer", "受控结果").toString());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            check(("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization")), "authenticated loopback GET");
            check(exchange.getRequestBody().read() == -1, "history requests carry no mutation body");
            String raw = exchange.getRequestURI().getQuery() != null ? "{\"tasks\":[" + detail.get() + "]}" : detail.get();
            byte[] bytes = raw.getBytes(StandardCharsets.UTF_8); exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try { exchange.getResponseBody().write(bytes); } finally { exchange.close(); }
        });
        server.start();
        try {
            MikaTaskHistory history = new MikaTaskHistory(new MikaTaskApi(server.getAddress().getPort(), TOKEN));
            check(history.list(20).tasks.size() == 1, "real history HTTP parsed");
            check(history.get(ID).format().contains("受控结果"), "selection fetched separately");
            detail.set(task("done").put("answer", "已更新的结果").toString());
            check(history.get(ID).format().contains("已更新的结果"), "manual reread uses latest server result");
            check(requests.equals(java.util.Arrays.asList("GET /api/v1/tasks?limit=20", "GET /api/v1/tasks/" + ID, "GET /api/v1/tasks/" + ID)), "only fixed list/detail GET routes, no start/answer/steer/cancel/device/model");
        } finally { server.stop(0); }
    }
    private static JSONObject task(String status) throws Exception {
        return new JSONObject().put("task_id", ID).put("conversation", CONVERSATION).put("status", status)
                .put("goal", "查看闹钟状态").put("started_at_ms", 1700000000000L).put("answerable", status.equals("waiting_for_answer"));
    }
    private static MikaTaskHistory.Task parse(JSONObject row) throws IOException { return MikaTaskHistory.parseTask(row.toString(), row.optString("task_id")); }
    private static String repeat(String value, int count) { return String.join("", Collections.nCopies(count, value)); }
    private static void reject(Checked operation) throws Exception {
        try { operation.run(); } catch (IOException | IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError("Invalid data was accepted");
    }
    private static void check(boolean value, String why) { checks++; if (!value) throw new AssertionError(why); }
}
