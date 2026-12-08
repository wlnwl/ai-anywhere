package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;

/** Pure calculations: no model, Android device, filesystem, or credentials. */
public final class LocalAgentContextTest {
    private static int assertions;
    public static void main(String[] args) throws Exception {
        JSONArray small = new JSONArray().put(message("system", "selected private context"))
                .put(message("user", "当前问题")), original = new JSONArray(small.toString());
        LocalAgentContext context = new LocalAgentContext("");
        LocalAgentContext.View same = context.prepare(small, 100, false);
        check(!same.compressed && same.messages.toString().equals(small.toString()), "small history unchanged");
        same.messages.getJSONObject(0).put("content", "modified copy");
        check(small.toString().equals(original.toString()), "views do not share mutable caller messages");

        JSONArray longHistory = history(100, 5000);
        longHistory.put(message("user", "当前问题，不要重复以前的操作").put("_localImage", new JSONObject().put("data", "IMAGE_BYTES").put("mimeType", "image/jpeg")));
        String before = longHistory.toString();
        LocalAgentContext.View compact = context.prepare(longHistory, 100, false);
        check(compact.compressed && compact.fits() && compact.afterTokens < compact.beforeTokens / 2, "long history shrinks substantially while preserving every user message and pair");
        check(compact.messages.length() == longHistory.length(), "no message removed");
        check(longHistory.toString().equals(before), "complete local history never mutated");
        check(compact.messages.getJSONObject(0).toString().equals(longHistory.getJSONObject(0).toString()), "system context exact");
        for (int i = 1; i < longHistory.length(); i++) {
            JSONObject item = longHistory.getJSONObject(i);
            if (item.optString("role").equals("user")) check(item.toString().equals(compact.messages.getJSONObject(i).toString()), "all user instructions and image bytes exact");
        }
        check(compact.messages.getJSONObject(longHistory.length() - 2).toString().equals(longHistory.getJSONObject(longHistory.length() - 2).toString()), "latest complete reply exact");
        check(compact.messages.getJSONObject(2).getString("content").contains(LocalAgentContext.MARKER), "excerpt visibly labeled");
        JSONArray appended = new JSONArray(before).put(message("assistant", "new result"));
        LocalAgentContext.View cached = context.prepare(appended, 100, false);
        check(!cached.compressed && cached.messages.getJSONObject(2).toString().equals(compact.messages.getJSONObject(2).toString()), "same compact prefix reused before next threshold");
        check(cached.messages.getJSONObject(cached.messages.length() - 1).getString("content").equals("new result"), "new suffix exact");
        JSONArray replaced = new JSONArray(before); replaced.getJSONObject(0).put("content", "context removed");
        check(!context.prepare(replaced, 100, false).messages.toString().contains("PRIVATE_SYSTEM"), "changed source invalidates cached private context");
        JSONArray different = new JSONArray().put(message("user", "new conversation"));
        check(!context.prepare(different, 100, false).messages.toString().contains("PRIVATE_SYSTEM"), "short different history never imports old context");

        for (String key : new String[]{"_localAnthropic", "_localGemini", "_localResponses"}) {
            JSONArray chain = history(30, 5000);
            JSONObject call = new JSONObject().put("id", "prior_call").put("type", "function")
                    .put("function", new JSONObject().put("name", "open_phone_screen").put("arguments", "{\"screen\":\"battery\"}"));
            JSONObject assistant = message("assistant", repeat('a', 5000)).put("tool_calls", new JSONArray().put(call));
            JSONArray parts = new JSONArray().put(new JSONObject().put("type", "text").put("text", repeat('a', 5000)))
                    .put(new JSONObject().put("type", "thinking").put("thinking", "opaque").put("signature", "SIG"))
                    .put(new JSONObject().put("text", repeat('s', 5000)).put("thoughtSignature", "SIGNED_TEXT"))
                    .put(new JSONObject().put("functionCall", new JSONObject().put("name", "open_phone_screen").put("args", new JSONObject()).put("id", "prior_call")).put("thoughtSignature", "TOOL_SIG"));
            assistant.put(key, new JSONObject().put(key.equals("_localAnthropic") ? "content" : key.equals("_localGemini") ? "parts" : "reasoning", parts));
            JSONArray complete = new JSONArray().put(message("user", "earlier request")).put(assistant)
                    .put(message("tool", "DENIED " + repeat('x', 6000) + " exitCode=1").put("tool_call_id", "prior_call"));
            JSONObject document = new JSONObject(call.toString()); document.put("id", "document").getJSONObject("function").put("name", "pick_text_document");
            complete.put(message("assistant", "selected reference").put("tool_calls", new JSONArray().put(document)));
            complete.put(message("tool", repeat('r', 10000)).put("tool_call_id", "document"));
            for (int i = 0; i < chain.length(); i++) complete.put(chain.get(i));
            String full = complete.toString();
            LocalAgentContext.View result = new LocalAgentContext(key).prepare(complete, 100, false);
            check(result.compressed && result.messages.length() == complete.length(), key + " chain retained");
            check(result.messages.getJSONObject(1).getJSONArray("tool_calls").toString().equals(assistant.getJSONArray("tool_calls").toString()), "tool args and ids intact");
            check(result.messages.getJSONObject(2).getString("tool_call_id").equals("prior_call"), "result still tied to original call");
            check(result.messages.getJSONObject(2).getString("content").contains("DENIED") && result.messages.getJSONObject(2).getString("content").endsWith("exitCode=1"), "result excerpts retain actual head and tail, no fabricated success");
            check(result.messages.getJSONObject(4).toString().equals(complete.getJSONObject(4).toString()), "user selected document remains full");
            JSONArray reduced = result.messages.getJSONObject(1).getJSONObject(key).getJSONArray(key.equals("_localAnthropic") ? "content" : key.equals("_localGemini") ? "parts" : "reasoning");
            for (int i = 1; i < parts.length(); i++) check(parts.getJSONObject(i).toString().equals(reduced.getJSONObject(i).toString()), "signed/opaque/native function data intact");
            check(complete.toString().equals(full), "native local source unmodified");
        }

        JSONArray pinned = new JSONArray().put(message("system", repeat('系', 16000))).put(message("user", repeat('问', 18000)));
        LocalAgentContext.View capacity = new LocalAgentContext("").prepare(pinned, 100, false);
        check(!capacity.fits() && capacity.messages.toString().equals(pinned.toString()), "pinned capacity fails without silent truncation");
        check(LocalAgentContext.estimateText("abcd中文") == 3, "language aware deterministic estimate");
        JSONArray retryHistory = history(4, 8000);
        LocalAgentContext retryContext = new LocalAgentContext("");
        check(!retryContext.prepare(retryHistory, 100, false).compressed, "small model may overflow below local trigger");
        check(retryContext.prepare(retryHistory, 100, true).compressed, "explicit overflow can request tighter historical excerpts");
        check(!retryContext.prepare(retryHistory, 100, true).compressed, "identical second forced view not claimed smaller");
        for (String name : new String[]{"choose_document_folder", "list_folder_entries", "read_folder_text", "search_folder_text"}) {
            String reference = "{\"partial\":true,\"data\":\"" + repeat('d', 9000) + "\",\"next_cursor\":\"8\"}";
            JSONArray doc = new JSONArray().put(message("user", "用户选择的资料"))
                    .put(message("assistant", "读取资料").put("tool_calls", new JSONArray().put(new JSONObject().put("id", "ref").put("function", new JSONObject().put("name", name)))))
                    .put(message("tool", reference).put("tool_call_id", "ref"));
            JSONArray tail = history(30, 5000); for (int i = 0; i < tail.length(); i++) doc.put(tail.get(i));
            LocalAgentContext.View selected = new LocalAgentContext("").prepare(doc, 100, false);
            check(selected.compressed && selected.messages.getJSONObject(2).getString("content").equals(reference), name + " preserves selected text, partial coverage and cursor exactly");
        }
        System.out.println("LocalAgentContextTest: " + assertions + " assertions passed");
    }
    static JSONArray history(int pairs, int size) throws Exception {
        JSONArray history = new JSONArray().put(message("system", "PRIVATE_SYSTEM chosen context"));
        for (int i = 0; i < pairs; i++) history.put(message("user", "question " + i)).put(message("assistant", "answer " + i + " " + repeat('a', size)));
        return history;
    }
    static JSONObject message(String role, String content) throws Exception { return new JSONObject().put("role", role).put("content", content); }
    static String repeat(char ch, int count) { char[] chars = new char[count]; java.util.Arrays.fill(chars, ch); return new String(chars); }
    private static void check(boolean okay, String message) { if (!okay) throw new AssertionError(message); assertions++; }
}
