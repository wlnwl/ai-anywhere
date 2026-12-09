package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Actual native selection -> isolated TLS summary; no contacts, message app or remote account. */
public final class AssistSummarySmoke extends Instrumentation {
  private static final String KEY = "assist-summary-fixture-only", MARKER = "QA_VISIBLE_TODAY_42";
  private Activity activity, summary;
  private Object chat, credentials;
  private String ownerProfile, ownerChat, selected;
  private int checks, requests;
  private String stage = "guard";
  private boolean screenMode, roleChanged, externalRole;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    externalRole = args != null && "screen-preauthorized".equals(args.getString("summary"));
    screenMode = externalRole || args != null && "screen".equals(args.getString("summary"));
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
      verifyCaptureReplacement();
      check(
          ((List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles"))
              .isEmpty(),
          "no real model profile");
      check(
          !(Boolean) field(activity, "ready") && ((String) field(activity, "server")).isEmpty(),
          "no real remote account");
      SharedPreferences chats = activity.getSharedPreferences("local_agent_chats", 0);
      selected = chats.getString("selected", "");
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            method(chat, "newChat").invoke(chat);
            ((EditText) field(chat, "input")).setText("QA 原聊天保留草稿");
            return null;
          });
      ownerChat = (String) field(chat, "sessionId");
      String history = field(chat, "history").toString();
      if (screenMode) {
        if (externalRole) {
          check(
              setting("voice_interaction_service").startsWith("local.ai.anywhere/"),
              "normal external system UI has selected this assistant");
          activity.getPackageManager().getApplicationInfo("local.ai.anywhere.assistqa", 0);
        } else {
          check(
              emptySetting("assistant") && emptySetting("voice_interaction_service"),
              "dedicated AVD starts with no default assistant");
          activity.getPackageManager().getApplicationInfo("local.ai.anywhere.assistqa", 0);
          roleChanged = true;
          chooseAssistant("AI Anywhere");
          await(
              () -> setting("voice_interaction_service").startsWith("local.ai.anywhere/"),
              "system UI granted this app assistant role");
          ui(
              () -> {
                activity.startActivity(
                    new Intent()
                        .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                        .addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                return null;
              });
          SystemClock.sleep(300);
        }
      }
      SSLContext tls = ChatModelFixture.tls(getContext());
      try (ServerSocket server =
          tls.getServerSocketFactory()
              .createServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
        server.setSoTimeout(45000);
        HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
        Class<?> config =
            activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
        java.lang.reflect.Constructor<?> ctor =
            config.getDeclaredConstructor(String.class, String.class, String.class);
        ctor.setAccessible(true);
        Object profile =
            method(credentials, "saveProfile", String.class, String.class, config, boolean.class)
                .invoke(
                    credentials,
                    null,
                    "QA 可见文字摘要",
                    ctor.newInstance(
                        "https://127.0.0.1:" + server.getLocalPort(), "qa-summary", KEY),
                    true);
        ownerProfile = (String) field(profile, "id");
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread responder =
            new Thread(
                () -> {
                  try {
                    ChatModelFixture.exchange(
                        server,
                        KEY,
                        request -> {
                          requests++;
                          check(
                              !request.has("tools") || request.getJSONArray("tools").length() == 0,
                              "summary offers zero tools");
                          JSONArray messages = request.getJSONArray("messages");
                          String text =
                              messages.getJSONObject(messages.length() - 1).getString("content");
                          check(
                              text.contains(screenMode ? "PUBLIC_ASSIST_FIXTURE_20261209" : MARKER)
                                  && text.contains(screenMode ? "不能认定为今天" : "未读取滚动之外或全天消息"),
                              "actual selected today fragment and scope sent");
                          check(
                              !text.contains("QA_YESTERDAY_NOT_INCLUDED"),
                              "other explicit date excluded");
                          return new JSONObject()
                              .put("role", "assistant")
                              .put("content", "仅所选今天片段：" + MARKER + "；待办：核对方案。");
                        });
                  } catch (Throwable error) {
                    failed.set(error);
                  }
                },
                "assist-summary-test-server");
        responder.setDaemon(true);
        responder.start();
        stage = "explicit text selection cancel";
        Object workspaces = field(activity, "workspaces"), assist = field(workspaces, "assist");
        ui(
            () -> {
              method(assist, "text", String.class, String.class)
                  .invoke(assist, "合成群聊", "今天\n" + MARKER);
              return null;
            });
        click("取消");
        check(requests == 0, "cancel causes zero model request");
        stage = "explicit native summarize";
        if (!screenMode)
          ui(
              () -> {
                method(assist, "text", String.class, String.class)
                    .invoke(
                        assist, "合成群聊", "昨天\nQA_YESTERDAY_NOT_INCLUDED\n今天\n" + MARKER + "：方案需核对");
                return null;
              });
        ActivityMonitor monitor =
            addMonitor("local.ai.anywhere.AssistSummaryActivity", null, false);
        if (screenMode) {
          stage = "real system assist on synthetic public screen";
          ui(
              () -> {
                activity.startActivity(
                    new Intent()
                        .setClassName(
                            "local.ai.anywhere.assistqa",
                            "local.ai.anywhere.assistqa.AssistFixtureActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                return null;
              });
          SystemClock.sleep(500);
          try (android.os.ParcelFileDescriptor command =
              getUiAutomation().executeShellCommand("input keyevent 219")) {}
          click("一键总结此屏");
        } else click("总结这些文字");
        summary = waitForMonitorWithTimeout(monitor, 8000);
        removeMonitor(monitor);
        check(summary != null, "real summary activity launched from explicit native button");
        responder.join(45000);
        if (failed.get() != null) throw new IllegalStateException("TLS fixture", failed.get());
        check(!responder.isAlive() && requests == 1, "one real TLS summary round without retry");
        await(
            () ->
                ui(() -> ((TextView) field(summary, "answer")).getText().toString())
                    .contains(MARKER),
            "actual model result visible");
        check(
            history.equals(field(chat, "history").toString()),
            "separate summary never writes chat model history");
        check(
            ui(() -> ((EditText) field(chat, "input")).getText().toString()).equals("QA 原聊天保留草稿"),
            "original chat draft unchanged");
        ui(
            () -> {
              summary.finish();
              return null;
            });
      }
      report.putBoolean("ok", true);
    } catch (Throwable error) {
      report.putBoolean("ok", false);
      report.putString("stage", stage);
      if (screenMode) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        StringBuilder visible = new StringBuilder();
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        if (root != null) q.add(root);
        int limit = 0;
        while (!q.isEmpty() && limit++ < 300) {
          AccessibilityNodeInfo n = q.remove();
          if (n.isVisibleToUser() && n.getText() != null)
            visible.append(n.getClassName()).append(':').append(n.getText()).append(" | ");
          for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) q.add(c);
          }
        }
        report.putString("system_ui_failure", visible.toString());
      }
      for (int i = 0; error != null && i < 5; i++, error = error.getCause())
        report.putString("error_" + i, error.toString());
    } finally {
      HttpsURLConnection.setDefaultSSLSocketFactory(original);
      try {
        if (summary != null)
          ui(
              () -> {
                summary.finish();
                return null;
              });
        if (roleChanged) {
          String current = setting("voice_interaction_service");
          check(
              current.isEmpty() || current.startsWith("local.ai.anywhere/"),
              "assistant ownership unchanged before restoration");
          chooseAssistant(null);
          await(
              () -> emptySetting("assistant") && emptySetting("voice_interaction_service"),
              "system UI restored no default assistant");
          roleChanged = false;
        }
        if (chat != null)
          ui(
              () -> {
                method(field(activity, "workspaces"), "close")
                    .invoke(field(activity, "workspaces"));
                method(chat, "close").invoke(chat);
                return null;
              });
        if (ownerProfile != null) {
          Object config =
              method(credentials, "load", String.class).invoke(credentials, ownerProfile);
          check(
              config != null && KEY.equals(field(config, "apiKey")),
              "only owned model fixture removed");
          method(credentials, "delete", String.class).invoke(credentials, ownerProfile);
        }
        if (ownerChat != null) {
          SharedPreferences p = activity.getSharedPreferences("local_agent_chats", 0);
          JSONArray ids = new JSONArray(p.getString("index", "[]")), kept = new JSONArray();
          for (int i = 0; i < ids.length(); i++)
            if (!ownerChat.equals(ids.getString(i))) kept.put(ids.getString(i));
          SharedPreferences.Editor edit =
              p.edit().putString("index", kept.toString()).remove("chat:" + ownerChat);
          if (selected.isEmpty()) edit.remove("selected");
          else edit.putString("selected", selected);
          check(edit.commit(), "only owned chat fixture removed");
        }
        report.putBoolean("owned_cleanup", true);
      } catch (Exception error) {
        report.putBoolean("ok", false);
        report.putString("cleanup_error", error.toString());
      }
    }
    report.putInt("assertions", checks);
    report.putInt("https_requests", requests);
    report.putBoolean("actual_assist_structure", screenMode);
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private String setting(String name) {
    String value = android.provider.Settings.Secure.getString(activity.getContentResolver(), name);
    return value == null ? "" : value;
  }

  private void verifyCaptureReplacement() throws Exception {
    Class<?> sessionClass =
        activity.getClassLoader().loadClass("local.ai.anywhere.AssistScreenSession");
    java.lang.reflect.Constructor<?> constructor =
        sessionClass.getDeclaredConstructor(android.content.Context.class);
    constructor.setAccessible(true);
    Object session = ui(() -> constructor.newInstance(activity));
    java.util.concurrent.atomic.AtomicBoolean interrupted =
        new java.util.concurrent.atomic.AtomicBoolean();
    Thread old =
        new Thread(
            () -> {
              try {
                Thread.sleep(10000);
              } catch (InterruptedException expected) {
                interrupted.set(true);
              }
            },
            "qa-old-assist-reader");
    old.start();
    try {
      Field worker = sessionClass.getDeclaredField("worker");
      worker.setAccessible(true);
      worker.set(session, old);
      long before = (Long) field(session, "generation");
      ui(
          () -> {
            method(session, "capture", android.app.assist.AssistStructure.class)
                .invoke(session, new Object[] {null});
            return null;
          });
      old.join(1000);
      check(
          interrupted.get() && field(session, "worker") == null,
          "new assist structure cancels the prior capture worker");
      check(
          (Long) field(session, "generation") > before,
          "late capture callbacks have an invalidated generation");
    } finally {
      old.interrupt();
    }
  }

  private boolean emptySetting(String name) {
    return setting(name).isEmpty();
  }

  private void chooseAssistant(String name) throws Exception {
    ui(
        () -> {
          activity.startActivity(new Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS));
          return null;
        });
    clickAny(
        "Default digital assistant app", "默认数字助理应用", "默认数字助理", "Digital assistant app", "数字助理应用");
    if (name == null) clickAny("None", "无");
    else {
      click(name);
      await(
          () -> {
            if (setting("voice_interaction_service").startsWith("local.ai.anywhere/")) return true;
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            for (String label : new String[] {"OK", "确定", "允许", "Allow"}) {
              AccessibilityNodeInfo node = find(root, label);
              while (node != null) {
                if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                  return true;
                node = node.getParent();
              }
            }
            return false;
          },
          "normal system confirmation or already-confirmed assistant selection");
    }
  }

  private void clickAny(String... labels) throws Exception {
    await(
        () -> {
          AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
          for (String label : labels) {
            AccessibilityNodeInfo node = find(root, label);
            while (node != null) {
              if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                return true;
              node = node.getParent();
            }
          }
          return false;
        },
        "system control " + java.util.Arrays.toString(labels));
  }

  private void click(String label) throws Exception {
    await(
        () -> {
          AccessibilityNodeInfo node = find(getUiAutomation().getRootInActiveWindow(), label);
          while (node != null) {
            if (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
              return true;
            node = node.getParent();
          }
          return false;
        },
        "native control " + label);
  }

  private static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String label) {
    if (root == null) return null;
    ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
    q.add(root);
    int n = 0;
    while (!q.isEmpty() && n++ < 2000) {
      AccessibilityNodeInfo node = q.remove();
      if (node.isVisibleToUser()
          && (label.contentEquals(node.getText() == null ? "" : node.getText())
              || label.contentEquals(
                  node.getContentDescription() == null ? "" : node.getContentDescription())))
        return node;
      for (int i = 0; i < node.getChildCount(); i++) {
        AccessibilityNodeInfo child = node.getChild(i);
        if (child != null) q.add(child);
      }
    }
    return null;
  }

  private void await(Callable<Boolean> test, String name) throws Exception {
    long end = SystemClock.elapsedRealtime() + 10000;
    do {
      if (test.call()) {
        check(true, name);
        return;
      }
      SystemClock.sleep(75);
    } while (SystemClock.elapsedRealtime() < end);
    throw new IllegalStateException(name);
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

  private static Object field(Object owner, String name) throws Exception {
    Field f = owner.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(owner);
  }

  private static Method method(Object owner, String name, Class<?>... args) throws Exception {
    Method m = owner.getClass().getDeclaredMethod(name, args);
    m.setAccessible(true);
    return m;
  }

  private void check(boolean value, String why) {
    if (!value) throw new IllegalStateException(why);
    checks++;
  }
}
