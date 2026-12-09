package local.ai.anywhere.qa;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Native phone tasks and real tool readings with Mika packages unavailable on the owned AVD. */
public final class LocalAgentPhoneTasksSmoke extends Instrumentation {
  private static final String KEY = "native-phone-task-fixture-only";
  private static final String DRAFT = "手机任务执行时另写的草稿。";
  private static final String RECEIVER = "local.ai.anywhere.localagentqa";
  private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
  private final Set<String> ownedChats = new LinkedHashSet<>(),
      ownedProfiles = new LinkedHashSet<>();
  private Activity activity;
  private Object chat, credentials;
  private SharedPreferences chats;
  private ServerSocket server;
  private String previousChat, stage = "guard", modelAnswer, receiverNonce;
  private boolean receiverOwned;
  private boolean requireDisabled = true;
  private int clockHandoffs;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    requireDisabled = args == null || !"ordinary".equals(args.getString("phoneTasks"));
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
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      chat = field(activity, "localAgentUi");
      credentials = field(chat, "credentials");
      chats = activity.getSharedPreferences("local_agent_chats", 0);
      previousChat = chats.getString("selected", "");
      check(
          !(Boolean) field(activity, "ready")
              && ((String) field(activity, "server")).isEmpty()
              && profiles().isEmpty(),
          "fixture replaces no account or real model");
      if (requireDisabled) assertMikaUnavailable();
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            return null;
          });
      SSLContext tls = ChatModelFixture.tls(getContext());
      HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
      server =
          tls.getServerSocketFactory().createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
      server.setSoTimeout(18000);
      nativeMemory("/手机任务 查手机内存");
      nativeMemory("/Mika 查手机内存");
      taskCenters();
      clock("/手机任务 查看闹钟", "打开系统闹钟", AlarmClock.ACTION_SHOW_ALARMS, true);
      clock("/Mika 查看闹钟", "打开系统闹钟", AlarmClock.ACTION_SHOW_ALARMS, true);
      clock("/手机任务 倒计时 5 分钟", "设置 300 秒倒计时", AlarmClock.ACTION_SET_TIMER, false);
      clock("/手机任务 闹钟 07:30", "设置 07:30 的一次性闹钟", AlarmClock.ACTION_SET_ALARM, false);
      nativeApplication();
      unconfiguredGoal();
      interceptedSend();
      addModel();
      modelMemory();
      if (requireDisabled) assertMikaUnavailable();
      check(
          requests.get() == 3, "only the explicitly configured model task makes three HTTPS calls");
      report.putBoolean("mika_unavailable", requireDisabled);
      report.putBoolean("native_memory_matches_android", true);
      report.putBoolean("legacy_prefix_runs_native_clock", true);
      report.putBoolean("cancelled_alarm_timer_zero_launch", true);
      report.putBoolean("native_application_exact_receiver", true);
      report.putBoolean("shared_send_intercept_zero_forward", true);
      report.putString("model_answer_from_actual_memory", modelAnswer);
      report.putBoolean("ok", true);
    } catch (Throwable failure) {
      report.putBoolean("ok", false);
      report.putString("stage", stage);
      for (int i = 0; failure != null && i < 5; i++, failure = failure.getCause())
        report.putString("error_" + i, failure.toString());
    } finally {
      try {
        cleanup();
        report.putBoolean("owned_fixture_cleanup", true);
      } catch (Exception failure) {
        report.putBoolean("ok", false);
        report.putString("cleanup_error", failure.toString());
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
    report.putInt("show_alarm_handoffs", clockHandoffs);
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private void assertMikaUnavailable() throws Exception {
    for (String name : new String[] {"com.wangzan101.mika.dev", "com.wangzan101.mika"}) {
      try {
        ApplicationInfo info =
            activity
                .getPackageManager()
                .getApplicationInfo(name, PackageManager.MATCH_DISABLED_COMPONENTS);
        check(!info.enabled, "Mika package cannot run in the instrumented Android user: " + name);
      } catch (PackageManager.NameNotFoundException absentOrNotVisible) {
        check(true, "Mika is absent or unavailable to the ordinary application");
      }
    }
  }

  private void nativeMemory(String command) throws Exception {
    stage("native memory " + command);
    newChat();
    submit(command);
    waitFor(
        () -> !running() && lastText().contains("运行内存："),
        "native task returns actual memory reading");
    assertMemory(lastText());
    check(DRAFT.equals(draft()), "native memory preserves subsequently typed draft");
    check(profiles().isEmpty(), "native memory works without configured model");
    quiet("native memory is local");
  }

  private void taskCenters() throws Exception {
    for (String command : new String[] {"/手机任务", "/Mika"}) {
      stage("task center " + command);
      newChat();
      String history = field(chat, "history").toString();
      submit(command);
      waitFor(() -> find("手机任务中心", false) != null, "empty task command opens native task center");
      click("关闭", false);
      check(
          !running() && history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
          "opening task center does not execute or replace draft/history");
      quiet("task center does not invoke model");
    }
  }

  private void clock(String command, String title, String action, boolean approve)
      throws Exception {
    stage("native clock " + command);
    newChat();
    ActivityMonitor monitor = addMonitor(new IntentFilter(action), null, false);
    try {
      submit(command);
      waitFor(
          () -> find(title, false) != null,
          "native clock confirmation shows precise requested action");
      check(
          monitor.getHits() == 0 && "local.ai.anywhere".equals(activePackage()),
          "clock is not launched before explicit confirmation");
      quiet("clock preview does not ask a model");
      click(approve ? "打开系统时钟" : "取消", false);
      if (approve) {
        waitFor(
            () -> "com.android.deskclock".equals(activePackage()),
            "real system clock is foreground");
        check(monitor.getHits() == 1, "exactly one ACTION_SHOW_ALARMS handoff");
        clockHandoffs++;
        check(
            getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK),
            "normal Back returns from system clock");
        waitFor(() -> "local.ai.anywhere".equals(activePackage()), "original phone chat returns");
        waitFor(
            () -> lastText().contains("系统已接受") && lastText().contains(title),
            "actual native handoff receipt is kept in original chat");
      } else {
        waitFor(() -> lastText().contains("已取消"), "cancellation has a local receipt");
        check(
            monitor.getHits() == 0 && "local.ai.anywhere".equals(activePackage()),
            "cancelled alarm/timer creates no external activity or data");
      }
      check(
          DRAFT.equals(draft()),
          "native clock handoff or cancellation preserves independent draft");
    } finally {
      removeMonitor(monitor);
    }
  }

  private void nativeApplication() throws Exception {
    stage("native application by display name");
    newChat();
    receiverNonce = UUID.randomUUID().toString().replace("-", "");
    activity.getContentResolver().call(HandoffFixtureProvider.URI, "begin", receiverNonce, null);
    receiverOwned = true;
    submit("/手机任务 打开 AI Anywhere QA 接收器");
    click("选择应用：AI Anywhere QA 接收器，" + RECEIVER, true);
    waitFor(
        () -> find("打开此应用", false) != null, "selected installed app requires final confirmation");
    check(
        "local.ai.anywhere".equals(activePackage()),
        "search selection alone has not opened receiver");
    click("打开此应用", false);
    waitFor(
        () -> RECEIVER.equals(activePackage()),
        "actual selected independent application is foreground");
    Bundle delivered =
        activity
            .getContentResolver()
            .call(HandoffFixtureProvider.URI, "status", receiverNonce, null);
    check(
        delivered.getInt("count") == 1
            && (RECEIVER + "/" + HandoffFixtureActivity.class.getName())
                .equals(delivered.getString("component"))
            && Intent.ACTION_MAIN.equals(delivered.getString("action")),
        "exact standalone receiver component accepted one launcher intent");
    check(find("AI Anywhere QA", true) != null, "actual fixture activity is visible");
    check(
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK),
        "normal Back leaves selected app");
    waitFor(
        () -> "local.ai.anywhere".equals(activePackage()),
        "original chat resumes after native app launch");
    waitFor(() -> lastText().contains("系统已接受"), "native app action records system handoff receipt");
    check(DRAFT.equals(draft()), "native application leaves independent draft unchanged");
    quiet("native app name resolution does not use model");
  }

  private void unconfiguredGoal() throws Exception {
    stage("free task without model preserves original command");
    newChat();
    String command = "/手机任务 请解释为什么选择这一步并给出建议。";
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(command);
          check(((View) field(chat, "send")).performClick(), "normal free-task submission");
          return null;
        });
    waitFor(() -> find("保存模型", false) != null, "unconfigured free goal opens native model setup");
    check(
        !running() && profiles().isEmpty() && command.equals(draft()),
        "no service is guessed and original task command remains unchanged");
    click("取消", false);
    check(
        command.equals(draft()) && profiles().isEmpty(),
        "cancel model setup saves nothing and preserves original goal");
    quiet("unconfigured free task sends nothing");
  }

  private void interceptedSend() throws Exception {
    stage("shared computer and assistant send interception");
    newChat();
    AtomicInteger forwarded = new AtomicInteger();
    Class<?> query = activity.getClassLoader().loadClass("local.ai.anywhere.PhoneChatQuery");
    Method prepare =
        query.getDeclaredMethod(
            "prepare", activity.getClass(), String.class, BooleanSupplier.class, Consumer.class);
    prepare.setAccessible(true);
    String staleSession = (String) field(chat, "sessionId");
    String staleTranscript = field(chat, "transcript").toString();
    ui(
        () -> {
          prepare.invoke(
              null,
              activity,
              "/手机任务 查手机内存",
              (BooleanSupplier) () -> false,
              (Consumer<String>) ignored -> forwarded.incrementAndGet());
          return null;
        });
    check(
        staleSession.equals(field(chat, "sessionId"))
            && staleTranscript.equals(field(chat, "transcript").toString())
            && !running(),
        "stale originating chat cannot submit or forward a local task");
    ui(
        () -> {
          prepare.invoke(
              null,
              activity,
              "/手机任务 查手机内存",
              (BooleanSupplier) () -> true,
              (Consumer<String>) ignored -> forwarded.incrementAndGet());
          return null;
        });
    check(
        ownedChats.add((String) field(chat, "sessionId")),
        "shared send gate creates a separate local task chat");
    waitFor(
        () -> !running() && lastText().contains("运行内存："),
        "ordinary shared send gate runs task locally");
    assertMemory(lastText());
    check(
        forwarded.get() == 0,
        "task is consumed once without forwarding to computer or direct assistant");
    quiet("shared interception did not create model request");
  }

  private void modelMemory() throws Exception {
    stage("configured local model actual tool readings");
    newChat();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicReference<String> memory = new AtomicReference<>();
    Thread responder =
        new Thread(
            () -> {
              try {
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      check(
                          "请用本机工具分别读取当前运行内存和设备型号，再根据读数给出说明。"
                              .equals(lastMessage(request).getString("content")),
                          "task prefix is stripped once and original goal reaches configured local"
                              + " model");
                      String definitions = request.getJSONArray("tools").toString();
                      check(
                          !definitions.contains("list_mika_tasks")
                              && !definitions.contains("read_mika_task"),
                          "standalone Agent has no Mika task tools");
                      return call("memory", "memory");
                    });
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      JSONObject reply = lastMessage(request);
                      check(
                          "tool".equals(reply.getString("role"))
                              && "memory".equals(reply.getString("tool_call_id")),
                          "real memory reply paired with request");
                      memory.set(reply.getString("content"));
                      assertMemory(memory.get());
                      return call("device", "device");
                    });
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      JSONObject reply = lastMessage(request);
                      check(
                          "tool".equals(reply.getString("role"))
                              && "device".equals(reply.getString("tool_call_id"))
                              && reply.getString("content").contains(Build.MODEL),
                          "second actual Android device observation reaches model");
                      modelAnswer =
                          "本次实际系统低内存状态为"
                              + (memory.get().contains("系统低内存状态：是") ? "是" : "否")
                              + "，设备型号为 "
                              + Build.MODEL
                              + "；这些来自 AI Anywhere 本机工具回执。";
                      return new JSONObject().put("role", "assistant").put("content", modelAnswer);
                    });
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "native-phone-model");
    responder.start();
    submit("/手机任务 请用本机工具分别读取当前运行内存和设备型号，再根据读数给出说明。");
    responder.join(23000);
    check(!responder.isAlive(), "actual model tool loop finishes");
    if (failure.get() != null) throw new IllegalStateException("local HTTPS model", failure.get());
    waitFor(
        () -> !running() && modelAnswer.equals(lastText()),
        "model answers based on real tool outputs");
    check(DRAFT.equals(draft()), "multi-step model task preserves independent draft");
  }

  private void assertMemory(String text) {
    ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
    activity.getSystemService(ActivityManager.class).getMemoryInfo(info);
    check(
        text.contains("运行内存：可用 ") && text.contains(" / 总计 " + bytes(info.totalMem)),
        "reported memory total matches independent ActivityManager");
    check(
        text.contains("系统低内存状态：" + (info.lowMemory ? "是" : "否")),
        "reported low-memory flag matches stable AVD observation");
    check(
        !text.contains("未获取") && !text.contains("连接 Mika"),
        "real accessible memory is returned without connector prerequisite");
  }

  private static String bytes(long n) {
    return n >= 1024L * 1024 * 1024
        ? String.format(Locale.ROOT, "%.2f GiB", n / (1024.0 * 1024 * 1024))
        : String.format(Locale.ROOT, "%.1f MiB", n / (1024.0 * 1024));
  }

  private static JSONObject call(String id, String topic) throws Exception {
    return new JSONObject()
        .put("role", "assistant")
        .put("content", "")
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
                                .put("name", "read_device_status")
                                .put(
                                    "arguments",
                                    new JSONObject().put("topic", topic).toString()))));
  }

  private static JSONObject lastMessage(JSONObject request) throws Exception {
    JSONArray all = request.getJSONArray("messages");
    return all.getJSONObject(all.length() - 1);
  }

  private void addModel() throws Exception {
    Class<?> type =
        activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
    Constructor<?> constructor =
        type.getDeclaredConstructor(String.class, String.class, String.class);
    constructor.setAccessible(true);
    Object config =
        constructor.newInstance(
            "https://127.0.0.1:" + server.getLocalPort(), "qa-phone-tasks", KEY);
    Object profile =
        method(credentials, "saveProfile", String.class, String.class, type, boolean.class)
            .invoke(credentials, null, "QA 本机手机任务", config, true);
    ownedProfiles.add((String) field(profile, "id"));
  }

  private void submit(String text) throws Exception {
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(text);
          check(((View) field(chat, "send")).performClick(), "normal chat send clicked");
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
    check(ownedChats.add((String) field(chat, "sessionId")), "new owned local chat");
  }

  private boolean running() throws Exception {
    return ui(() -> (Boolean) field(chat, "running"));
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private String lastText() throws Exception {
    return ui(
        () -> {
          JSONArray all = (JSONArray) field(chat, "transcript");
          return all.length() == 0 ? "" : all.getJSONObject(all.length() - 1).optString("text");
        });
  }

  private List<?> profiles() throws Exception {
    return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
  }

  private void quiet(String reason) throws Exception {
    server.setSoTimeout(250);
    try (Socket ignored = server.accept()) {
      throw new IllegalStateException("unexpected HTTP: " + reason);
    } catch (SocketTimeoutException expected) {
      check(true, reason);
    } finally {
      server.setSoTimeout(18000);
    }
  }

  private void cleanup() throws Exception {
    if (activity != null
        && ("com.android.deskclock".equals(activePackage()) || RECEIVER.equals(activePackage()))) {
      getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
      waitFor(
          () -> "local.ai.anywhere".equals(activePackage()),
          "leave own external view before cleanup");
    }
    if (chat != null)
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            return null;
          });
    if (receiverOwned)
      check(
          activity
                  .getContentResolver()
                  .call(HandoffFixtureProvider.URI, "clear", receiverNonce, null)
                  .getInt("count")
              == 0,
          "owned receiver observations cleared");
    if (credentials != null && !ownedProfiles.isEmpty()) {
      for (Object profile : profiles())
        check(
            ownedProfiles.contains(field(profile, "id"))
                && KEY.equals(field(field(profile, "config"), "apiKey")),
            "cleanup owns exact synthetic model");
      for (Object profile : new ArrayList<Object>(profiles()))
        method(credentials, "delete", String.class).invoke(credentials, field(profile, "id"));
    }
    if (chats != null && !ownedChats.isEmpty()) {
      for (String id : ownedChats)
        method(field(chat, "checkpoints"), "discard", String.class)
            .invoke(field(chat, "checkpoints"), id);
      JSONArray index = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
      for (int i = 0; i < index.length(); i++)
        if (!ownedChats.contains(index.getString(i))) kept.put(index.getString(i));
      SharedPreferences.Editor edit = chats.edit().putString("index", kept.toString());
      for (String id : ownedChats) edit.remove("chat:" + id);
      if (previousChat == null || previousChat.isEmpty()) edit.remove("selected");
      else edit.putString("selected", previousChat);
      check(edit.commit(), "only fixture chats removed and old selection restored");
    }
  }

  private void click(String text, boolean contains) throws Exception {
    long deadline = SystemClock.elapsedRealtime() + 14000;
    do {
      ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
      AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow(), scroller = null;
      if (root != null) nodes.add(root);
      int visited = 0;
      while (!nodes.isEmpty() && visited++ < 1600) {
        AccessibilityNodeInfo item = nodes.remove();
        if (item.isVisibleToUser()
            && item.isScrollable()
            && "local.ai.anywhere".contentEquals(item.getPackageName())) scroller = item;
        if (matches(item, text, contains)) {
          AccessibilityNodeInfo ancestor = item;
          for (int i = 0; ancestor != null && i < 32; i++, ancestor = ancestor.getParent())
            if (ancestor.isVisibleToUser()
                && ancestor.isEnabled()
                && ancestor.isClickable()
                && ancestor.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        }
        for (int i = 0; i < item.getChildCount(); i++) {
          AccessibilityNodeInfo child = item.getChild(i);
          if (child != null) nodes.add(child);
        }
      }
      if (scroller != null) scroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < deadline);
    throw new IllegalStateException("missing control " + text);
  }

  private AccessibilityNodeInfo find(String text, boolean contains) {
    ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
    AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
    if (root != null) nodes.add(root);
    int visited = 0;
    while (!nodes.isEmpty() && visited++ < 1600) {
      AccessibilityNodeInfo item = nodes.remove();
      if (matches(item, text, contains)) return item;
      for (int i = 0; i < item.getChildCount(); i++) {
        AccessibilityNodeInfo child = item.getChild(i);
        if (child != null) nodes.add(child);
      }
    }
    return null;
  }

  private static boolean matches(AccessibilityNodeInfo item, String text, boolean contains) {
    for (CharSequence label : new CharSequence[] {item.getText(), item.getContentDescription()})
      if (item.isVisibleToUser()
          && label != null
          && (contains ? label.toString().contains(text) : label.toString().equals(text)))
        return true;
    return false;
  }

  private String activePackage() {
    AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
    return root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
  }

  private void stage(String value) {
    stage = value;
    Bundle status = new Bundle();
    status.putString("phone_task_stage", value);
    sendStatus(1, status);
  }

  private void waitFor(Callable<Boolean> condition, String reason) throws Exception {
    long deadline = SystemClock.elapsedRealtime() + 14000;
    do {
      if (condition.call()) {
        check(true, reason);
        return;
      }
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < deadline);
    throw new IllegalStateException("timeout: " + reason);
  }

  private <T> T ui(Callable<T> action) throws Exception {
    AtomicReference<T> value = new AtomicReference<>();
    AtomicReference<Exception> error = new AtomicReference<>();
    runOnMainSync(
        () -> {
          try {
            value.set(action.call());
          } catch (Exception failure) {
            error.set(failure);
          }
        });
    if (error.get() != null) throw error.get();
    return value.get();
  }

  private void check(boolean okay, String reason) {
    if (!okay) throw new IllegalStateException(reason);
    assertions.incrementAndGet();
  }

  private static Object field(Object value, String name) throws Exception {
    Field result = value.getClass().getDeclaredField(name);
    result.setAccessible(true);
    return result.get(value);
  }

  private static Method method(Object value, String name, Class<?>... arguments) throws Exception {
    Method result = value.getClass().getDeclaredMethod(name, arguments);
    result.setAccessible(true);
    return result;
  }
}
