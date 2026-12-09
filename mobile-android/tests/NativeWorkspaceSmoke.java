package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;

/**
 * Dedicated AVD, synthetic records only. No public URL, account, contact, file or model is used.
 */
public final class NativeWorkspaceSmoke extends Instrumentation {
  private Activity activity;
  private Object chat, miniStore, routineStore;
  private String chatId, previousChat, waterId, appId, routineId, timerId, stage = "guard";
  private String appName = "QA 小工具 " + UUID.randomUUID().toString().substring(0, 8);
  private SharedPreferences chats;
  private int checks, waterBefore;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  @Override
  public void onStart() {
    Bundle result = new Bundle();
    try {
      LocalAgentCalendarSmoke.guard(this);
      activity =
          startActivitySync(
              new Intent(Intent.ACTION_MAIN)
                  .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      chat = field(activity, "localAgentUi");
      chats = activity.getSharedPreferences("local_agent_chats", 0);
      previousChat = chats.getString("selected", "");
      check(
          !(Boolean) field(activity, "ready") && ((String) field(activity, "server")).isEmpty(),
          "isolated app has no real remote connection");
      Object credentials = field(chat, "credentials");
      Object snapshot = method(credentials, "snapshot").invoke(credentials);
      check(
          ((List<?>) field(snapshot, "profiles")).isEmpty(),
          "no model configuration is touched or used");
      miniStore =
          construct("MiniAppsStore", new Class<?>[] {File.class}, activity.getNoBackupFilesDir());
      routineStore =
          construct("RoutineStore", new Class<?>[] {File.class}, activity.getNoBackupFilesDir());
      waterBefore = records(water()).size();
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            method(chat, "newChat").invoke(chat);
            return null;
          });
      chatId = (String) field(chat, "sessionId");
      waterCommands();
      customForm();
      timerAndPriceCancel();
      jobRegistration();
      assistAndMedia();
      result.putBoolean("ok", true);
      result.putBoolean("native_water_write_query_undo", true);
      result.putBoolean("user_defined_fields_and_records", true);
      result.putBoolean("price_job_registered_and_restore_checked", true);
      result.putBoolean("no_public_page_or_model_requested", true);
      result.putBoolean("notification_delivery_not_tested", true);
    } catch (Throwable error) {
      result.putBoolean("ok", false);
      result.putString("stage", stage);
      for (int i = 0; error != null && i < 5; i++, error = error.getCause())
        result.putString("error_" + i, error.toString());
    } finally {
      try {
        cleanup();
        result.putBoolean("owned_cleanup", true);
      } catch (Exception e) {
        result.putBoolean("ok", false);
        result.putString("cleanup_error", e.toString());
      }
    }
    result.putInt("assertions", checks);
    finish(result.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private void waterCommands() throws Exception {
    stage = "natural water workspace request";
    send("给我做个喝水记录");
    await(
        () -> find(getUiAutomation().getRootInActiveWindow(), "添加记录") != null,
        "original natural request opens the actual water mini app");
    closeWorkspace("MiniAppsWorkspace");
    stage = "water preview cancellation";
    String history = field(chat, "history").toString();
    send("/喝水 321");
    click("关闭");
    check(records(water()).size() == waterBefore, "cancel preview does not record water");
    check(
        history.equals(field(chat, "history").toString()), "cancel leaves model history unchanged");
    stage = "water confirmed write";
    send("/喝水 321");
    click("确认记录");
    await(() -> records(water()).size() == waterBefore + 1, "record saved by actual chat UI");
    List<?> records = records(water());
    waterId = (String) field(records.get(records.size() - 1), "id");
    check(
        ((org.json.JSONObject)
                method(records.get(records.size() - 1), "values")
                    .invoke(records.get(records.size() - 1)))
            .getString("毫升")
            .equals("321"),
        "exact requested amount persisted");
    Object reopened =
        construct("MiniAppsStore", new Class<?>[] {File.class}, activity.getNoBackupFilesDir());
    check(
        records(method(reopened, "get", String.class).invoke(reopened, "water")).size()
            == waterBefore + 1,
        "independent reopened store sees record");
    stage = "water query";
    send("/喝水 查询");
    await(
        () -> field(chat, "transcript").toString().contains("今天已记录"),
        "query returns actual saved local report");
    check(
        history.equals(field(chat, "history").toString()),
        "water data not inserted into model history");
    send("这周喝了多少水？");
    await(
        () -> field(chat, "transcript").toString().contains("本周（"),
        "original weekly question returns saved local records");
    check(
        history.equals(field(chat, "history").toString()),
        "weekly records are not sent to model history");
    stage = "water explicit undo";
    send("/喝水 撤消");
    click("撤消这条记录");
    await(() -> records(water()).size() == waterBefore, "actual UI undo persisted");
    waterId = null;
  }

  private void customForm() throws Exception {
    stage = "natural custom schema remains editable and cancellable";
    int appCount = apps().size();
    send("给我做个读书记录，字段是书名、页数、是否读完");
    await(
        () -> find(getUiAutomation().getRootInActiveWindow(), "字段定义（每行一个）") != null,
        "natural custom-record request opens native schema preview");
    AccessibilityNodeInfo schema = find(getUiAutomation().getRootInActiveWindow(), "字段定义（每行一个）");
    check(
        schema.getText().toString().contains("书名:文字")
            && schema.getText().toString().contains("页数:数字")
            && schema.getText().toString().contains("是否读完:是非"),
        "natural schema has actual typed editable fields");
    click("取消");
    check(apps().size() == appCount, "cancel generated schema creates no app or record");
    stage = "native custom form";
    menu("本机小工具");
    click("新建小工具");
    fill("小工具名称", appName);
    fill("字段定义（每行一个）", "事项:文字\n数量:数字\n完成:是非");
    click("创建小工具");
    await(
        () -> {
          for (Object app : apps())
            if (appName.equals(field(app, "name"))) {
              appId = (String) field(app, "id");
              return true;
            }
          return false;
        },
        "user-created schema persisted");
    click("添加记录");
    fill("小工具字段：事项", "仅本机合成内容");
    fill("小工具字段：数量", "12.5");
    click("小工具字段：完成");
    click("保存记录");
    await(() -> records(app(appId)).size() == 1, "typed custom record saved");
    Object row = records(app(appId)).get(0);
    org.json.JSONObject values = (org.json.JSONObject) method(row, "values").invoke(row);
    check(
        values.getString("事项").equals("仅本机合成内容")
            && values.getString("数量").equals("12.5")
            && values.getBoolean("完成"),
        "text number boolean values are exact");
    click("撤消上一条");
    click("撤消这条记录");
    await(() -> records(app(appId)).isEmpty(), "custom undo uses real stored record");
    click("删除小工具");
    click("删除小工具");
    await(
        () -> {
          for (Object a : apps()) if (appId.equals(field(a, "id"))) return false;
          return true;
        },
        "explicit delete removes only custom app");
    appId = null;
    closeWorkspace("MiniAppsWorkspace");
  }

  private void timerAndPriceCancel() throws Exception {
    stage = "timer and price cancelled forms";
    Class<?> reminders = type("LocalAgentReminders");
    int remindersBefore =
        ((List<?>) staticMethod(reminders, "list", Context.class).invoke(null, activity)).size();
    int pricesBefore = ((List<?>) method(routineStore, "list").invoke(routineStore)).size();
    menu("本机小工具");
    click("定时与价格提醒");
    click("新建倒计时");
    fill("倒计时名称", "QA 不应保存");
    click("取消");
    check(
        ((List<?>) staticMethod(reminders, "list", Context.class).invoke(null, activity)).size()
            == remindersBefore,
        "cancel countdown creates no alarm data");
    click("新建倒计时");
    fill("倒计时名称", appName + " 倒计时");
    fill("分钟（1 至 10080）", "1");
    click("开始倒计时");
    await(
        () -> {
          List<?> entries =
              (List<?>) staticMethod(reminders, "list", Context.class).invoke(null, activity);
          for (Object entry : entries)
            if ((appName + " 倒计时").equals(field(entry, "title"))) {
              timerId = (String) field(entry, "id");
              return (Long) field(entry, "at") > System.currentTimeMillis();
            }
          return false;
        },
        "explicit countdown confirmation creates a real future local alarm");
    click(appName + " 倒计时");
    click("取消提醒");
    await(
        () ->
            ((List<?>) staticMethod(reminders, "list", Context.class).invoke(null, activity)).size()
                == remindersBefore,
        "actual reminder UI cancels the new countdown before it fires");
    timerId = null;
    click("关闭");
    click("新建降价提醒");
    fill("公开商品 HTTPS 网址", "https://product.example.invalid/test-only");
    click("按金额下降（页面币种）");
    fill("相对基准下降金额，例如 50", "50");
    click("取消");
    check(
        ((List<?>) method(routineStore, "list").invoke(routineStore)).size() == pricesBefore,
        "price form creates no record and needs separate fetch/confirm");
    closeWorkspace("MiniAppsWorkspace");
    send("监控价格 https://product.example.invalid/test-only 下降50元提醒我");
    await(
        () -> find(getUiAutomation().getRootInActiveWindow(), "按金额下降（页面币种）") != null,
        "natural price request opens a fixed native amount preview");
    check(
        find(getUiAutomation().getRootInActiveWindow(), "按金额下降（页面币种）").isChecked(),
        "50 yuan selects amount rather than percent");
    click("取消");
    check(
        ((List<?>) method(routineStore, "list").invoke(routineStore)).size() == pricesBefore,
        "natural price preview does not fetch or schedule before explicit actions");
    send("这件降价超过50块告诉我");
    await(
        () -> find(getUiAutomation().getRootInActiveWindow(), "超过该降幅才提醒（不含刚好相等）") != null,
        "original unspecified-product request opens a form");
    check(
        find(getUiAutomation().getRootInActiveWindow(), "超过该降幅才提醒（不含刚好相等）").isChecked(),
        "strict greater-than intent visible before confirmation");
    AccessibilityNodeInfo address =
        find(getUiAutomation().getRootInActiveWindow(), "公开商品 HTTPS 网址");
    check(
        address != null
            && (address.isShowingHintText()
                || address.getText() == null
                || address.getText().length() == 0),
        "missing product URL is not invented");
    click("取消");
  }

  private void jobRegistration() throws Exception {
    stage = "Android persisted price schedule and cancel";
    check(
        ((List<?>) method(routineStore, "list").invoke(routineStore)).isEmpty(),
        "no preexisting price condition to alter");
    Object price =
        construct(
            "PricePageReader$Price",
            new Class<?>[] {String.class, String.class, String.class},
            "QA 定时条件 " + appName,
            "CNY",
            "100");
    Object rule =
        method(
                routineStore,
                "create",
                String.class,
                type("PricePageReader$Price"),
                String.class,
                String.class,
                int.class,
                long.class)
            .invoke(
                routineStore,
                "https://product.example.invalid/test-only",
                price,
                "amount",
                "50",
                60,
                System.currentTimeMillis());
    routineId = (String) field(rule, "id");
    check(
        method(rule, "threshold").invoke(rule).equals("50"),
        "Android persisted amount condition uses baseline minus exactly 50");
    Class<?> scheduler = type("RoutineScheduler");
    staticMethod(scheduler, "sync", Context.class).invoke(null, activity);
    Field jobId = scheduler.getDeclaredField("JOB");
    jobId.setAccessible(true);
    int job = jobId.getInt(null);
    JobInfo info = activity.getSystemService(JobScheduler.class).getPendingJob(job);
    check(
        info != null
            && info.isPersisted()
            && info.isPeriodic()
            && info.getIntervalMillis() >= 900000,
        "actual Android persisted periodic job registered");
    check(
        info.getService().getClassName().equals("local.ai.anywhere.RoutineJobService"),
        "only fixed price service is scheduled");
    Object receiver = construct("RoutineScheduler", new Class<?>[] {});
    staticMethod(scheduler, "onReceive", Context.class, Intent.class)
        .invoke(receiver, activity, new Intent(Intent.ACTION_BOOT_COMPLETED));
    check(
        activity.getSystemService(JobScheduler.class).getPendingJob(job) != null,
        "restore keeps same fixed pending job");
    staticMethod(scheduler, "setEnabled", Context.class, String.class, boolean.class)
        .invoke(null, activity, routineId, false);
    check(
        activity.getSystemService(JobScheduler.class).getPendingJob(job) == null,
        "explicit pause cancels the only platform job");
    Object observation =
        method(
                routineStore,
                "observe",
                type("RoutineStore$Entry"),
                type("PricePageReader$Price"),
                String.class,
                long.class)
            .invoke(routineStore, rule, price, null, System.currentTimeMillis());
    check(
        !(Boolean) field(observation, "saved") && !(Boolean) field(observation, "notify"),
        "paused condition ignores an earlier in-flight result");
    staticMethod(scheduler, "remove", Context.class, String.class)
        .invoke(null, activity, routineId);
    routineId = null;
    check(
        ((List<?>) method(routineStore, "list").invoke(routineStore)).isEmpty(),
        "owned price fixture removed");
  }

  private void assistAndMedia() throws Exception {
    stage = "assist selected text preview cancellation";
    String history = field(chat, "history").toString();
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText("QA 保留的原草稿");
          return null;
        });
    menu("助理与研究");
    click("总结所选聊天文字");
    fill("群聊或资料名称", "合成会议");
    fill("粘贴或修改本次选中的文字", "只在本机编辑，取消不发送。");
    click("取消");
    check(
        draft().equals("QA 保留的原草稿") && history.equals(field(chat, "history").toString()),
        "cancel selected-source preview preserves draft and history");
    closeWorkspace("AssistWorkspace");
    stage = "file production modes without upload";
    menu("文件与媒体制作");
    for (String mode : new String[] {"录音转写与纪要", "截图表格导出 Excel", "修改所选照片", "Seedance 生成视频"})
      click(mode);
    click("核对并开始");
    Object media = ownedWorkspace("NativeMediaWorkspace");
    check(
        field(media, "token") == null && field(media, "source") == null,
        "missing chosen source/service never launches upload");
    click("保留并返回");
    check(
        draft().equals("QA 保留的原草稿") && history.equals(field(chat, "history").toString()),
        "visiting independent workspaces does not submit chat");
    stage = "phone form cancel without contacts or dialing";
    menu("电话和手机数据");
    click("SIM 拨号");
    fill("联系人姓名或号码", "QA 不查通讯录");
    click("取消");
    check(
        draft().equals("QA 保留的原草稿") && history.equals(field(chat, "history").toString()),
        "phone form cancellation does not submit or replace chat");
    stage = "conversation sandbox menu";
    menu("对话 Linux 沙箱");
    Object sandbox = ownedWorkspace("OfflineLinuxWorkspace");
    check(field(sandbox, "dialog") != null, "native sandbox window opens for current chat");
    click("关闭");
    await(() -> field(sandbox, "dialog") == null, "closing sandbox destroys its owned window");
    check(
        draft().equals("QA 保留的原草稿") && history.equals(field(chat, "history").toString()),
        "opening independent sandbox does not submit chat");
  }

  private Object ownedWorkspace(String simple) throws Exception {
    Object workspaces = field(activity, "workspaces");
    for (Field f : workspaces.getClass().getDeclaredFields())
      if (f.getType().getSimpleName().equals(simple)) {
        f.setAccessible(true);
        return f.get(workspaces);
      }
    throw new IllegalStateException("missing integrated workspace " + simple);
  }

  private void closeWorkspace(String simple) throws Exception {
    Object workspace = ownedWorkspace(simple);
    ui(
        () -> {
          method(workspace, "close").invoke(workspace);
          return null;
        });
  }

  private void menu(String name) throws Exception {
    click("设备工具");
    click(name);
  }

  private void send(String text) throws Exception {
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(text);
          check(((View) field(chat, "send")).performClick(), "actual composer send clicked");
          return null;
        });
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private Object water() throws Exception {
    return app("water");
  }

  private Object app(String id) throws Exception {
    return method(miniStore, "get", String.class).invoke(miniStore, id);
  }

  private List<?> apps() throws Exception {
    return (List<?>) method(miniStore, "list").invoke(miniStore);
  }

  private List<?> records(Object app) throws Exception {
    return (List<?>) field(app, "records");
  }

  private void cleanup() throws Exception {
    if (activity != null)
      ui(
          () -> {
            Object workspaces = field(activity, "workspaces");
            method(workspaces, "close").invoke(workspaces);
            return null;
          });
    if (chat != null)
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            return null;
          });
    if (waterId != null) {
      List<?> all = records(water());
      if (all.isEmpty() || !waterId.equals(field(all.get(all.size() - 1), "id")))
        throw new IllegalStateException("Water record ownership changed; retained");
      method(miniStore, "undo", String.class, String.class).invoke(miniStore, "water", waterId);
    }
    if (appId != null) {
      Object app = app(appId);
      if (!appName.equals(field(app, "name")))
        throw new IllegalStateException("Custom app ownership mismatch");
      method(miniStore, "delete", String.class).invoke(miniStore, appId);
    }
    if (routineId != null)
      staticMethod(type("RoutineScheduler"), "remove", Context.class, String.class)
          .invoke(null, activity, routineId);
    if (timerId != null) {
      Class<?> reminders = type("LocalAgentReminders");
      List<?> entries =
          (List<?>) staticMethod(reminders, "list", Context.class).invoke(null, activity);
      for (Object entry : entries)
        if (timerId.equals(field(entry, "id"))) {
          if (!(appName + " 倒计时").equals(field(entry, "title")))
            throw new IllegalStateException("Countdown ownership changed");
          staticMethod(reminders, "remove", Context.class, String.class)
              .invoke(null, activity, timerId);
        }
    }
    if (chatId != null) {
      Object checkpoints = field(chat, "checkpoints");
      method(checkpoints, "discard", String.class).invoke(checkpoints, chatId);
      JSONArray ids = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
      for (int i = 0; i < ids.length(); i++)
        if (!chatId.equals(ids.getString(i))) kept.put(ids.getString(i));
      SharedPreferences.Editor edit =
          chats.edit().putString("index", kept.toString()).remove("chat:" + chatId);
      if (previousChat.isEmpty()) edit.remove("selected");
      else edit.putString("selected", previousChat);
      check(edit.commit(), "only owned synthetic chat removed");
    }
  }

  private void click(String label) throws Exception {
    long end = SystemClock.elapsedRealtime() + 9000;
    while (SystemClock.elapsedRealtime() < end) {
      AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow(),
          hit = find(root, label);
      while (hit != null) {
        if (hit.isClickable()
            && hit.isVisibleToUser()
            && hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
          SystemClock.sleep(100);
          return;
        }
        hit = hit.getParent();
      }
      AccessibilityNodeInfo scroll = find(root, null);
      if (scroll != null) scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
      SystemClock.sleep(100);
    }
    throw new IllegalStateException("missing native control " + label);
  }

  private void fill(String label, String value) throws Exception {
    long end = SystemClock.elapsedRealtime() + 6000;
    while (SystemClock.elapsedRealtime() < end) {
      AccessibilityNodeInfo hit = find(getUiAutomation().getRootInActiveWindow(), label);
      if (hit != null) {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        if (hit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return;
      }
      SystemClock.sleep(80);
    }
    throw new IllegalStateException("missing editable field " + label);
  }

  private static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String label) {
    if (root == null) return null;
    ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
    queue.add(root);
    int visits = 0;
    while (!queue.isEmpty() && visits++ < 2000) {
      AccessibilityNodeInfo n = queue.remove();
      String text = String.valueOf(n.getText()),
          desc = String.valueOf(n.getContentDescription()),
          hint = String.valueOf(n.getHintText());
      if (n.isVisibleToUser()
          && (label == null
              ? n.isScrollable()
              : label.equals(text)
                  || label.equals(desc)
                  || label.equals(hint)
                  || desc.startsWith(label + "，"))) return n;
      for (int i = 0; i < n.getChildCount(); i++) {
        AccessibilityNodeInfo c = n.getChild(i);
        if (c != null) queue.add(c);
      }
    }
    return null;
  }

  private void await(Callable<Boolean> test, String label) throws Exception {
    long end = SystemClock.elapsedRealtime() + 10000;
    do {
      if (test.call()) {
        check(true, label);
        return;
      }
      SystemClock.sleep(75);
    } while (SystemClock.elapsedRealtime() < end);
    throw new IllegalStateException("timeout: " + label);
  }

  private <T> T ui(Callable<T> action) throws Exception {
    AtomicReference<T> value = new AtomicReference<>();
    AtomicReference<Exception> error = new AtomicReference<>();
    runOnMainSync(
        () -> {
          try {
            value.set(action.call());
          } catch (Exception e) {
            error.set(e);
          }
        });
    if (error.get() != null) throw error.get();
    return value.get();
  }

  private Class<?> type(String simple) throws Exception {
    return activity.getClassLoader().loadClass("local.ai.anywhere." + simple);
  }

  private Object construct(String simple, Class<?>[] signature, Object... args) throws Exception {
    Constructor<?> c = type(simple).getDeclaredConstructor(signature);
    c.setAccessible(true);
    return c.newInstance(args);
  }

  private static Object field(Object owner, String name) throws Exception {
    Field f = owner.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(owner);
  }

  private static Method method(Object owner, String name, Class<?>... args) throws Exception {
    return staticMethod(owner.getClass(), name, args);
  }

  private static Method staticMethod(Class<?> type, String name, Class<?>... args)
      throws Exception {
    Method m = type.getDeclaredMethod(name, args);
    m.setAccessible(true);
    return m;
  }

  private void check(boolean value, String why) {
    if (!value) throw new IllegalStateException(why);
    checks++;
  }
}
