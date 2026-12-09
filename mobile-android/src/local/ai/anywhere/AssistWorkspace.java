package local.ai.anywhere;

import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.widget.EditText;
import java.util.function.BiConsumer;

/** User-operated entry points. References enter a new editable draft, never an automatic run. */
final class AssistWorkspace {
  private final MainActivity activity;
  private final BiConsumer<String, LocalAgentImage.Attachment> draft;
  private DialogUi.Sheet sheet;
  private LocalAgentPdfUi pdf;
  private LocalAgentBrowser browser;
  private long generation;

  AssistWorkspace(MainActivity activity, BiConsumer<String, LocalAgentImage.Attachment> draft) {
    this.activity = activity;
    this.draft = draft;
  }

  void open() {
    close();
    DialogUi.Sheet view =
        activity.popupUi.create(
            "", "助理与研究", "在原群聊唤起默认数字助理，可一键总结当前可见的普通文字。也可选择聊天片段先预览，再点总结或加入草稿；未明确选择不会发送给模型。");
    sheet = view;
    view.content.addView(
        activity.popupUi.actionLink("设为默认数字助理", "系统设置由你选择；不会自动开启无障碍、录屏或麦克风。", this::role));
    view.content.addView(
        activity.popupUi.actionLink("总结所选聊天文字", "填写群聊或资料名称，仅粘贴你这次选择的内容。", () -> text("", "")));
    view.content.addView(
        activity.popupUi.actionLink(
            "研究浏览器",
            "保留网页登录状态；选择来源后制作跨站比较草稿。",
            () -> {
              view.dismiss();
              browser = new LocalAgentBrowser(activity);
              long owner = generation;
              browser.open(
                  "",
                  value -> {
                    if (generation == owner) draft.accept(value, null);
                  });
            }));
    view.content.addView(
        activity.popupUi.actionLink(
            "翻译论文 PDF 选中页", "从系统文件选择器选择 PDF，预览并挑选 1 至 4 页；原文件不会整体上传。", this::paper));
    view.content.addView(
        activity.popupUi.actionLink(
            "整篇 PDF 翻译",
            "逐页翻译整篇论文，可中断后继续，并导出中文 Markdown。",
            () -> {
              view.dismiss();
              activity.workspaces.paper.open();
            }));
    view.setSecondary("关闭", view::dismiss);
    view.show();
  }

  void text(String source, String selected) {
    if (sheet != null) sheet.dismiss();
    DialogUi.Sheet view =
        activity.popupUi.create(
            "", "总结所选聊天文字", "只处理你在普通界面选中、分享或自行粘贴的文字，不访问聊天数据库、不滚动读取其他消息。请删除认证、支付和不希望交给模型的信息。");
    sheet = view;
    EditText name = activity.popupUi.field("群聊或资料名称", source, false);
    EditText body = activity.popupUi.field("粘贴或修改本次选中的文字", selected, true);
    body.setMaxLines(12);
    view.content.addView(name);
    view.content.addView(body);
    view.content.addView(
        activity.popupUi.actionLink(
            "总结这些文字",
            "将本次可见或所选片段交给当前主模型；不提供工具，不读取全天聊天。",
            () -> {
              try {
                AssistSummaryActivity.open(
                    activity, name.getText().toString(), body.getText().toString());
                view.dismiss();
              } catch (IllegalArgumentException invalid) {
                view.setError(invalid.getMessage());
              }
            }));
    view.setPrimary(
        "加入手机 Agent 草稿",
        () -> {
          try {
            String value =
                AssistTextPolicy.reference(name.getText().toString(), body.getText().toString());
            view.dismiss();
            draft.accept(value, null);
          } catch (IllegalArgumentException invalid) {
            view.setError(invalid.getMessage());
          }
        });
    view.setSecondary("取消", view::dismiss);
    view.show();
  }

  private void role() {
    try {
      if (Build.VERSION.SDK_INT >= 29) {
        RoleManager manager = activity.getSystemService(RoleManager.class);
        if (manager != null
            && manager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
            && !manager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
          activity.startActivity(manager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT));
          return;
        }
      }
      activity.startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      if (sheet != null) sheet.setError("系统未提供数字助理选择页，请在系统设置的默认应用中查看。");
    }
  }

  private void paper() {
    if (sheet != null) sheet.dismiss();
    long owner = generation;
    pdf =
        new LocalAgentPdfUi(
            activity,
            pages -> {
              if (generation != owner) return;
              pdf = null;
              draft.accept(
                  "请把我选中的论文 PDF 第 "
                      + pages.pageNumbers
                      + " 页翻译成中文，并列出主要论点、术语与局限。保留页码引用，不补写未提供的页面；难以辨认的文字请标明。",
                  pages);
            });
    pdf.open();
  }

  boolean onActivityResult(int request, int result, Intent data) {
    return pdf != null && pdf.onActivityResult(request, result, data);
  }

  void close() {
    generation++;
    if (sheet != null) {
      sheet.dismiss();
      sheet = null;
    }
    if (pdf != null) {
      pdf.close();
      pdf = null;
    }
    if (browser != null) {
      browser.close();
      browser = null;
    }
  }
}
