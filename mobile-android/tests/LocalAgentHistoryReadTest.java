package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

/** Pure Java protocol checks; no Android context, account, filesystem, or model requests. */
public final class LocalAgentHistoryReadTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        completedOnly();
        safeProjection();
        immutableSnapshot();
        recoveredTurn();
        listPages();
        textPages();
        malformedChains();
        strictArguments();
        System.out.println("LocalAgentHistoryReadTest: " + assertions + " assertions passed");
    }

    private static void completedOnly() throws Exception {
        check(!LocalAgentHistoryRead.capture(new JSONArray()).available(), "empty history not offered");
        JSONArray history = new JSONArray().put(message("assistant", "orphan final"))
                .put(message("system", "SYSTEM_SECRET"));
        addRound(history, "first question", "first answer");
        history.put(message("user", "stopped question")).put(assistant("read_device_status", "stopped"))
                .put(result("stopped", "already read but not finished"));
        addRound(history, "third question", "third answer");
        history.put(message("user", "current unfinished question"));
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(history);
        check(snapshot.available(), "completed prior rounds available");
        JSONObject list = json(snapshot.read("", "0"));
        check(list.getInt("total_turns") == 2, "only completed rounds counted");
        check(list.getJSONArray("turns").getJSONObject(0).getString("question").equals("third question"), "newest round first");
        check(list.getJSONArray("turns").getJSONObject(1).getString("outcome").equals("first answer"), "older outcome retained");
        check(!snapshot.read("1", "0").contains("stopped"), "stopped tool result not readable");
        check(!snapshot.read("2", "0").contains("orphan"), "orphan assistant not a turn");
        check(list.getString("source").equals("current_conversation_history") && list.getBoolean("historical"), "explicit historical provenance");
        check(list.getString("notice").contains("不是当前设备状态") && list.getString("notice").contains("不表示重新执行"), "old observations do not claim fresh action");
        check(list.isNull("next_offset"), "short list has no next page");
    }

    private static void safeProjection() throws Exception {
        JSONObject calls = assistant("read_device_status", "read1");
        calls.put("content", "I will read a public status");
        calls.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function")
                .put("arguments", "{\"secret\":\"ARG_SECRET\"}");
        for (String key : new String[]{"_localAnthropic", "_localGemini", "_localResponses", "_nativeContent", "reasoning", "thinking"})
            calls.put(key, new JSONObject().put("signature", "NATIVE_SECRET").put("content", "HIDDEN_SECRET"));
        calls.put("ignored_opaque", new Object() { public String toString() { throw new AssertionError("opaque metadata serialized"); } });
        JSONArray input = new JSONArray().put(message("system", "MEMORY_SKILL_SECRET"))
                .put(message("developer", "DEVELOPER_SECRET"))
                .put(message("user", "normal user question").put("_localImage", new JSONObject().put("data", "IMAGE_SECRET")))
                .put(message("event", "DISPLAY_ONLY_SECRET"))
                .put(calls).put(result("read1", "old battery 42%"))
                .put(assistant("history_read", "self")).put(result("self", "SELF_RESULT_SECRET"))
                .put(message("assistant", "final normal answer"));
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(input);
        String output = snapshot.read("", "0") + snapshot.read("1", "0");
        for (String secret : new String[]{"ARG_SECRET", "NATIVE_SECRET", "HIDDEN_SECRET", "MEMORY_SKILL_SECRET", "DEVELOPER_SECRET", "IMAGE_SECRET", "DISPLAY_ONLY_SECRET", "SELF_RESULT_SECRET"})
            check(!output.contains(secret), "excluded projection: " + secret);
        check(output.contains("old battery 42%") && output.contains("final normal answer"), "ordinary result and final text available");
        check(output.contains("工具结果：read_device_status"), "tool name is visible provenance");
        check(!output.contains("read1") && !output.contains("tool_calls"), "no raw tool dispatch envelope or IDs");

        JSONArray multi = new JSONArray().put(message("user", "parallel results"));
        JSONObject batch = assistant("read_clock", "a");
        batch.getJSONArray("tool_calls").put(assistant("history_read", "b").getJSONArray("tool_calls").getJSONObject(0));
        multi.put(batch).put(result("b", "SELF_PARALLEL_SECRET")).put(result("a", "old clock value"))
                .put(message("assistant", "done"));
        String parallel = LocalAgentHistoryRead.capture(multi).read("1", "0");
        check(parallel.contains("old clock value") && !parallel.contains("SELF_PARALLEL_SECRET"), "out-of-order paired replies remain safe");
        check(!LocalAgentHistoryRead.capture(new JSONArray().put(message("user", "q"))
                .put(assistant("history_read", "missing")).put(message("assistant", "done"))).available(), "hidden history reply still requires a complete pair");
    }

    private static void immutableSnapshot() throws Exception {
        JSONArray input = new JSONArray(); addRound(input, "question A", "answer A");
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(input);
        String before = snapshot.read("1", "0");
        input.getJSONObject(0).put("content", "OTHER_CHAT_SECRET");
        input.getJSONObject(1).put("content", "OTHER_PROFILE_SECRET");
        addRound(input, "new later user", "new later reply");
        JSONObject returned = json(before); returned.put("text", "caller mutation");
        check(snapshot.read("1", "0").equals(before), "caller source and output mutation cannot alter snapshot");
        check(json(snapshot.read("", "0")).getInt("total_turns") == 1, "later turns cannot enter the live snapshot");
        LocalAgentHistoryRead separate = LocalAgentHistoryRead.capture(new JSONArray());
        check(!separate.available() && !separate.read("", "0").contains("answer A"), "no static or cross-instance history source");
    }

    private static void listPages() throws Exception {
        JSONArray input = new JSONArray();
        for (int i = 1; i <= 45; i++) addRound(input, "q" + i, "a" + i);
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(input);
        int offset = 0, seen = 0, pages = 0;
        do {
            JSONObject page = json(snapshot.read("", Integer.toString(offset)));
            JSONArray turns = page.getJSONArray("turns");
            check(turns.length() == Math.min(20, 45 - seen), "up to 20 turn rows per page");
            for (int i = 0; i < turns.length(); i++) {
                JSONObject row = turns.getJSONObject(i);
                check(row.getInt("turn") == seen + 1, "stable newest-first turn number");
                check(row.getString("question").equals("q" + (45 - seen)), "all listed questions preserved in order");
                seen++;
            }
            pages++;
            if (page.isNull("next_offset")) break;
            offset = page.getInt("next_offset");
        } while (pages < 5);
        check(seen == 45 && pages == 3, "all rounds accessible over three list pages");
        check(json(snapshot.read("45", "0")).getString("text").contains("q1"), "oldest listed round readable");
        check(json(snapshot.read("", "45")).getJSONArray("turns").length() == 0, "exact list end returns empty terminal page");

        JSONArray escaped = new JSONArray();
        for (int i = 0; i < 45; i++) addRound(escaped, repeat("\u0001", 250) + i, repeat("\u0002", 250) + i);
        LocalAgentHistoryRead bounded = LocalAgentHistoryRead.capture(escaped);
        offset = 0; seen = 0;
        do {
            String raw = bounded.read("", Integer.toString(offset));
            check(raw.length() <= LocalAgentHistoryRead.MAX_JSON_CHARS, "escaped list stays valid and bounded");
            JSONObject page = json(raw); int count = page.getJSONArray("turns").length();
            check(count > 0 && count <= 20, "escaping reduces page size with forward progress");
            seen += count;
            if (page.isNull("next_offset")) break;
            check(page.getInt("next_offset") > offset, "list continuation advances");
            offset = page.getInt("next_offset");
        } while (seen < 100);
        check(seen == 45, "escaped summaries never drop a turn");
    }

    private static void recoveredTurn() throws Exception {
        String synthetic = "[用户手动继续本机任务] SYNTHETIC_CONTINUATION_SECRET";
        JSONArray history = new JSONArray().put(message("user", "original request"))
                .put(assistant("read_clock", "actual")).put(result("actual", "ACTUAL_CLOCK_RESULT"));
        for (String state : new String[]{"unknown", "unstarted", "duplicate"}) {
            history.put(assistant("read_device_status", "call_" + state))
                    .put(result("call_" + state, "PLACEHOLDER_" + state).put("_localCheckpointState", state));
        }
        history.put(message("user", synthetic).put("_localHistoryContinuation", true))
                .put(assistant("read_clock", "after_resume")).put(result("after_resume", "SECOND_ACTUAL_RESULT"))
                .put(message("user", synthetic).put("_localHistoryContinuation", true))
                .put(message("assistant", "eventual final answer"));
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(history);
        JSONObject list = json(snapshot.read("", "0"));
        check(list.getInt("total_turns") == 1, "resumed operations remain one completed original turn");
        check(list.getJSONArray("turns").getJSONObject(0).getString("question").equals("original request"), "original user question retained across resume");
        String text = snapshot.read("1", "0");
        check(text.contains("ACTUAL_CLOCK_RESULT") && text.contains("SECOND_ACTUAL_RESULT"), "both pre-resume and post-resume actual tool receipts retained");
        check(text.contains("eventual final answer"), "resumed final answer retained");
        check(!text.contains("SYNTHETIC_CONTINUATION_SECRET"), "synthetic resume instructions not exposed");
        for (String state : new String[]{"unknown", "unstarted", "duplicate"})
            check(!text.contains("PLACEHOLDER_" + state), "placeholder not represented as actual tool result: " + state);

        JSONArray orphan = new JSONArray().put(message("user", synthetic).put("_localHistoryContinuation", true))
                .put(assistant("read_clock", "orphan")).put(result("orphan", "OTHER_SCOPE_SECRET"))
                .put(message("assistant", "orphan final"));
        check(!LocalAgentHistoryRead.capture(orphan).available(), "isolated continuation cannot create a round after scope filtering");
        addRound(orphan, "allowed later question", "allowed answer");
        LocalAgentHistoryRead allowed = LocalAgentHistoryRead.capture(orphan);
        check(json(allowed.read("", "0")).getInt("total_turns") == 1 && !allowed.read("1", "0").contains("OTHER_SCOPE_SECRET"), "orphan data does not leak into later allowed round");

        for (Object marker : new Object[]{null, false, "true", 1}) {
            JSONArray normal = new JSONArray().put(message("user", "unfinished earlier question"))
                    .put(assistant("read_clock", "earlier")).put(result("earlier", "EARLIER_RESULT"));
            JSONObject actualUser = message("user", synthetic);
            if (marker != null) actualUser.put("_localHistoryContinuation", marker);
            normal.put(actualUser).put(message("assistant", "ordinary user answer"));
            LocalAgentHistoryRead ordinary = LocalAgentHistoryRead.capture(normal);
            check(json(ordinary.read("", "0")).getJSONArray("turns").getJSONObject(0).getString("question").equals(synthetic), "only literal boolean true marks a continuation");
            check(!ordinary.read("1", "0").contains("EARLIER_RESULT"), "unmarked same text remains a real new question");
        }
        JSONArray incomplete = new JSONArray().put(message("user", "q"))
                .put(assistant("read_clock", "missing"))
                .put(message("user", synthetic).put("_localHistoryContinuation", true))
                .put(message("assistant", "unsupported final"));
        check(!LocalAgentHistoryRead.capture(incomplete).available(), "continuation cannot excuse a missing tool receipt");
    }

    private static void textPages() throws Exception {
        for (String payload : new String[]{repeat("x", 26000), repeat("\"\\\n\u0001", 7000), repeat("中文😀", 7000)}) {
            JSONArray input = new JSONArray().put(message("user", "question"))
                    .put(assistant("read_device_status", "status")).put(result("status", payload))
                    .put(message("assistant", "answer"));
            LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(input);
            String expected = "[用户问题]\nquestion\n\n[工具结果：read_device_status]\n" + payload + "\n\n[助手最终答复]\nanswer";
            StringBuilder collected = new StringBuilder(); int offset = 0, pages = 0;
            while (pages++ < 50) {
                String raw = snapshot.read("1", Integer.toString(offset));
                check(raw.length() <= 15000, "complete escaped detail JSON is bounded");
                JSONObject page = json(raw); String text = page.getString("text");
                check(text.length() <= 8000 && !text.isEmpty(), "body page has bounded nonempty text");
                check(page.getInt("offset") == offset && page.getInt("total_chars") == expected.length(), "stable character offsets and length");
                check(!Character.isLowSurrogate(text.charAt(0)) && !Character.isHighSurrogate(text.charAt(text.length() - 1)), "pages do not split a surrogate pair");
                collected.append(text);
                if (page.isNull("next_offset")) break;
                check(page.getInt("next_offset") == offset + text.length(), "follow returned exact character cursor");
                offset = page.getInt("next_offset");
            }
            check(collected.toString().equals(expected), "pagination recovers every original text character without gaps or duplicates");
            JSONObject end = json(snapshot.read("1", Integer.toString(expected.length())));
            check(end.getString("text").isEmpty() && end.isNull("next_offset"), "exact text end is terminal");
            int emoji = expected.indexOf("😀");
            if (emoji >= 0) rejects(() -> snapshot.read("1", Integer.toString(emoji + 1)), "split surrogate cursor rejected");
        }
    }

    private static void malformedChains() throws Exception {
        JSONArray[] invalid = {
                new JSONArray().put(assistant("read_clock", "a")),
                new JSONArray().put(assistant("read_clock", "a")).put(message("assistant", "premature final")),
                new JSONArray().put(result("orphan", "hidden")),
                new JSONArray().put(assistant("read_clock", "a")).put(result("wrong", "hidden")),
                new JSONArray().put(assistant("read_clock", "a")).put(result("a", "ok")).put(result("a", "duplicate")),
                new JSONArray().put(assistant("read_clock", "a")).put(result("a", "ok")).put(assistant("read_clock", "a")).put(result("a", "reused")),
                new JSONArray().put(message("assistant", "first final")).put(message("assistant", "extra final")),
                new JSONArray().put(message("assistant", "").put("content", new JSONArray().put("hidden parts"))),
                new JSONArray().put(message("assistant", "").put("tool_calls", "invalid")),
                new JSONArray().put(assistant("read_clock", "a")).put(result("a", "").put("content", new JSONObject().put("hidden", "object"))),
                new JSONArray().put("bad wire entry"),
                new JSONArray().put(assistant("read_clock", "a").put("tool_calls", new JSONArray().put(new JSONObject().put("id", "a").put("type", "function").put("function", new JSONObject().put("name", "bad\nname")))))
        };
        for (JSONArray middle : invalid) {
            JSONArray input = new JSONArray().put(message("user", "unavailable"));
            for (int i = 0; i < middle.length(); i++) input.put(middle.get(i));
            input.put(message("assistant", "final"));
            check(!LocalAgentHistoryRead.capture(input).available(), "malformed or unfinished tool turn excluded");
            addRound(input, "valid later", "valid result");
            check(json(LocalAgentHistoryRead.capture(input).read("", "0")).getInt("total_turns") == 1, "invalid turn does not hide later valid round");
        }
        check(!LocalAgentHistoryRead.capture(new JSONArray().put(message("user", "").put("content", new JSONArray()))
                .put(message("assistant", "answer"))).available(), "structured user parts never serialized as text");
    }

    private static void strictArguments() throws Exception {
        JSONArray input = new JSONArray(); addRound(input, "q", "a");
        LocalAgentHistoryRead snapshot = LocalAgentHistoryRead.capture(input);
        for (String value : new String[]{null, "", "-1", "+1", "01", "1.0", " 1", "١", "2147483648", "99999999999", "other-chat"}) {
            rejects(() -> snapshot.read("1", value), "invalid offset rejected");
            if (value == null || !value.isEmpty()) rejects(() -> snapshot.read(value, "0"), "invalid turn rejected");
        }
        rejects(() -> snapshot.read("0", "0"), "zero is not a turn");
        rejects(() -> snapshot.read("2", "0"), "other turn inaccessible");
        rejects(() -> snapshot.read("", "2"), "out-of-range list offset rejected");
        rejects(() -> snapshot.read("1", "9999"), "out-of-range body offset rejected");
    }

    private static JSONObject assistant(String name, String id) throws Exception {
        return message("assistant", "").put("tool_calls", new JSONArray().put(new JSONObject()
                .put("type", "function").put("id", id).put("function", new JSONObject().put("name", name).put("arguments", "{}"))));
    }
    private static JSONObject result(String id, String content) throws Exception { return message("tool", content).put("tool_call_id", id); }
    private static JSONObject message(String role, String content) throws Exception { return new JSONObject().put("role", role).put("content", content); }
    private static void addRound(JSONArray target, String question, String answer) throws Exception { target.put(message("user", question)).put(message("assistant", answer)); }
    private static JSONObject json(String text) throws Exception { return new JSONObject(text); }
    private static String repeat(String value, int count) { StringBuilder result = new StringBuilder(); for (int i = 0; i < count; i++) result.append(value); return result.toString(); }
    private interface Attempt { void run(); }
    private static void rejects(Attempt action, String label) {
        try { action.run(); throw new AssertionError(label); }
        catch (IllegalArgumentException expected) { assertions++; }
    }
    private static void check(boolean condition, String label) { if (!condition) throw new AssertionError(label); assertions++; }
}
