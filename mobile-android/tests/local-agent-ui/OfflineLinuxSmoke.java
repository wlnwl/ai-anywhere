package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebStorage;
import android.webkit.WebView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Real bundled VM in Android WebView, confined to newly-created chats and their Web Storage. */
public final class OfflineLinuxSmoke extends Instrumentation {
  private Activity activity;
  private Object chat, sandbox;
  private WebView web;
  private final List<String> ownedChats = new ArrayList<>(), origins = new ArrayList<>();
  private String previous, stage = "guard";
  private int checks;
  private final JSONArray results = new JSONArray();

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  @Override
  public void onStart() {
    Bundle report = new Bundle();
    try {
      LocalAgentCalendarSmoke.guard(this);
      activity =
          startActivitySync(
              new Intent(Intent.ACTION_MAIN)
                  .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      chat = field(activity, "localAgentUi");
      sandbox = field(field(activity, "workspaces"), "linux");
      check(
          !(Boolean) field(activity, "ready") && ((String) field(activity, "server")).isEmpty(),
          "no real remote account");
      previous = activity.getSharedPreferences("local_agent_chats", 0).getString("selected", "");
      String first = newChat();
      open(first);
      JSONObject python = command("python3 -c 'print(6*7)'", "python");
      check(python.getString("output").contains("42"), "actual Python computed 42");
      JSONObject node = command("node -p '6*7'", "node");
      check(node.getString("output").contains("42"), "actual Node computed 42");
      JSONObject shell =
          command(
              "printf 'AIA_OWNED_VM_42\\n' > /work/qa-vm-check.txt; cat /work/qa-vm-check.txt",
              "sh-write");
      check(
          shell.getString("output").contains("AIA_OWNED_VM_42"),
          "actual sh wrote and read own current-chat work file");
      closeGuest();
      open(first);
      check(
          command("cat /work/qa-vm-check.txt", "restored-file")
              .getString("output")
              .contains("AIA_OWNED_VM_42"),
          "same chat reopens persisted guest file");
      closeGuest();
      String second = newChat();
      open(second);
      check(
          command(
                  "if test -e /work/qa-vm-check.txt; then echo LEAK; else echo ISOLATED; fi",
                  "other-chat")
              .getString("output")
              .contains("ISOLATED"),
          "other chat cannot see first chat work file");
      report.putBoolean("ok", true);
      report.putBoolean("actual_webview_guest_execution", true);
    } catch (Throwable error) {
      report.putBoolean("ok", false);
      report.putString("stage", stage);
      for (int i = 0; error != null && i < 5; i++, error = error.getCause())
        report.putString("error_" + i, error.toString());
      try {
        if (web != null)
          report.putString(
              "web_diagnostic",
              String.valueOf(
                  evaluate(
                      "({url:location.href,wasm:typeof"
                          + " WebAssembly,status:window.aiaGuest?window.aiaGuest.status():null,text:document.body.innerText.slice(0,2200)})")));
      } catch (Exception ignored) {
      }
    } finally {
      try {
        if (activity != null) {
          closeGuest();
          ui(
              () -> {
                method(chat, "close").invoke(chat);
                for (String origin : origins) WebStorage.getInstance().deleteOrigin(origin);
                return null;
              });
          SharedPreferences prefs = activity.getSharedPreferences("local_agent_chats", 0);
          JSONArray ids = new JSONArray(prefs.getString("index", "[]")), kept = new JSONArray();
          for (int i = 0; i < ids.length(); i++)
            if (!ownedChats.contains(ids.getString(i))) kept.put(ids.getString(i));
          SharedPreferences.Editor edit = prefs.edit().putString("index", kept.toString());
          for (String id : ownedChats) edit.remove("chat:" + id);
          if (previous == null || previous.isEmpty()) edit.remove("selected");
          else edit.putString("selected", previous);
          check(edit.commit(), "owned VM chats and origins cleaned");
        }
        report.putBoolean("owned_cleanup", true);
      } catch (Exception error) {
        report.putBoolean("ok", false);
        report.putString("cleanup_error", error.toString());
      }
    }
    report.putInt("assertions", checks);
    report.putString("command_results", results.toString());
    android.content.pm.PackageInfo provider = WebView.getCurrentWebViewPackage();
    if (provider != null)
      report.putString("webview", provider.packageName + " " + provider.versionName);
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private String newChat() throws Exception {
    ui(
        () -> {
          method(chat, "open").invoke(chat);
          method(chat, "newChat").invoke(chat);
          return null;
        });
    String id = (String) field(chat, "sessionId");
    ownedChats.add(id);
    return id;
  }

  private void open(String id) throws Exception {
    phase("boot " + ownedChats.indexOf(id));
    ui(
        () -> {
          method(sandbox, "open", String.class, String.class).invoke(sandbox, id, "");
          Dialog d = (Dialog) field(sandbox, "dialog");
          web = webView(d.getWindow().getDecorView());
          return null;
        });
    check(web != null, "actual native dialog contains WebView");
    String origin = "https://" + (String) method(sandbox, "origin", String.class).invoke(null, id);
    if (!origins.contains(origin)) origins.add(origin);
    long deadline = SystemClock.elapsedRealtime() + 195000;
    Object last = null;
    do {
      last = evaluate("window.aiaGuest&&window.aiaGuest.status()");
      if (last instanceof JSONObject
          && ((JSONObject) last).optBoolean("ready")
          && !((JSONObject) last).optBoolean("busy")) {
        check(true, "guest ready");
        return;
      }
      SystemClock.sleep(700);
    } while (SystemClock.elapsedRealtime() < deadline);
    throw new IllegalStateException("guest did not boot in 195 seconds; last=" + last);
  }

  private JSONObject command(String code, String name) throws Exception {
    phase(name);
    Object accepted = evaluate("window.aiaGuest.run(" + JSONObject.quote(code) + ")");
    check(
        accepted instanceof JSONObject && ((JSONObject) accepted).optBoolean("accepted"),
        "guest accepted " + name);
    long deadline = SystemClock.elapsedRealtime() + 170000;
    do {
      Object raw = evaluate("window.aiaGuest.result()");
      if (raw instanceof JSONObject && ((JSONObject) raw).optBoolean("done")) {
        JSONObject result = (JSONObject) raw;
        results.put(new JSONObject().put("case", name).put("result", result));
        check(
            !result.isNull("exitCode") && result.getInt("exitCode") == 0,
            "real command exit 0: " + name);
        return result;
      }
      SystemClock.sleep(400);
    } while (SystemClock.elapsedRealtime() < deadline);
    throw new IllegalStateException("command did not finish in 170 seconds: " + name);
  }

  private void closeGuest() throws Exception {
    if (sandbox != null)
      ui(
          () -> {
            method(sandbox, "close").invoke(sandbox);
            web = null;
            return null;
          });
  }

  private Object evaluate(String expression) throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<String> raw = new AtomicReference<>();
    ui(
        () -> {
          web.evaluateJavascript(
              expression,
              value -> {
                raw.set(value);
                done.countDown();
              });
          return null;
        });
    if (!done.await(12, TimeUnit.SECONDS))
      throw new IllegalStateException("WebView evaluation timed out");
    return raw.get() == null ? null : new JSONTokener(raw.get()).nextValue();
  }

  private static WebView webView(View root) {
    ArrayDeque<View> q = new ArrayDeque<>();
    q.add(root);
    while (!q.isEmpty()) {
      View next = q.remove();
      if (next instanceof WebView) return (WebView) next;
      if (next instanceof ViewGroup) {
        ViewGroup g = (ViewGroup) next;
        for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
      }
    }
    return null;
  }

  private void phase(String value) {
    stage = value;
    Bundle progress = new Bundle();
    progress.putString("guest_stage", value);
    sendStatus(0, progress);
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
