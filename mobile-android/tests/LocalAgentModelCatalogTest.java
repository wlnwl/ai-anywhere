package local.ai.anywhere;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real loopback HTTP with an injected transport; production still requires HTTPS. */
public final class LocalAgentModelCatalogTest {
    private static int checks;
    private static final String KEY = "catalog-fixture-only-secret";
    interface Checked { void run() throws Exception; }
    interface Reply { void handle(HttpExchange exchange, int number) throws Exception; }
    public static void main(String[] args) throws Exception {
        paths(); openAi(); anthropic(); gemini(); errors(); cancellation(); bounds();
        System.out.println("LocalAgentModelCatalogTest: " + checks + " checks passed (real loopback GET, isolated headers, custom paths, pagination, redirects, cancellation and limits)");
    }
    private static void paths() throws Exception {
        LocalAgentRunner.Provider chat = LocalAgentRunner.Provider.OPENAI_COMPATIBLE, responses = LocalAgentRunner.Provider.OPENAI_RESPONSES;
        LocalAgentRunner.Provider anthropic = LocalAgentRunner.Provider.ANTHROPIC, gemini = LocalAgentRunner.Provider.GEMINI;
        check(path(chat, "https://example.invalid").equals("https://example.invalid/v1/models"), "bare chat host adds v1");
        check(path(responses, "https://example.invalid/").equals("https://example.invalid/v1/models"), "bare Responses host adds v1");
        check(path(anthropic, "https://example.invalid").equals("https://example.invalid/v1/models"), "bare Anthropic host adds v1");
        check(path(gemini, "https://example.invalid").equals("https://example.invalid/v1beta/models"), "bare Gemini host adds v1beta");
        check(path(chat, "https://example.invalid/vendor%20api/v9/chat/completions").equals("https://example.invalid/vendor%20api/v9/models"), "chat full endpoint keeps encoded custom path");
        check(path(responses, "https://example.invalid/gateway/openai/responses/").equals("https://example.invalid/gateway/openai/models"), "Responses full custom endpoint stripped once");
        check(path(anthropic, "https://example.invalid/proxy/claude/messages").equals("https://example.invalid/proxy/claude/models"), "Anthropic full custom endpoint preserves prefix without guessed v1");
        check(path(anthropic, "https://example.invalid/proxy/claude/").equals("https://example.invalid/proxy/claude/models"), "Anthropic base path follows existing Config convention");
        check(path(gemini, "https://example.invalid/proxy/v1/models/old-model:generateContent").equals("https://example.invalid/proxy/v1/models"), "Gemini full generation endpoint independent of currently typed model");
        check(path(gemini, "https://example.invalid/proxy/v1beta/").equals("https://example.invalid/proxy/v1beta/models"), "Gemini version path preserved");
        check(path(gemini, "https://example.invalid/proxy").equals("https://example.invalid/proxy/v1beta/models"), "Gemini custom base matches Config expansion");
        check(path(anthropic, "https://messages/").equals("https://messages/v1/models"), "single-label messages hostname is not a request suffix");
        check(path(responses, "https://responses").equals("https://responses/v1/models"), "single-label responses hostname remains intact");
        check(path(gemini, "https://v1beta").equals("https://v1beta/v1beta/models"), "single-label v1beta hostname does not consume API version");
        for (LocalAgentRunner.Provider provider : LocalAgentRunner.Provider.values()) {
            for (String address : new String[]{"https://messages", "https://responses/", "https://v1beta", "https://messages:8443/custom%2Fprefix", "https://[::1]:8443/prefix%20space", "HTTPS://messages/"}) {
                URI input = new URI(address), output = new URI(path(provider, address));
                check(input.getRawAuthority().equals(output.getRawAuthority()) && input.getScheme().equals(output.getScheme()), "catalog derivation preserves validated scheme and authority");
            }
        }
        for (String invalid : new String[]{"http://example.invalid", "https://key@example.invalid", "https://example.invalid?key=x", "https://example.invalid#key", "https://example.invalid:0", "https://example.invalid:65536", "https://example.invalid/\nmodels", "bad"})
            reject(() -> path(chat, invalid), "unsafe address rejected");
        reject(() -> path(chat, "https://example.invalid/v1/messages"), "wrong protocol suffix rejected rather than switched");
        reject(() -> path(gemini, "https://example.invalid/v1/chat/completions"), "Gemini cannot silently reinterpret an OpenAI endpoint");
        reject(() -> path(gemini, "https://example.invalid/v1/models/a/b:generateContent"), "Gemini path model cannot add slash");
        reject(() -> path(gemini, "https://example.invalid/models/:generateContent"), "empty full Gemini model fails without substring exception");
        reject(() -> new LocalAgentModelCatalog(chat, "https://example.invalid", "bad\r\nkey"), "header injection rejected");
        reject(() -> new LocalAgentModelCatalog(chat, "https://example.invalid", ""), "blank key rejected without requiring model field");
    }
    private static String path(LocalAgentRunner.Provider provider, String endpoint) { return LocalAgentModelCatalog.listEndpoint(provider, endpoint); }
    private static void openAi() throws Exception {
        for (LocalAgentRunner.Provider provider : new LocalAgentRunner.Provider[]{LocalAgentRunner.Provider.OPENAI_COMPATIBLE, LocalAgentRunner.Provider.OPENAI_RESPONSES}) {
            try (Server server = new Server((exchange, number) -> json(exchange, 200, new JSONObject().put("data", new JSONArray()
                    .put(new JSONObject().put("id", "provider/model-a").put("name", "Display A"))
                    .put(new JSONObject().put("id", "provider/model-a"))
                    .put(new JSONObject().put("id", "model-b")).put(new JSONObject().put("id", "bad\nname"))
                    .put(new JSONObject().put("id", 42)))))) {
                String ending = provider == LocalAgentRunner.Provider.OPENAI_RESPONSES ? "/responses" : "/chat/completions";
                LocalAgentModelCatalog client = server.client(provider, "https://fixture.invalid/custom/v1" + ending, 2000);
                Result result = load(client, ""); check(result.error == null && result.page.models.size() == 2, "OpenAI list parsed and invalid/duplicate IDs removed");
                check(result.page.models.get(0).id.equals("provider/model-a") && result.page.models.get(0).label.equals("Display A"), "exact id and declared label returned");
                check(result.page.nextCursor.isEmpty() && result.page.notice.contains("不保证"), "OpenAI standard catalog does not invent pagination or capability guarantees");
                Request request = server.requests.get(0); headers(request, provider);
                check(request.path.equals("/custom/v1/models") && request.query == null && request.method.equals("GET"), "custom /models GET requested once");
                check(server.requests.size() == 1 && !server.urls.get(0).toString().contains(KEY), "no generation probe or secret query");
                try { result.page.models.clear(); throw new AssertionError("mutable page"); } catch (UnsupportedOperationException expected) { checks++; }
            }
        }
        try (Server server = new Server((exchange, number) -> json(exchange, 200, new JSONObject().put("data", new JSONArray()).put("has_more", true).put("next", "https://attacker.invalid/")))) {
            Result result = load(server.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid/v1", 2000), "");
            check(result.page.nextCursor.isEmpty() && result.page.notice.contains("可能不完整") && server.requests.size() == 1, "nonstandard OpenAI next URL ignored with explicit incomplete notice");
        }
    }
    private static void anthropic() throws Exception {
        try (Server server = new Server((exchange, number) -> {
            if (number == 1) json(exchange, 200, new JSONObject().put("data", new JSONArray().put(new JSONObject().put("id", "claude-a").put("display_name", "Claude A")))
                    .put("has_more", true).put("last_id", "cursor +/&?=测试"));
            else json(exchange, 200, new JSONObject().put("data", new JSONArray().put(new JSONObject().put("id", "claude-a")).put(new JSONObject().put("id", "claude-b"))).put("has_more", false));
        })) {
            LocalAgentModelCatalog client = server.client(LocalAgentRunner.Provider.ANTHROPIC, "https://fixture.invalid/proxy/v1/messages", 2000);
            Result first = load(client, ""); check(first.page.models.size() == 1 && !first.page.nextCursor.isEmpty(), "Anthropic first page exposes opaque next cursor");
            check(!first.page.nextCursor.contains("cursor") && !first.page.nextCursor.contains("http"), "provider pagination token never exposed as URL to UI");
            Result second = load(client, first.page.nextCursor);
            check(second.page.models.size() == 1 && second.page.models.get(0).id.equals("claude-b") && second.page.nextCursor.isEmpty(), "Anthropic second page preserves order and dedupes already loaded model");
            check(server.requests.get(0).query.equals("limit=100"), "Anthropic first-page size explicit");
            check(server.requests.get(1).query.equals("limit=100&after_id=cursor+%2B%2F%26%3F%3D%E6%B5%8B%E8%AF%95"), "opaque after_id safely encoded in one query parameter");
            check(server.requests.get(1).path.equals("/proxy/v1/models"), "pagination remains same custom base"); headers(server.requests.get(1), LocalAgentRunner.Provider.ANTHROPIC);
            Result cached = load(client, first.page.nextCursor); check(cached.page == second.page && server.requests.size() == 2, "revisiting same cursor does not refetch or erase rows");
            LocalAgentModelCatalog other = server.client(LocalAgentRunner.Provider.ANTHROPIC, "https://fixture.invalid/v1", 2000);
            reject(() -> other.load(first.page.nextCursor, new Result()), "cursor cannot cross client/account instance");
            reject(() -> client.load("https://attacker.invalid?key=x", new Result()), "arbitrary next URL cannot be used as cursor");
            load(client, ""); reject(() -> client.load(first.page.nextCursor, new Result()), "refresh invalidates old pagination state");
        }
        try (Server server = new Server((exchange, number) -> json(exchange, 200, new JSONObject().put("data", new JSONArray()).put("has_more", true).put("last_id", "repeat")))) {
            LocalAgentModelCatalog client = server.client(LocalAgentRunner.Provider.ANTHROPIC, "https://fixture.invalid", 2000);
            Result first = load(client, ""); Result second = load(client, first.page.nextCursor);
            check(second.error.code == LocalAgentRunner.Code.PROTOCOL && server.requests.size() == 2, "repeated provider cursor stops instead of looping");
        }
    }
    private static void gemini() throws Exception {
        try (Server server = new Server((exchange, number) -> {
            JSONArray rows = new JSONArray().put(new JSONObject().put("name", "models/gemini-a").put("displayName", "Gemini\nA").put("supportedGenerationMethods", new JSONArray().put("generateContent")))
                    .put(new JSONObject().put("name", "models/embed-only").put("supportedGenerationMethods", new JSONArray().put("embedContent")))
                    .put(new JSONObject().put("name", "models/unknown"));
            json(exchange, 200, number == 1 ? new JSONObject().put("models", rows).put("nextPageToken", "opaque+/=")
                    : new JSONObject().put("models", new JSONArray().put(new JSONObject().put("name", "models/gemini-b").put("supportedGenerationMethods", new JSONArray().put("generateContent")))));
        })) {
            LocalAgentModelCatalog client = server.client(LocalAgentRunner.Provider.GEMINI, "https://fixture.invalid/vendor/v1/models/old:generateContent", 2000);
            Result first = load(client, ""); check(first.page.models.size() == 1 && first.page.models.get(0).id.equals("gemini-a"), "Gemini lists only explicit generateContent and strips models prefix");
            check(!first.page.models.get(0).label.contains("\n") && first.page.notice.contains("2"), "labels sanitized and excluded capability rows disclosed");
            Result second = load(client, first.page.nextCursor); check(second.page.models.get(0).id.equals("gemini-b") && second.page.nextCursor.isEmpty(), "Gemini actual second page parsed");
            check(server.requests.get(0).path.equals("/vendor/v1/models") && server.requests.get(0).query.equals("pageSize=100"), "Gemini custom version path kept");
            check(server.requests.get(1).query.equals("pageSize=100&pageToken=opaque%2B%2F%3D"), "Gemini token encoded and key never put in URL");
            headers(server.requests.get(1), LocalAgentRunner.Provider.GEMINI);
        }
        try (Server server = new Server((exchange, number) -> json(exchange, 200, number == 1 ? new JSONObject().put("nextPageToken", "empty-page-next") : new JSONObject()))) {
            LocalAgentModelCatalog client = server.client(LocalAgentRunner.Provider.GEMINI, "https://fixture.invalid/v1beta", 2000);
            Result first = load(client, "");
            check(first.error == null && first.page.models.isEmpty() && !first.page.nextCursor.isEmpty(), "Gemini omitted repeated models accepted as empty page with valid continuation");
            Result second = load(client, first.page.nextCursor);
            check(second.error == null && second.page.models.isEmpty() && second.page.nextCursor.isEmpty(), "Gemini empty final protobuf JSON accepted");
        }
        for (String body : new String[]{"{\"models\":42}", "{\"models\":null}", "{\"error\":{\"message\":\"hidden\"}}", "{\"nextPageToken\":42}"})
            try (Server server = new Server((exchange, number) -> raw(exchange, 200, body, "application/json"))) {
                check(load(server.client(LocalAgentRunner.Provider.GEMINI, "https://fixture.invalid", 2000), "").error.code == LocalAgentRunner.Code.PROTOCOL, "Gemini wrong-type fields or error envelope not mistaken for empty success");
            }
    }
    private static void errors() throws Exception {
        try (Server spy = new Server((exchange, number) -> json(exchange, 200, new JSONObject()));
             Server redirect = new Server((exchange, number) -> { exchange.getResponseHeaders().set("Location", "http://127.0.0.1:" + spy.port() + "/stolen"); exchange.sendResponseHeaders(302, -1); exchange.close(); })) {
            Result result = load(redirect.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid/v1", 2000), "");
            check(result.error.code == LocalAgentRunner.Code.HTTP && result.error.httpStatus == 302, "redirect including HTTPS downgrade rejected");
            check(spy.requests.isEmpty() && redirect.requests.size() == 1, "redirect destination gets zero requests or credentials");
        }
        for (int code : new int[]{301, 303, 307, 308}) try (Server server = new Server((exchange, number) -> {
            exchange.getResponseHeaders().set("Location", "https://different.invalid/private"); exchange.sendResponseHeaders(code, -1); exchange.close();
        })) {
            Result result = load(server.client(LocalAgentRunner.Provider.GEMINI, "https://fixture.invalid", 2000), "");
            check(result.error.code == LocalAgentRunner.Code.HTTP && result.error.httpStatus == code && server.urls.size() == 1, "every redirect status refused before another origin receives credentials");
        }
        for (int code : new int[]{401, 403, 404, 405, 429, 500, 501}) try (Server server = new Server((exchange, number) -> {
            json(exchange, code, new JSONObject().put("error", KEY + " https://secret.invalid/private"));
        })) {
            Result result = load(server.client(LocalAgentRunner.Provider.ANTHROPIC, "https://fixture.invalid", 2000), "");
            check(result.error.httpStatus == code && !result.error.message.contains(KEY) && !result.error.message.contains("secret.invalid"), "HTTP failure status retained with no echoed body or key");
        }
        for (String body : new String[]{"[]", "{}", "{\"data\":[]} trailing", "{broken", "{\"data\":\"not-array\"}"}) try (Server server = new Server((exchange, number) -> raw(exchange, 200, body, "application/json"))) {
            check(load(server.client(LocalAgentRunner.Provider.OPENAI_RESPONSES, "https://fixture.invalid/v1", 2000), "").error.code == LocalAgentRunner.Code.PROTOCOL, "invalid catalog structure fails explicitly");
        }
        try (Server server = new Server((exchange, number) -> raw(exchange, 200, "<html>" + KEY, "text/html"))) {
            check(load(server.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid", 2000), "").error.code == LocalAgentRunner.Code.PROTOCOL, "HTML login response rejected");
        }
        try (Server server = new Server((exchange, number) -> json(exchange, 200, new JSONObject().put("data", new JSONArray()).put("has_more", true).put("last_id", KEY)))) {
            Result result = load(server.client(LocalAgentRunner.Provider.ANTHROPIC, "https://fixture.invalid", 2000), "");
            check(result.error.code == LocalAgentRunner.Code.PROTOCOL && server.requests.size() == 1, "server cannot reflect key into next request URL");
        }
    }
    private static void cancellation() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try (Server server = new Server((exchange, number) -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); json(exchange, 200, new JSONObject().put("data", new JSONArray())); })) {
            LocalAgentModelCatalog client = server.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid", 3000);
            Result result = new Result(); LocalAgentModelCatalog.Call call = client.load("", result);
            check(entered.await(2, TimeUnit.SECONDS), "cancel test reached actual HTTP request");
            try { client.load("", new Result()); throw new AssertionError("concurrent load"); } catch (IllegalStateException expected) { checks++; }
            long started = System.nanoTime(); call.cancel(); check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 500, "UI cancellation is nonblocking");
            result.await(); check(result.error != null && result.error.code == LocalAgentRunner.Code.CANCELLED && result.completions.get() == 1, "cancel reports once and never returns successful page");
            release.countDown(); check(server.requests.size() == 1, "cancel performs no follow-up request");
        } finally { release.countDown(); }
        try (Server server = new Server((exchange, number) -> { Thread.sleep(900); json(exchange, 200, new JSONObject().put("data", new JSONArray())); })) {
            Result result = load(server.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid", 150), "");
            check(result.error.code == LocalAgentRunner.Code.TIMEOUT, "bounded real HTTP timeout reported separately from cancellation");
        }
    }
    private static void bounds() throws Exception {
        JSONArray oversized = new JSONArray(); for (int i = 0; i <= LocalAgentModelCatalog.MAX_PAGE_MODELS; i++) oversized.put(new JSONObject().put("id", "m" + i));
        try (Server server = new Server((exchange, number) -> json(exchange, 200, new JSONObject().put("data", oversized)))) {
            check(load(server.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid", 2000), "").error.code == LocalAgentRunner.Code.LIMIT, "oversized model count never silently truncates");
        }
        try (Server server = new Server((exchange, number) -> { exchange.getResponseHeaders().set("Content-Type", "application/json"); exchange.sendResponseHeaders(200, LocalAgentModelCatalog.MAX_BODY_BYTES + 1L); exchange.close(); })) {
            check(load(server.client(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://fixture.invalid", 2000), "").error.code == LocalAgentRunner.Code.LIMIT, "declared response body bound enforced");
        }
        try (Server server = new Server((exchange, number) -> json(exchange, 200, new JSONObject().put("models", new JSONArray()).put("nextPageToken", "next-" + number)))) {
            LocalAgentModelCatalog client = server.client(LocalAgentRunner.Provider.GEMINI, "https://fixture.invalid", 2000);
            String cursor = ""; Result result = null;
            for (int i = 0; i < LocalAgentModelCatalog.MAX_PAGES; i++) { result = load(client, cursor); check(result.error == null, "bounded page is readable"); cursor = result.page.nextCursor; }
            check(cursor.isEmpty() && result.page.notice.contains("尚未取全") && server.requests.size() == LocalAgentModelCatalog.MAX_PAGES, "page limit is explicit incomplete state with no hidden fetching");
        }
    }
    private static void headers(Request request, LocalAgentRunner.Provider provider) {
        check(request.auth == null == (provider == LocalAgentRunner.Provider.ANTHROPIC || provider == LocalAgentRunner.Provider.GEMINI), "Bearer only for OpenAI protocols");
        if (provider == LocalAgentRunner.Provider.ANTHROPIC) check(KEY.equals(request.anthropic) && "2023-06-01".equals(request.version) && request.gemini == null, "Anthropic uses only native headers");
        else if (provider == LocalAgentRunner.Provider.GEMINI) check(KEY.equals(request.gemini) && request.anthropic == null && request.version == null, "Gemini uses only native key header");
        else check(("Bearer " + KEY).equals(request.auth) && request.anthropic == null && request.gemini == null, "OpenAI uses Bearer only");
        check(request.bodyBytes == 0 && (request.query == null || !request.query.contains(KEY)), "GET sends no key in URL or request body");
    }
    private static Result load(LocalAgentModelCatalog client, String cursor) throws Exception { Result result = new Result(); client.load(cursor, result); result.await(); return result; }
    private static final class Result implements LocalAgentModelCatalog.Listener {
        final CountDownLatch done = new CountDownLatch(1); final AtomicInteger completions = new AtomicInteger();
        volatile LocalAgentModelCatalog.Page page; volatile LocalAgentRunner.Failure error;
        public void onComplete(LocalAgentModelCatalog.Page value) { page = value; completions.incrementAndGet(); done.countDown(); }
        public void onError(LocalAgentRunner.Failure value) { error = value; completions.incrementAndGet(); done.countDown(); }
        void await() throws Exception { if (!done.await(5, TimeUnit.SECONDS)) throw new AssertionError("catalog callback timeout"); }
    }
    private static final class Request {
        final String path, query, method, auth, anthropic, gemini, version; final int bodyBytes;
        Request(HttpExchange exchange) throws IOException {
            path = exchange.getRequestURI().getRawPath(); query = exchange.getRequestURI().getRawQuery(); method = exchange.getRequestMethod();
            auth = exchange.getRequestHeaders().getFirst("Authorization"); anthropic = exchange.getRequestHeaders().getFirst("x-api-key"); gemini = exchange.getRequestHeaders().getFirst("x-goog-api-key"); version = exchange.getRequestHeaders().getFirst("anthropic-version");
            bodyBytes = exchange.getRequestBody().read() == -1 ? 0 : 1;
        }
    }
    private static final class Server implements AutoCloseable {
        final HttpServer server; final ExecutorService executor = Executors.newCachedThreadPool();
        final List<Request> requests = Collections.synchronizedList(new ArrayList<>()); final List<URL> urls = Collections.synchronizedList(new ArrayList<>());
        volatile Throwable error;
        Server(Reply reply) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); server.setExecutor(executor);
            server.createContext("/", exchange -> {
                try { requests.add(new Request(exchange)); reply.handle(exchange, requests.size()); }
                catch (Exception closed) { if (!(closed instanceof IOException) && !(closed instanceof InterruptedException)) error = closed; exchange.close(); }
            }); server.start();
        }
        int port() { return server.getAddress().getPort(); }
        LocalAgentModelCatalog client(LocalAgentRunner.Provider provider, String endpoint, int timeout) {
            return new LocalAgentModelCatalog(provider, endpoint, KEY, original -> { urls.add(original); return (HttpURLConnection) new URL("http://127.0.0.1:" + port() + original.getFile()).openConnection(Proxy.NO_PROXY); }, timeout);
        }
        public void close() { server.stop(0); executor.shutdownNow(); if (error != null) throw new AssertionError(error); }
    }
    private static void json(HttpExchange exchange, int status, JSONObject body) throws IOException { raw(exchange, status, body.toString(), "application/json"); }
    private static void raw(HttpExchange exchange, int status, String body, String type) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8); exchange.getResponseHeaders().set("Content-Type", type); exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
    }
    private static void reject(Checked action, String name) throws Exception { try { action.run(); throw new AssertionError(name); } catch (IllegalArgumentException expected) { checks++; } }
    private static void check(boolean value, String name) { if (!value) throw new AssertionError(name); checks++; }
}
