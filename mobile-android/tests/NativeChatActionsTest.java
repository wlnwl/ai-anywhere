package local.ai.anywhere;

import java.nio.charset.StandardCharsets;
import java.util.List;

public final class NativeChatActionsTest {
  private static int checks;

  private static void check(boolean ok, String problem) {
    if (!ok) throw new AssertionError(problem);
    checks++;
  }

  public static void main(String[] args) throws Exception {
    check(NativeAppNavigation.parse("在设置里打开显示页面")[1].equals("显示"), "visible display navigation");
    check(!NativeAppNavigation.matches("在支付宝里打开确认付款"), "payment is not a navigation label");
    String group = "总结一下群里今天聊了啥";
    for (String s :
        new String[] {
          group,
          "打给王师傅，问明天几点能来修空调",
          "开勿扰，明早7点关掉",
          "刚才那条验证码是多少",
          "把这段录音转成文字，整理成会议纪要",
          "把这几张截图里的表格汇总成一个 Excel",
          "背景换成海边",
          "用这张照片做一段 5 秒的视频",
          "/研究 耳机评价",
          "给我做个喝水记录",
          "这周喝了多少水？",
          "把淘宝、京东、支付宝的签到都做了，以后每天8点自动做",
          "把这篇论文的 PDF 下下来，翻成中文",
          "/沙箱 任务 汇总 CSV"
        }) check(NativeWorkspaces.matches(s), "unrouted: " + s);
    check(
        !NativeWorkspaces.matches("明天的会改到4点，短信告诉参会的人"),
        "calendar model must retain the composite request");
    check(!PhoneDesk.matches("介绍电话的历史"), "unrelated question captured");
    check(PublicResearch.query("搜搜大家对这款耳机的评价，总结优缺点").equals("大家对这款耳机的评价"), "query");
    String feed =
        "<rss><channel><item><title>样例</title><link>https://example.org/test</link><description>来源片段</description></item><item><title>重复</title><link>https://example.org/test</link></item><item><link>file:///data/example</link></item></channel></rss>";
    List<PublicResearch.Source> sources =
        PublicResearch.parseFeed(feed.getBytes(StandardCharsets.UTF_8));
    check(
        sources.size() == 1
            && sources.get(0).title.equals("样例")
            && sources.get(0).snippet.equals("来源片段"),
        "search parses deduplicated HTTPS sources");
    try {
      PublicResearch.parseFeed("<!DOCTYPE rss><rss/>".getBytes(StandardCharsets.UTF_8));
      throw new AssertionError("DOCTYPE accepted");
    } catch (java.io.IOException expected) {
      checks++;
    }
    check(
        LocalCodePreview.extract("登录验证码：123456。请勿告知他人").equals("123456"),
        "user-selected local code");
    check(LocalCodePreview.extract("今天收到了 123456 元") == null, "unrelated digits");
    check(LocalCodePreview.extract("验证码：112233 或 445566") == null, "ambiguous codes");
    check(
        !OfflineLinuxWorkspace.origin("local:a").equals(OfflineLinuxWorkspace.origin("local:b")),
        "different chat storage origins");
    check(
        OfflineLinuxWorkspace.origin("local:a").equals(OfflineLinuxWorkspace.origin("local:a")),
        "same chat origin");
    check(
        GuestAgent.action("{\"command\":\"python3 -V\"}").getString("command").equals("python3 -V"),
        "guest planner");
    check(
        GuestAgent.action("{\"answer\":\"完成\"}").getString("answer").equals("完成"), "final answer");
    try {
      GuestAgent.action("{\"answer\":\"a\",\"command\":\"b\"}");
      throw new AssertionError("mixed action");
    } catch (java.io.IOException expected) {
      checks++;
    }
    System.out.println("NativeChatActionsTest: " + checks + " checks passed.");
  }
}
