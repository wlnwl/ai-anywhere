package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

public final class LocalAgentTextPreviewSmoke extends Instrumentation {
  private int checks;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  @Override
  public void onStart() {
    Bundle report = new Bundle();
    String stage = "open";
    EditText input = null;
    String draft = null;
    try {
      LocalAgentCalendarSmoke.guard(this);
      Activity main =
          startActivitySync(
              new Intent(Intent.ACTION_MAIN)
                  .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      Object chat = field(main, "localAgentUi");
      ui(
          () -> {
            Method open = chat.getClass().getDeclaredMethod("open");
            open.setAccessible(true);
            open.invoke(chat);
            return null;
          });
      input = (EditText) field(chat, "input");
      final EditText composer = input;
      draft = ui(() -> composer.getText().toString());
      String history = field(chat, "history").toString();
      ui(
          () -> {
            composer.setText("保留原草稿");
            return null;
          });
      stage = "device tools and system picker";
      progress(stage);
      LocalAgentCalendarSmoke.chatOption(this, "设备工具");
      // Use the full accessibility description if the row has a subtitle.
      clickPrefix("查看文本或日志");
      clickPrefix("Show roots", "Open navigation drawer", "显示根目录");
      clickPrefix(FolderProvider.TITLE);
      clickPrefix("logs");
      clickPrefix("nested");
      clickPrefix("example.log");
      stage = "source and search";
      progress(stage);
      Object reader = field(chat, "textPreview");
      TextView body = null;
      long deadline = SystemClock.elapsedRealtime() + 10000;
      while (body == null && SystemClock.elapsedRealtime() < deadline) {
        body =
            ui(
                () -> {
                  Object sheet = field(reader, "sheet");
                  return sheet == null
                      ? null
                      : find(
                          ((Dialog) field(sheet, "dialog")).getWindow().getDecorView(),
                          FolderProvider.BODY);
                });
        if (body == null) SystemClock.sleep(80);
      }
      check(body != null, "actual SAF file contains original UTF-8, CRLF and emoji");
      final TextView preview = body;
      check(
          "保留原草稿".equals(ui(() -> composer.getText().toString())),
          "selection alone preserves draft");
      ui(
          () -> {
            EditText query = (EditText) find(preview.getRootView(), "查找文件中的文字");
            check(query != null, "local find field available");
            query.setText("[a+b]");
            find(preview.getRootView(), "查找下一个").performClick();
            Spanned text = (Spanned) preview.getText();
            int start = text.toString().indexOf("[a+b]");
            check(
                text.getSpans(start, start + 5, StyleSpan.class).length > 0,
                "literal match highlighted");
            Selection.setSelection((Spannable) text, start, start + 5);
            find(preview.getRootView(), "将本页或所选文字加入草稿").performClick();
            return null;
          });
      stage = "append";
      progress(stage);
      String appended = ui(() -> composer.getText().toString());
      check(
          appended.startsWith("保留原草稿")
              && appended.endsWith("[a+b]")
              && !appended.contains("ERROR_LITERAL"),
          "only selected text appended");
      check(
          history.equals(field(chat, "history").toString()) && !(Boolean) field(chat, "running"),
          "draft has not been sent");
      report.putBoolean("ok", true);
    } catch (Throwable failure) {
      report.putString("error", stage + ": " + failure);
    } finally {
      AccessibilityNodeInfo active = getUiAutomation().getRootInActiveWindow();
      for (int i = 0;
          i < 2
              && active != null
              && active.getPackageName() != null
              && active.getPackageName().toString().contains("documentsui");
          i++) {
        getUiAutomation()
            .performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
        SystemClock.sleep(150);
        active = getUiAutomation().getRootInActiveWindow();
      }
      if (input != null && draft != null) {
        final EditText composer = input;
        final String original = draft;
        runOnMainSync(() -> composer.setText(original));
      }
      report.putInt("assertions", checks);
      finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }
  }

  private void clickPrefix(String... labels) {
    progress("click " + labels[0]);
    long deadline = SystemClock.elapsedRealtime() + 9000;
    do {
      ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
      AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
      if (root != null) pending.add(root);
      int visited = 0;
      AccessibilityNodeInfo scroller = null;
      while (!pending.isEmpty() && visited++ < 1600) {
        AccessibilityNodeInfo item = pending.remove();
        if (item.isVisibleToUser()
            && item.isScrollable()
            && "local.ai.anywhere".contentEquals(item.getPackageName())) scroller = item;
        for (String label : labels) {
          boolean match = false;
          for (CharSequence text :
              new CharSequence[] {item.getText(), item.getContentDescription()})
            match |=
                item.isVisibleToUser()
                    && text != null
                    && text.toString()
                        .toLowerCase(java.util.Locale.ROOT)
                        .startsWith(label.toLowerCase(java.util.Locale.ROOT));
          if (!match) continue;
          AccessibilityNodeInfo node = item;
          for (int ancestor = 0; node != null && ancestor < 32; ancestor++) {
            if (node.isVisibleToUser()
                && node.isEnabled()
                && node.isClickable()
                && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            node = node.getParent();
          }
        }
        for (int i = 0; i < item.getChildCount(); i++) {
          AccessibilityNodeInfo child = item.getChild(i);
          if (child != null) pending.add(child);
        }
      }
      if (scroller != null) scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < deadline);
    throw new IllegalStateException("missing " + labels[0]);
  }

  private void progress(String stage) {
    Bundle status = new Bundle();
    status.putString("text_preview_stage", stage);
    sendStatus(1, status);
  }

  private <T> T ui(Callable<T> action) throws Exception {
    FutureTask<T> task = new FutureTask<>(action);
    runOnMainSync(task);
    return task.get();
  }

  private static Object field(Object target, String name) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(target);
  }

  private void check(boolean value, String message) {
    checks++;
    if (!value) throw new AssertionError(message);
  }

  private static TextView find(View view, String label) {
    if (view instanceof TextView) {
      TextView t = (TextView) view;
      if (label.contentEquals(t.getText())
          || t.getHint() != null && label.contentEquals(t.getHint())) return t;
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        TextView found = find(group.getChildAt(i), label);
        if (found != null) return found;
      }
    }
    return null;
  }
}
