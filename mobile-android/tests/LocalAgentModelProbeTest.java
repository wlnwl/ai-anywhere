package local.ai.anywhere;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Real HTTP for every protocol. No credentials, tools or messages from an installed app. */
public final class LocalAgentModelProbeTest {
    private static final Pattern MARKER = Pattern.compile("AIA-PROBE-[a-f0-9-]{36}");
    private static final String TOOL = "check_model_connection";
    private static int checks;

    public static void main(String[] args) throws Exception {
        LocalAgentRunner.Config[] configs = {LocalAgentRunnerTest.CONFIG, LocalAgentRunnerTest.RESPONSES,
                LocalAgentRunnerTest.ANTHROPIC, LocalAgentRunnerTest.GEMINI};
        HashSet<String> previous = new HashSet<>();
        for (LocalAgentRunner.Config config : configs) {
            String result = run(config, 2, 2, (exchange, request, index) -> {
                String wire = request.toString();
                check(!wire.contains("read_device_status") && !wire.contains("open_phone_screen"), "device tools absent");
                check(wire.contains(TOOL), "only the test function is advertised");
                check(wire.contains("512") && !wire.contains("4096"), "probe has its own output budget");
                Matcher marker = MARKER.matcher(wire);
                if (index == 0) {
                    check(!marker.find(), "first request cannot disclose an unused challenge");
                    LocalAgentRunnerTest.reply(exchange, LocalAgentRunnerTest.providerTool(config, "call_1", "", TOOL));
                } else {
                    check(index == 1 && marker.find(), "selected provider received the actual tool receipt");
                    String value = marker.group();
                    check(previous.add(value), "each probe gets a distinct marker");
                    LocalAgentRunnerTest.reply(exchange, LocalAgentRunnerTest.providerFinal(config, value));
                }
            });
            check(result.equals("模型可用：已验证文字回复和工具调用往返。"), "both capabilities verified");
        }
        LocalAgentRunner.Config chat = configs[0];
        String plain = run(chat, 1, 1, (exchange, request, index) ->
                LocalAgentRunnerTest.reply(exchange, LocalAgentRunnerTest.providerFinal(chat, "AIA-PROBE-invented")));
        check(plain.contains("本次模型没有调用测试工具"), "a plain reply has its own outcome");
        String wrong = run(chat, 2, 2, (exchange, request, index) ->
                LocalAgentRunnerTest.reply(exchange, index == 0 ? LocalAgentRunnerTest.providerTool(chat, "first", "", TOOL)
                        : LocalAgentRunnerTest.providerFinal(chat, "服务已连接")));
        check(wrong.contains("标记与测试回执不一致"), "a missing receipt is never reported as verified");
        String repeated = run(chat, 2, 2, (exchange, request, index) ->
                LocalAgentRunnerTest.reply(exchange, LocalAgentRunnerTest.providerTool(chat, "call" + index, "", TOOL)));
        check(repeated.contains("达到调用或输出上限"), "repeated calls never trigger a third POST");
        String unexpected = run(chat, 1, 1, (exchange, request, index) ->
                LocalAgentRunnerTest.reply(exchange, LocalAgentRunnerTest.providerTool(chat, "bad", "", "open_phone_screen")));
        check(unexpected.contains("未完成验证"), "an unregistered device function cannot be used");
        String denied = run(chat, 1, 0, (exchange, request, index) ->
                LocalAgentRunnerTest.send(exchange, 401, "application/json", "{\"error\":\"private fixture data\"}"));
        check(denied.contains("认证") && !denied.contains("private fixture"), "authentication failure is specific and redacted");
        System.out.println("LocalAgentModelProbeTest: " + checks + " checks passed (four protocols, real loopback HTTP).");
    }

    private static String run(LocalAgentRunner.Config config, int requests, int charged,
                              LocalAgentRunnerTest.Response response) throws Exception {
        File directory = Files.createTempDirectory("phone-model-probe").toFile();
        try (LocalAgentRunnerTest.Fixture fixture = new LocalAgentRunnerTest.Fixture(response)) {
            LocalAgentUsageLedger ledger = new LocalAgentUsageLedger(directory);
            AtomicReference<String> result = new AtomicReference<>();
            CountDownLatch done = new CountDownLatch(1);
            new LocalAgentModelProbe(ledger, fixture.connections(config)).start(config, message -> {
                result.set(message); done.countDown();
            });
            check(done.await(8, TimeUnit.SECONDS), "local probe finished");
            fixture.checkErrors();
            check(fixture.requests.get() == requests, "expected HTTP request count");
            check(ledger.report(LocalAgentUsageLedger.Range.ALL).total.requests == charged, "usage counts actual successful POSTs");
            return result.get();
        } finally {
            Files.deleteIfExists(directory.toPath().resolve("local-agent-usage/counts.json"));
            Files.deleteIfExists(directory.toPath().resolve("local-agent-usage"));
            Files.delete(directory.toPath());
        }
    }

    private static synchronized void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
