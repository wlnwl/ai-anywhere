package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Mika's documented REST task API. The only destination is this phone's loopback interface. */
final class MikaTaskApi {
    static final int DEFAULT_PORT = 8765;
    private final int port;
    private final String token;
    private final ReadOnly local;

    interface ReadOnly {
        String metadata() throws IOException;
        String history(int limit) throws IOException;
        String historyStatus(String id) throws IOException;
    }
    MikaTaskApi(ReadOnly local) {
        if (local == null) throw new IllegalArgumentException("缺少本机读取连接");
        this.local = local; port = 0; token = "";
    }

    MikaTaskApi(int port, String token) {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("端口应为 1024–65535");
        if (token == null || !token.matches("[A-Za-z0-9_-]{32,256}")) throw new IllegalArgumentException("请粘贴 Mika 提供的完整访问令牌");
        this.port = port;
        this.token = token;
        local = null;
    }

    String start(String goal, String id) throws IOException {
        requireTaskConnection();
        validateGoal(goal);
        return request("POST", "/tasks", "{\"goal\":" + quote(goal) + ",\"request_id\":" + quote(taskId(id)) + "}");
    }

    String status(String id) throws IOException { return local != null ? local.historyStatus(taskId(id)) : request("GET", "/tasks/" + taskId(id), null); }
    /** Read-only history accepts Mika's route IDs, independently of our UUID-only mutation IDs. */
    String history(int limit) throws IOException {
        if (limit < 1 || limit > 50) throw new IllegalArgumentException("任务条数应为 1–50");
        if (local != null) return local.history(limit);
        return request("GET", "/tasks?limit=" + limit, null);
    }
    String historyStatus(String id) throws IOException { return local != null ? local.historyStatus(historyId(id)) : request("GET", "/tasks/" + historyId(id), null); }
    String metadata() throws IOException { return local != null ? local.metadata() : request("GET", "", null); }
    String cancel(String id) throws IOException { requireTaskConnection(); return request("POST", "/tasks/" + taskId(id) + "/cancel", "{}"); }
    private void requireTaskConnection() throws IOException {
        if (local != null) throw new IOException("本机授权仅允许读取；请到 Mika 创建或停止任务。");
    }

    static void validateGoal(String goal) {
        if (goal == null || goal.trim().isEmpty() || goal.length() > 4000) throw new IllegalArgumentException("请输入 1–4000 字的应用操作目标");
    }

    static boolean isUserCommand(String text) {
        if (text == null) return false;
        String value = text.trim();
        return value.length() >= 5 && value.regionMatches(true, 0, "/Mika", 0, 5)
                && (value.length() == 5 || Character.isWhitespace(value.charAt(5)));
    }

    static String statusLabel(String status) {
        switch (status) {
            case "starting": return "正在启动";
            case "running": return "正在执行";
            case "queued": return "等待执行";
            case "paused": return "已暂停，请到 Mika 继续";
            case "waiting_for_answer": return "等待你在 Mika 回答";
            case "waiting_on_phone": return "等待你在 Mika 确认或接管";
            case "done": return "已完成";
            case "failed": return "执行失败";
            case "cancelled": return "已停止";
            default: throw new IllegalArgumentException("未知任务状态");
        }
    }

    static boolean isTerminal(String status) { return "done".equals(status) || "failed".equals(status) || "cancelled".equals(status); }

    private static String taskId(String id) {
        if (id == null || !UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("无效任务编号");
        return id;
    }

    static String historyId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,160}")) throw new IllegalArgumentException("无效的 Mika 任务编号");
        return id;
    }

    private String request(String method, String path, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/api/v1" + path).openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(10000);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("X-Mika-Client", "AI Anywhere Android");
        try {
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new ApiException(code);
            String type = connection.getContentType();
            if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) throw new IOException("Mika 未返回 JSON 任务状态");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (bytes.size() + count > 262144) throw new IOException("Mika 返回内容过大，未读取任务结果");
                    bytes.write(buffer, 0, count);
                }
                return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { connection.disconnect(); }
    }

    static final class ApiException extends IOException {
        final int status;
        ApiException(int status) {
            super(status == 401 || status == 403 ? "Mika 未接受访问令牌，请检查其电脑连接设置"
                    : status == 404 ? "Mika 尚未找到这个任务，或此版本未提供任务接口"
                    : status == 410 ? "Mika 已移除此任务记录，或对应会话已删除"
                    : status == 409 ? "Mika 拒绝了冲突的任务请求"
                    : status == 429 ? "Mika 暂时限制了连接，请稍后重试"
                    : status >= 300 && status < 400 ? "已拒绝 Mika 接口重定向"
                    : "Mika 请求未完成（HTTP " + status + "）");
            this.status = status;
        }
    }

    static String quote(String text) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') result.append('\\').append(c);
            else if (c < 0x20) result.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
            else result.append(c);
        }
        return result.append('"').toString();
    }
}
