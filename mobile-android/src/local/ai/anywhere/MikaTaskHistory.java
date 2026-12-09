package local.ai.anywhere;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/** The public RemoteTasks history, not Mika's private conversation store. This class issues GET only. */
final class MikaTaskHistory {
    static final int MAX_LIMIT = 50;
    static final int DEFAULT_LIMIT = 20;
    static final int MAX_FORMAT_CHARS = 15000;
    private final MikaTaskApi api;

    MikaTaskHistory(MikaTaskApi api) {
        if (api == null) throw new IllegalArgumentException("Mika API is required");
        this.api = api;
    }

    Listing list(int limit) throws IOException { return parseList(api.history(limit), limit); }
    Task get(String id) throws IOException { return parseTask(api.historyStatus(id), id); }

    static final class Listing {
        final List<Task> tasks;
        final int skipped, limit;
        private Listing(List<Task> tasks, int skipped, int limit) {
            this.tasks = Collections.unmodifiableList(new ArrayList<>(tasks)); this.skipped = skipped; this.limit = limit;
        }
        String notice() {
            return "仅显示 Mika 远程任务接口公开的最近最多 " + limit + " 项，不包括全部原生聊天。"
                    + (skipped > 0 ? "有 " + skipped + " 项格式无效或重复，未显示。" : "");
        }
    }

    static final class Task {
        final String id, conversation, status, goal;
        final long startedAtMillis;
        final boolean truncated;
        private final String detail, structured;
        private Task(String id, String conversation, String status, String goal, long startedAtMillis, boolean truncated, String detail, String structured) {
            this.id = id; this.conversation = conversation; this.status = status; this.goal = goal;
            this.startedAtMillis = startedAtMillis; this.truncated = truncated; this.detail = detail; this.structured = structured;
        }
        String summary() { return MikaTaskApi.statusLabel(status) + " · " + clip(goal.replace('\n', ' '), 160); }
        String format() { return detail; }
        JSONObject structured() {
            try { return new JSONObject(structured); }
            catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        }
        boolean canOpenConversation() { return validConversation(conversation); }
    }

    /** Matches RemoteTaskService.isConversation; never accepts a URI, arbitrary extra or another chat path. */
    static boolean validConversation(String id) {
        if (id == null || !id.startsWith("mcp-") || id.length() != 40) return false;
        String value = id.substring(4);
        try { return UUID.fromString(value).toString().equals(value); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    static Listing parseList(String json, int limit) throws IOException {
        if (limit < 1 || limit > MAX_LIMIT) throw new IllegalArgumentException("任务条数应为 1–50");
        JSONObject root = object(json);
        Object value = root.opt("tasks");
        if (!(value instanceof JSONArray)) throw invalid();
        JSONArray rows = (JSONArray) value;
        if (rows.length() > limit) throw invalid();
        List<Task> tasks = new ArrayList<>(); Set<String> seen = new HashSet<>(); int skipped = 0;
        for (int i = 0; i < rows.length(); i++) {
            Object row = rows.opt(i);
            if (!(row instanceof JSONObject)) { skipped++; continue; }
            try {
                Task task = parse((JSONObject) row, null);
                if (seen.add(task.id)) tasks.add(task); else skipped++;
            } catch (IOException invalidRow) { skipped++; }
        }
        return new Listing(tasks, skipped, limit);
    }

    static Task parseTask(String json, String expectedId) throws IOException {
        MikaTaskApi.historyId(expectedId);
        return parse(object(json), expectedId);
    }

    private static JSONObject object(String json) throws IOException {
        // Also bound callers using the pure parser directly. Transport has the stricter UTF-8 byte bound.
        if (json == null || json.length() > 262144) throw invalid();
        try {
            JSONTokener parser = new JSONTokener(json); Object result = parser.nextValue();
            if (!(result instanceof JSONObject) || parser.nextClean() != 0) throw invalid();
            return (JSONObject) result;
        } catch (JSONException malformed) { throw invalid(); }
    }

    private static Task parse(JSONObject row, String expectedId) throws IOException {
        Fields f = new Fields(row);
        String id = f.identity("task_id", 160, true);
        try { MikaTaskApi.historyId(id); } catch (IllegalArgumentException invalid) { throw invalid(); }
        if (expectedId != null && !expectedId.equals(id)) throw new IOException("Mika 返回的任务编号与所选任务不一致，未采用此结果");
        String status = f.identity("status", 32, true);
        try { MikaTaskApi.statusLabel(status); } catch (IllegalArgumentException invalid) { throw invalid(); }
        String conversation = f.identity("conversation", 160, false);
        if (!conversation.isEmpty() && !validConversation(conversation)) throw invalid();
        String goal = f.required("goal", 4000);
        long started = f.number("started_at_ms", true);
        // Answerability is metadata, never authority to answer or confirm through this reader.
        Boolean answerable = f.bool("answerable");
        if (answerable != null && answerable != status.equals("waiting_for_answer")) throw invalid();
        StringBuilder out = new StringBuilder("Mika 任务记录（只读）\n状态：").append(MikaTaskApi.statusLabel(status));
        out.append("\n任务编号：").append(id);
        out.append("\n创建时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.CHINA).format(new Date(started)));
        out.append("\n目标：\n").append(goal);
        switch (status) {
            case "running":
                long step = f.number("step", false);
                if (step >= 0) out.append("\n执行步数：").append(step);
                section(out, "当前进度（不是最终答复）", f.optional("progress", 3000));
                break;
            case "waiting_for_answer":
                section(out, "Mika 当前追问", f.required("question", 3000));
                items(out, "可选回答（请到 Mika 处理）", f.items("options"));
                out.append("\n此处只查看；没有提交回答或批准操作。");
                break;
            case "waiting_on_phone":
            case "queued":
            case "paused":
                String waiting = f.optional("waiting_for", 100);
                section(out, "等待事项", waitingLabel(waiting));
                section(out, "涉及应用", f.optional("app", 160));
                section(out, "当前进度（不是最终答复）", f.optional("progress", 2000));
                section(out, "原因", f.optional("reason", 2000));
                section(out, "手机端说明", f.optional("message", 2000));
                out.append("\n请在 Mika 中查看等待事项；查看记录不会继续任务或批准操作。");
                break;
            case "done":
                String answer = f.requiredAllowEmpty("answer", 6000);
                section(out, "最终答复（Mika 返回）", answer.isEmpty() ? "（Mika 返回空答复）" : answer);
                Boolean verified = f.bool("verified");
                out.append("\n核验状态：").append(verified == null ? "接口未提供核验结果，不能视为已核实。"
                        : verified ? "Mika 报告核验通过。" : "Mika 报告未能核实全部结果。");
                section(out, "核验说明", f.optional("verification_note", 1000));
                items(out, "仍未确认的事项", f.items("unconfirmed"));
                break;
            case "failed":
                section(out, "失败原因（Mika 返回）", f.required("reason", 3000));
                section(out, "失败类型", failureLabel(f.optional("failure_kind", 80)));
                out.append("\n失败不代表此前操作均未发生；本页没有重试任务。");
                break;
            case "cancelled":
                out.append("\n任务已停止，不代表已撤销此前发生的操作。");
                break;
            default:
                out.append("\n尚未取得执行进度或最终答复。");
        }
        if (conversation.isEmpty()) out.append("\n接口未提供可打开的对应会话。");
        if (f.truncated) out.append("\n部分长文本或条目已截断；完整内容请到 Mika 查看。");
        if (out.length() > MAX_FORMAT_CHARS) throw invalid();
        String structured = structured(f, id, status, goal, started).toString();
        return new Task(id, conversation, status, goal, started, f.truncated, out.toString(), structured);
    }

    /** Only parsed public fields, never arbitrary provider extras, URLs or mutation parameters. */
    private static JSONObject structured(Fields f, String id, String status, String goal, long started) throws IOException {
        try {
            JSONObject data = new JSONObject().put("task_id", id).put("status", status).put("goal", goal).put("started_at_ms", started);
            if (status.equals("done")) {
                Boolean verified = f.bool("verified");
                data.put("answer", f.requiredAllowEmpty("answer", 6000)).put("verified", verified == null ? JSONObject.NULL : verified)
                        .put("verification_note", f.optional("verification_note", 1000)).put("unconfirmed", new JSONArray(f.items("unconfirmed")));
            } else if (status.equals("failed")) {
                data.put("reason", f.required("reason", 3000)).put("failure_kind", f.optional("failure_kind", 80));
            } else if (status.equals("running")) {
                long step = f.number("step", false);
                data.put("step", step < 0 ? JSONObject.NULL : step).put("progress", f.optional("progress", 3000));
            } else if (status.equals("waiting_for_answer")) {
                data.put("question", f.required("question", 3000)).put("options", new JSONArray(f.items("options")));
            } else if (status.equals("waiting_on_phone") || status.equals("queued") || status.equals("paused")) {
                for (String key : new String[]{"waiting_for", "app", "progress", "reason", "message"})
                    data.put(key, f.optional(key, key.equals("app") ? 160 : key.equals("waiting_for") ? 100 : 2000));
            }
            return data;
        } catch (JSONException impossible) { throw new IOException("无法整理 Mika 公开记录。", impossible); }
    }

    private static final class Fields {
        final JSONObject row; boolean truncated;
        Fields(JSONObject row) { this.row = row; }
        String identity(String name, int max, boolean required) throws IOException {
            Object value = row.opt(name);
            if (!required && (value == null || value == JSONObject.NULL)) return "";
            if (!(value instanceof String) || ((String) value).length() > max || required && ((String) value).isEmpty()) throw invalid();
            return (String) value; // Never trim, truncate or strip controls from identity/status fields.
        }
        String required(String name, int max) throws IOException {
            String result = requiredAllowEmpty(name, max); if (result.trim().isEmpty()) throw invalid(); return result;
        }
        String requiredAllowEmpty(String name, int max) throws IOException {
            if (!(row.opt(name) instanceof String)) throw invalid(); return bounded((String) row.opt(name), max);
        }
        String optional(String name, int max) throws IOException {
            Object value = row.opt(name); if (value == null || value == JSONObject.NULL) return "";
            if (!(value instanceof String)) throw invalid(); return bounded((String) value, max);
        }
        String bounded(String value, int max) {
            if (value.length() > max) truncated = true;
            // Keep user text as plain text; remove control characters except line breaks and tabs.
            return clip(value.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", ""), max);
        }
        Boolean bool(String name) throws IOException {
            Object value = row.opt(name); if (value == null || value == JSONObject.NULL) return null;
            if (!(value instanceof Boolean)) throw invalid(); return (Boolean) value;
        }
        long number(String name, boolean required) throws IOException {
            Object value = row.opt(name);
            if (value == null || value == JSONObject.NULL) { if (required) throw invalid(); return -1; }
            if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
            long result = ((Number) value).longValue();
            if (result < 0 || result > 253402300799999L) throw invalid(); return result;
        }
        List<String> items(String name) throws IOException {
            Object value = row.opt(name); if (value == null || value == JSONObject.NULL) return Collections.emptyList();
            if (!(value instanceof JSONArray)) throw invalid(); JSONArray source = (JSONArray) value;
            if (source.length() > 12) truncated = true;
            List<String> items = new ArrayList<>();
            for (int i = 0; i < Math.min(12, source.length()); i++) {
                if (!(source.opt(i) instanceof String)) throw invalid();
                items.add(bounded((String) source.opt(i), 160));
            }
            return items;
        }
    }

    private static String waitingLabel(String value) {
        switch (value) {
            case "confirmation": return "等待手机端确认";
            case "hand_to_user": return "等待用户在手机上接管";
            case "queued": return "排队等待执行";
            case "": return "接口未提供具体等待类型";
            default: return "Mika 中的前置条件或待处理事项";
        }
    }
    private static String failureLabel(String value) {
        switch (value) {
            case "gaveup": return "任务未能完成";
            case "model": return "模型调用或回复异常";
            case "guard": return "操作保护停止";
            case "steplimit": return "达到执行步数上限";
            case "environment": return "执行环境未满足或异常";
            case "interrupted": return "进程或任务中断，结果可能未完成";
            default: return "接口未提供可识别的失败类型";
        }
    }
    private static void section(StringBuilder out, String title, String value) {
        if (!value.isEmpty()) out.append('\n').append(title).append("：\n").append(value);
    }
    private static void items(StringBuilder out, String title, List<String> values) {
        if (values.isEmpty()) return;
        out.append('\n').append(title).append('：');
        for (int i = 0; i < values.size(); i++) out.append('\n').append(i + 1).append(". ").append(values.get(i));
    }
    private static String clip(String value, int max) {
        if (value.length() <= max) return value;
        int end = max; if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end) + "…（已截断）";
    }
    private static IOException invalid() { return new IOException("Mika 返回的任务记录格式无效，未采用此记录"); }
}
