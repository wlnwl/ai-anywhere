package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Request-only projection. Full local chat and encrypted checkpoints stay intact. */
final class MikaTaskScope {
    static boolean tool(String name) { return "list_mika_tasks".equals(name) || "read_mika_task".equals(name); }
    static boolean hasCall(JSONObject row) {
        JSONArray calls = row == null ? null : row.optJSONArray("tool_calls");
        if (calls != null) for (int i = 0; i < calls.length(); i++) {
            JSONObject call = calls.optJSONObject(i), function = call == null ? null : call.optJSONObject("function");
            if (function != null && tool(function.optString("name"))) return true;
        }
        return row != null && Boolean.TRUE.equals(row.opt("_localMikaReceipt"));
    }
    static JSONArray requestHistory(JSONArray history, int originalLength) throws JSONException {
        JSONArray result = null;
        for (int start = 0; start < history.length();) {
            JSONObject first = history.getJSONObject(start);
            if (!"user".equals(first.optString("role"))) { if (result != null) result.put(first); start++; continue; }
            int end = start + 1;
            while (end < history.length()) {
                JSONObject next = history.getJSONObject(end);
                if ("user".equals(next.optString("role")) && !Boolean.TRUE.equals(next.opt("_localHistoryContinuation"))) break;
                end++;
            }
            boolean priorMika = false;
            for (int i = start; i < Math.min(end, originalLength); i++) priorMika |= hasCall(history.getJSONObject(i));
            if (!priorMika) {
                if (result != null) for (int i = start; i < end; i++) result.put(history.getJSONObject(i));
            }
            else {
                if (result == null) {
                    result = new JSONArray();
                    for (int i = 0; i < start; i++) result.put(history.getJSONObject(i));
                }
                result.put(first);
                result.put(new JSONObject().put("role", "assistant").put("content", "此前 Mika 任务资料及据此生成的回答仅用于原轮次，现已省略。若当前仍需查询，请重新使用本轮工具取得授权和即时结果；不得重放旧操作。"));
                // A manually resumed turn may obtain fresh consent/results after its loaded prefix.
                for (int i = Math.max(start + 1, originalLength); i < end; i++) result.put(history.getJSONObject(i));
            }
            start = end;
        }
        return result == null ? history : result;
    }
}
