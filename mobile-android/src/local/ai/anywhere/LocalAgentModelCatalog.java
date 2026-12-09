package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Explicit, read-only model discovery. Never persists credentials or follows provider URLs. */
final class LocalAgentModelCatalog {
    static final int MAX_BODY_BYTES = 2 * 1024 * 1024, MAX_PAGE_MODELS = 1000, MAX_MODELS = 3000, MAX_PAGES = 20;
    private final LocalAgentRunner.Provider provider;
    private final String endpoint, apiKey;
    private final LocalAgentRunner.Connections connections;
    private final int timeoutMs;
    private final Map<String, Cursor> cursors = new HashMap<>();
    private final Set<String> ids = new HashSet<>(), remoteCursors = new HashSet<>();
    private int pages;
    private Call active;

    LocalAgentModelCatalog(LocalAgentRunner.Provider provider, String endpoint, String apiKey) {
        this(provider, endpoint, apiKey, url -> (HttpURLConnection) url.openConnection(), 25000);
    }
    LocalAgentModelCatalog(LocalAgentRunner.Provider provider, String endpoint, String apiKey,
            LocalAgentRunner.Connections connections, int timeoutMs) {
        this.provider = provider; this.endpoint = listEndpoint(provider, endpoint);
        if (apiKey == null || apiKey.trim().isEmpty() || apiKey.trim().length() > 8192 || controls(apiKey))
            throw new IllegalArgumentException("请填写有效的 API Key 后查询模型列表。");
        if (connections == null || timeoutMs < 1) throw new IllegalArgumentException("模型目录连接设置无效。");
        this.apiKey = apiKey.trim(); this.connections = connections; this.timeoutMs = timeoutMs;
    }
    interface Listener {
        /** Worker-thread callbacks: the owner must check its current UI/session before using a result. */
        void onComplete(Page page);
        void onError(LocalAgentRunner.Failure failure);
    }
    static final class Model {
        final String id, label;
        Model(String id, String label) { this.id = id; this.label = label; }
    }
    static final class Page {
        final List<Model> models;
        final String nextCursor, notice;
        Page(List<Model> models, String nextCursor, String notice) {
            this.models = Collections.unmodifiableList(new ArrayList<>(models)); this.nextCursor = nextCursor; this.notice = notice;
        }
    }
    private static final class Cursor {
        final String remote;
        Page result;
        Cursor(String remote) { this.remote = remote; }
    }

    /** Empty cursor explicitly refreshes; subsequent cursors belong only to this client instance. */
    synchronized Call load(String cursor, Listener listener) {
        if (listener == null || cursor == null) throw new IllegalArgumentException("模型目录请求无效。");
        if (active != null) throw new IllegalStateException("模型列表仍在读取，请等待或取消本次读取。");
        Cursor state;
        if (cursor.isEmpty()) { cursors.clear(); ids.clear(); remoteCursors.clear(); pages = 0; state = new Cursor(""); }
        else { state = cursors.get(cursor); if (state == null) throw new IllegalArgumentException("模型列表翻页已失效，请重新获取列表。"); }
        Call call = new Call(state, listener); active = call; call.worker.start(); return call;
    }

    final class Call {
        private final Cursor cursor;
        private final Listener listener;
        private final Thread worker;
        private volatile HttpURLConnection connection;
        private volatile boolean cancelled, timedOut, finished;
        Call(Cursor cursor, Listener listener) {
            this.cursor = cursor; this.listener = listener;
            worker = new Thread(this::run, "local-agent-model-catalog"); worker.setDaemon(true);
        }
        void cancel() { stop(false); }
        private synchronized void stop(boolean timeout) {
            if (finished || cancelled || timedOut) return;
            if (timeout) timedOut = true; else cancelled = true;
            worker.interrupt(); HttpURLConnection opened = connection;
            if (opened != null) {
                Thread closer = new Thread(() -> { try { opened.disconnect(); } catch (RuntimeException ignored) { } }, "model-catalog-close");
                closer.setDaemon(true); closer.start();
            }
        }
        private void check() throws CatalogFailure {
            if (cancelled) throw failure(LocalAgentRunner.Code.CANCELLED, "已取消读取模型列表。", 0);
            if (timedOut) throw failure(LocalAgentRunner.Code.TIMEOUT, "读取模型列表超时，请稍后重试或手动填写模型名称。", 0);
        }
        private void run() {
            Timer timer = new Timer("model-catalog-deadline", true);
            timer.schedule(new TimerTask() { @Override public void run() { stop(true); } }, timeoutMs);
            Page result = null; LocalAgentRunner.Failure error = null;
            try {
                check();
                result = cursor.result;
                if (result == null) result = accept(cursor, fetch(this));
                check();
            } catch (CatalogFailure failed) { error = failed.failure; }
            catch (SocketTimeoutException timeout) { error = new LocalAgentRunner.Failure(LocalAgentRunner.Code.TIMEOUT, "读取模型列表超时，请稍后重试或手动填写模型名称。", 0); }
            catch (JSONException badJson) { error = new LocalAgentRunner.Failure(LocalAgentRunner.Code.PROTOCOL, "模型目录返回格式无效；可手动填写模型名称。", 0); }
            catch (IOException | RuntimeException network) { error = new LocalAgentRunner.Failure(LocalAgentRunner.Code.NETWORK, "无法读取模型列表，请检查网络和接口地址；可手动填写模型名称。", 0); }
            finally {
                timer.cancel(); HttpURLConnection opened = connection; connection = null;
                if (opened != null) try { opened.disconnect(); } catch (RuntimeException ignored) { }
                synchronized (this) { finished = true; }
                synchronized (LocalAgentModelCatalog.this) { if (active == this) active = null; }
            }
            if (cancelled) error = new LocalAgentRunner.Failure(LocalAgentRunner.Code.CANCELLED, "已取消读取模型列表。", 0);
            else if (timedOut) error = new LocalAgentRunner.Failure(LocalAgentRunner.Code.TIMEOUT, "读取模型列表超时，请稍后重试或手动填写模型名称。", 0);
            try { if (error == null) listener.onComplete(result); else listener.onError(error); }
            catch (RuntimeException ownerClosed) { /* UI listeners cannot change HTTP or leak error bodies. */ }
        }
    }

    private JSONObject fetch(Call call) throws IOException, JSONException, CatalogFailure {
        String query = "";
        if (provider == LocalAgentRunner.Provider.ANTHROPIC) query = "?limit=100" + (call.cursor.remote.isEmpty() ? "" : "&after_id=" + encode(call.cursor.remote));
        if (provider == LocalAgentRunner.Provider.GEMINI) query = "?pageSize=100" + (call.cursor.remote.isEmpty() ? "" : "&pageToken=" + encode(call.cursor.remote));
        call.check(); HttpURLConnection connection = connections.open(new URL(endpoint + query));
        synchronized (call) { call.connection = connection; call.check(); }
        connection.setConnectTimeout(Math.min(timeoutMs, 10000)); connection.setReadTimeout(timeoutMs);
        connection.setInstanceFollowRedirects(false); connection.setUseCaches(false); connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/json");
        if (provider == LocalAgentRunner.Provider.ANTHROPIC) {
            connection.setRequestProperty("x-api-key", apiKey); connection.setRequestProperty("anthropic-version", "2023-06-01");
        } else if (provider == LocalAgentRunner.Provider.GEMINI) connection.setRequestProperty("x-goog-api-key", apiKey);
        else connection.setRequestProperty("Authorization", "Bearer " + apiKey);
        call.check(); int status = connection.getResponseCode(); call.check();
        if (status < 200 || status >= 300) {
            String message = status == 401 || status == 403 ? "模型服务拒绝认证，请检查 API Key 和使用权限。"
                    : status == 404 || status == 405 || status == 501 ? "此服务未提供模型目录，请手动填写模型名称。"
                    : status == 429 ? "模型目录请求受到限流，请稍后重试。"
                    : status >= 300 && status < 400 ? "模型目录地址返回重定向；为保护凭据未跟随，请填写最终 HTTPS 地址。"
                    : "模型目录请求失败（HTTP " + status + "）；可手动填写模型名称。";
            throw failure(LocalAgentRunner.Code.HTTP, message, status);
        }
        String type = connection.getContentType();
        if (type != null && !type.toLowerCase(Locale.ROOT).matches("application/(?:json|[a-z0-9.+-]+\\+json)(?:\\s*;.*)?"))
            throw failure(LocalAgentRunner.Code.PROTOCOL, "模型服务没有返回 JSON 目录；请确认填写的是 API 地址。", status);
        if (connection.getContentLengthLong() > MAX_BODY_BYTES) throw failure(LocalAgentRunner.Code.LIMIT, "模型目录超过读取上限，请手动填写模型名称。", status);
        try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) {
                call.check(); if (bytes.size() + count > MAX_BODY_BYTES) throw failure(LocalAgentRunner.Code.LIMIT, "模型目录超过读取上限，请手动填写模型名称。", status);
                bytes.write(buffer, 0, count);
            }
            call.check(); JSONTokener parser = new JSONTokener(new String(bytes.toByteArray(), StandardCharsets.UTF_8)); Object value = parser.nextValue();
            if (!(value instanceof JSONObject) || parser.nextClean() != 0) throw failure(LocalAgentRunner.Code.PROTOCOL, "模型目录返回格式无效；可手动填写模型名称。", status);
            return (JSONObject) value;
        }
    }
    private synchronized Page accept(Cursor cursor, JSONObject root) throws JSONException, CatalogFailure {
        active.check(); boolean gemini = provider == LocalAgentRunner.Provider.GEMINI;
        JSONArray array = gemini && !root.has("models") && !root.has("error") ? new JSONArray() : root.optJSONArray(gemini ? "models" : "data");
        if (array == null) throw failure(LocalAgentRunner.Code.PROTOCOL, "模型目录缺少模型列表；可手动填写模型名称。", 0);
        if (array.length() > MAX_PAGE_MODELS) throw failure(LocalAgentRunner.Code.LIMIT, "模型目录单页过大，请手动填写模型名称。", 0);
        List<Model> rows = new ArrayList<>(); Set<String> nextIds = new HashSet<>(ids); int skipped = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i); Model model = item == null ? null : model(item);
            if (model == null) { skipped++; continue; }
            if (nextIds.add(model.id)) rows.add(model);
        }
        if (nextIds.size() > MAX_MODELS) throw failure(LocalAgentRunner.Code.LIMIT, "已读取的模型数量达到上限，请缩小服务范围或手动填写名称。", 0);
        String remote = ""; String notice = "目录仅表示服务列出了这些模型，不保证当前 Key 可调用，也不代表已验证工具或图片能力。";
        if (gemini) remote = cursorValue(root, "nextPageToken");
        else if (provider == LocalAgentRunner.Provider.ANTHROPIC) {
            Object more = root.opt("has_more");
            if (more != null && more != JSONObject.NULL && !(more instanceof Boolean)) throw failure(LocalAgentRunner.Code.PROTOCOL, "模型目录分页格式无效，请重新获取列表。", 0);
            if (Boolean.TRUE.equals(more)) { remote = cursorValue(root, "last_id"); if (remote.isEmpty()) throw failure(LocalAgentRunner.Code.PROTOCOL, "模型目录缺少下一页标识，请重新获取列表。", 0); }
        } else if (root.optBoolean("has_more", false)) notice += " 服务声明还有其他模型，但此兼容目录没有受支持的分页协议；当前列表可能不完整。";
        if (skipped > 0) notice += " 已忽略 " + skipped + " 个格式不支持或未声明 generateContent 的条目。";
        if (!remote.isEmpty() && remoteCursors.contains(remote)) throw failure(LocalAgentRunner.Code.PROTOCOL, "模型服务重复返回分页标识，已停止翻页。", 0);
        String next = "";
        if (!remote.isEmpty()) {
            if (pages + 1 >= MAX_PAGES) notice += " 已达到本次翻页上限，列表尚未取全；可手动填写模型名称。";
            else { next = UUID.randomUUID().toString(); cursors.put(next, new Cursor(remote)); }
        }
        active.check(); ids.clear(); ids.addAll(nextIds); pages++;
        if (!remote.isEmpty()) remoteCursors.add(remote);
        Page result = new Page(rows, next, notice); cursor.result = result; return result;
    }
    private Model model(JSONObject item) {
        boolean gemini = provider == LocalAgentRunner.Provider.GEMINI;
        Object raw = item.opt(gemini ? "name" : "id"); if (!(raw instanceof String)) return null;
        String id = ((String) raw).trim();
        if (gemini) {
            JSONArray methods = item.optJSONArray("supportedGenerationMethods"); boolean supports = false;
            if (methods != null) for (int i = 0; i < methods.length(); i++) supports |= "generateContent".equals(methods.opt(i));
            if (!supports || !id.startsWith("models/")) return null;
            id = id.substring(7); if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,199}")) return null;
        }
        if (id.isEmpty() || id.length() > 200 || controls(id)) return null;
        Object named = item.opt(gemini ? "displayName" : "display_name");
        if (!(named instanceof String)) named = item.opt("name");
        String label = named instanceof String ? (String) named : id;
        label = label.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
        if (label.isEmpty()) label = id; if (label.length() > 200) label = label.substring(0, 200) + "…";
        return new Model(id, label);
    }
    private String cursorValue(JSONObject root, String field) throws CatalogFailure {
        Object value = root.opt(field); if (value == null || value == JSONObject.NULL) return "";
        if (!(value instanceof String) || ((String) value).length() > 2048 || controls((String) value) || ((String) value).contains(apiKey))
            throw failure(LocalAgentRunner.Code.PROTOCOL, "模型目录分页格式无效，请重新获取列表。", 0);
        return (String) value;
    }

    static String listEndpoint(LocalAgentRunner.Provider provider, String value) {
        if (provider == null || value == null) throw new IllegalArgumentException("请选择模型协议并填写 HTTPS API 地址。");
        String address = value.trim();
        if (address.length() > 2048 || controls(address)) throw new IllegalArgumentException("模型地址格式无效。");
        try {
            URI uri = new URI(address);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty()
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535)
                throw new IllegalArgumentException("模型地址须为不含账号、查询参数或片段的 HTTPS 地址。");
            String origin = uri.getScheme() + "://" + uri.getRawAuthority();
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            if (provider == LocalAgentRunner.Provider.GEMINI) {
                if (path.endsWith("/chat/completions") || path.endsWith("/responses") || path.endsWith("/messages"))
                    throw new IllegalArgumentException("模型协议与生成地址不一致，请检查所选协议。");
                if (path.endsWith(":generateContent")) {
                    int models = path.lastIndexOf("/models/");
                    int modelEnd = path.length() - ":generateContent".length();
                    if (models < 0 || modelEnd <= models + 8 || !path.substring(models + 8, modelEnd).matches("[A-Za-z0-9][A-Za-z0-9._-]{0,199}"))
                        throw new IllegalArgumentException("Gemini 生成地址格式无效。");
                    return origin + path.substring(0, models) + "/models";
                }
                if (!path.endsWith("/v1beta") && !path.endsWith("/v1")) path += "/v1beta";
            } else {
                String suffix = provider == LocalAgentRunner.Provider.ANTHROPIC ? "/messages"
                        : provider == LocalAgentRunner.Provider.OPENAI_RESPONSES ? "/responses" : "/chat/completions";
                if (path.endsWith(suffix)) path = path.substring(0, path.length() - suffix.length());
                else if (path.endsWith("/chat/completions") || path.endsWith("/responses") || path.endsWith("/messages") || path.endsWith(":generateContent"))
                    throw new IllegalArgumentException("模型协议与生成地址不一致，请检查所选协议。");
                else if (path.isEmpty()) path = "/v1";
            }
            return origin + path + "/models";
        } catch (URISyntaxException invalid) { throw new IllegalArgumentException("模型地址格式无效。"); }
    }
    private static String encode(String value) throws IOException { return URLEncoder.encode(value, "UTF-8"); }
    private static boolean controls(String value) { for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true; return false; }
    private static CatalogFailure failure(LocalAgentRunner.Code code, String message, int status) { return new CatalogFailure(new LocalAgentRunner.Failure(code, message, status)); }
    private static final class CatalogFailure extends Exception {
        final LocalAgentRunner.Failure failure;
        CatalogFailure(LocalAgentRunner.Failure failure) { super(failure.message); this.failure = failure; }
    }
}
