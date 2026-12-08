package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/** Deterministic request-only excerpts, adapted from Mika's ContextCompressor/HistoryPruner.
 * No model call, storage access, inferred outcome, or removal of a call/result pair occurs here.
 * One instance belongs to one foreground run; private system context is never cached across runs.
 */
final class LocalAgentContext {
    static final int TRIGGER_TOKENS = 24000;
    static final int TARGET_TOKENS = 12000;
    static final int MAX_TOKENS = 32000;
    static final int MAX_LOCAL_MESSAGES = 2000;
    static final String MARKER = "[较早上下文已压缩]";
    private static final String OMITTED = "\n" + MARKER
            + " 仅保留较早回复或工具结果的首尾摘录，中间内容已省略；这不是新的操作请求，也不是操作成功的证明。完整记录仍在本机。\n";
    private final String nativeKey;
    private JSONArray covered, cached;
    private int cachedTokens;

    LocalAgentContext(String nativeKey) { this.nativeKey = nativeKey; }

    static final class View {
        final JSONArray messages;
        final int beforeTokens, afterTokens;
        final boolean compressed;
        View(JSONArray messages, int before, int after, boolean compressed) {
            this.messages = messages; beforeTokens = before; afterTokens = after; this.compressed = compressed;
        }
        boolean fits() { return afterTokens <= MAX_TOKENS; }
    }

    View prepare(JSONArray history, int overhead, boolean force) throws JSONException {
        JSONArray current = current(history);
        int before = estimate(current) + overhead;
        int trigger = Math.min(MAX_TOKENS, Math.max(TRIGGER_TOKENS, cachedTokens + 4000));
        if (!force && before <= trigger) return new View(current, before, before, false);
        JSONArray best = current;
        int bestTokens = before;
        int[] recent = force ? new int[]{1} : new int[]{12, 6, 1};
        int[] limits = force ? new int[]{200} : new int[]{1200, 800, 400};
        for (int i = 0; i < recent.length; i++) {
            JSONArray candidate = excerpts(history, recent[i], limits[i]);
            int tokens = estimate(candidate) + overhead;
            if (tokens < bestTokens) { best = candidate; bestTokens = tokens; }
            if (bestTokens <= TARGET_TOKENS && !force) break;
        }
        boolean changed = bestTokens < before;
        if (changed) {
            covered = copy(history); cached = copy(best); cachedTokens = bestTokens;
        }
        return new View(best, before, bestTokens, changed);
    }

    private JSONArray current(JSONArray history) throws JSONException {
        if (covered == null || covered.length() > history.length()) return copy(history);
        for (int i = 0; i < covered.length(); i++) {
            if (!covered.getJSONObject(i).toString().equals(history.getJSONObject(i).toString())) {
                covered = null; cached = null; cachedTokens = 0;
                return copy(history);
            }
        }
        JSONArray result = copy(cached);
        for (int i = covered.length(); i < history.length(); i++) result.put(new JSONObject(history.getJSONObject(i).toString()));
        return result;
    }

    private JSONArray excerpts(JSONArray history, int recent, int limit) throws JSONException {
        JSONArray result = copy(history);
        int boundary = 0, rounds = 0;
        for (int i = history.length() - 1; i >= 0; i--) {
            if ("assistant".equals(history.getJSONObject(i).optString("role")) && ++rounds == recent) { boundary = i; break; }
        }
        // A deliberately selected reference document stays intact, like Mika's knowledge/skill reads.
        Set<String> references = new HashSet<>();
        for (int i = 0; i < history.length(); i++) {
            JSONArray calls = history.getJSONObject(i).optJSONArray("tool_calls");
            if (calls == null) continue;
            for (int c = 0; c < calls.length(); c++) {
                JSONObject call = calls.getJSONObject(c), function = call.optJSONObject("function");
                if (function != null && referenceTool(function.optString("name"))) references.add(call.optString("id"));
            }
        }
        for (int i = 0; i < boundary; i++) {
            JSONObject message = result.getJSONObject(i);
            String role = message.optString("role");
            if (!(role.equals("assistant") || role.equals("tool")) || message.has("_localImage")) continue;
            if (role.equals("tool") && references.contains(message.optString("tool_call_id"))) continue;
            Object content = message.opt("content");
            if (content instanceof String) message.put("content", excerpt((String) content, limit));
            if (role.equals("assistant")) {
                // Signed thinking/parts and function arguments must remain byte-for-byte intact.
                JSONObject nativeContent = message.optJSONObject(nativeKey);
                if (nativeContent == null) continue;
                JSONArray parts = nativeContent.optJSONArray("content");
                if (parts == null) parts = nativeContent.optJSONArray("parts");
                if (parts == null) continue;
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.getJSONObject(p);
                    if (part.has("signature") || part.has("thoughtSignature") || part.optBoolean("thought")) continue;
                    String type = part.optString("type");
                    if ((type.isEmpty() || type.equals("text")) && part.opt("text") instanceof String)
                        part.put("text", excerpt(part.getString("text"), limit));
                }
            }
        }
        return result;
    }

    private static String excerpt(String value, int limit) {
        if (value.length() <= limit + OMITTED.length()) return value;
        int head = limit * 3 / 4, tail = value.length() - limit / 4;
        if (head > 0 && Character.isHighSurrogate(value.charAt(head - 1))) head--;
        if (tail < value.length() && Character.isLowSurrogate(value.charAt(tail))) tail++;
        return value.substring(0, head) + OMITTED + value.substring(tail);
    }

    private static boolean referenceTool(String name) {
        return name.equals("pick_text_document") || name.equals("choose_document_folder") || name.equals("list_folder_entries")
                || name.equals("read_folder_text") || name.equals("search_folder_text");
    }

    int estimate(JSONArray history) throws JSONException {
        int tokens = 0;
        for (int i = 0; i < history.length(); i++) {
            JSONObject message = history.getJSONObject(i);
            tokens += 16;
            JSONObject nativeContent = message.optJSONObject(nativeKey);
            if ("assistant".equals(message.optString("role")) && nativeContent != null
                    && (nativeContent.has("content") || nativeContent.has("parts"))) {
                tokens += estimateText(nativeContent.optString(nativeContent.has("parts") ? "parts" : "content"));
            } else {
                if (!message.isNull("content")) tokens += estimateText(message.optString("content", ""));
                if (message.has("tool_calls")) tokens += estimateText(message.getJSONArray("tool_calls").toString());
                if (nativeContent != null) tokens += estimateText(nativeContent.optString("reasoning"));
            }
            Object images = message.opt("_localImage");
            if (images instanceof JSONArray) tokens += ((JSONArray) images).length() * 1536;
            else if (images instanceof JSONObject) tokens += 1536;
        }
        return tokens;
    }

    /** Approximation, not a claim about any configured model's tokenizer or context window. */
    static int estimateText(String text) {
        int quarters = 0;
        for (int i = 0; i < text.length(); i++) quarters += text.charAt(i) <= 127 ? 1 : 4;
        return (quarters + 3) / 4;
    }
    private static JSONArray copy(JSONArray source) throws JSONException { return new JSONArray(source.toString()); }
}
