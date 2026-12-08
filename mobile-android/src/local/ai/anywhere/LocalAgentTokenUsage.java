package local.ai.anywhere;

import org.json.JSONObject;

/** Provider-reported counters only. Null is unknown, never an estimated or assumed zero.
 * Input includes cache reads/writes; output includes reasoning. Detail counters are subsets,
 * not extra tokens. reportedTotalTokens is the provider's independent total, never added again.
 * Contains no configuration, URL, key, request/response id, prompt, or response text.
 */
final class LocalAgentTokenUsage {
    enum Status { REPORTED, PARTIAL, MISSING, INVALID }
    final Long inputTokens, outputTokens, cachedInputTokens, cacheWriteInputTokens, reasoningTokens, reportedTotalTokens;
    final Status status;

    private LocalAgentTokenUsage(Long input, Long output, Long cached, Long written, Long reasoning, Long total, Status status) {
        inputTokens = input; outputTokens = output; cachedInputTokens = cached;
        cacheWriteInputTokens = written; reasoningTokens = reasoning; reportedTotalTokens = total;
        this.status = status;
    }

    static LocalAgentTokenUsage missing() { return new LocalAgentTokenUsage(null, null, null, null, null, null, Status.MISSING); }

    static LocalAgentTokenUsage parse(LocalAgentRunner.Provider provider, JSONObject response) {
        if (response == null || provider == null) return missing();
        Object raw = response.opt(provider == LocalAgentRunner.Provider.GEMINI ? "usageMetadata" : "usage");
        if (raw == null || raw == JSONObject.NULL) return missing();
        if (!(raw instanceof JSONObject)) return new LocalAgentTokenUsage(null, null, null, null, null, null, Status.INVALID);
        JSONObject usage = (JSONObject) raw;
        Counter reader = new Counter();
        Long input, output, cached, written = null, reasoning = null, total;
        switch (provider) {
            case OPENAI_COMPATIBLE: {
                Long hit = reader.read(usage, "prompt_cache_hit_tokens"), miss = reader.read(usage, "prompt_cache_miss_tokens");
                input = reader.read(usage, "prompt_tokens");
                if (input == null && hit != null && miss != null) input = reader.sum(hit, miss);
                output = reader.read(usage, "completion_tokens");
                // The standard field has priority over a compatible provider's alias; never sum both.
                cached = reader.detail(usage, "prompt_tokens_details", "cached_tokens");
                if (cached == null) cached = hit;
                written = reader.detail(usage, "prompt_tokens_details", "cache_write_tokens");
                reasoning = reader.detail(usage, "completion_tokens_details", "reasoning_tokens");
                total = reader.read(usage, "total_tokens");
                break;
            }
            case OPENAI_RESPONSES:
                input = reader.read(usage, "input_tokens"); output = reader.read(usage, "output_tokens");
                cached = reader.detail(usage, "input_tokens_details", "cached_tokens");
                written = reader.detail(usage, "input_tokens_details", "cache_write_tokens");
                reasoning = reader.detail(usage, "output_tokens_details", "reasoning_tokens");
                total = reader.read(usage, "total_tokens");
                break;
            case ANTHROPIC: {
                Long uncached = reader.read(usage, "input_tokens");
                cached = reader.read(usage, "cache_read_input_tokens");
                written = reader.read(usage, "cache_creation_input_tokens");
                // Anthropic's input_tokens excludes both cache portions. Missing optional cache fields
                // mean this envelope reports no cache portion; malformed fields cannot be assumed zero.
                input = reader.sum(uncached, reader.optional(usage, "cache_read_input_tokens", cached));
                input = reader.sum(input, reader.optional(usage, "cache_creation_input_tokens", written));
                output = reader.read(usage, "output_tokens");
                // cache_creation TTL breakdown duplicates the aggregate; thinking isn't separately reported.
                total = null;
                break;
            }
            case GEMINI: {
                Long prompt = reader.read(usage, "promptTokenCount"), tools = reader.read(usage, "toolUsePromptTokenCount");
                input = reader.sum(prompt, reader.optional(usage, "toolUsePromptTokenCount", tools));
                reasoning = reader.read(usage, "thoughtsTokenCount");
                output = reader.sum(reader.read(usage, "candidatesTokenCount"), reader.optional(usage, "thoughtsTokenCount", reasoning));
                // promptTokenCount already includes cachedContentTokenCount. Tool-use prompts are
                // a separate input term in Gemini's documented total; modality detail arrays repeat totals.
                cached = reader.read(usage, "cachedContentTokenCount");
                total = reader.read(usage, "totalTokenCount");
                break;
            }
            default: return missing();
        }
        cached = reader.subset(cached, input); written = reader.subset(written, input); reasoning = reader.subset(reasoning, output);
        boolean any = input != null || output != null || cached != null || written != null || reasoning != null || total != null;
        Status status = input != null && output != null && !reader.invalid ? Status.REPORTED
                : any ? Status.PARTIAL : reader.invalid ? Status.INVALID : Status.MISSING;
        return new LocalAgentTokenUsage(input, output, cached, written, reasoning, total, status);
    }

    private static final class Counter {
        boolean invalid;
        Long read(JSONObject object, String field) {
            Object value = object.opt(field);
            if (value == null || value == JSONObject.NULL) return null;
            // JSON integer counters must stay exact. Do not coerce strings, fractions, booleans,
            // negative values or large JSON numbers rounded through Double into plausible usage.
            if (!(value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long)) {
                invalid = true; return null;
            }
            long count = ((Number) value).longValue();
            if (count < 0) { invalid = true; return null; }
            return count;
        }
        Long detail(JSONObject object, String parent, String field) {
            Object nested = object.opt(parent);
            if (nested == null || nested == JSONObject.NULL) return null;
            if (!(nested instanceof JSONObject)) { invalid = true; return null; }
            return read((JSONObject) nested, field);
        }
        Long optional(JSONObject object, String key, Long value) {
            if (!object.has(key)) return Long.valueOf(0);
            return value;
        }
        Long sum(Long left, Long right) {
            if (left == null || right == null) return null;
            if (left > Long.MAX_VALUE - right) { invalid = true; return null; }
            return left + right;
        }
        Long subset(Long part, Long whole) {
            if (part != null && whole != null && part > whole) { invalid = true; return null; }
            return part;
        }
    }
}
