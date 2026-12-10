package local.ai.anywhere.qa;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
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
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Ordinary application readiness observations, real settings return, and loopback model tools. */
public final class LocalAgentReadinessSmoke extends Instrumentation {
  private static final String KEY = "readiness-isolated-model-only";
  private static final String DRAFT = "自检过程中另写的草稿，不提交。";
  private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
  private final Set<String> ownedChats = new LinkedHashSet<>(),
      ownedProfiles = new LinkedHashSet<>();
  private Activity activity;
  private Object chat, credentials;
  private SharedPreferences chats;
  private ServerSocket server;
  private String previousChat, stage = "guard", interpretation, rootProbeResult;
  private boolean originalFull, fullKnown;
  private boolean verifyRootOnOwnedAvd = true;
  private boolean rootBinaryVisible, rootBinaryExecutable;
  private JSONObject initialPermissions;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    verifyRootOnOwnedAvd = args == null || !"ordinary".equals(args.getString("readiness"));
    start();
  }

  @Override
  public void onStart() {
    Bundle report = new Bundle();
    SSLSocketFactory originalTls = HttpsURLConnection.getDefaultSSLSocketFactory();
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
          "test target has no account or real model to replace");
      check(Process.myUid() >= 10000, "sampling runs under an ordinary app UID, not shell or root");
      originalFull = (Boolean) method(activity, "showFullProcess").invoke(activity);
      fullKnown = true;
      initialPermissions = calendarPermissions();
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

      offline("/手机 自检");
      offline("为什么 Agent 不能排查手机");
      offline("手机Agent还缺哪些权限");
      nativeSettings();
      addModel();
      offline("/手机 自检");
      offline("为什么 Agent 不能排查手机");
      modelReadiness();
      modelPermissions();
      cancelModel(false);
      cancelModel(true);
      check(
          initialPermissions.toString().equals(calendarPermissions().toString()),
          "readiness, app-status and Settings visits change no calendar permission");
      report.putString("calendar_permissions", initialPermissions.toString());
      report.putString("observed_interpretation", interpretation);
      report.putString("explicit_root_probe_result", rootProbeResult);
      report.putBoolean("root_binary_visible_to_app", rootBinaryVisible);
      report.putBoolean("root_binary_executable_to_app", rootBinaryExecutable);
      report.putBoolean("native_readiness_history_and_draft_isolation", true);
      report.putBoolean("settings_return_and_manual_refresh", true);
      report.putBoolean("runtime_permissions_match_actual_package", true);
      report.putBoolean("model_uses_actual_readiness_receipt", true);
      report.putBoolean("cancel_and_chat_switch_drop_late_reply", true);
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
      HttpsURLConnection.setDefaultSSLSocketFactory(originalTls);
    }
    report.putInt("assertions", assertions.get());
    report.putInt("https_requests", requests.get());
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private void offline(String question) throws Exception {
    stage("offline " + question);
    newChat();
    submit(question);
    waitFor(() -> !running() && transcript().length() >= 2, "native readiness finishes");
    String answer = lastText();
    assertReadiness(answer);
    String history = field(chat, "history").toString(), visible = transcript().toString();
    check(
        !history.contains(answer) && !history.contains(question),
        "native observations and original query stay out of model history");
    check(
        visible.contains(question) && DRAFT.equals(draft()),
        "local transcript keeps question and independent draft");
    quiet("native readiness makes no model HTTP request");
    String session = (String) field(chat, "sessionId");
    ui(
        () -> {
          method(chat, "close").invoke(chat);
          method(chat, "open").invoke(chat);
          return null;
        });
    check(
        session.equals(field(chat, "sessionId")) && visible.equals(transcript().toString()),
        "same local readiness chat survives reopening");
    check(DRAFT.equals(draft()), "reopening preserves unsent draft");
    click("查看自检与修复入口");
    waitReadiness(field(chat, "readinessUi"));
    click("关闭");
    check(
        visible.equals(transcript().toString())
            && history.equals(field(chat, "history").toString()),
        "repair entry can be reached by normal scrolling and opening it does not mutate history");
  }

  private void nativeSettings() throws Exception {
    stage("native settings and refresh");
    newChat();
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(DRAFT);
          return null;
        });
    String history = field(chat, "history").toString(), session = (String) field(chat, "sessionId");
    String before = transcript().toString();
    LocalAgentCalendarSmoke.chatOption(this, "设备工具");
    click("手机 Agent 自检");
    Object readiness = field(chat, "readinessUi");
    waitReadiness(readiness);
    assertReadiness(body(readiness));
    click("关闭");
    check(
        before.equals(transcript().toString()),
        "closing initial read-only page adds no result or external action");
    LocalAgentCalendarSmoke.chatOption(this, "设备工具");
    click("手机 Agent 自检");
    waitReadiness(readiness);
    int rows = transcript().length();
    click("重新检查");
    waitFor(() -> transcript().length() > rows, "explicit native refresh stores one local receipt");
    waitReadiness(readiness);
    int afterManual = transcript().length();
    String savedChoices = rootChoices();
    check(
        field(readiness, "rootExecution") == null
            && ((TextView) field(readiness, "rootResult")).getText().toString().contains("尚未"),
        "ordinary page and refresh have not started manual Root verification");
    click("手机诊断授权");
    waitFor(
        () -> field(readiness, "child") != null,
        "existing authorization settings opened by explicit user choice");
    waitFor(
        () -> find("当前为逐次询问", false) != null || find("当前已始终允许", false) != null,
        "actual authorization settings window is visible before cancellation");
    click("关闭");
    waitFor(
        () -> field(readiness, "child") == null && transcript().length() > afterManual,
        "cancelled settings return triggers one local refresh");
    waitReadiness(readiness);
    check(
        savedChoices.equals(rootChoices()),
        "visiting and cancelling authorization changes no saved choices");
    if (verifyRootOnOwnedAvd) verifyRoot(readiness, savedChoices);
    int beforeSettings = transcript().length();
    click("系统应用详情");
    waitFor(
        () -> "com.android.settings".equals(activePackage()),
        "real system application details foreground");
    check(
        getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK),
        "normal Back returns from app details");
    waitFor(
        () ->
            "local.ai.anywhere".equals(activePackage()) && (Boolean) field(activity, "foreground"),
        "same app resumes");
    waitFor(
        () -> transcript().length() > beforeSettings,
        "system Settings return refreshes local readiness");
    waitReadiness(readiness);
    int afterReturn = transcript().length();
    SystemClock.sleep(350);
    check(
        transcript().length() == afterReturn,
        "one Settings return creates no duplicate refresh receipt");
    check(
        history.equals(field(chat, "history").toString())
            && session.equals(field(chat, "sessionId"))
            && DRAFT.equals(draft()),
        "readiness settings return preserves model history, chat and draft");
    click("关闭");
    for (boolean full : new boolean[] {false, true}) {
      displayMode(full);
      check(
          rendered((View) field(chat, "rows")).contains("自检"),
          "native readiness remains visible in both process displays");
      check(
          history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
          "display changes do not send or edit original content");
    }
    quiet("native Settings and rendering never contact model");
  }

  private void verifyRoot(Object readiness, String savedChoices) throws Exception {
    stage("explicit fixed Root identity only");
    boolean found = false, executable = false;
    String path = System.getenv("PATH");
    for (String directory : (path == null ? "" : path).split(":")) {
      File binary = new File(directory, "su");
      if (binary.isFile()) {
        found = true;
        executable |= binary.canExecute();
      }
    }
    rootBinaryVisible = found;
    rootBinaryExecutable = executable;
    click("验证当前 Root 身份");
    waitFor(
        () ->
            field(readiness, "rootExecution") == null
                && ((TextView) field(readiness, "rootResult"))
                    .getText()
                    .toString()
                    .startsWith("本次手动身份验证 · "),
        "explicit fixed identity check returns actual result");
    rootProbeResult = ((TextView) field(readiness, "rootResult")).getText().toString();
    check(
        rootProbeResult.contains("返回 UID 0")
            || rootProbeResult.contains("未能启动固定身份检查")
            || rootProbeResult.contains("退出码")
            || rootProbeResult.contains("验证超时")
            || rootProbeResult.contains("验证已取消"),
        "manual probe displays the actual fixed identity outcome, not a guessed capability");
    check(
        savedChoices.equals(rootChoices()),
        "manual one-shot identity verification changes no diagnostic or shell preferences");
    assertSnapshot((JSONObject) field(readiness, "latest"));
  }

  private String rootChoices() {
    SharedPreferences preferences = activity.getPreferences(0);
    return preferences.getBoolean("rememberDiagnosticRoot", false)
        + "/"
        + preferences.getBoolean("autoSendDiagnosticScreenshot", false)
        + "/"
        + preferences.getBoolean("phoneShellRoot", false);
  }

  private void modelReadiness() throws Exception {
    stage("actual model readiness tool");
    newChat();
    String question = "请调用工具检查手机 Agent 的当前可用条件，并依据实际结果解释下一步。";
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
                      check(
                          !request.getJSONArray("tools").toString().contains("list_mika_tasks")
                              && !request
                                  .getJSONArray("tools")
                                  .toString()
                                  .contains("read_mika_task"),
                          "independent readiness model has no Mika task tools");
                      JSONObject definition = definition(request, "read_agent_readiness");
                      check(
                          definition
                                  .getJSONObject("parameters")
                                  .getJSONObject("properties")
                                  .length()
                              == 0,
                          "readiness has no shell or target argument");
                      check(
                          question.equals(lastMessage(request).getString("content")),
                          "normal chat question reaches synthetic model");
                      return call("ready-1", "read_agent_readiness", new JSONObject());
                    });
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      JSONObject observed = lastMessage(request);
                      check(
                          "tool".equals(observed.getString("role"))
                              && "ready-1".equals(observed.getString("tool_call_id")),
                          "actual readiness result is paired");
                      String receipt = observed.getString("content");
                      assertReadiness(receipt);
                      interpretation = interpret(receipt);
                      return message("assistant", interpretation);
                    });
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "readiness-local-model");
    responder.start();
    submit(question);
    awaitResponder(responder, failure);
    waitFor(
        () -> !running() && interpretation.equals(lastText()),
        "model explanation based on actual reading is shown");
    String history = field(chat, "history").toString();
    for (boolean full : new boolean[] {false, true}) {
      displayMode(full);
      check(
          rendered((View) field(chat, "rows")).contains(interpretation),
          "model final answer is visible in summary and full");
      check(
          history.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
          "model tool display does not mutate history or independent draft");
    }
    quiet("displaying existing tool reply creates no new model request");
  }

  private void modelPermissions() throws Exception {
    stage("actual app-status runtime permissions");
    newChat();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    String answer = "已按本次应用状态回执逐项核对日历读写权限；未请求或更改权限。";
    Thread responder =
        new Thread(
            () -> {
              try {
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      return call(
                          "permissions-search",
                          "search_installed_apps",
                          new JSONObject().put("query", "local.ai.anywhere").put("page", "1"));
                    });
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      JSONArray apps =
                          new JSONObject(lastMessage(request).getString("content"))
                              .getJSONArray("apps");
                      boolean found = false;
                      for (int i = 0; i < apps.length(); i++)
                        found |=
                            "local.ai.anywhere".equals(apps.getJSONObject(i).getString("package"));
                      check(found, "consented search actually returns installed target package");
                      return call(
                          "permissions-read",
                          "read_app_status",
                          new JSONObject()
                              .put("package", "local.ai.anywhere")
                              .put("profile", "current"));
                    });
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      JSONObject result = new JSONObject(lastMessage(request).getString("content"));
                      check(
                          result.getBoolean("ok")
                              && "local.ai.anywhere".equals(result.getString("package"))
                              && "current".equals(result.getString("profile")),
                          "app status is the exact current-profile package");
                      assertRuntimePermissions(result.getJSONArray("runtime_permissions"));
                      return message("assistant", answer);
                    });
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "readiness-permission-model");
    responder.start();
    submit("请查询 AI Anywhere 当前资料的应用状态，并核对日历读写权限。");
    consentSearch();
    awaitResponder(responder, failure);
    waitFor(
        () -> !running() && answer.equals(lastText()),
        "app-status tool finishes normal model round trip");
    check(DRAFT.equals(draft()), "permission read preserves independent draft");
  }

  private void cancelModel(boolean leave) throws Exception {
    stage(leave ? "leave while model pending" : "stop while model pending");
    newChat();
    CountDownLatch received = new CountDownLatch(1), release = new CountDownLatch(1);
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
                      received.countDown();
                      if (!release.await(8, TimeUnit.SECONDS))
                        throw new IllegalStateException("cancel fixture gate timeout");
                      return call("late-readiness", "read_agent_readiness", new JSONObject());
                    });
              } catch (java.io.IOException expectedAfterClientCancellation) {
                if (release.getCount() != 0) failure.set(expectedAfterClientCancellation);
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "cancelled-readiness-model");
    responder.start();
    try {
      submit("请调用手机 Agent 自检工具，然后解释本轮结果。");
      check(
          received.await(10, TimeUnit.SECONDS),
          "model request is pending before actual cancellation");
      if (leave) {
        ui(
            () -> {
              method(chat, "close").invoke(chat);
              method(chat, "open").invoke(chat);
              return null;
            });
        waitFor(() -> !running(), "leaving the chat cancels its pending model");
        newChat();
        ui(
            () -> {
              ((EditText) field(chat, "input")).setText(DRAFT);
              return null;
            });
      } else click("停止当前任务");
      String history = field(chat, "history").toString(),
          session = (String) field(chat, "sessionId");
      release.countDown();
      awaitResponder(responder, failure);
      waitFor(() -> !running(), "cancelled model worker ends");
      quiet("cancelled or old-chat tool reply never starts a continuation");
      check(
          session.equals(field(chat, "sessionId"))
              && history.equals(field(chat, "history").toString())
              && DRAFT.equals(draft()),
          "late reply cannot overwrite chat, history or draft");
    } finally {
      release.countDown();
    }
  }

  private void assertRuntimePermissions(JSONArray values) throws Exception {
    JSONObject actual = calendarPermissions();
    for (String permission :
        new String[] {Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}) {
      JSONObject found = null;
      for (int i = 0; i < values.length(); i++) {
        JSONObject item = values.getJSONObject(i);
        if (permission.equals(item.getString("permission"))) {
          check(found == null, "runtime permission occurs once");
          found = item;
        }
      }
      check(
          found != null && !found.isNull("granted") && found.get("granted") instanceof Boolean,
          "requested calendar permission has a reported boolean, not invented unknown");
      check(
          found.getBoolean("granted") == actual.getBoolean(permission),
          "runtime permission agrees with independent checkSelfPermission: " + permission);
    }
  }

  private JSONObject calendarPermissions() throws Exception {
    PackageInfo info =
        activity
            .getPackageManager()
            .getPackageInfo(activity.getPackageName(), PackageManager.GET_PERMISSIONS);
    JSONObject result = new JSONObject();
    for (String permission :
        new String[] {Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}) {
      int index = -1;
      for (int i = 0;
          info.requestedPermissions != null && i < info.requestedPermissions.length;
          i++) if (permission.equals(info.requestedPermissions[i])) index = i;
      check(
          index >= 0
              && info.requestedPermissionsFlags != null
              && index < info.requestedPermissionsFlags.length,
          "actual package has requested permission flags: " + permission);
      boolean granted =
          activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
      check(
          granted
              == ((info.requestedPermissionsFlags[index] & PackageInfo.REQUESTED_PERMISSION_GRANTED)
                  != 0),
          "independent Context and PackageManager permission observations agree");
      result.put(permission, granted);
    }
    return result;
  }

  private void assertReadiness(String text) throws Exception {
    check(text != null && text.length() > 80, "actual readiness report is nonempty");
    check(
        !text.contains(KEY) && !text.contains("https://127.0.0.1:"),
        "readiness report excludes model credential and endpoint");
    if (text.trim().startsWith("{")) {
      assertSnapshot(new JSONObject(text));
      return;
    }
    check(text.startsWith("手机 Agent 自检 · "), "native result is a timestamped self-check");
    JSONObject permissions = calendarPermissions();
    check(
        text.contains(
                "系统日历读取权限："
                    + (permissions.getBoolean(Manifest.permission.READ_CALENDAR) ? "已授予" : "未授予"))
            && text.contains(
                "系统日历写入权限："
                    + (permissions.getBoolean(Manifest.permission.WRITE_CALENDAR) ? "已授予" : "未授予")),
        "native calendar facts match actual Android permission");
    check(
        text.contains(
            "本应用通知显示："
                + (activity.getSystemService(NotificationManager.class).areNotificationsEnabled()
                    ? "是"
                    : "否")),
        "native notification fact matches public Android API");
    check(
        text.contains("实际 Root 能力：未实测") && text.contains("模型服务可用性：未实测"),
        "native settings do not claim Root or model capability was executed");
    check(
        !text.toLowerCase(java.util.Locale.ROOT).contains("mika"),
        "independent readiness has no Mika dependency or check");
    check(
        text.contains("可选权限关闭不等于 Agent 不能诊断"),
        "readiness distinguishes optional permissions from ordinary diagnostics");
  }

  private String interpret(String text) throws Exception {
    JSONObject snapshot = new JSONObject(text);
    JSONObject calendar = checkRow(snapshot, "calendar_read");
    check(calendar.get("value") instanceof Boolean, "model has an actual boolean to interpret");
    return calendar.getBoolean("value")
        ? "本次自检实际报告系统日历读取权限已授予；这只涉及日历，不代表 Root 已经验证。"
        : "本次自检实际报告系统日历读取权限未授予；它只影响日历查询，不能解释为普通内存、电池诊断不可用。Root 仍未实测。";
  }

  private void assertSnapshot(JSONObject snapshot) throws Exception {
    check(
        snapshot.getInt("schema") == 1
            && Math.abs(System.currentTimeMillis() - snapshot.getLong("sampled_at_ms")) < 30000,
        "real readiness response carries a current versioned snapshot");
    JSONObject device = snapshot.getJSONObject("device");
    check(
        device.getInt("api") == Build.VERSION.SDK_INT
            && device.getString("model").equals(Build.MODEL)
            && device.getString("manufacturer").equals(Build.MANUFACTURER),
        "device facts agree with actual Android Build");
    JSONArray checks = snapshot.getJSONArray("checks");
    Set<String> ids = new LinkedHashSet<>();
    boolean unknown = false;
    for (int i = 0; i < checks.length(); i++) {
      JSONObject item = checks.getJSONObject(i);
      check(ids.add(item.getString("id")), "readiness item is unique");
      unknown |= "unknown".equals(item.getString("state"));
    }
    check(
        snapshot.getBoolean("partial") == unknown,
        "reported partial means missing facts, not untested capability");
    JSONObject permissions = calendarPermissions();
    booleanFact(
        snapshot,
        "calendar_read",
        permissions.getBoolean(Manifest.permission.READ_CALENDAR),
        "granted",
        "denied");
    booleanFact(
        snapshot,
        "calendar_write",
        permissions.getBoolean(Manifest.permission.WRITE_CALENDAR),
        "granted",
        "denied");
    booleanFact(
        snapshot,
        "network_permission",
        activity.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE)
            == PackageManager.PERMISSION_GRANTED,
        "granted",
        "denied");
    booleanFact(
        snapshot,
        "notifications_enabled",
        activity.getSystemService(NotificationManager.class).areNotificationsEnabled(),
        "on",
        "off");
    if (Build.VERSION.SDK_INT >= 31)
      booleanFact(
          snapshot,
          "exact_alarms",
          activity.getSystemService(AlarmManager.class).canScheduleExactAlarms(),
          "on",
          "off");
    else
      check(
          "not_applicable".equals(checkRow(snapshot, "exact_alarms").getString("state")),
          "older API has no independent exact-alarm grant");
    if (Build.VERSION.SDK_INT < 33)
      check(
          "not_applicable".equals(checkRow(snapshot, "notification_permission").getString("state")),
          "API31 does not invent runtime notification denial");
    booleanFact(
        snapshot,
        "device_locked",
        activity.getSystemService(KeyguardManager.class).isDeviceLocked(),
        "on",
        "off");
    booleanFact(
        snapshot,
        "keyguard_showing",
        activity.getSystemService(KeyguardManager.class).isKeyguardLocked(),
        "on",
        "off");
    booleanFact(
        snapshot,
        "user_unlocked",
        activity.getSystemService(UserManager.class).isUserUnlocked(),
        "on",
        "off");
    booleanFact(
        snapshot,
        "managed_profile",
        activity.getSystemService(UserManager.class).isManagedProfile(),
        "on",
        "off");
    booleanFact(
        snapshot,
        "battery_optimization_exempt",
        activity
            .getSystemService(PowerManager.class)
            .isIgnoringBatteryOptimizations(activity.getPackageName()),
        "on",
        "off");
    SharedPreferences preferences = activity.getPreferences(0);
    booleanFact(
        snapshot,
        "diagnostic_root_consent",
        preferences.getBoolean("rememberDiagnosticRoot", false),
        "on",
        "off");
    booleanFact(
        snapshot,
        "diagnostic_auto_screenshot",
        preferences.getBoolean("rememberDiagnosticRoot", false)
            && preferences.getBoolean("autoSendDiagnosticScreenshot", false),
        "on",
        "off");
    booleanFact(
        snapshot,
        "manual_shell_root_choice",
        preferences.getBoolean("phoneShellRoot", false),
        "on",
        "off");
    check(
        !snapshot.toString().toLowerCase(java.util.Locale.ROOT).contains("mika"),
        "snapshot never enumerates Mika configuration or packages");
    for (String id : new String[] {"root_actual", "model_service"}) {
      JSONObject row = checkRow(snapshot, id);
      check(
          "not_tested".equals(row.getString("state")) && row.isNull("value"),
          "default read does not claim actual execution: " + id);
    }
  }

  private void booleanFact(JSONObject snapshot, String id, boolean expected, String yes, String no)
      throws Exception {
    JSONObject actual = checkRow(snapshot, id);
    check(
        actual.get("value") instanceof Boolean
            && actual.getBoolean("value") == expected
            && (expected ? yes : no).equals(actual.getString("state")),
        "readiness agrees with independent Android fact: " + id);
  }

  private static JSONObject checkRow(JSONObject snapshot, String id) throws Exception {
    JSONArray checks = snapshot.getJSONArray("checks");
    for (int i = 0; i < checks.length(); i++)
      if (id.equals(checks.getJSONObject(i).getString("id"))) return checks.getJSONObject(i);
    throw new IllegalStateException("missing readiness field " + id);
  }

  private void waitReadiness(Object readiness) throws Exception {
    waitFor(
        () ->
            field(readiness, "sampling") == null
                && field(readiness, "latest") != null
                && body(readiness).length() > 80,
        "native readiness snapshot loaded");
    assertSnapshot((JSONObject) field(readiness, "latest"));
  }

  private String body(Object readiness) throws Exception {
    return ui(() -> ((TextView) field(readiness, "body")).getText().toString());
  }

  private void displayMode(boolean full) throws Exception {
    LocalAgentCalendarSmoke.chatOption(this, "设备工具");
    click("Agent 执行过程");
    click(full ? "full · 完整过程" : "summary · 摘要");
  }

  private void consentSearch() throws Exception {
    AtomicReference<AlertDialog> found = new AtomicReference<>();
    waitFor(
        () ->
            ui(
                () -> {
                  Object pending = field(field(chat, "tools"), "pending");
                  if (pending == null || !(field(pending, "dialog") instanceof AlertDialog))
                    return false;
                  AlertDialog dialog = (AlertDialog) field(pending, "dialog");
                  if (!dialog.isShowing()) return false;
                  check(
                      "search_installed_apps".equals(field(pending, "name")),
                      "only exact app-discovery consent requested");
                  found.set(dialog);
                  return true;
                }),
        "normal app discovery consent");
    ui(
        () -> {
          check(
              found.get().getButton(AlertDialog.BUTTON_POSITIVE).performClick(),
              "user explicitly approves package discovery");
          return null;
        });
  }

  private void awaitResponder(Thread thread, AtomicReference<Throwable> failure) throws Exception {
    thread.join(23000);
    check(!thread.isAlive(), "local model responder completed");
    if (failure.get() != null)
      throw new IllegalStateException("local HTTPS fixture", failure.get());
  }

  private static JSONObject lastMessage(JSONObject request) throws Exception {
    JSONArray all = request.getJSONArray("messages");
    return all.getJSONObject(all.length() - 1);
  }

  private static JSONObject definition(JSONObject request, String name) throws Exception {
    JSONArray all = request.getJSONArray("tools");
    for (int i = 0; i < all.length(); i++) {
      JSONObject function = all.getJSONObject(i).getJSONObject("function");
      if (name.equals(function.getString("name"))) return function;
    }
    throw new IllegalStateException("missing tool " + name);
  }

  private static JSONObject message(String role, String content) throws Exception {
    return new JSONObject().put("role", role).put("content", content);
  }

  private static JSONObject call(String id, String name, JSONObject arguments) throws Exception {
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
                                .put("name", name)
                                .put("arguments", arguments.toString()))));
  }

  private void addModel() throws Exception {
    Class<?> type =
        activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
    Constructor<?> constructor =
        type.getDeclaredConstructor(String.class, String.class, String.class);
    constructor.setAccessible(true);
    Object config =
        constructor.newInstance("https://127.0.0.1:" + server.getLocalPort(), "qa-readiness", KEY);
    Object profile =
        method(credentials, "saveProfile", String.class, String.class, type, boolean.class)
            .invoke(credentials, null, "QA 自检模型", config, true);
    ownedProfiles.add((String) field(profile, "id"));
  }

  private void submit(String question) throws Exception {
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(question);
          check(((View) field(chat, "send")).performClick(), "normal composer Send");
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
    check(ownedChats.add((String) field(chat, "sessionId")), "fresh owned chat");
  }

  private boolean running() throws Exception {
    return ui(() -> (Boolean) field(chat, "running"));
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private JSONArray transcript() throws Exception {
    return ui(() -> new JSONArray(field(chat, "transcript").toString()));
  }

  private String lastText() throws Exception {
    JSONArray rows = transcript();
    return rows.length() == 0 ? "" : rows.getJSONObject(rows.length() - 1).optString("text");
  }

  private List<?> profiles() throws Exception {
    return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
  }

  private void quiet(String why) throws Exception {
    server.setSoTimeout(300);
    try (Socket ignored = server.accept()) {
      throw new IllegalStateException("unexpected HTTP: " + why);
    } catch (SocketTimeoutException expected) {
      check(true, why);
    } finally {
      server.setSoTimeout(18000);
    }
  }

  private void cleanup() throws Exception {
    if (activity != null && "com.android.settings".equals(activePackage())) {
      getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
      waitFor(
          () -> "local.ai.anywhere".equals(activePackage()),
          "leave own Settings visit during cleanup");
    }
    if (chat != null) {
      if (fullKnown
          && (Boolean) method(activity, "showFullProcess").invoke(activity) != originalFull)
        displayMode(originalFull);
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            return null;
          });
    }
    if (credentials != null && !ownedProfiles.isEmpty()) {
      for (Object profile : profiles())
        check(
            ownedProfiles.contains(field(profile, "id"))
                && KEY.equals(field(field(profile, "config"), "apiKey")),
            "only owned synthetic profile can be removed");
      for (Object profile : new ArrayList<Object>(profiles()))
        method(credentials, "delete", String.class).invoke(credentials, field(profile, "id"));
    }
    if (chats != null && !ownedChats.isEmpty()) {
      for (String id : ownedChats)
        method(field(chat, "checkpoints"), "discard", String.class)
            .invoke(field(chat, "checkpoints"), id);
      JSONArray index = new JSONArray(chats.getString("index", "[]")), keep = new JSONArray();
      for (int i = 0; i < index.length(); i++)
        if (!ownedChats.contains(index.getString(i))) keep.put(index.getString(i));
      SharedPreferences.Editor edit = chats.edit().putString("index", keep.toString());
      for (String id : ownedChats) edit.remove("chat:" + id);
      if (previousChat == null || previousChat.isEmpty()) edit.remove("selected");
      else edit.putString("selected", previousChat);
      check(edit.commit(), "owned chats removed and prior selection restored");
    }
  }

  private void click(String label) throws Exception {
    long deadline = SystemClock.elapsedRealtime() + 12000;
    int direction =
        "查看自检与修复入口".equals(label)
            ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
    boolean reversed = false;
    do {
      ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
      AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow(), scroll = null;
      if (root != null) nodes.add(root);
      int visited = 0;
      while (!nodes.isEmpty() && visited++ < 1600) {
        AccessibilityNodeInfo item = nodes.remove();
        if (item.isVisibleToUser()
            && item.isScrollable()
            && "local.ai.anywhere".contentEquals(item.getPackageName())) scroll = item;
        boolean match = false;
        for (CharSequence value : new CharSequence[] {item.getText(), item.getContentDescription()})
          match |=
              item.isVisibleToUser()
                  && value != null
                  && (value.toString().equals(label) || value.toString().startsWith(label + "，"));
        if (match)
          for (int i = 0; item != null && i < 32; i++, item = item.getParent())
            if (item.isVisibleToUser()
                && item.isEnabled()
                && item.isClickable()
                && item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        if (item != null)
          for (int i = 0; i < item.getChildCount(); i++) {
            AccessibilityNodeInfo child = item.getChild(i);
            if (child != null) nodes.add(child);
          }
      }
      if (scroll != null && !scroll.performAction(direction) && !reversed) {
        direction =
            direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
        reversed = true;
      }
      SystemClock.sleep(70);
    } while (SystemClock.elapsedRealtime() < deadline);
    throw new IllegalStateException("missing clickable " + label);
  }

  private AccessibilityNodeInfo find(String label, boolean contains) {
    ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
    AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
    if (root != null) nodes.add(root);
    int count = 0;
    while (!nodes.isEmpty() && count++ < 1600) {
      AccessibilityNodeInfo item = nodes.remove();
      for (CharSequence text : new CharSequence[] {item.getText(), item.getContentDescription()})
        if (item.isVisibleToUser()
            && text != null
            && (contains ? text.toString().contains(label) : text.toString().equals(label)))
          return item;
      for (int i = 0; i < item.getChildCount(); i++) {
        AccessibilityNodeInfo child = item.getChild(i);
        if (child != null) nodes.add(child);
      }
    }
    return null;
  }

  private String activePackage() {
    AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
    return root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
  }

  private static String rendered(View view) {
    StringBuilder result = new StringBuilder();
    if (view instanceof TextView) result.append(((TextView) view).getText()).append('\n');
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
        result.append(rendered(((ViewGroup) view).getChildAt(i)));
    return result.toString();
  }

  private void stage(String value) {
    stage = value;
    Bundle status = new Bundle();
    status.putString("readiness_stage", value);
    sendStatus(1, status);
  }

  private void waitFor(Callable<Boolean> condition, String why) throws Exception {
    long until = SystemClock.elapsedRealtime() + 14000;
    do {
      if (condition.call()) {
        check(true, why);
        return;
      }
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < until);
    throw new IllegalStateException("timeout: " + why);
  }

  private <T> T ui(Callable<T> action) throws Exception {
    AtomicReference<T> result = new AtomicReference<>();
    AtomicReference<Exception> error = new AtomicReference<>();
    runOnMainSync(
        () -> {
          try {
            result.set(action.call());
          } catch (Exception failure) {
            error.set(failure);
          }
        });
    if (error.get() != null) throw error.get();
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
