package local.ai.anywhere;

import android.app.AlertDialog;
import android.content.Intent;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class NativeWorkspaces {
  final MainActivity activity;
  final PhoneDesk phone;
  final NativeAppNavigation navigation;
  final NativeCheckins checkins;
  final PublicResearch research;
  final PaperTranslation paper;
  final MiniAppsWorkspace minis;
  final AssistWorkspace assist;
  final NativeMediaWorkspace media;
  final OfflineLinuxWorkspace linux;

  NativeWorkspaces(MainActivity a) {
    activity = a;
    phone = new PhoneDesk(a);
    navigation = new NativeAppNavigation(a);
    checkins = new NativeCheckins(a);
    research = new PublicResearch(a);
    paper = new PaperTranslation(a);
    minis = new MiniAppsWorkspace(a);
    assist = new AssistWorkspace(a, a.localAgentUi::openResearchDraft);
    media = new NativeMediaWorkspace(a);
    linux = new OfflineLinuxWorkspace(a);
  }

  static String mediaIntent(String text) {
    String s = text.trim();
    if (s.matches("把这(?:段|个)录音转成文字[，, ]*(?:并|再)?整理成会议纪要[。]?")) return "录音纪要";
    if (s.matches("把这几张截图里的表格汇总成(?:一个)?\\s*Excel[。]?")) return "截图转Excel";
    if (s.matches("(?:用这张照片|把这张照片)(?:做成?|生成)一段\\s*5\\s*秒的?视频[。]?")) return "生成视频：" + s;
    if (s.matches("(?:把)?(?:这张照片的?)?背景换成.{1,120}")) return "改图：" + s;
    return s;
  }

  private static boolean research(String text) {
    return text.equals("/研究")
        || text.equals("/助理")
        || text.equals("读当前群聊今天的消息并总结")
        || text.matches("总结一下群里今天聊了(啥|什么)[？?]?")
        || text.startsWith("/研究 ")
        || text.equals("/论文")
        || text.matches("把这篇论文的\\s*PDF\\s*下下来[，, ]*翻成中文[。]?");
  }

  private static boolean checkin(String s) {
    return s.equals("/签到")
        || s.contains("签到") && (s.contains("淘宝") || s.contains("京东") || s.contains("支付宝"));
  }

  private static boolean sandbox(String s) {
    return s.equals("/沙箱") || s.startsWith("/沙箱 ");
  }

  static boolean matches(String text) {
    if (text == null) return false;
    String s = text.trim();
    return NativeAppNavigation.matches(s)
        || checkin(s)
        || PhoneDesk.matches(s)
        || MiniAppsWorkspace.matches(s)
        || NativeMediaWorkspace.matches(mediaIntent(s))
        || PublicResearch.query(s) != null
        || research(s)
        || sandbox(s)
        || s.equals("/手机工具");
  }

  void handle(String raw, String conversation, BooleanSupplier current, Consumer<String> receipt) {
    if (!current.getAsBoolean()) return;
    String s = raw.trim();
    if (s.equals("/手机工具")) open(conversation);
    else if (NativeAppNavigation.matches(s)) navigation.handle(s, receipt);
    else if (checkin(s)) checkins.open();
    else if (minis.handle(s, current, receipt)) return;
    else if (PhoneDesk.matches(s)) phone.command(s);
    else if (sandbox(s)) {
      String command = s.length() > 3 ? s.substring(3).trim() : "";
      if (conversation == null || conversation.isEmpty())
        activity.localAgentUi.openLinuxCommand(command);
      else
        linux.open(
            conversation,
            command,
            result -> {
              if (current.getAsBoolean()) receipt.accept(result);
            });
    } else if (PublicResearch.query(s) != null) research.start(s, current, receipt);
    else if (s.equals("/论文") || research(s) && s.contains("论文")) paper.open();
    else if (research(s)) assist.open();
    else media.fromComposer(mediaIntent(s));
  }

  void open(String conversation) {
    String[] items = {"助理与研究", "文件与媒体制作", "对话 Linux 沙箱", "电话和手机数据", "本机小工具", "每日应用签到"};
    new AlertDialog.Builder(activity)
        .setTitle("本机工具")
        .setItems(
            items,
            (d, n) -> {
              switch (n) {
                case 0:
                  assist.open();
                  break;
                case 1:
                  media.open();
                  break;
                case 2:
                  if (conversation == null || conversation.isEmpty())
                    activity.localAgentUi.openLinux();
                  else linux.open(conversation, "");
                  break;
                case 3:
                  phone.open();
                  break;
                case 4:
                  minis.open();
                  break;
                case 5:
                  checkins.open();
                  break;
              }
            })
        .show();
  }

  boolean result(int req, int result, Intent data) {
    return linux.result(req, result, data)
        || paper.result(req, result, data)
        || phone.result(req, result, data)
        || LocalAgentBrowser.onActivityResult(activity, req, result, data)
        || assist.onActivityResult(req, result, data)
        || media.onActivityResult(req, result, data);
  }

  void close() {
    checkins.close();
    paper.close();
    research.close();
    assist.close();
    media.close();
    minis.close();
    linux.close();
  }
}
