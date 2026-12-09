package local.ai.anywhere;

import java.io.IOException;
import java.io.InterruptedIOException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure protocol/consent/scope tests: no Android services, devices, accounts or model calls. */
public final class MikaTaskToolsTest {
    private static int checks;
    interface Checked { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        queries(); consent(); listing(); latest(); scope();
        System.out.println("MikaTaskToolsTest: " + checks + " checks passed");
    }
    private static void queries() {
        for (String text : new String[]{"Mika最近有哪些任务？", "Mika 最近的任务有哪些", "查看 Mika 任务列表", "帮我看看Mika近期任务", "Mika 任务", "这台手机的Mika任务历史"})
            check(MikaTaskQuery.match(text) == MikaTaskQuery.Kind.RECENT, "recent: " + text);
        for (String text : new String[]{"刚才的 Mika 任务怎么样了", "我刚才的 Mika 任务怎么样了", "最近那个 Mika 任务完成了吗", "Mika 刚才的任务怎么样了",
                "Mika 最后一个任务怎么样？", "Mika 最近的一个任务怎么样？", "Mika 的最后一个任务结果", "帮我看看上次 Mika 任务为什么失败",
                "Mika最新任务失败原因是什么", "Mika任务执行完了吗", "Mika任务结果是什么", "Mika上个任务的答复", "请帮我查一下Mika最新任务进度"})
            check(MikaTaskQuery.match(text) == MikaTaskQuery.Kind.LATEST, "latest: " + text);
        for (String text : new String[]{null, "", "最后一个怎么样", "继续", "/Mika", "/Mika 打开时钟", "Mika能做什么", "Mika连接正常吗", "解释Mika任务失败原因",
                "不要查Mika任务", "取消Mika最新任务", "Mika任务重试", "Mika最新任务截图", "给朋友发送Mika最新任务答复", "别人手机Mika任务", "查服务器Mika任务",
                "写一篇Mika任务的文章", "Mika任务结果并打开浏览器", "帮我创建Mika任务", "Mika最近任务然后删除", "如何查询Mika任务", "我不想读取Mika任务"})
            check(MikaTaskQuery.match(text) == MikaTaskQuery.Kind.NONE, "not a read: " + text);
    }
    private static void consent() throws Exception {
        Memory store = new Memory(); MikaTaskConsent consent = new MikaTaskConsent(store);
        LocalAgentRunner.Config a = config("a", "https://model.invalid", "first");
        check(!consent.allows(a), "no initial consent"); consent.remember(a, "Fixture model");
        check(consent.allows(a) && new MikaTaskConsent(store).allows(a), "exact recipient retained");
        check(!store.value.contains("not-a-real-key") && !store.value.contains("task_id"), "no key or task data stored");
        check(!consent.allows(config("b", "https://model.invalid", "first")), "profile isolation");
        check(!consent.allows(config("a", "https://other.invalid", "first")), "endpoint isolation");
        check(!consent.allows(config("a", "https://model.invalid", "second")), "model isolation");
        check(!consent.allows(new LocalAgentRunner.Config(LocalAgentRunner.Provider.ANTHROPIC, "https://model.invalid", "first", "not-a-real-key").withProfile("a")), "protocol isolation");
        check(!consent.allows(config("", "https://model.invalid", "first")), "unnamed cannot inherit");
        expect(IOException.class, () -> consent.remember(config("", "https://model.invalid", "first"), "unnamed"));
        String previous = store.value; store.fail = true;
        expect(IOException.class, () -> consent.remember(config("b", "https://model.invalid", "first"), "B"));
        check(store.value.equals(previous) && !consent.allows(config("b", "https://model.invalid", "first")), "failed save does not grant");
        store.fail = false; consent.revoke(a.historyOwner()); check(!consent.allows(a) && consent.list().isEmpty(), "explicit revoke");
        store.value = "broken"; check(!consent.allows(a), "corrupt fails closed");
        expect(IOException.class, () -> consent.remember(a, "A")); expect(IOException.class, () -> consent.revoke(a.historyOwner()));
        check(store.value.equals("broken"), "corrupt not overwritten");
    }
    private static void listing() throws Exception {
        Source source = new Source(); for (int i = 0; i < 25; i++) source.rows.put(task("id" + i, i + 1, "done", "private goal " + i));
        MikaTaskTurn turn = new MikaTaskTurn(MikaTaskQuery.Kind.RECENT, source);
        check(!json(turn.execute("list_mika_tasks", cursor(""), new Cancel())).getBoolean("ok") && source.lists == 0, "no data before consent");
        expect(IllegalArgumentException.class, () -> MikaTaskTurn.parameter("list_mika_tasks", cursor("").put("url", "https://bad.invalid")));
        expect(IllegalArgumentException.class, () -> MikaTaskTurn.parameter("read_mika_task", id("../path")));
        expect(IllegalArgumentException.class, () -> MikaTaskTurn.parameter("cancel_mika_task", new JSONObject()));
        turn.allow(); JSONObject page = json(turn.execute("list_mika_tasks", cursor(""), new Cancel()));
        check(source.lists == 1 && page.getJSONArray("tasks").length() == 10 && page.getInt("total") == 25, "bounded first page");
        check(page.getJSONArray("tasks").getJSONObject(0).getString("task_id").equals("id24"), "actual timestamp sort");
        check(!page.toString().contains("private answer"), "list has no answers");
        check(json(turn.execute("read_mika_task", id("id0"), new Cancel())).getString("code").equals("not_listed") && source.gets == 0, "unseen fetched ID cannot read");
        JSONObject detail = json(turn.execute("read_mika_task", id("id24"), new Cancel())).getJSONObject("task");
        check(detail.getString("answer").equals("private answer id24"), "actual detail");
        check(!detail.getBoolean("verified") && detail.getJSONArray("unconfirmed").length() == 1, "structured verification");
        turn.execute("read_mika_task", id("id24"), new Cancel()); check(source.gets == 1, "one actual detail fetch");
        String next = page.getString("next_cursor"); page = json(turn.execute("list_mika_tasks", cursor(next), new Cancel()));
        check(page.getJSONArray("tasks").length() == 10 && source.lists == 1, "stable second page");
        page = json(turn.execute("list_mika_tasks", cursor(page.getString("next_cursor")), new Cancel()));
        check(page.getJSONArray("tasks").length() == 5 && page.isNull("next_cursor"), "all items retained");
        check(json(turn.execute("read_mika_task", id("id0"), new Cancel())).getBoolean("ok"), "displayed final page ID allowed");
        MikaTaskTurn other = new MikaTaskTurn(MikaTaskQuery.Kind.RECENT, source); other.allow();
        check(json(other.execute("list_mika_tasks", cursor(next), new Cancel())).getString("code").equals("invalid_cursor"), "cross-turn cursor rejected");
        other.decline(); other.allow(); check(json(other.execute("list_mika_tasks", cursor(""), new Cancel())).getString("code").equals("declined") && source.lists == 1, "decline is sticky and no read");
        turn.close(); expect(InterruptedIOException.class, () -> turn.execute("read_mika_task", id("id24"), new Cancel()));
        Cancel cancel = new Cancel(); cancel.cancelled = true; expect(InterruptedIOException.class, () -> other.execute("list_mika_tasks", cursor(""), cancel));
        Source late = new Source(); late.rows.put(task("late", 1, "done", "late"));
        MikaTaskTurn closing = new MikaTaskTurn(MikaTaskQuery.Kind.RECENT, late); closing.allow(); late.after = closing::close;
        expect(InterruptedIOException.class, () -> closing.execute("list_mika_tasks", cursor(""), new Cancel()));
        check(late.gets == 0, "late read cannot authorize detail");
        Source escaped = new Source(); escaped.rows.put(task("escaped", 1, "done", repeat('"', 4000)).put("answer", repeat('\\', 6000)));
        MikaTaskTurn bounded = new MikaTaskTurn(MikaTaskQuery.Kind.RECENT, escaped); bounded.allow(); bounded.execute("list_mika_tasks", cursor(""), new Cancel());
        String boundedText = bounded.execute("read_mika_task", id("escaped"), new Cancel());
        check(boundedText.length() <= 15000 && json(boundedText).getBoolean("partial"), "escaped JSON is bounded and complete");
        JSONArray definitions = LocalAgentToolCatalog.mikaTasks(); check(definitions.length() == 2, "only two tools");
        for (int i = 0; i < definitions.length(); i++) {
            JSONObject function = definitions.getJSONObject(i).getJSONObject("function");
            check(MikaTaskScope.tool(function.getString("name")) && LocalAgentCheckpoint.readOnly(function.getString("name")), "read-only definition");
            check(!function.getJSONObject("parameters").getBoolean("additionalProperties"), "no extras schema");
        }
    }
    private static void latest() throws Exception {
        Source source = new Source(); source.rows.put(task("done-old", 100, "done", "irrelevant completed goal"));
        source.rows.put(task("failed-new", 300, "failed", "latest failed goal")); source.rows.put(task("running-mid", 200, "running", "irrelevant running goal"));
        MikaTaskTurn turn = new MikaTaskTurn(MikaTaskQuery.Kind.LATEST, source); turn.allow(); JSONObject list = json(turn.execute("list_mika_tasks", cursor(""), new Cancel()));
        check(list.getJSONArray("tasks").length() == 1 && list.getInt("total") == 1 && list.isNull("next_cursor"), "latest uploads only one");
        String selected = list.getJSONArray("tasks").getJSONObject(0).getString("task_id");
        check(selected.equals("failed-new") && !list.toString().contains("irrelevant"), "latest failure not replaced by old success");
        JSONObject detail = json(turn.execute("read_mika_task", id(selected), new Cancel())).getJSONObject("task");
        check(detail.getString("status").equals("failed") && detail.getString("reason").equals("actual failure") && !detail.has("answer"), "failure reason retained");
        check(json(turn.execute("read_mika_task", id("done-old"), new Cancel())).getString("code").equals("not_listed"), "latest scope excludes other tasks");
    }
    private static void scope() throws Exception {
        JSONArray history = new JSONArray().put(msg("system", "system rules")).put(msg("user", "Mika最新任务结果是什么")); int originalLength = history.length();
        history.put(new JSONObject().put("role", "assistant").put("content", "checking").put("tool_calls", new JSONArray().put(call("m1", "read_mika_task")))
                .put("_localGemini", new JSONObject().put("private", "opaque task answer")));
        history.put(msg("tool", "raw task answer").put("tool_call_id", "m1").put("_localMikaReceipt", true));
        history.put(msg("assistant", "derived task answer").put("_localResponses", new JSONObject().put("private", "native derived")));
        String original = history.toString(); check(MikaTaskScope.requestHistory(history, originalLength) == history, "active results remain available");
        history.put(msg("user", "hello next turn")); JSONArray next = MikaTaskScope.requestHistory(history, history.length());
        check(next.length() == 4 && next.getJSONObject(0) == history.getJSONObject(0), "reuse untouched rows");
        for (String secret : new String[]{"raw task answer", "derived task answer", "opaque task answer", "native derived", "private-task-id", "read_mika_task"}) check(!next.toString().contains(secret), "no forwarding " + secret);
        check(history.toString().contains(original.substring(0, original.length() - 1)), "full local history retained");
        String saved = history.toString(); LocalAgentContext.View view = new LocalAgentContext("").prepare(next, 50, true); view.messages.getJSONObject(0).put("content", "mutated view");
        check(history.toString().equals(saved), "Context does not mutate shared original");
        check(!LocalAgentHistoryRead.capture(history).available(), "history_read omits derived Mika turn");
        JSONArray resumed = new JSONArray(original).put(msg("user", "resume").put("_localHistoryContinuation", true)); int loaded = resumed.length();
        resumed.put(new JSONObject().put("role", "assistant").put("tool_calls", new JSONArray().put(call("fresh", "list_mika_tasks"))));
        resumed.put(msg("tool", "fresh consented data").put("tool_call_id", "fresh")); String text = MikaTaskScope.requestHistory(resumed, loaded).toString();
        check(!text.contains("raw task answer") && !text.contains("derived task answer") && text.contains("fresh consented data"), "resume strips old results but permits fresh consented reads");
        JSONArray normal = new JSONArray().put(msg("user", "ordinary")).put(msg("assistant", "normal")); check(MikaTaskScope.requestHistory(normal, normal.length()) == normal, "no copying ordinary chat");
    }
    static final class Source implements MikaTaskTurn.Source {
        final JSONArray rows = new JSONArray(); int lists, gets; Runnable after;
        public MikaTaskHistory.Listing list(int limit) throws Exception { lists++; if (after != null) after.run(); return MikaTaskHistory.parseList(new JSONObject().put("tasks", rows).toString(), limit); }
        public MikaTaskHistory.Task get(String id) throws Exception { gets++; for (int i = 0; i < rows.length(); i++) if (rows.getJSONObject(i).getString("task_id").equals(id)) return MikaTaskHistory.parseTask(rows.getJSONObject(i).toString(), id); throw new IOException("missing"); }
    }
    static JSONObject task(String id, long time, String status, String goal) throws Exception {
        JSONObject value = new JSONObject().put("task_id", id).put("status", status).put("goal", goal).put("started_at_ms", time);
        if (status.equals("done")) value.put("answer", "private answer " + id).put("verified", false).put("verification_note", "not verified").put("unconfirmed", new JSONArray().put("uncertain"));
        if (status.equals("failed")) value.put("reason", "actual failure").put("failure_kind", "model"); if (status.equals("running")) value.put("step", 2).put("progress", "actual progress"); return value;
    }
    static JSONObject call(String id, String name) throws Exception { return new JSONObject().put("id", id).put("type", "function").put("function", new JSONObject().put("name", name).put("arguments", "{\"task_id\":\"private-task-id\"}")); }
    static JSONObject msg(String role, String text) throws Exception { return new JSONObject().put("role", role).put("content", text); }
    static JSONObject json(String text) throws Exception { return new JSONObject(text); }
    static JSONObject cursor(String value) throws Exception { return new JSONObject().put("cursor", value); }
    static JSONObject id(String value) throws Exception { return new JSONObject().put("task_id", value); }
    static LocalAgentRunner.Config config(String id, String endpoint, String model) { return new LocalAgentRunner.Config(endpoint, model, "not-a-real-key").withProfile(id); }
    static String repeat(char c, int size) { char[] chars = new char[size]; java.util.Arrays.fill(chars, c); return new String(chars); }
    static final class Memory implements MikaTaskConsent.Store { String value = "[]"; boolean fail; public String read() { return value; } public boolean write(String json) { if (fail) return false; value = json; return true; } }
    static final class Cancel implements LocalAgentRunner.Cancellation { boolean cancelled; public boolean isCancelled() { return cancelled; } public void throwIfCancelled() throws InterruptedIOException { if (cancelled) throw new InterruptedIOException("cancelled"); } public void onCancel(Runnable action) { } }
    static void expect(Class<? extends Throwable> type, Checked action) throws Exception { try { action.run(); } catch (Throwable error) { check(type.isInstance(error), "expected " + type.getSimpleName() + ", got " + error); return; } throw new AssertionError("expected " + type.getSimpleName()); }
    static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
}
