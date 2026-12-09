package local.ai.anywhere;

import android.content.Context;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Exercises the same protocol and tool transport as a chat, with an isolated two-request challenge. */
final class LocalAgentModelProbe {
    interface Listener { void onResult(String message); }

    private static final String TOOL = "check_model_connection";
    private final LocalAgentUsageLedger ledger;
    private final LocalAgentRunner.Connections connections;

    LocalAgentModelProbe(Context context) {
        this(new LocalAgentUsageLedger(context), url -> (HttpURLConnection) url.openConnection());
    }

    LocalAgentModelProbe(LocalAgentUsageLedger ledger, LocalAgentRunner.Connections connections) {
        this.ledger = ledger;
        this.connections = connections;
    }

    LocalAgentRunner.Call start(LocalAgentRunner.Config config, Listener listener) {
        Challenge challenge = new Challenge();
        JSONArray messages = new JSONArray();
        try {
            messages.put(new JSONObject().put("role", "user").put("content",
                    "请调用 check_model_connection；收到回执后逐字回复其中的标记。"));
        } catch (JSONException invalidDefinition) { throw new IllegalStateException(invalidDefinition); }
        // A relay completion can take 125 seconds. The tool challenge needs two completions.
        int turnTimeoutMs = config.isRelay() ? 260_000 : 60_000;
        LocalAgentRunner runner = new LocalAgentRunner(config, challenge, connections, 25_000, turnTimeoutMs, LocalAgentRunner.Mode.MODEL_TEST);
        return runner.run(messages, new LocalAgentRunner.Listener() {
            boolean usageWriteFailed;
            public void onStatus(String ignored) { }
            public void onUsage(LocalAgentRunner.Provider provider, String model, LocalAgentTokenUsage usage) {
                try { ledger.record(provider, model, usage); }
                catch (IOException unavailable) { usageWriteFailed = true; }
            }
            private void report(String message) {
                listener.onResult(usageWriteFailed ? message + " 本次测试的用量记录不完整。" : message);
            }
            public void onComplete(LocalAgentRunner.Result result) {
                boolean matched = challenge.marker != null && challenge.marker.equals(result.text.trim());
                if (matched) report("模型可用：已验证文字回复和工具调用往返。");
                else if (challenge.marker == null) report("已收到文字回复；本次模型没有调用测试工具。");
                else report("已收到文字回复和工具请求，模型返回的标记与测试回执不一致。");
            }
            public void onError(LocalAgentRunner.Failure failure) {
                if (failure.code == LocalAgentRunner.Code.LIMIT && failure.httpStatus == 0)
                    report("模型测试达到调用或输出上限，未完成验证。");
                else if (failure.code == LocalAgentRunner.Code.PROTOCOL || failure.code == LocalAgentRunner.Code.TOOL)
                    report("模型回复的格式或工具调用不符合所选协议，未完成验证。");
                else report(failure.message);
            }
        });
    }

    private static final class Challenge implements LocalAgentRunner.ToolDispatcher {
        String marker;
        public JSONArray definitions() {
            try {
                return new JSONArray().put(LocalAgentToolCatalog.tool(TOOL, "返回本次连接测试的随机标记。", null, null));
            } catch (JSONException invalidDefinition) { throw new IllegalStateException(invalidDefinition); }
        }
        public String execute(String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
            cancellation.throwIfCancelled();
            if (!TOOL.equals(name) || args.length() != 0 || marker != null)
                throw new IllegalArgumentException("测试工具只接受一次无参数调用。");
            marker = "AIA-PROBE-" + UUID.randomUUID();
            return marker;
        }
    }
}
