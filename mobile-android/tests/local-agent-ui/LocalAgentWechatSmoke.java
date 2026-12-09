package local.ai.anywhere.qa;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real ordinary accessibility against an explicitly synthetic, separate-UID, no-network package.
 */
public final class LocalAgentWechatSmoke extends Instrumentation {
  private Uri fixture;
  private String sender = "wechat", targetPackage = "com.tencent.mm";
  private boolean sharedService;
  private static final String RECIPIENT = "隔离联系人甲",
      BODY = "隔离消息，六点到。",
      DRAFT = "操作期间另写的草稿。",
      KEY = "synthetic-wechat-no-model-request";
  private final Set<String> ownedChats = new LinkedHashSet<>(),
      ownedProfiles = new LinkedHashSet<>();
  private Activity activity;
  private Object chat, controller, credentials;
  private SharedPreferences chats;
  private String previousChat, nonce, stage = "guard", mode = "all";
  private int assertions, confirmed, attempted;
  private boolean fixtureOwned;
  private ServerSocket trap;
  private final JSONObject outcomes = new JSONObject();

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    if (args != null) {
      mode = args.getString("wechat", "all");
      sender = args.getString("sender", "wechat");
      sharedService = "shared".equals(args.getString("service"));
    }
    if ("qq".equals(sender)) targetPackage = "com.tencent.mobileqq";
    else if ("generic".equals(sender)) targetPackage = "local.ai.anywhere.syntheticmessenger";
    else if (!"wechat".equals(sender))
      throw new IllegalArgumentException("Unknown synthetic sender");
    fixture = Uri.parse("content://" + targetPackage + ".aia-isolated-fixture");
    start();
  }

  @Override
  public void onStart() {
    Bundle report = new Bundle();
    try {
      LocalAgentCalendarSmoke.guard(this);
      // Ordinary accessibility must remain enabled while the test observes visible widgets.
      getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
      check(
          "aia-isolated-wechat-fixture-1"
              .equals(
                  getTargetContext()
                      .getPackageManager()
                      .getPackageInfo(targetPackage, 0)
                      .versionName),
          "expected isolated fixture version");
      check(
          getTargetContext().getPackageManager().checkSignatures("local.ai.anywhere", targetPackage)
              == android.content.pm.PackageManager.SIGNATURE_MATCH,
          "synthetic fixture signature agrees with this QA build");
      activity =
          startActivitySync(
              new Intent(Intent.ACTION_MAIN)
                  .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      chat = field(activity, "localAgentUi");
      controller = field(activity, "wechatMessages");
      credentials = field(chat, "credentials");
      chats = activity.getSharedPreferences("local_agent_chats", 0);
      previousChat = chats.getString("selected", "");
      check(
          !(Boolean) field(activity, "ready")
              && ((String) field(activity, "server")).isEmpty()
              && profiles().isEmpty(),
          "no real account or model is replaced");
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            return null;
          });
      trap = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
      trap.setSoTimeout(200);
      if ("disabled".equals(mode)) disabled();
      else {
        Class<?> service =
            activity
                .getClassLoader()
                .loadClass("local.ai.anywhere.WechatMessageAccessibilityService");
        Method available = service.getDeclaredMethod("availableForPackage", String.class);
        available.setAccessible(true);
        rebindAfterInstrumentationStart();
        waitFor(
            () -> (Boolean) available.invoke(null, targetPackage),
            10000,
            "actual accessibility service connected");
        scenario("positive", false);
        if (!"positive".equals(mode)) {
          addModelTrap();
          scenario("positive", true);
          scenario("ambiguous", false);
          scenario("group", false);
          if ("wechat".equals(sender)) {
            scenario("disabled_duplicate", false);
            scenario("truncated", false);
            scenario("draft", false);
            scenario("wrong_title", false);
            scenario("unconfirmed", false);
          }
          if ("generic".equals(sender)) scenario("unrecognized", false);
          packageBoundary();
          cancelled();
        }
      }
      quiet();
      report.putBoolean("ok", true);
      report.putString("outcomes", outcomes.toString());
      report.putBoolean("synthetic_only_no_network_permission", true);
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
      if (trap != null)
        try {
          trap.close();
        } catch (Exception ignored) {
        }
    }
    report.putInt("assertions", assertions);
    report.putInt("synthetic_confirmed", confirmed);
    report.putInt("synthetic_send_clicks", attempted);
    report.putInt("model_requests", 0);
    report.putString("wechat", mode);
    report.putString("sender", sender);
    report.putBoolean("shared_service", sharedService);
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private void disabled() throws Exception {
    stage("disabled service keeps explicit draft");
    newChat();
    begin("positive");
    String history = field(chat, "history").toString();
    submit(false);
    waitFor(() -> ui(() -> field(controller, "setup") != null), 5000, "setup explanation visible");
    click("保留草稿");
    check(
        status().getInt("launches") == 0 && status().getInt("send_clicks") == 0,
        "disabled service does not open fixture or click send");
    check(
        command().equals(draft()) && history.equals(field(chat, "history").toString()),
        "disabled path preserves command and model history");
    quiet();
  }

  private void rebindAfterInstrumentationStart() throws Exception {
    // Android force-stops the target when instrumentation starts, killing a pre-bound service.
    // The outer dedicated-AVD wrapper journals/restores this exact setting. Rebind only after
    // the ordinary target Activity exists; no shell identity is retained for sender execution.
    String key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    String component =
        "local.ai.anywhere/local.ai.anywhere."
            + ("wechat".equals(sender) && !sharedService
                ? "WechatMessageAccessibilityService"
                : "ChatMessageAccessibilityService");
    String before = android.provider.Settings.Secure.getString(activity.getContentResolver(), key);
    check(
        before != null && java.util.Arrays.asList(before.split(":")).contains(component),
        "wrapper enabled only the intended fixture service");
    List<String> other = new ArrayList<>(java.util.Arrays.asList(before.split(":")));
    other.remove(component);
    UiAutomation automation =
        getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
    automation.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS);
    try {
      check(
          android.provider.Settings.Secure.putString(
              activity.getContentResolver(), key, String.join(":", other)),
          "test lifecycle releases killed accessibility binding");
      SystemClock.sleep(350);
      check(
          android.provider.Settings.Secure.putString(activity.getContentResolver(), key, before),
          "test lifecycle requests ordinary service rebind");
    } finally {
      automation.dropShellPermissionIdentity();
    }
  }

  private void scenario(String name, boolean newDraft) throws Exception {
    stage(name + (newDraft ? " with configured model and new draft" : ""));
    newChat();
    begin(name);
    String history = field(chat, "history").toString();
    submit(newDraft);
    if ("positive".equals(name) && !newDraft)
      ui(
          () -> {
            ((View) field(chat, "send")).performClick();
            return null;
          });
    if ("positive".equals(name)) {
      waitFor(
          () ->
              ui(
                  () -> {
                    Object op = field(controller, "active");
                    return op != null && field(op, "call") != null;
                  }),
          7000,
          "native service call started");
      AccessibilityService service =
          ui(
              () ->
                  (AccessibilityService)
                      field(field(field(controller, "active"), "call"), "service"));
      check(
          service
              .getClass()
              .getSimpleName()
              .equals(
                  "wechat".equals(sender) && !sharedService
                      ? "WechatMessageAccessibilityService"
                      : "ChatMessageAccessibilityService"),
          "actual call uses the intended enabled service");
      String[] packages = service.getServiceInfo().packageNames;
      check(
          packages != null && packages.length == 1 && targetPackage.equals(packages[0]),
          "ordinary service listens to only the exact requested package");
    }
    waitFor(
        () ->
            ui(
                () -> {
                  Object op = field(controller, "active");
                  return op != null && field(op, "result") != null;
                }),
        37000,
        "service reaches a bounded terminal result");
    Object result = ui(() -> field(field(controller, "active"), "result"));
    String statusName = field(result, "status").toString(), text = (String) field(result, "text");
    Bundle receipt = status();
    int sends = receipt.getInt("send_clicks");
    Bundle observation = new Bundle();
    observation.putString("wechat_result_status", statusName);
    observation.putString("wechat_result_text", text);
    observation.putInt("wechat_send_clicks", sends);
    observation.putInt("wechat_contact_clicks", receipt.getInt("contact_clicks"));
    if ("positive".equals(name) && !"SENT_IN_UI".equals(statusName))
      observation.putString("synthetic_visible_tree", syntheticTree());
    sendStatus(1, observation);
    check(
        receipt.getInt("decoy_clicks") == 0,
        "chat message named Send is never clicked as the composer button");
    attempted += sends;
    check(
        targetPackage.equals(receipt.getString("package")),
        "separate receiving package equals explicit target");
    if ("unrecognized".equals(name))
      check(receipt.getInt("search_clicks") == 0, "unrecognized screen has zero guessed clicks");
    else {
      check(
          RECIPIENT.equals(receipt.getString("query")),
          "ordinary service writes exact recipient into actual search field");
      check(receipt.getInt("search_clicks") == 1, "one visible search click");
    }
    check(
        receipt.getInt("launches") == 1,
        "duplicate human submit does not launch a second operation");
    if ("positive".equals(name)) {
      check("SENT_IN_UI".equals(statusName), "new right-side bubble and cleared editor observed");
      check(
          sends == 1 && BODY.equals(receipt.getString("sent_text")),
          "one exact-body send button click");
      check(receipt.getInt("contact_clicks") == 1, "one exact recipient chosen");
      confirmed++;
    } else if ("unconfirmed".equals(name)) {
      check(
          "SEND_UNCONFIRMED".equals(statusName) && sends == 1,
          "attempt without new bubble stays unconfirmed and is not retried");
    } else {
      check(
          "NOT_SENT".equals(statusName) && sends == 0,
          "ambiguous or mismatched visible UI cannot send");
      if ("ambiguous".equals(name)
          || "disabled_duplicate".equals(name)
          || "truncated".equals(name)
          || "group".equals(name))
        check(receipt.getInt("contact_clicks") == 0, "unsafe contact section is not selected");
      if ("draft".equals(name))
        check(
            "合成原有草稿，请保留".equals(receipt.getString("typed")),
            "existing recipient draft not overwritten");
    }
    returnToApp();
    waitFor(
        () -> ui(() -> (Boolean) field(field(controller, "active"), "delivered")),
        5000,
        "result delivered only after original app returns");
    check(
        history.equals(field(chat, "history").toString()),
        "recipient, body and receipt do not enter model history");
    check(
        (newDraft ? DRAFT : ("positive".equals(name) ? "" : command())).equals(draft()),
        "successful original command clears but new or failed draft remains");
    JSONArray transcript = (JSONArray) field(chat, "transcript");
    check(
        transcript.length() >= 2
            && transcript.toString().contains(command())
            && transcript.toString().contains(text),
        "explicit outcome is saved in original local transcript");
    check(!text.contains("已送达"), "visible result does not claim recipient delivery");
    click("知道了");
    quiet();
    outcomes.put(
        name + (newDraft ? "_model_configured" : ""),
        new JSONObject()
            .put("status", statusName)
            .put("send_clicks", sends)
            .put("contact_clicks", receipt.getInt("contact_clicks")));
  }

  private void cancelled() throws Exception {
    stage("closing owner cancels without a send");
    newChat();
    begin("missing");
    String history = field(chat, "history").toString();
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(command());
          ((View) field(chat, "send")).performClick();
          method(chat, "close").invoke(chat);
          return null;
        });
    SystemClock.sleep(700);
    returnToApp();
    check(
        status().getInt("send_clicks") == 0 && status().getInt("contact_clicks") == 0,
        "closing originating chat permits no contact or send click");
    ui(
        () -> {
          method(chat, "open").invoke(chat);
          return null;
        });
    check(
        history.equals(field(chat, "history").toString()),
        "cancelled sender does not mutate model history");
    quiet();
  }

  private void packageBoundary() throws Exception {
    stage("different foreground package stops the operation");
    newChat();
    begin("missing");
    submit(false);
    waitFor(
        () -> RECIPIENT.equals(status().getString("query")),
        7000,
        "target search active before foreign window");
    ui(
        () -> {
          activity.startActivity(
              new Intent(Intent.ACTION_MAIN)
                  .setClassName(
                      "local.ai.anywhere.localagentqa",
                      "local.ai.anywhere.qa.HandoffFixtureActivity")
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          return null;
        });
    waitFor(
        () -> "local.ai.anywhere.localagentqa".equals(activePackage()),
        5000,
        "separate QA app actually foreground");
    waitFor(
        () -> ui(() -> field(field(controller, "active"), "result") != null),
        7000,
        "foreign package ends rather than redirects the request");
    Object result = ui(() -> field(field(controller, "active"), "result"));
    check(
        "NOT_SENT".equals(field(result, "status").toString())
            && status().getInt("send_clicks") == 0
            && status().getInt("contact_clicks") == 0,
        "another package receives no guessed contact or send action");
    returnToApp();
    click("知道了");
    quiet();
  }

  private String command() {
    return "generic".equals(sender)
        ? "用" + targetPackage + "给" + RECIPIENT + "发消息说" + BODY
        : "给" + RECIPIENT + ("qq".equals(sender) ? "发QQ说" : "发微信说") + BODY;
  }

  private void submit(boolean newDraft) throws Exception {
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(command());
          check(
              ((View) field(chat, "send")).performClick(),
              "actual normal chat send control clicked");
          if (newDraft) ((EditText) field(chat, "input")).setText(DRAFT);
          return null;
        });
  }

  private void newChat() throws Exception {
    ui(
        () -> {
          method(chat, "newChat").invoke(chat);
          return null;
        });
    check(ownedChats.add((String) field(chat, "sessionId")), "new owned chat");
  }

  private void begin(String scenario) {
    nonce = UUID.randomUUID().toString().replace("-", "");
    Bundle args = new Bundle();
    args.putString("scenario", scenario);
    args.putString("recipient", RECIPIENT);
    activity.getContentResolver().call(fixture, "begin", nonce, args);
    fixtureOwned = true;
  }

  private Bundle status() {
    return activity.getContentResolver().call(fixture, "status", nonce, null);
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private void returnToApp() throws Exception {
    for (int i = 0; i < 4 && !"local.ai.anywhere".equals(activePackage()); i++) {
      getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
          .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
      SystemClock.sleep(200);
    }
    waitFor(
        () -> "local.ai.anywhere".equals(activePackage()),
        5000,
        "normal Back returns to original application");
  }

  private String activePackage() {
    AccessibilityNodeInfo root =
        getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .getRootInActiveWindow();
    try {
      return root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
    } finally {
      if (root != null) root.recycle();
    }
  }

  private String syntheticTree() {
    AccessibilityNodeInfo root =
        getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .getRootInActiveWindow();
    if (root == null || !targetPackage.contentEquals(root.getPackageName()))
      return "fixture not foreground";
    StringBuilder out = new StringBuilder();
    appendNode(root, out, 0);
    return out.toString();
  }

  private void appendNode(AccessibilityNodeInfo node, StringBuilder out, int depth) {
    if (depth > 16 || out.length() > 9000) return;
    android.graphics.Rect bounds = new android.graphics.Rect();
    node.getBoundsInScreen(bounds);
    for (int i = 0; i < depth; i++) out.append(' ');
    out.append(node.getClassName())
        .append(" text=")
        .append(node.getText())
        .append(" desc=")
        .append(node.getContentDescription())
        .append(" click=")
        .append(node.isClickable())
        .append(" visible=")
        .append(node.isVisibleToUser())
        .append(" bounds=")
        .append(bounds)
        .append('\n');
    for (int i = 0; i < node.getChildCount(); i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child != null) {
        appendNode(child, out, depth + 1);
        child.recycle();
      }
    }
  }

  private void addModelTrap() throws Exception {
    Class<?> type =
        activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
    Constructor<?> c = type.getDeclaredConstructor(String.class, String.class, String.class);
    c.setAccessible(true);
    Object config =
        c.newInstance("https://127.0.0.1:" + trap.getLocalPort(), "qa-wechat-never-called", KEY);
    Object profile =
        method(credentials, "saveProfile", String.class, String.class, type, boolean.class)
            .invoke(credentials, null, "QA 微信本地拦截", config, true);
    ownedProfiles.add((String) field(profile, "id"));
  }

  private List<?> profiles() throws Exception {
    return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
  }

  private void quiet() throws Exception {
    try (Socket ignored = trap.accept()) {
      throw new IllegalStateException("Native sender unexpectedly contacted model endpoint");
    } catch (SocketTimeoutException expected) {
      check(true, "no model or remote request");
    }
  }

  private void cleanup() throws Exception {
    if (controller != null)
      ui(
          () -> {
            method(controller, "close").invoke(controller);
            return null;
          });
    if (activity != null && targetPackage.equals(activePackage())) returnToApp();
    if (chat != null)
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            return null;
          });
    if (fixtureOwned) activity.getContentResolver().call(fixture, "clear", nonce, null);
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
      check(edit.commit(), "only owned chats removed and previous selection restored");
    }
  }

  private void click(String label) throws Exception {
    waitFor(
        () -> {
          ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
          AccessibilityNodeInfo root =
              getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                  .getRootInActiveWindow();
          if (root != null) q.add(root);
          int n = 0;
          while (!q.isEmpty() && n++ < 1200) {
            AccessibilityNodeInfo node = q.remove();
            if (node.isVisibleToUser()
                && (label.contentEquals(node.getText() == null ? "" : node.getText())
                    || label.contentEquals(
                        node.getContentDescription() == null
                            ? ""
                            : node.getContentDescription()))) {
              for (AccessibilityNodeInfo a = node; a != null; a = a.getParent())
                if (a.isClickable()
                    && a.isEnabled()
                    && a.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
              AccessibilityNodeInfo child = node.getChild(i);
              if (child != null) q.add(child);
            }
          }
          return false;
        },
        7000,
        "click visible " + label);
  }

  private void stage(String value) {
    stage = value;
    Bundle report = new Bundle();
    report.putString("wechat_stage", value);
    sendStatus(1, report);
  }

  private void check(boolean value, String reason) {
    if (!value) throw new IllegalStateException(reason);
    assertions++;
  }

  private void waitFor(Callable<Boolean> condition, long timeout, String reason) throws Exception {
    long until = SystemClock.elapsedRealtime() + timeout;
    do {
      if (condition.call()) {
        check(true, reason);
        return;
      }
      SystemClock.sleep(70);
    } while (SystemClock.elapsedRealtime() < until);
    throw new IllegalStateException("timeout: " + reason);
  }

  private <T> T ui(Callable<T> action) throws Exception {
    AtomicReference<T> result = new AtomicReference<>();
    AtomicReference<Exception> error = new AtomicReference<>();
    runOnMainSync(
        () -> {
          try {
            result.set(action.call());
          } catch (Exception e) {
            error.set(e);
          }
        });
    if (error.get() != null) throw error.get();
    return result.get();
  }

  private static Object field(Object owner, String name) throws Exception {
    Field field = owner.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(owner);
  }

  private static Method method(Object owner, String name, Class<?>... args) throws Exception {
    Method method = owner.getClass().getDeclaredMethod(name, args);
    method.setAccessible(true);
    return method;
  }
}
