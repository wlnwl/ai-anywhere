package local.ai.anywhere;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual loopback HTTP transport tests; no Android device or real Mika credentials. */
public final class MikaTaskApiTest {
    private static int assertions;
    private static final String ID = "a1b2c3d4-1234-4567-8910-abcdef123456";
    private static final String TOKEN = "0123456789abcdef0123456789abcdef0123456789abc";
    interface Checked { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        check(MikaTaskApi.isUserCommand(" /Mika 打开时钟并查看闹钟 "), "explicit command");
        check(MikaTaskApi.isUserCommand("/mIkA\n查看闹钟"), "case and newline");
        check(MikaTaskApi.isUserCommand("/Mika"), "settings shortcut");
        for (String text : new String[]{"请使用 /Mika 打开时钟", "/MikaX 打开时钟", "```\n/Mika 打开时钟\n```", "我的手机最近特别卡，帮我找原因", "", null})
            check(!MikaTaskApi.isUserCommand(text), "ordinary and model-like text do not match");
        expect(IllegalArgumentException.class, () -> new MikaTaskApi(80, TOKEN));
        expect(IllegalArgumentException.class, () -> new MikaTaskApi(65536, TOKEN));
        expect(IllegalArgumentException.class, () -> new MikaTaskApi(8765, "bad\r\nAuthorization: extra"));
        expect(IllegalArgumentException.class, () -> MikaTaskApi.validateGoal(" "));
        expect(IllegalArgumentException.class, () -> MikaTaskApi.validateGoal(String.join("", Collections.nCopies(4001, "字"))));
        MikaTaskApi.validateGoal(String.join("", Collections.nCopies(4000, "字")));
        assertions++;
        for (String state : new String[]{"starting", "running", "queued", "paused", "waiting_for_answer", "waiting_on_phone", "done", "failed", "cancelled"})
            check(!MikaTaskApi.statusLabel(state).equals(state), "known status localized");
        check(MikaTaskApi.isTerminal("done") && MikaTaskApi.isTerminal("failed") && MikaTaskApi.isTerminal("cancelled"), "terminal statuses");
        check(!MikaTaskApi.isTerminal("waiting_on_phone"), "phone confirmation remains active");
        expect(IllegalArgumentException.class, () -> MikaTaskApi.statusLabel("unexpected raw private output"));

        List<String> requests = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger mode = new AtomicInteger();
        AtomicInteger redirected = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            ByteArrayOutputStream input = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            for (int count; (count = exchange.getRequestBody().read(buffer)) >= 0;) input.write(buffer, 0, count);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + "\n"
                    + exchange.getRequestHeaders().getFirst("Authorization") + "\n"
                    + exchange.getRequestHeaders().getFirst("Content-Type") + "\n"
                    + exchange.getRequestHeaders().getFirst("Origin") + "\n"
                    + new String(input.toByteArray(), StandardCharsets.UTF_8));
            String body = "{\"task_id\":\"" + ID + "\",\"status\":\"running\"}";
            int status = exchange.getRequestMethod().equals("POST") ? 201 : 200;
            String type = "application/json; charset=utf-8";
            if (exchange.getRequestURI().getPath().equals("/leak")) redirected.incrementAndGet();
            if (mode.get() == 1) { status = 302; exchange.getResponseHeaders().set("Location", "http://127.0.0.1:" + server.getAddress().getPort() + "/leak"); }
            if (mode.get() == 2) { status = 401; body = "private server error " + TOKEN; }
            if (mode.get() == 3) type = "text/html";
            if (mode.get() == 4) body = String.join("", Collections.nCopies(262145, "x"));
            if (mode.get() == 5) type = "application/json-not-really";
            exchange.getResponseHeaders().set("Content-Type", type);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try { exchange.getResponseBody().write(bytes); } finally { exchange.close(); }
        });
        server.start();
        ProxySelector previous = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override public List<Proxy> select(URI uri) { throw new AssertionError("Loopback token must never use an external proxy"); }
            @Override public void connectFailed(URI uri, SocketAddress address, IOException error) { throw new AssertionError(error); }
        });
        try {
            MikaTaskApi api = new MikaTaskApi(server.getAddress().getPort(), TOKEN);
            int beforeReadOnly = requests.size();
            readOnlyRoute();
            check(requests.size() == beforeReadOnly, "local read success/failure/mutation refusal never falls back to saved HTTP");
            String goal = "打开时钟 \"闹钟\"\\查看\n第二行\t结束";
            String response = api.start(goal, ID);
            check(response.contains("\"task_id\":\"" + ID), "real response received");
            api.start(goal, ID);
            check(requests.get(0).equals(requests.get(1)), "delivery-unknown retry keeps exact id and goal");
            String first = requests.get(0);
            check(first.startsWith("POST /api/v1/tasks\nBearer " + TOKEN + "\napplication/json\nnull\n"), "official endpoint auth JSON no Origin");
            check(first.endsWith("{\"goal\":\"打开时钟 \\\"闹钟\\\"\\\\查看\\u000a第二行\\u0009结束\",\"request_id\":\"" + ID + "\"}"), "UTF-8 goal and JSON controls correctly encoded");
            api.status(ID);
            check(requests.get(2).startsWith("GET /api/v1/tasks/" + ID + "\n"), "status only own id");
            api.cancel(ID);
            check(requests.get(3).startsWith("POST /api/v1/tasks/" + ID + "/cancel\n") && requests.get(3).endsWith("\n{}"), "cancel only own id empty body");
            api.metadata();
            check(requests.get(4).startsWith("GET /api/v1\nBearer " + TOKEN + "\n"), "pairing check uses authenticated discovery without task creation");
            api.history(20);
            check(requests.get(5).startsWith("GET /api/v1/tasks?limit=20\nBearer " + TOKEN + "\n") && requests.get(5).endsWith("\n"), "history fixed GET with bounded integer limit and no body");
            api.historyStatus("Mcp_task-09_A");
            check(requests.get(6).startsWith("GET /api/v1/tasks/Mcp_task-09_A\n"), "read history accepts official non-UUID route IDs");
            int count = requests.size();
            expect(IllegalArgumentException.class, () -> api.status("../../device"));
            expect(IllegalArgumentException.class, () -> api.cancel(ID.toUpperCase()));
            expect(IllegalArgumentException.class, () -> api.start("", ID));
            expect(IllegalArgumentException.class, () -> api.start("合法目标", "Mcp_task-09_A"));
            expect(IllegalArgumentException.class, () -> api.cancel("Mcp_task-09_A"));
            expect(IllegalArgumentException.class, () -> api.status("Mcp_task-09_A"));
            for (String invalid : new String[]{"", null, "../tasks", "id?limit=50", "id/answer", "%2e%2e", "id\\\\next", "id\r\nX: y", "任务", String.join("", Collections.nCopies(161, "a"))})
                expect(IllegalArgumentException.class, () -> api.historyStatus(invalid));
            expect(IllegalArgumentException.class, () -> api.history(0));
            expect(IllegalArgumentException.class, () -> api.history(51));
            check(requests.size() == count, "invalid boundaries produce no network request");
            mode.set(1);
            expect(MikaTaskApi.ApiException.class, () -> api.status(ID));
            expect(MikaTaskApi.ApiException.class, () -> api.history(20));
            expect(MikaTaskApi.ApiException.class, () -> api.historyStatus("Mcp_task-09_A"));
            check(redirected.get() == 0, "redirect not followed, token not forwarded");
            mode.set(2);
            try { api.status(ID); throw new AssertionError("401 expected"); }
            catch (MikaTaskApi.ApiException error) { check(error.status == 401 && !error.getMessage().contains(TOKEN) && !error.getMessage().contains("private server"), "server error body never reflected"); }
            mode.set(3); expect(IOException.class, () -> api.status(ID));
            mode.set(4); expect(IOException.class, () -> api.status(ID));
            mode.set(5); expect(IOException.class, () -> api.status(ID));
            check(new MikaTaskApi.ApiException(410).getMessage().contains("已删除"), "removed history has an explicit unavailable reason");
        } finally { ProxySelector.setDefault(previous); server.stop(0); }
        System.out.println("MikaTaskApiTest: " + assertions + " assertions passed (actual local HTTP, no device)");
    }

    private static void readOnlyRoute() throws Exception {
        final List<String> localCalls = new ArrayList<>();
        final IOException denied = new IOException("local grant revoked");
        final boolean[] fail = {false};
        MikaTaskApi local = new MikaTaskApi(new MikaTaskApi.ReadOnly() {
            private String call(String method) throws IOException { localCalls.add(method); if (fail[0]) throw denied; return method; }
            public String metadata() throws IOException { return call("metadata"); }
            public String history(int limit) throws IOException { return call("list:" + limit); }
            public String historyStatus(String id) throws IOException { return call("get:" + id); }
        });
        check(local.metadata().equals("metadata"), "metadata selected local reader");
        check(local.history(20).equals("list:20"), "history selected local reader");
        check(local.historyStatus("remote-task_7").equals("get:remote-task_7"), "history id reaches local reader without URL construction");
        check(local.status(ID).equals("get:" + ID), "explicit status read also stays local");
        int reads = localCalls.size();
        expect(IOException.class, () -> local.start("查看闹钟", ID));
        expect(IOException.class, () -> local.cancel(ID));
        expect(IllegalArgumentException.class, () -> local.history(51));
        expect(IllegalArgumentException.class, () -> local.historyStatus("../other"));
        check(localCalls.size() == reads, "read-only mutation and invalid arguments never call any transport");
        fail[0] = true;
        try { local.metadata(); throw new AssertionError("local denial lost"); }
        catch (IOException failure) { check(failure == denied, "local transport failure is propagated without another route"); }
    }

    private static void check(boolean success, String message) { if (!success) throw new AssertionError(message); assertions++; }
    private static void expect(Class<? extends Exception> type, Checked operation) throws Exception {
        try { operation.run(); } catch (Exception error) { if (type.isInstance(error)) { assertions++; return; } throw error; }
        throw new AssertionError("Expected " + type.getSimpleName());
    }
}
