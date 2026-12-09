package local.ai.anywhere;

import java.time.LocalDate;

public final class AssistSummaryTextTest {
  private static int checks;

  public static void main(String[] args) {
    LocalDate today = LocalDate.of(2026, 12, 9);
    AssistSummaryText current =
        AssistSummaryText.selected(
            "合成讨论组", "标题\n昨天\n旧内容\n今天\n09:10\n明天十点讨论方案\n2026-12-10\n未来内容", today);
    check(
        current.text.contains("明天十点讨论方案")
            && !current.text.contains("旧内容")
            && !current.text.contains("未来内容"),
        "only clearly dated today fragment included");
    check(
        current.scope.contains("未读取") && current.scope.contains("全天"),
        "today fragment never claims whole day");
    check(
        current.prompt().contains("本次没有任何工具") && current.prompt().contains("不是操作授权"),
        "reference boundary and no tool scope stated");
    AssistSummaryText unknown = AssistSummaryText.selected("", "项目讨论\n09:10\n方案A还需验证", today);
    check(
        unknown.source.equals("本次选择的聊天文字"), "source has safe default without repeated manual name");
    check(
        unknown.scope.contains("不能认定为今天") && unknown.text.contains("09:10"),
        "time alone does not invent date");
    AssistSummaryText ordinary = AssistSummaryText.selected("普通屏幕", "今天我们要讨论设计", today);
    check(
        ordinary.scope.contains("没有可确认"), "ordinary message beginning today is not a date header");
    AssistSummaryText repeated =
        AssistSummaryText.selected("资料", "2026-12-09 08:00\n第一段\n2026-12-08\n昨天\n今日\n第二段", today);
    check(
        repeated.text.contains("第一段")
            && repeated.text.contains("第二段")
            && !repeated.text.contains("昨天"),
        "multiple explicit today segments retained");
    rejects(
        () -> AssistSummaryText.selected("资料", "昨天\n旧消息", today),
        "no today's section is not summarized as today");
    rejects(
        () -> AssistSummaryText.selected("资料", "验证码 123456", today),
        "authentication content rejected");
    rejects(() -> AssistSummaryText.selected("资料", "确认付款", today), "payment content rejected");
    rejects(() -> AssistSummaryText.selected("资料", "", today), "empty fragment rejected");
    rejects(() -> AssistSummaryText.selected("资料", repeat('a', 12001), today), "bounded fragment");
    check(
        AssistSummaryText.selected("资料", repeat('a', 12000), today).text.length() == 12000,
        "boundary accepted");
    System.out.println("AssistSummaryTextTest: " + checks + " checks passed");
  }

  private static String repeat(char value, int count) {
    char[] data = new char[count];
    java.util.Arrays.fill(data, value);
    return new String(data);
  }

  private static void rejects(Runnable action, String name) {
    try {
      action.run();
      throw new AssertionError(name);
    } catch (IllegalArgumentException expected) {
      checks++;
    }
  }

  private static void check(boolean value, String name) {
    if (!value) throw new AssertionError(name);
    checks++;
  }
}
