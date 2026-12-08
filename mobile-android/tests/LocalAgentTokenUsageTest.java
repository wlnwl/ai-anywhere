package local.ai.anywhere;

import org.json.JSONObject;

/** Exact provider counter fixtures; no model credentials, device, or network. */
public final class LocalAgentTokenUsageTest {
    private static int assertions;
    public static void main(String[] args) throws Exception {
        LocalAgentTokenUsage chat = parse(LocalAgentRunner.Provider.OPENAI_COMPATIBLE,
                "{\"prompt_tokens\":100,\"completion_tokens\":30,\"total_tokens\":130,\"prompt_tokens_details\":{\"cached_tokens\":40,\"cache_write_tokens\":20},\"completion_tokens_details\":{\"reasoning_tokens\":10,\"accepted_prediction_tokens\":15,\"rejected_prediction_tokens\":4},\"prompt_cache_hit_tokens\":50,\"prompt_cache_miss_tokens\":999}");
        values(chat, 100L, 30L, 40L, 20L, 10L, 130L, LocalAgentTokenUsage.Status.REPORTED);
        LocalAgentTokenUsage alias = parse(LocalAgentRunner.Provider.OPENAI_COMPATIBLE,
                "{\"prompt_cache_hit_tokens\":40,\"prompt_cache_miss_tokens\":60,\"completion_tokens\":0}");
        values(alias, 100L, 0L, 40L, null, null, null, LocalAgentTokenUsage.Status.REPORTED);
        LocalAgentTokenUsage zero = parse(LocalAgentRunner.Provider.OPENAI_COMPATIBLE,
                "{\"prompt_tokens\":0,\"completion_tokens\":0,\"total_tokens\":0,\"prompt_tokens_details\":{\"cached_tokens\":0},\"prompt_cache_hit_tokens\":999}");
        values(zero, 0L, 0L, 0L, null, null, 0L, LocalAgentTokenUsage.Status.REPORTED);
        LocalAgentTokenUsage responses = parse(LocalAgentRunner.Provider.OPENAI_RESPONSES,
                "{\"input_tokens\":80,\"output_tokens\":25,\"total_tokens\":105,\"input_tokens_details\":{\"cached_tokens\":50,\"cache_write_tokens\":10},\"output_tokens_details\":{\"reasoning_tokens\":20},\"prompt_tokens\":9999,\"completion_tokens\":9999}");
        values(responses, 80L, 25L, 50L, 10L, 20L, 105L, LocalAgentTokenUsage.Status.REPORTED);
        LocalAgentTokenUsage anthropic = parse(LocalAgentRunner.Provider.ANTHROPIC,
                "{\"input_tokens\":10,\"output_tokens\":25,\"cache_read_input_tokens\":80,\"cache_creation_input_tokens\":20,\"cache_creation\":{\"ephemeral_5m_input_tokens\":12,\"ephemeral_1h_input_tokens\":8},\"output_tokens_details\":{\"reasoning_tokens\":7},\"server_tool_use\":{\"web_search_requests\":1}}");
        values(anthropic, 110L, 25L, 80L, 20L, null, null, LocalAgentTokenUsage.Status.REPORTED);
        values(parse(LocalAgentRunner.Provider.ANTHROPIC, "{\"input_tokens\":10,\"output_tokens\":25}"),
                10L, 25L, null, null, null, null, LocalAgentTokenUsage.Status.REPORTED);
        LocalAgentTokenUsage gemini = parse(LocalAgentRunner.Provider.GEMINI,
                "{\"promptTokenCount\":100,\"candidatesTokenCount\":30,\"thoughtsTokenCount\":5,\"cachedContentTokenCount\":40,\"toolUsePromptTokenCount\":20,\"totalTokenCount\":155,\"promptTokensDetails\":[{\"tokenCount\":100}],\"candidatesTokensDetails\":[{\"tokenCount\":30}],\"cacheTokensDetails\":[{\"tokenCount\":40}]}");
        values(gemini, 120L, 35L, 40L, null, 5L, 155L, LocalAgentTokenUsage.Status.REPORTED);
        values(parse(LocalAgentRunner.Provider.GEMINI, "{\"promptTokenCount\":100,\"candidatesTokenCount\":20,\"totalTokenCount\":120}"),
                100L, 20L, null, null, null, 120L, LocalAgentTokenUsage.Status.REPORTED);
        values(parse(LocalAgentRunner.Provider.GEMINI, "{\"totalTokenCount\":120}"),
                null, null, null, null, null, 120L, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.GEMINI, "{\"promptTokenCount\":100,\"thoughtsTokenCount\":20,\"totalTokenCount\":125}"),
                100L, null, null, null, 20L, 125L, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.GEMINI, "{\"promptTokenCount\":100,\"candidatesTokenCount\":20,\"totalTokenCount\":150}"),
                100L, 20L, null, null, null, 150L, LocalAgentTokenUsage.Status.REPORTED);
        values(parse(LocalAgentRunner.Provider.ANTHROPIC, "{\"input_tokens\":10,\"output_tokens\":25,\"cache_read_input_tokens\":null}"),
                null, 25L, null, null, null, null, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.ANTHROPIC, "{\"input_tokens\":10,\"output_tokens\":25,\"cache_creation_input_tokens\":-1}"),
                null, 25L, null, null, null, null, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.GEMINI, "{\"promptTokenCount\":100,\"candidatesTokenCount\":20,\"thoughtsTokenCount\":null}"),
                100L, null, null, null, null, null, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.GEMINI, "{\"promptTokenCount\":100,\"candidatesTokenCount\":20,\"toolUsePromptTokenCount\":-1,\"thoughtsTokenCount\":\"2\"}"),
                null, null, null, null, null, null, LocalAgentTokenUsage.Status.INVALID);
        values(parse(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "{\"prompt_tokens\":5,\"completion_tokens\":3,\"prompt_tokens_details\":{\"cached_tokens\":6},\"completion_tokens_details\":{\"reasoning_tokens\":4}}"),
                5L, 3L, null, null, null, null, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.ANTHROPIC, "{\"input_tokens\":9223372036854775807,\"cache_creation_input_tokens\":1,\"output_tokens\":0}"),
                null, 0L, null, 1L, null, null, LocalAgentTokenUsage.Status.PARTIAL);
        values(parse(LocalAgentRunner.Provider.OPENAI_RESPONSES, "{\"input_tokens\":4294967296,\"output_tokens\":9223372036854775807}"),
                4294967296L, Long.MAX_VALUE, null, null, null, null, LocalAgentTokenUsage.Status.REPORTED);
        for (String bad : new String[]{"-1", "1.2", "\"12\"", "true", "{}", "[]", "9223372036854775808"}) {
            values(parse(LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "{\"prompt_tokens\":" + bad + "}"),
                    null, null, null, null, null, null, LocalAgentTokenUsage.Status.INVALID);
        }
        for (LocalAgentRunner.Provider provider : LocalAgentRunner.Provider.values()) {
            values(LocalAgentTokenUsage.parse(provider, new JSONObject()), null, null, null, null, null, null, LocalAgentTokenUsage.Status.MISSING);
            values(parse(provider, "{}"), null, null, null, null, null, null, LocalAgentTokenUsage.Status.MISSING);
            values(parse(provider, "null"), null, null, null, null, null, null, LocalAgentTokenUsage.Status.MISSING);
            values(parse(provider, "[]"), null, null, null, null, null, null, LocalAgentTokenUsage.Status.INVALID);
        }
        LocalAgentTokenUsage isolated = LocalAgentTokenUsage.parse(LocalAgentRunner.Provider.GEMINI,
                new JSONObject("{\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":20},\"response\":{\"usageMetadata\":{\"promptTokenCount\":200}}}"));
        check(isolated.status == LocalAgentTokenUsage.Status.MISSING, "foreign protocol/nested envelopes never counted");
        for (java.lang.reflect.Field field : LocalAgentTokenUsage.class.getDeclaredFields()) {
            check(field.getType() == Long.class || field.getType() == LocalAgentTokenUsage.Status.class, "usage has only count/status fields");
        }
        System.out.println("LocalAgentTokenUsageTest: " + assertions + " assertions passed (provider counters, no estimates)");
    }
    private static LocalAgentTokenUsage parse(LocalAgentRunner.Provider provider, String usage) throws Exception {
        return LocalAgentTokenUsage.parse(provider, new JSONObject("{\"" + (provider == LocalAgentRunner.Provider.GEMINI ? "usageMetadata" : "usage") + "\":" + usage + "}"));
    }
    private static void values(LocalAgentTokenUsage usage, Long in, Long out, Long cache, Long write, Long reason, Long total, LocalAgentTokenUsage.Status status) {
        check(java.util.Objects.equals(in, usage.inputTokens), "input exact"); check(java.util.Objects.equals(out, usage.outputTokens), "output exact");
        check(java.util.Objects.equals(cache, usage.cachedInputTokens), "cached subset exact"); check(java.util.Objects.equals(write, usage.cacheWriteInputTokens), "cache writes exact");
        check(java.util.Objects.equals(reason, usage.reasoningTokens), "reasoning subset exact"); check(java.util.Objects.equals(total, usage.reportedTotalTokens), "reported total independent");
        check(status == usage.status, "report status " + status + " received " + usage.status);
    }
    private static void check(boolean okay, String message) { if (!okay) throw new AssertionError(message); assertions++; }
}
