package local.ai.anywhere;

import android.app.AlertDialog;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;

/**
 * Each conversation has its own Web Storage origin. The guest gets no Java interface or host device
 * handles.
 */
final class OfflineLinuxWorkspace {
  private final MainActivity activity;
  private AlertDialog dialog;
  private GuestDocuments documents;
  private AlertDialog taskPrompt;

  OfflineLinuxWorkspace(MainActivity activity) {
    this.activity = activity;
  }

  static String origin(String conversation) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest(conversation.getBytes(StandardCharsets.UTF_8));
      StringBuilder id = new StringBuilder();
      for (int i = 0; i < 24; i++) id.append(String.format(Locale.ROOT, "%02x", digest[i] & 255));
      return id + ".aia-sandbox.invalid";
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
  }

  void open(String conversation, String command) {
    open(conversation, command, r -> {});
  }

  void open(String conversation, String command, java.util.function.Consumer<String> receipt) {
    close();
    if (conversation == null || conversation.trim().isEmpty()) {
      activity.notice("请先打开一个对话，再进入它的 Linux 沙箱");
      return;
    }
    String host = origin(conversation);
    WebView view = new WebView(activity);
    boolean[] rendererLost = {false};
    view.getSettings().setJavaScriptEnabled(true);
    view.getSettings().setDomStorageEnabled(true);
    view.getSettings().setAllowFileAccess(false);
    view.getSettings().setAllowContentAccess(false);
    view.getSettings().setAllowFileAccessFromFileURLs(false);
    view.getSettings().setAllowUniversalAccessFromFileURLs(false);
    view.getSettings().setGeolocationEnabled(false);
    view.getSettings().setSupportMultipleWindows(false);
    // Chromium before 97 requires unsafe-eval for Wasm. This offline origin serves bundled assets only.
    android.content.pm.PackageInfo engine = WebView.getCurrentWebViewPackage();
    boolean legacyWasm = engine != null && engine.versionName != null && engine.versionName.matches("(?:[0-8]?[0-9]|9[0-6])(?:\\..*)?");
    String wasmPolicy = legacyWasm ? " 'unsafe-eval'" : "";
    view.setWebViewClient(
        new WebViewClient() {
          @Override public boolean onRenderProcessGone(WebView lost, android.webkit.RenderProcessGoneDetail reason) {
            rendererLost[0]=true;
            if(dialog!=null)dialog.dismiss();
            if(!activity.isDestroyed())activity.notice("系统回收了 Linux 沙箱内存。可以重新打开，恢复上次已保存的工作文件。");
            return true;
          }
          @Override
          public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return true;
          }

          @Override
          public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String path = u.getPath();
            if ("GET".equals(r.getMethod())
                && "https".equals(u.getScheme())
                && host.equals(u.getAuthority())
                && path != null
                && path.matches("/[a-zA-Z0-9._/-]+")
                && !path.contains("..")
                && !path.contains("//")) {
              try {
                HashMap<String, String> headers = new HashMap<>();
                headers.put(
                    "Content-Security-Policy",
                    "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'" + wasmPolicy + " 'unsafe-inline';"
                        + " style-src 'self' 'unsafe-inline'; worker-src 'self' blob:; connect-src"
                        + " 'self'; object-src 'none'; frame-src 'none'; base-uri 'none';"
                        + " form-action 'none'");
                headers.put("Cross-Origin-Opener-Policy", "same-origin");
                headers.put("Cross-Origin-Embedder-Policy", "require-corp");
                return new WebResourceResponse(
                    mime(path),
                    null,
                    200,
                    "OK",
                    headers,
                    activity.getAssets().open("sandbox" + path));
              } catch (IOException missing) {
                return denied();
              }
            }
            return denied();
          }
        });
    android.widget.LinearLayout page = new android.widget.LinearLayout(activity);
    page.setOrientation(android.widget.LinearLayout.VERTICAL);
    android.widget.TextView status = new android.widget.TextView(activity);
    status.setTextIsSelectable(true);
    status.setPadding(activity.dp(12), 0, activity.dp(12), 0);
    status.setMaxLines(6);
    status.setMovementMethod(new android.text.method.ScrollingMovementMethod());
    page.addView(status);
    android.widget.LinearLayout actions = new android.widget.LinearLayout(activity);
    page.addView(actions);
    GuestDocuments access = new GuestDocuments(activity, view, status::setText);
    documents = access;
    view.setWebChromeClient(access);
    GuestAgent runner = new GuestAgent(activity, view, status::setText, receipt);
    android.widget.Button process = new android.widget.Button(activity);
    process.setText("Agent 处理");
    actions.addView(process);
    String goal = command != null && command.startsWith("任务 ") ? command.substring(3).trim() : "";
    process.setOnClickListener(v -> agentForm(goal, runner));
    android.widget.Button export = new android.widget.Button(activity);
    export.setText("导出工作区");
    export.setOnClickListener(v -> access.export());
    actions.addView(export);
    page.addView(view, new android.widget.LinearLayout.LayoutParams(-1, 0, 1));
    dialog =
        new AlertDialog.Builder(activity)
            .setTitle("对话 Linux 沙箱")
            .setView(page)
            .setNegativeButton("关闭", null)
            .create();
    AlertDialog owner = dialog;
    owner.setOnDismissListener(
        d -> {
          if (dialog == owner) {
            dialog = null;
            documents = null;
          }
          if (taskPrompt != null) {
            taskPrompt.dismiss();
            taskPrompt = null;
          }
          runner.stop();
          access.close();
          if(!rendererLost[0]) view.stopLoading();
          page.removeView(view);
          view.destroy();
        });
    owner.show();
    owner.getWindow().setLayout(-1, -1);
    if (!goal.isEmpty()) agentForm(goal, runner);
    view.loadUrl(
        "https://"
            + host
            + "/index.html"
            + (command == null || command.isEmpty() || !goal.isEmpty()
                ? ""
                : "#cmd=" + Uri.encode(command)));
  }

  private void agentForm(String goal, GuestAgent runner) {
    LocalAgentRunner.Config config;
    try {
      config = new LocalAgentCredentials(activity).load();
    } catch (Exception error) {
      config = null;
    }
    if (config == null) {
      activity.notice("先在手机 Agent 配置模型，即可从沙箱发起文件处理任务。");
      return;
    }
    LocalAgentRunner.Config model = config;
    android.widget.EditText field = new android.widget.EditText(activity);
    field.setHint("例如：用 Python 统计导入的 CSV 各列总数，写入 summary.csv");
    field.setText(goal);
    taskPrompt =
        new AlertDialog.Builder(activity)
            .setTitle("让 Agent 处理本对话的文件")
            .setMessage("本次目标和沙箱命令的文字输出会交给 " + model.model + "。Agent 最多运行 5 步，可在终端看到输出。")
            .setView(field)
            .setPositiveButton(
                "开始", (d, w) -> runner.start(field.getText().toString().trim(), model))
            .setNegativeButton("取消", null)
            .show();
  }

  boolean result(int code, int result, android.content.Intent data) {
    return documents != null && documents.result(code, result, data);
  }

  private static String mime(String path) {
    if (path.endsWith(".html")) return "text/html";
    if (path.endsWith(".js") || path.endsWith(".mjs")) return "application/javascript";
    if (path.endsWith(".wasm")) return "application/wasm";
    if (path.endsWith(".css")) return "text/css";
    if (path.endsWith(".json")) return "application/json";
    return "application/octet-stream";
  }

  private static WebResourceResponse denied() {
    return new WebResourceResponse(
        "text/plain", "UTF-8", 404, "Not found", null, new ByteArrayInputStream(new byte[0]));
  }

  void close() {
    if (dialog != null) dialog.dismiss();
  }
}
