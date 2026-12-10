package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real two-point Android observations, normal chat tools and cancellation on an isolated AVD. */
public final class LocalAgentPerformanceSmoke extends Instrumentation {
  private static final String KEY = "isolated-performance-model";
  private static final String DRAFT = "性能复查期间新写的独立草稿，不发送。";
  private static final String HEADER = "本机性能复查 · ";
  private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
  private final Set<String> ownedChats = new LinkedHashSet<>();
  private final Set<String> ownedProfiles = new LinkedHashSet<>();
  private final JSONArray observed = new JSONArray();
  private Activity activity;
  private Object chat, credentials;
  private SharedPreferences chats;
  private ServerSocket server;
  private String previousChat, stage = "guard";
  private String adaptiveDecision;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  @Override
  public void onStart() {
    Bundle report = new Bundle();
    SSLSocketFactory original = HttpsURLConnection.getDefaultSSLSocketFactory();
    try {
      LocalAgentCalendarSmoke.guard(this);
      activity =
          startActivitySync(
              new Intent(Intent.ACTION_MAIN)
                  .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      chat = field(activity, "localAgentUi");
      credentials = field(chat, "credentials");
      chats = activity.getSharedPreferences("local_agent_chats", 0);
      previousChat = chats.getString("selected", "");
      check(
          !(Boolean) field(activity, "ready")
              && ((String) field(activity, "server")).isEmpty()
              && profiles().isEmpty(),
          "no real account or model configuration replaced");
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            return null;
          });
      SSLContext tls = ChatModelFixture.tls(getContext());
      HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
      server =
          tls.getServerSocketFactory().createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
      server.setSoTimeout(20000);

      stage = "discoverable_native_entry";
      newChat();
      String originalHistory = field(chat, "history").toString();
      LocalAgentCalendarSmoke.chatOption(this, "设备工具");
      LocalAgentCalendarSmoke.click(this, "性能短时复查");
      check(
          "/手机 性能复查".equals(draft()) && !running(),
          "native performance entry fills visible command but does not start sampling");
      check(
          originalHistory.equals(field(chat, "history").toString()),
          "opening native performance entry leaves model history unchanged");
      quiet(250, "opening performance entry does not contact model");

      String[][] localCases = {
        {"/手机 性能复查", "overview"}, {"/手机 内存复查", "memory"},
        {"/手机 发热复查", "thermal"}, {"/手机 耗电复查", "power"},
        {"手机最近很卡", "overview"}, {"我的手机发热严重", "thermal"},
        {"手机耗电太快了", "power"}, {"请读取本机两次性能状态，完成后再回答。", "overview"}
      };
      for (String[] item : localCases) offline(item[0], item[1]);
      stage = "offline_stop";
      cancelOffline();
      addModel();
      // Explicit commands stay local even when a working model is configured.
      offline("/手机 性能复查", "overview");
      offline("/手机 耗电复查", "power");
      model("手机最近很卡", new String[] {"overview", null, null, null});
      model("我的手机发热严重", new String[] {"thermal"});
      model("手机耗电太快了", new String[] {"power"});
      cancelModel(false);
      cancelModel(true);
      check(
          requests.get() == 11,
          "only nine successful continuation requests and two cancelled starts");
      report.putBoolean("explicit_and_natural_offline", true);
      report.putBoolean("configured_explicit_remains_offline", true);
      report.putBoolean("real_multi_tool_continuation", true);
      report.putString("adaptive_next_focus", adaptiveDecision);
      report.putBoolean("stop_and_leave_discard_late_results", true);
      report.putBoolean("model_history_and_new_draft_isolation", true);
      report.putBoolean("ok", true);
    } catch (Throwable error) {
      report.putBoolean("ok", false);
      report.putString("stage", stage);
      for (int i = 0; error != null && i < 5; i++, error = error.getCause())
        report.putString("error_" + i, error.toString());
    } finally {
      try {
        cleanup();
        report.putBoolean("owned_fixture_cleanup", true);
      } catch (Exception error) {
        report.putBoolean("ok", false);
        report.putString("cleanup_error", error.toString());
      }
      if (server != null)
        try {
          server.close();
        } catch (Exception ignored) {
        }
      HttpsURLConnection.setDefaultSSLSocketFactory(original);
    }
    report.putInt("assertions", assertions.get());
    report.putInt("https_requests", requests.get());
    report.putString("actual_observations", observed.toString());
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private void offline(String question, String focus) throws Exception {
    stage = "offline_" + question;
    newChat();
    int before = requests.get();
    long started = SystemClock.elapsedRealtime();
    submit(question);
    waitFor(
        () -> !running() && lastAnswer().startsWith(HEADER), "offline two-point result completed");
    String answer = lastAnswer();
    check(
        SystemClock.elapsedRealtime() - started >= 2900,
        "real offline collection waited between observations");
    checkFacts(answer, focus);
    String history = field(chat, "history").toString();
    check(
        !history.contains(HEADER) && !history.contains(question),
        "offline original question and measured values stay out of model history");
    check(
        field(chat, "transcript").toString().contains(question),
        "visible transcript retains local question");
    check(DRAFT.equals(draft()), "sampling preserves draft written after submission");
    String session = (String) field(chat, "sessionId"),
        transcript = field(chat, "transcript").toString();
    ui(
        () -> {
          method(chat, "close").invoke(chat);
          method(chat, "open").invoke(chat);
          return null;
        });
    check(
        session.equals(field(chat, "sessionId"))
            && transcript.equals(field(chat, "transcript").toString())
            && DRAFT.equals(draft()),
        "same local chat, facts and draft persist after reopening");
    quiet(250, "offline sampling made no TLS request");
    check(requests.get() == before, "offline request counter unchanged");
  }

  private void cancelOffline() throws Exception {
    newChat();
    String history = field(chat, "history").toString();
    submit("/手机 性能复查");
    AtomicReference<Thread> worker = new AtomicReference<>();
    waitFor(
        () -> {
          Object value = field(chat, "sampling");
          if (value instanceof Thread
              && ((Thread) value).getState() == Thread.State.TIMED_WAITING) {
            worker.set((Thread) value);
            return true;
          }
          return false;
        },
        "actual local sampler reached the interval wait");
    ui(
        () -> {
          check(((View) field(chat, "stop")).performClick(), "native Stop button clicked");
          return null;
        });
    waitFor(
        () -> !running() && !worker.get().isAlive(), "stop interrupts the real waiting sampler");
    SystemClock.sleep(3200);
    check(
        !field(chat, "transcript").toString().contains(HEADER),
        "cancelled second observation is not delivered later");
    check(
        history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
        "cancelled local sample leaves history and later draft intact");
    quiet(250, "cancelled local sample made no TLS request");
  }

  private void model(String question, String[] focuses) throws Exception {
    stage = "model_" + question;
    newChat();
    String expected = "已收到本机 " + focuses.length + " 次真实两点复查；不能单凭两点判断故障原因。";
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread responder =
        new Thread(
            () -> {
              try {
                for (int i = 0; i <= focuses.length; i++) {
                  final int step = i;
                  ChatModelFixture.exchange(
                      server,
                      KEY,
                      request -> {
                        requests.incrementAndGet();
                        check(
                            "qa-performance".equals(request.getString("model")),
                            "only selected synthetic model receives request");
                        JSONArray messages = request.getJSONArray("messages");
                        JSONObject last = messages.getJSONObject(messages.length() - 1);
                        if (step == 0) {
                          check(
                              "user".equals(last.getString("role"))
                                  && question.equals(last.getString("content")),
                              "configured natural complaint reaches actual model unchanged");
                          JSONObject definition =
                              findTool(request.getJSONArray("tools"), "read_performance_trend");
                          JSONArray choices =
                              definition
                                  .getJSONObject("parameters")
                                  .getJSONObject("properties")
                                  .getJSONObject("focus")
                                  .getJSONArray("enum");
                          check(
                              choices.length() == 4 && choices.toString().contains("overview"),
                              "actual wire exposes four bounded performance focuses");
                        } else {
                          check(
                              "tool".equals(last.getString("role"))
                                  && ("performance-" + (step - 1))
                                      .equals(last.getString("tool_call_id")),
                              "model receives exactly the matching previous performance call"
                                  + " result");
                          checkFacts(last.getString("content"), focuses[step - 1]);
                          if (step == 1 && focuses.length == 4) {
                            String result = last.getString("content");
                            String low = pair(result, "系统低内存告警");
                            String heat = pair(result, "系统热限制等级");
                            check(
                                low.matches("(?:是|否) → (?:是|否)"),
                                "adaptive model reads actual low-memory flags from prior result");
                            Matcher rank = Pattern.compile(".* → ([0-6]) · .*").matcher(heat);
                            check(
                                rank.matches(),
                                "adaptive model reads actual thermal rank from prior result");
                            focuses[1] =
                                low.endsWith("是")
                                    ? "memory"
                                    : Integer.parseInt(rank.group(1)) > 0 ? "thermal" : "power";
                            int next = 2;
                            for (String remaining : new String[] {"memory", "thermal", "power"})
                              if (!remaining.equals(focuses[1])) focuses[next++] = remaining;
                            adaptiveDecision =
                                "low_memory="
                                    + low
                                    + "; thermal="
                                    + heat
                                    + "; next_focus="
                                    + focuses[1];
                          }
                          check(
                              countRole(messages, "tool") == step,
                              "completed tool calls remain paired in this same model turn");
                        }
                        return step == focuses.length
                            ? message("assistant", expected)
                            : tool("performance-" + step, focuses[step]);
                      });
                }
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "performance-loopback-model");
    responder.setDaemon(true);
    responder.start();
    submit(question);
    String session = (String) field(chat, "sessionId");
    responder.join(35000);
    if (failure.get() != null)
      throw new IllegalStateException("real performance model fixture", failure.get());
    check(!responder.isAlive(), "all expected model exchanges finished");
    waitFor(
        () -> !running() && expected.equals(lastAnswer()),
        "model continues after actual performance receipts");
    check(
        session.equals(field(chat, "sessionId")) && DRAFT.equals(draft()),
        "multi-step model keeps original chat and independent new draft");
    JSONArray history = (JSONArray) field(chat, "history");
    check(
        countRole(history, "tool") == focuses.length,
        "same number of actual tool results stored locally");
    quiet(250, "no unexpected model retry or replay");
  }

  private void cancelModel(boolean leave) throws Exception {
    stage = leave ? "model_leave_chat" : "model_stop";
    newChat();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread responder =
        new Thread(
            () -> {
              try {
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      return tool("performance-cancel", "overview");
                    });
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "performance-cancel-model");
    responder.setDaemon(true);
    responder.start();
    submit("请读取本机两次性能状态，完成后再回答。");
    waitFor(
        () ->
            ((TextView) field(chat, "status"))
                .getText()
                .toString()
                .contains("read_performance_trend"),
        "normal runner entered the actual performance tool");
    SystemClock.sleep(150);
    String originalSession = (String) field(chat, "sessionId");
    if (leave) {
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            method(chat, "open").invoke(chat);
            return null;
          });
      newChat();
      ui(
          () -> {
            ((EditText) field(chat, "input")).setText(DRAFT);
            return null;
          });
    } else {
      ui(
          () -> {
            check(((View) field(chat, "stop")).performClick(), "native model Stop clicked");
            return null;
          });
    }
    responder.join(12000);
    if (failure.get() != null)
      throw new IllegalStateException("cancel fixture first HTTP", failure.get());
    check(!responder.isAlive(), "initial tool response completed before cancellation check");
    quiet(3700, "cancelled or abandoned performance tool sends no continuation HTTP");
    check(
        !running() && !field(chat, "transcript").toString().contains(HEADER),
        "no late performance data delivered after cancellation");
    check(DRAFT.equals(draft()), "cancellation preserves newly written draft");
    check(
        leave != originalSession.equals(field(chat, "sessionId")),
        "result remains bound to original session only");
  }

  private void checkFacts(String text, String focus) throws Exception {
    String label =
        focus.equals("memory")
            ? "内存"
            : focus.equals("thermal") ? "温度" : focus.equals("power") ? "耗电" : "综合";
    check(text.startsWith(HEADER + label), "result identifies actual requested focus");
    check(
        text.contains("第一次：") && text.contains("第二次："),
        "two dated observations are explicitly present");
    Matcher interval = Pattern.compile("两次采样实际间隔：([0-9]+\\.[0-9]{3}) 秒").matcher(text);
    check(interval.find(), "report contains monotonic measured interval");
    double seconds = Double.parseDouble(interval.group(1));
    check(
        seconds >= 3.0 && seconds < 20.0,
        "two actual observation starts are separated by at least three seconds");
    check(
        !text.matches("(?is).*(?:SSID|BSSID|IMEI|Android.?ID|序列号|进程名|包名)\\s*[:：=]\\s*\\S+.*"),
        "performance report contains no device or app identifiers");
    boolean memory = focus.equals("memory") || focus.equals("overview");
    boolean thermal = focus.equals("thermal") || focus.equals("overview");
    boolean power = focus.equals("power") || focus.equals("overview");
    if (memory) {
      ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
      activity.getSystemService(ActivityManager.class).getMemoryInfo(info);
      check(
          pair(text, "运行内存总量").equals(bytes(info.totalMem) + " → " + bytes(info.totalMem)),
          "reported total memory independently matches ordinary Android API");
      check(
          pair(text, "系统低内存阈值").equals(bytes(info.threshold) + " → " + bytes(info.threshold)),
          "reported system threshold independently matches Android");
      check(
          pair(text, "可用运行内存").contains(" → ") && text.contains("可用内存变化："),
          "available-memory endpoints and signed delta are present without assuming exact mutable"
              + " value");
    } else
      check(!text.contains("运行内存总量："), "narrow non-memory focus omits unrelated memory fields");
    if (thermal || power) {
      Intent battery =
          activity.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
      check(battery != null, "independent ordinary battery broadcast available on test AVD");
      int temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
      if (temp != Integer.MIN_VALUE) {
        String value = String.format(Locale.ROOT, "%.1f °C（电池）", temp / 10.0);
        check(
            pair(text, "电池温度").equals(value + " → " + value),
            "stable synthetic AVD battery temperature agrees with platform broadcast");
      }
      String saver = activity.getSystemService(PowerManager.class).isPowerSaveMode() ? "是" : "否";
      check(
          pair(text, "省电模式").equals(saver + " → " + saver),
          "power-saver state agrees with platform");
      check(
          text.contains("充电状态：") && text.contains("外接电源："),
          "charging context is reported for interpretation");
    }
    if (thermal) {
      int value = activity.getSystemService(PowerManager.class).getCurrentThermalStatus();
      String[] parts = pair(text, "系统热限制等级").split(" → ");
      check(
          parts.length == 2
              && parts[0].startsWith(value + " · ")
              && parts[1].startsWith(value + " · "),
          "stable test AVD thermal status agrees with independent public API");
      check(text.contains("电池温度不是 CPU 温度"), "thermal label does not invent CPU temperature");
    }
    if (power) {
      BatteryManager battery = activity.getSystemService(BatteryManager.class);
      long current = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
      String line = pair(text, "电池瞬时电流");
      if (current == Long.MIN_VALUE
          || current <= Integer.MIN_VALUE
          || current > Integer.MAX_VALUE) {
        check(
            line.equals("未获取 → 未获取") && text.contains("未获取不代表 0 或正常"),
            "unsupported real current reading remains missing, never fabricated zero");
      } else {
        check(
            line.contains(" mA（") && text.contains("正值为净流入电池，负值为净流出"),
            "reported current keeps platform units and sign interpretation");
      }
      check(
          text.contains("不能估算每小时耗电或续航"),
          "two-point power data is not projected into fabricated hourly drain or lifetime");
    }
    synchronized (observed) {
      observed.put(
          new JSONObject()
              .put("focus", focus)
              .put("interval_seconds", seconds)
              .put("partial", text.contains("部分数据未获取")));
    }
  }

  private static String pair(String text, String label) {
    for (String line : text.split("\n"))
      if (line.startsWith(label + "："))
        return line.substring(label.length() + 1, line.length() - 1);
    throw new IllegalStateException("missing observed field " + label);
  }

  private static String bytes(long value) {
    return value >= 1024L * 1024 * 1024
        ? String.format(Locale.ROOT, "%.2f GiB", value / (1024.0 * 1024 * 1024))
        : String.format(Locale.ROOT, "%.1f MiB", value / (1024.0 * 1024));
  }

  private void addModel() throws Exception {
    Class<?> type =
        activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
    Constructor<?> constructor =
        type.getDeclaredConstructor(String.class, String.class, String.class);
    constructor.setAccessible(true);
    Object config =
        constructor.newInstance(
            "https://127.0.0.1:" + server.getLocalPort(), "qa-performance", KEY);
    Object profile =
        method(credentials, "saveProfile", String.class, String.class, type, boolean.class)
            .invoke(credentials, null, "QA 性能模型", config, true);
    ownedProfiles.add((String) field(profile, "id"));
  }

  private void submit(String text) throws Exception {
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(text);
          check(((View) field(chat, "send")).performClick(), "normal composer Send clicked");
          ((EditText) field(chat, "input")).setText(DRAFT);
          return null;
        });
  }

  private void newChat() throws Exception {
    ui(
        () -> {
          method(chat, "newChat").invoke(chat);
          return null;
        });
    check(ownedChats.add((String) field(chat, "sessionId")), "new test-owned chat created");
  }

  private boolean running() throws Exception {
    return ui(() -> (Boolean) field(chat, "running"));
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private List<?> profiles() throws Exception {
    return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
  }

  private String lastAnswer() throws Exception {
    return ui(
        () -> {
          JSONArray transcript = (JSONArray) field(chat, "transcript");
          for (int i = transcript.length() - 1; i >= 0; i--)
            if ("assistant".equals(transcript.getJSONObject(i).optString("role")))
              return transcript.getJSONObject(i).optString("text");
          return "";
        });
  }

  private static int countRole(JSONArray messages, String role) {
    int count = 0;
    for (int i = 0; i < messages.length(); i++)
      if (role.equals(messages.optJSONObject(i).optString("role"))) count++;
    return count;
  }

  private static JSONObject findTool(JSONArray tools, String name) throws Exception {
    for (int i = 0; i < tools.length(); i++) {
      JSONObject function = tools.getJSONObject(i).getJSONObject("function");
      if (name.equals(function.getString("name"))) return function;
    }
    throw new IllegalStateException("missing actual model tool " + name);
  }

  private static JSONObject message(String role, String text) throws Exception {
    return new JSONObject().put("role", role).put("content", text);
  }

  private static JSONObject tool(String id, String focus) throws Exception {
    return message("assistant", "")
        .put(
            "tool_calls",
            new JSONArray()
                .put(
                    new JSONObject()
                        .put("id", id)
                        .put("type", "function")
                        .put(
                            "function",
                            new JSONObject()
                                .put("name", "read_performance_trend")
                                .put(
                                    "arguments",
                                    new JSONObject().put("focus", focus).toString()))));
  }

  private void quiet(int millis, String why) throws Exception {
    server.setSoTimeout(millis);
    try (Socket ignored = server.accept()) {
      throw new IllegalStateException("unexpected model HTTP: " + why);
    } catch (SocketTimeoutException expected) {
      check(true, why);
    } finally {
      server.setSoTimeout(20000);
    }
  }

  private void cleanup() throws Exception {
    if (chat != null)
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            return null;
          });
    if (credentials != null && !ownedProfiles.isEmpty()) {
      for (Object profile : profiles())
        check(
            ownedProfiles.contains(field(profile, "id"))
                && KEY.equals(field(field(profile, "config"), "apiKey")),
            "cleanup may delete only this test's exact synthetic model");
      for (Object profile : new ArrayList<Object>(profiles()))
        method(credentials, "delete", String.class).invoke(credentials, field(profile, "id"));
    }
    if (chats != null && !ownedChats.isEmpty()) {
      for (String id : ownedChats)
        method(field(chat, "checkpoints"), "discard", String.class)
            .invoke(field(chat, "checkpoints"), id);
      JSONArray index = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
      for (int i = 0; i < index.length(); i++)
        if (!ownedChats.contains(index.getString(i))) kept.put(index.get(i));
      SharedPreferences.Editor edit = chats.edit().putString("index", kept.toString());
      for (String id : ownedChats) edit.remove("chat:" + id);
      if (previousChat == null || previousChat.isEmpty()) edit.remove("selected");
      else edit.putString("selected", previousChat);
      check(edit.commit(), "only owned chats removed and original selection restored");
    }
  }

  private void waitFor(Callable<Boolean> condition, String why) throws Exception {
    long until = SystemClock.elapsedRealtime() + 16000;
    do {
      if (condition.call()) {
        check(true, why);
        return;
      }
      SystemClock.sleep(40);
    } while (SystemClock.elapsedRealtime() < until);
    throw new IllegalStateException("timeout: " + why);
  }

  private <T> T ui(Callable<T> action) throws Exception {
    AtomicReference<T> result = new AtomicReference<>();
    AtomicReference<Exception> failure = new AtomicReference<>();
    runOnMainSync(
        () -> {
          try {
            result.set(action.call());
          } catch (Exception error) {
            failure.set(error);
          }
        });
    if (failure.get() != null) throw failure.get();
    return result.get();
  }

  private void check(boolean condition, String why) {
    if (!condition) throw new IllegalStateException(why);
    assertions.incrementAndGet();
  }

  private static Object field(Object object, String name) throws Exception {
    Field value = object.getClass().getDeclaredField(name);
    value.setAccessible(true);
    return value.get(object);
  }

  private static Method method(Object object, String name, Class<?>... types) throws Exception {
    Method value = object.getClass().getDeclaredMethod(name, types);
    value.setAccessible(true);
    return value;
  }
}
