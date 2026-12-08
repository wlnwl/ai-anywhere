package local.ai.anywhere;

/** Pure JVM checks for activation, the nonce boundary, wire presentation, and bounded output. */
public final class ChatDiagnosticSessionTest {
    private static int checks;
    private static final String NONCE = "1234567890abcdef1234567890abcdef";

    public static void main(String[] args) {
        for (String text : new String[]{"手机最近总是断网", "我的手机今天特别卡", "手机无法充电", "我的手机最近特别卡，帮我找原因", "这部手机发烫", "本机频繁闪退", "/排查 Wi-Fi 为什么断开", "截个图看看手机怎么了", "手机截个图", "帮我截一下手机屏幕"}) {
            check(ChatDiagnosticSession.matches(text), "activate: " + text);
        }
        for (String text : new String[]{null, "", "你好", "/排查", "/手机 内存", "这部手机还有多少存储", "手机是什么型号", "电脑今天特别卡", "如果手机无法充电怎么办", "帮我写一篇手机卡顿文章", "不要排查手机卡顿", "朋友的手机很卡", "我的手机不卡", "手机发热原理", "如何写手机诊断脚本", "手机截图教程", "手机截图是什么"}) {
            check(!ChatDiagnosticSession.matches(text), "do not activate: " + text);
        }
        String fence = "```phone-shell\n" + NONCE + "\ncat /proc/loadavg\n```";
        eq("cat /proc/loadavg", ChatDiagnosticSession.extract(fence, NONCE));
        eq("cat /proc/loadavg", ChatDiagnosticSession.extract("先读取负载。\n" + fence + "\n收到结果后再判断。", NONCE));
        eq("cat /proc/loadavg", ChatDiagnosticSession.extract(fence.replace("\n", "\r\n"), NONCE));
        for (String invalid : new String[]{"cat /proc/loadavg", fence.substring(0, fence.length() - 3), fence.replace(NONCE, "wrong"),
                fence.replace("\ncat", "\nextra\ncat"), fence.replace("phone-shell", "sh"), fence + "\n" + fence,
                "```text\n" + fence + "\n```", "````\n" + fence + "\n````", "~~~text\n" + fence + "\n~~~",
                "  " + fence, fence.replace("cat /proc/loadavg", ""), fence + "\n```text\nexample\n```"}) {
            eq(null, ChatDiagnosticSession.extract(invalid, NONCE));
        }
        // A complete frame is still untrusted: the pipeline must independently reject arbitrary commands.
        String bad = ChatDiagnosticSession.extract(fence.replace("cat /proc/loadavg", "rm -rf /"), NONCE);
        boolean rejected = false;
        try { DiagnosticPipeline.parse(bad); } catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, "raw shell rejected by pipeline");
        String user = "我的手机今天特别卡";
        String wire = user + ChatDiagnosticSession.protocol(NONCE);
        eq(user, ChatDiagnosticSession.visibleText(wire));
        String screenshotWire = user + ChatDiagnosticSession.protocol(NONCE, true);
        check(wire.contains("未记住时逐条确认，已记住时仅在当前前台诊断会话内执行"), "protocol describes persistent foreground consent");
        check(!wire.contains("Root 每条都需用户单独确认"), "new protocol does not promise per-command prompts");
        check(screenshotWire.contains("用户仍须在手机上预览，并单独决定是否发送图片"), "remembered capture still requires image send consent");
        String oldRoot = "Root 遵循用户在手机端的诊断授权设置：未记住时逐条确认，已记住时仅在当前前台诊断会话内执行。";
        String oldScreenshot = "截图遵循相同的诊断授权设置，采集前会给用户可见提示并等待 5 秒；用户仍须在手机上预览，并单独决定是否发送图片。";
        String legacyWire = wire.replace(oldRoot, "Root 每条都需用户单独确认。");
        String legacyScreenshotWire = screenshotWire.replace(oldRoot, "Root 每条都需用户单独确认。")
                .replace(oldScreenshot, "用户单次授权 Root 截图，在手机上预览后决定是否发给你。");
        eq(user, ChatDiagnosticSession.visibleText(legacyWire));
        eq(user, ChatDiagnosticSession.visibleText(legacyScreenshotWire));
        eq(legacyWire + "extra", ChatDiagnosticSession.visibleText(legacyWire + "extra"));
        check(ChatDiagnosticSession.matches("我的手机为什么卡"), "common lag question");
        eq(user, ChatDiagnosticSession.visibleText(screenshotWire));
        check(!wire.contains("特殊操作 screenshot") && screenshotWire.contains("特殊操作 screenshot"), "only advertise supported screenshot");
        eq(user, ChatDiagnosticSession.visibleText(user));
        eq(null, ChatDiagnosticSession.visibleText(null));
        eq(wire + "extra", ChatDiagnosticSession.visibleText(wire + "extra"));
        String changed = wire.replace("最多 8 条", "最多 80 条");
        eq(changed, ChatDiagnosticSession.visibleText(changed));
        String mismatch = wire.substring(0, wire.length() - 33) + "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa】";
        eq(mismatch, ChatDiagnosticSession.visibleText(mismatch));
        eq("[未获取输出；不能据此判断正常]", ChatDiagnosticSession.safeOutput(" \n"));
        String unsafe = "\u001b[31mred\u001b[0m\n```\n<script>x</script>\u202e\u0000";
        String safe = ChatDiagnosticSession.safeOutput(unsafe);
        check(safe.contains("red") && !safe.contains("\u001b") && !safe.contains("\u202e") && !safe.contains("\u0000"), "controls removed");
        check(!safe.contains("```") && !safe.contains("<script>"), "cannot escape output fence or inject HTML");
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 10_000; i++) huge.append('x');
        check(ChatDiagnosticSession.safeOutput(huge.toString()).length() < 6_030, "character cap");
        huge.setLength(0);
        for (int i = 0; i < 500; i++) huge.append("line\n");
        check(ChatDiagnosticSession.safeOutput(huge.toString()).contains("[输出已截断]"), "line cap");
        System.out.println("ChatDiagnosticSessionTest passed (" + checks + " checks)");
    }

    private static void eq(Object expected, Object actual) { check(expected == null ? actual == null : expected.equals(actual), "expected=" + expected + ", actual=" + actual); }
    private static void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }
}
