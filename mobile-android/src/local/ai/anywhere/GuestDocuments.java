package local.ai.anywhere;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.json.JSONTokener;

/** SAF input and explicit export of the saved guest archive, scoped to the visible guest. */
final class GuestDocuments extends WebChromeClient {
  private static int next = 0x2e00;
  private final MainActivity a;
  private final WebView view;
  private final Consumer<String> status;
  private ValueCallback<Uri[]> input;
  private int request;
  private boolean saving, closed;
  private int exportSize;
  private volatile Thread writer;

  GuestDocuments(MainActivity a, WebView view, Consumer<String> status) {
    this.a = a;
    this.view = view;
    this.status = status;
  }

  @Override
  public boolean onShowFileChooser(
      WebView source, ValueCallback<Uri[]> callback, FileChooserParams params) {
    if (closed || request != 0 || source != view) {
      callback.onReceiveValue(null);
      return true;
    }
    input = callback;
    pick(
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE));
    return true;
  }

  void export() {
    if (request != 0 || writer != null || closed) return;
    view.evaluateJavascript(
        "window.aiaGuest && window.aiaGuest.exportInfo()",
        value -> {
          if (closed) return;
          try {
            JSONObject meta = new JSONObject(value);
            if (meta.optInt("size", 0) <= 0) throw new IOException();
            exportSize = meta.getInt("size");
            saving = true;
            pick(
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/x-tar")
                    .putExtra(Intent.EXTRA_TITLE, "workspace.tar"));
          } catch (Exception e) {
            status.accept("先在沙箱中完成并保存一条命令，再导出本对话的工作区。");
          }
        });
  }

  private void pick(Intent intent) {
    if (next >= 0x33f0) next = 0x2e00;
    request = next++;
    try {
      a.startActivityForResult(intent, request);
    } catch (RuntimeException error) {
      request = 0;
      saving = false;
      if (input != null) {
        input.onReceiveValue(null);
        input = null;
      }
      status.accept("系统文件选择器不可用");
    }
  }

  boolean result(int req, int code, Intent data) {
    if (request == 0 || req != request) return false;
    request = 0;
    Uri uri = code == Activity.RESULT_OK && data != null ? data.getData() : null;
    if (uri != null && !"content".equals(uri.getScheme())) uri = null;
    if (input != null) {
      ValueCallback<Uri[]> target = input;
      input = null;
      target.onReceiveValue(uri == null ? null : new Uri[] {uri});
      return true;
    }
    boolean expected = saving;
    saving = false;
    if (!expected || uri == null || closed) return true;
    final Uri dest = uri;
    Thread job =
        new Thread(
            () -> {
              String text;
              try (OutputStream out = a.getContentResolver().openOutputStream(dest, "wt")) {
                if (out == null) throw new IOException();
                int size = exportSize;
                if (size <= 0 || size > 40 * 1024 * 1024) throw new IOException("归档大小无效");
                for (int offset = 0; offset < size; ) {
                  int len = Math.min(32 * 1024, size - offset);
                  Object value =
                      new JSONTokener(
                              eval("window.aiaGuest.exportChunk(" + offset + "," + len + ")"))
                          .nextValue();
                  if (!(value instanceof String)) throw new IOException("归档分块不可用");
                  byte[] b = Base64.decode((String) value, Base64.DEFAULT);
                  if (b.length != len) throw new IOException("归档分块长度无效");
                  out.write(b);
                  offset += len;
                }
                out.flush();
                text = "工作区已导出。";
              } catch (Exception error) {
                text = "工作区导出未完成，请重新选择位置。";
              }
              String done = text;
              a.runOnUiThread(
                  () -> {
                    writer = null;
                    if (!closed) status.accept(done);
                  });
            },
            "guest-archive-export");
    writer = job;
    job.start();
    return true;
  }

  private String eval(String js) throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    String[] result = {null};
    a.runOnUiThread(
        () -> {
          if (closed) {
            done.countDown();
            return;
          }
          view.evaluateJavascript(
              js,
              r -> {
                result[0] = r;
                done.countDown();
              });
        });
    if (!done.await(8, TimeUnit.SECONDS) || result[0] == null) throw new IOException("归档不可用");
    return result[0];
  }

  void close() {
    closed = true;
    request = 0;
    if (input != null) {
      input.onReceiveValue(null);
      input = null;
    }
    if (writer != null) writer.interrupt();
  }
}
