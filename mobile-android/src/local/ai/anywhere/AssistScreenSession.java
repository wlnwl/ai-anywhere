package local.ai.anywhere;

import android.app.KeyguardManager;
import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.voice.VoiceInteractionSession;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Official assist structure only. No screenshot, accessibility traversal, OCR or background
 * capture.
 */
final class AssistScreenSession extends VoiceInteractionSession {
  private AssistStructure captured;
  private TextView status;
  private EditText source, preview;
  private Button read, use, summarize;
  private String capturedSource = "当前可见页面";
  private long generation;
  private boolean shown;
  private Thread worker;

  AssistScreenSession(Context context) {
    super(context);
  }

  @Override
  public void onCreate() {
    super.onCreate();
    setDisabledShowContext(SHOW_WITH_SCREENSHOT);
    if (getWindow() != null && getWindow().getWindow() != null)
      getWindow().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
  }

  @Override
  public View onCreateContentView() {
    LinearLayout page = new LinearLayout(getContext());
    page.setOrientation(LinearLayout.VERTICAL);
    page.setPadding(24, 20, 24, 20);
    TextView title = new TextView(getContext());
    title.setText("AI Anywhere · 当前页面摘要");
    title.setTextSize(20);
    page.addView(title);
    status = new TextView(getContext());
    status.setText("点一键总结会把系统提供的当前可见普通文字交给你配置的主模型，只做摘要，不提供工具。也可先预览编辑。不会截图、读取输入框或后台消息；可见片段不代表全天记录。");
    page.addView(status);
    source = new EditText(getContext());
    source.setSingleLine(true);
    source.setHint("页面或群聊名称（可修改）");
    source.setText(capturedSource);
    page.addView(source);
    preview = new EditText(getContext());
    preview.setHint("先预览，再删去不希望发送的文字");
    preview.setMinLines(4);
    preview.setMaxLines(12);
    page.addView(preview);
    read = button(page, "预览可见文字", this::read);
    summarize =
        button(
            page,
            "一键总结此屏",
            () -> {
              if (!preview.getText().toString().trim().isEmpty())
                summarize(preview.getText().toString());
              else read(true);
            });
    use = button(page, "加入手机 Agent 草稿", this::use);
    use.setEnabled(false);
    button(page, "取消", this::hide);
    ScrollView scroll = new ScrollView(getContext());
    scroll.addView(page);
    return scroll;
  }

  private Button button(LinearLayout parent, String title, Runnable action) {
    Button button = new Button(getContext());
    button.setText(title);
    button.setOnClickListener(v -> action.run());
    parent.addView(button);
    return button;
  }

  @Override
  public void onShow(Bundle args, int flags) {
    super.onShow(args, flags);
    shown = true;
    if (locked()) hide();
  }

  @Override
  public void onHandleAssist(AssistState state) {
    if (state.isFocused()) capture(state.getAssistStructure());
  }

  @Override
  public void onHandleAssist(Bundle data, AssistStructure structure, AssistContent content) {
    if (Build.VERSION.SDK_INT < 29) capture(structure);
  }

  private void capture(AssistStructure structure) {
    generation++;
    if (worker != null) worker.interrupt();
    worker = null;
    captured = locked() ? null : structure;
    capturedSource = "当前可见页面";
    if (captured != null && captured.getActivityComponent() != null) {
      try {
        android.content.pm.PackageManager pm = getContext().getPackageManager();
        String pkg = captured.getActivityComponent().getPackageName();
        capturedSource =
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() + " · 当前可见页面";
      } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
      }
    }
    if (source != null) source.setText(capturedSource);
    if (preview != null) preview.setText("");
    if (use != null) use.setEnabled(false);
    if (read != null) read.setEnabled(captured != null);
    if (summarize != null) summarize.setEnabled(captured != null);
    if (status != null && captured == null)
      status.setText("系统没有提供可用文字。受保护页面、系统关闭屏幕内容共享或应用不支持时，请使用正常的文字选择/分享。");
  }

  private boolean locked() {
    KeyguardManager keyguard = getContext().getSystemService(KeyguardManager.class);
    return keyguard == null || keyguard.isDeviceLocked() || keyguard.isKeyguardLocked();
  }

  private void read() {
    read(false);
  }

  private void read(boolean sendSummary) {
    if (locked()) {
      hide();
      return;
    }
    final AssistStructure input = captured;
    if (input == null) {
      status.setText("未取得当前页面文字，请在原页面重新唤起助理，或选中文字后分享。");
      return;
    }
    final long owner = ++generation;
    read.setEnabled(false);
    use.setEnabled(false);
    summarize.setEnabled(false);
    status.setText("正在整理系统允许提供的可见文字…");
    worker =
        new Thread(
            () -> {
              String text = "", error = "";
              try {
                if (input.getWindowNodeCount() != 1)
                  throw new IllegalArgumentException("当前页面包含多个窗口，无法可靠区分内容。请关闭悬浮窗，或改为选择文字分享。");
                AssistStructure.WindowNode window = input.getWindowNodeAt(0);
                StringBuilder output = new StringBuilder();
                int[] count = {0};
                visit(
                    window.getRootViewNode(),
                    0,
                    0,
                    new Rect(0, 0, window.getWidth(), window.getHeight()),
                    output,
                    count,
                    0);
                text = output.toString().trim();
                if (text.isEmpty())
                  throw new IllegalArgumentException("没有可安全预览的文字；受保护屏幕、输入框和不可见内容不会读取。");
                if (AssistTextPolicy.sensitive(text))
                  throw new IllegalArgumentException("当前页可能包含认证、验证码或支付信息，已停止读取。请改为手动选择非敏感文字。");
              } catch (RuntimeException failure) {
                error =
                    failure instanceof IllegalArgumentException
                        ? failure.getMessage()
                        : "系统未能提供可读取的页面，请使用文字选择/分享。";
              }
              final String ready = text, failure = error;
              new Handler(Looper.getMainLooper())
                  .post(
                      () -> {
                        if (!shown || generation != owner || locked()) return;
                        worker = null;
                        read.setEnabled(true);
                        summarize.setEnabled(failure.isEmpty());
                        preview.setText(failure.isEmpty() ? ready : "");
                        use.setEnabled(failure.isEmpty());
                        status.setText(
                            failure.isEmpty()
                                ? "请完整检查并删去敏感或无关内容。这里只是系统提供的可见文字片段，不代表整页或全部聊天记录。"
                                : failure);
                        if (sendSummary && failure.isEmpty()) summarize(ready);
                      });
            },
            "assist-visible-text");
    worker.start();
  }

  private static void visit(
      AssistStructure.ViewNode node,
      int parentX,
      int parentY,
      Rect parentClip,
      StringBuilder output,
      int[] count,
      int depth) {
    if (Thread.currentThread().isInterrupted()
        || ++count[0] > 3000
        || depth > 60
        || output.length() >= AssistTextPolicy.MAX_TEXT) return;
    if (node.isAssistBlocked())
      throw new IllegalArgumentException("应用将这个页面标记为受保护，无法读取。请使用应用允许的选择或分享功能。");
    if (node.getVisibility() != View.VISIBLE
        || node.getAlpha() <= 0
        || node.getWidth() <= 0
        || node.getHeight() <= 0) return;
    int x = parentX + node.getLeft(), y = parentY + node.getTop();
    Rect bounds = new Rect(x, y, x + node.getWidth(), y + node.getHeight());
    Rect clip = new Rect(parentClip);
    if (!clip.intersect(bounds)) return;
    String type = node.getClassName();
    if (node.getInputType() != 0
        || (type != null && type.contains("EditText"))
        || (node.getAutofillHints() != null && node.getAutofillHints().length > 0)) return;
    CharSequence text = node.getText();
    if (text != null
        && !text.toString().trim().isEmpty()
        && parentClip.contains(bounds)
        && node.getScrollY() == 0) {
      String value = text.toString();
      if (AssistTextPolicy.sensitive(value))
        throw new IllegalArgumentException("当前页含有认证或支付相关文字，已停止读取。请手动选择非敏感片段。");
      int remaining = AssistTextPolicy.MAX_TEXT - output.length();
      output.append(value, 0, Math.min(value.length(), remaining));
      if (output.length() < AssistTextPolicy.MAX_TEXT) output.append('\n');
    }
    for (int i = 0; i < node.getChildCount(); i++)
      visit(
          node.getChildAt(i),
          x - node.getScrollX(),
          y - node.getScrollY(),
          clip,
          output,
          count,
          depth + 1);
  }

  private void use() {
    if (!shown || locked() || !use.isEnabled()) return;
    try {
      String value =
          AssistTextPolicy.reference(source.getText().toString(), preview.getText().toString());
      getContext()
          .startActivity(
              new Intent(getContext(), MainActivity.class)
                  .setAction(Intent.ACTION_SEND)
                  .setType("text/plain")
                  .putExtra(Intent.EXTRA_TEXT, value)
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      hide();
    } catch (IllegalArgumentException invalid) {
      status.setText(invalid.getMessage());
    }
  }

  private void summarize(String value) {
    if (!shown || locked()) return;
    try {
      AssistSummaryActivity.open(getContext(), source.getText().toString(), value);
      hide();
    } catch (IllegalArgumentException invalid) {
      status.setText(invalid.getMessage());
    }
  }

  @Override
  public void onHide() {
    shown = false;
    generation++;
    captured = null;
    if (worker != null) worker.interrupt();
    worker = null;
    if (preview != null) preview.setText("");
    if (source != null) source.setText("");
    if (use != null) use.setEnabled(false);
    super.onHide();
  }

  @Override
  public void onLockscreenShown() {
    hide();
  }

  @Override
  public void onDestroy() {
    generation++;
    captured = null;
    shown = false;
    if (worker != null) worker.interrupt();
    super.onDestroy();
  }
}
