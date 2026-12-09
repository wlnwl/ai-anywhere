package local.ai.anywhere;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Explicit assist-button summary: one bounded fragment, no tools, no chat persistence or retry. */
public final class AssistSummaryActivity extends Activity {
  private static Pending pending;

  private static final class Pending {
    final String id = UUID.randomUUID().toString();
    final AssistSummaryText input;
    final long created = SystemClock.elapsedRealtime();

    Pending(AssistSummaryText input) {
      this.input = input;
    }
  }

  static void open(Context context, String source, String text) {
    AssistSummaryText selected = AssistSummaryText.selected(source, text, LocalDate.now());
    Pending request = new Pending(selected);
    synchronized (AssistSummaryActivity.class) {
      pending = request;
    }
    try {
      context.startActivity(
          new Intent(context, AssistSummaryActivity.class)
              .putExtra("request", request.id)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    } catch (RuntimeException failure) {
      synchronized (AssistSummaryActivity.class) {
        if (pending == request) pending = null;
      }
      throw failure;
    }
  }

  static LocalAgentRunner.ToolDispatcher noTools() {
    return new LocalAgentRunner.ToolDispatcher() {
      public JSONArray definitions() {
        return new JSONArray();
      }

      public String execute(
          String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) {
        throw new IllegalArgumentException("当前屏幕摘要不允许执行工具。");
      }
    };
  }

  private AssistSummaryText input;
  private TextView status, answer;
  private Button stop;
  private LocalAgentRunner.Call call;
  private long generation;
  private boolean resumed, started;

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    synchronized (AssistSummaryActivity.class) {
      if (saved == null
          && pending != null
          && pending.id.equals(getIntent().getStringExtra("request"))
          && SystemClock.elapsedRealtime() - pending.created <= 120000) input = pending.input;
      pending = null;
    }
    LinearLayout page = new LinearLayout(this);
    page.setOrientation(LinearLayout.VERTICAL);
    page.setPadding(24, 24, 24, 24);
    TextView title = label("当前可见文字总结");
    title.setTextSize(22);
    page.addView(title);
    status =
        label(
            input == null
                ? "这次文字已过期或页面已重建。为防重复上传，请从原屏幕重新主动选择。"
                : input.source + "\n" + input.scope);
    status.setContentDescription("可见文字总结范围");
    page.addView(status);
    answer = label("");
    answer.setTextIsSelectable(true);
    answer.setContentDescription("可见文字总结结果");
    page.addView(answer);
    stop = new Button(this);
    stop.setText("停止总结");
    stop.setOnClickListener(v -> cancel("已停止；不会自动重试。"));
    page.addView(stop);
    Button close = new Button(this);
    close.setText("关闭");
    close.setOnClickListener(v -> finish());
    page.addView(close);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(page);
    setContentView(scroll);
    stop.setEnabled(input != null);
  }

  private TextView label(String text) {
    TextView view = new TextView(this);
    view.setText(text);
    view.setPadding(0, 12, 0, 12);
    return view;
  }

  private boolean unlocked() {
    KeyguardManager guard = getSystemService(KeyguardManager.class);
    return guard != null && !guard.isDeviceLocked() && !guard.isKeyguardLocked();
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    if (!unlocked()) {
      cancel("设备已锁定，未继续总结。");
      return;
    }
    if (!started && input != null) {
      started = true;
      startSummary();
    }
  }

  private void startSummary() {
    long ticket = ++generation;
    new Thread(
            () -> {
              LocalAgentRunner.Config config = null;
              String failure = null;
              try {
                config = new LocalAgentCredentials(this).load();
                if (config == null) failure = "请先在手机 Agent 的模型设置中配置主模型，再从原页面重新选择总结。没有上传文字。";
              } catch (Exception error) {
                failure = "无法读取当前主模型配置。没有上传文字。";
              }
              final LocalAgentRunner.Config selected = config;
              final String error = failure;
              runOnUiThread(
                  () -> {
                    if (!current(ticket)) return;
                    if (error != null) {
                      answer.setText(error);
                      stop.setEnabled(false);
                      return;
                    }
                    status.setText(
                        input.source
                            + "\n"
                            + input.scope
                            + "\n本次接收模型："
                            + selected.model
                            + "。只做文字总结，不提供工具。");
                    try {
                      JSONArray messages =
                          new JSONArray()
                              .put(
                                  new JSONObject()
                                      .put("role", "user")
                                      .put("content", input.prompt()));
                      call =
                          new LocalAgentRunner(selected, noTools())
                              .run(
                                  messages,
                                  new LocalAgentRunner.Listener() {
                                    public void onStatus(String value) {}

                                    public void onUsage(
                                        LocalAgentRunner.Provider provider,
                                        String model,
                                        LocalAgentTokenUsage usage) {
                                      try {
                                        new LocalAgentUsageLedger(AssistSummaryActivity.this)
                                            .record(provider, model, usage);
                                      } catch (java.io.IOException ignored) {
                                      }
                                    }

                                    public void onComplete(LocalAgentRunner.Result result) {
                                      runOnUiThread(
                                          () -> {
                                            if (!current(ticket)) return;
                                            call = null;
                                            answer.setText(result.text + "\n\n范围说明：" + input.scope);
                                            stop.setEnabled(false);
                                          });
                                    }

                                    public void onError(LocalAgentRunner.Failure failure) {
                                      runOnUiThread(
                                          () -> {
                                            if (!current(ticket)) return;
                                            call = null;
                                            answer.setText(failure.message + "\n未自动重试。");
                                            stop.setEnabled(false);
                                          });
                                    }
                                  });
                    } catch (org.json.JSONException impossible) {
                      answer.setText("无法建立本次摘要请求。");
                      stop.setEnabled(false);
                    }
                  });
            },
            "assist-summary-config")
        .start();
  }

  private boolean current(long ticket) {
    return resumed && !isFinishing() && generation == ticket && unlocked();
  }

  private void cancel(String message) {
    generation++;
    if (call != null) call.cancel();
    call = null;
    if (stop != null) stop.setEnabled(false);
    if (answer != null) answer.setText(message);
  }

  @Override
  protected void onPause() {
    resumed = false;
    if (call != null || started && stop != null && stop.isEnabled())
      cancel("已离开摘要页面；后续处理已停止，不会自动重试。");
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    generation++;
    if (call != null) call.cancel();
    call = null;
    input = null;
    super.onDestroy();
  }
}
