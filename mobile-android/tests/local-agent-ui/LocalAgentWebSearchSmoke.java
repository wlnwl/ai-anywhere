package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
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
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;

/** Captures the production Android launch request; deliberately never loads a website. */
public final class LocalAgentWebSearchSmoke extends Instrumentation {
  private static final String KEY = "web-search-native-no-model", DRAFT = "网页交接之后另写的草稿。";
  private final Set<String> ownedChats = new LinkedHashSet<>(),
      ownedProfiles = new LinkedHashSet<>();
  private Activity activity;
  private Object chat, credentials;
  private SharedPreferences chats;
  private String previousChat, stage = "guard";
  private ServerSocket trap;
  private int assertions;
  private final List<Intent> launches = new ArrayList<>();
  private ActivityMonitor monitor;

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
      credentials = field(chat, "credentials");
      chats = activity.getSharedPreferences("local_agent_chats", 0);
      previousChat = chats.getString("selected", "");
      check(
          !(Boolean) field(activity, "ready")
              && ((String) field(activity, "server")).isEmpty()
              && profiles().isEmpty(),
          "no real account or configuration is replaced");
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            return null;
          });
      trap = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
      trap.setSoTimeout(200);
      monitor =
          new ActivityMonitor() {
            @Override
            public ActivityResult onStartActivity(Intent intent) {
              // Block every external launch during this test, including a malformed target.
              launches.add(new Intent(intent));
              return new ActivityResult(Activity.RESULT_CANCELED, null);
            }
          };
      addMonitor(monitor);
      search("打开网页搜索 中文 & 空格 + #片段", "中文 & 空格 + #片段");
      addModel();
      search(
          "用浏览器搜索精确 https://example.invalid/a?x=1&y=中文", "精确 https://example.invalid/a?x=1&y=中文");
      search("网页搜索 安卓省电设置", "安卓省电设置");
      automaticIsRejected();
      result.putBoolean("ok", true);
      result.putBoolean("actual_android_view_intents_captured", true);
      result.putBoolean("no_website_loaded", true);
      result.putBoolean("decoded_query_exact", true);
      result.putBoolean("native_history_and_draft_preserved", true);
    } catch (Throwable error) {
      result.putBoolean("ok", false);
      result.putString("stage", stage);
      for (int i = 0; error != null && i < 5; i++, error = error.getCause())
        result.putString("error_" + i, error.toString());
    } finally {
      if (monitor != null) removeMonitor(monitor);
      try {
        cleanup();
        result.putBoolean("owned_fixture_cleanup", true);
      } catch (Exception error) {
        result.putBoolean("ok", false);
        result.putString("cleanup_error", error.toString());
      }
      if (trap != null)
        try {
          trap.close();
        } catch (Exception ignored) {
        }
    }
    result.putInt("assertions", assertions);
    result.putInt("android_view_dispatches", launches.size());
    result.putInt("model_requests", 0);
    finish(result.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private void search(String command, String expected) throws Exception {
    stage = command;
    newChat();
    String history = field(chat, "history").toString();
    int before = launches.size();
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(command);
          check(((View) field(chat, "send")).performClick(), "actual chat send control clicked");
          return null;
        });
    waitFor(() -> launches.size() == before + 1, "one production Android launch request");
    Intent intent = launches.get(before);
    check(
        Intent.ACTION_VIEW.equals(intent.getAction())
            && intent.hasCategory(Intent.CATEGORY_BROWSABLE),
        "actual VIEW plus BROWSABLE");
    Uri uri = intent.getData();
    check(
        uri != null
            && "https".equals(uri.getScheme())
            && "www.bing.com".equals(uri.getHost())
            && "/search".equals(uri.getPath()),
        "fixed HTTPS search destination");
    check(
        expected.equals(uri.getQueryParameter("q")),
        "UTF8 query decodes exactly including spaces, ampersand, plus and fragment characters");
    check(
        uri.getFragment() == null && uri.getQueryParameterNames().size() == 1,
        "query punctuation never changes URI structure");
    waitFor(
        () -> ((JSONArray) field(chat, "transcript")).length() >= 2,
        "local handoff receipt persisted");
    check(command.equals(draft()), "browser handoff does not erase the command draft");
    check(
        history.equals(field(chat, "history").toString()),
        "query and receipt never enter model history");
    JSONArray transcript = (JSONArray) field(chat, "transcript");
    String handoff = "", returned = "";
    boolean originalCommand = false;
    for (int i = 0; i < transcript.length(); i++) {
      String text = transcript.getJSONObject(i).optString("text");
      if ("user".equals(transcript.getJSONObject(i).optString("role")) && command.equals(text))
        originalCommand = true;
      if (text.startsWith("已将网页搜索链接交给系统")) handoff = text;
      if (text.startsWith("已返回 AI Anywhere")) returned = text;
    }
    check(originalCommand, "local transcript contains the exact decoded user command");
    check(
        handoff.contains("未确认") && handoff.contains(expected),
        "actual handoff receipt preserves the query without claiming website results: " + handoff);
    // The monitor's immediate RESULT_CANCELED can also generate the normal return receipt.
    // Android's result code must not be described as proof that searching succeeded or failed.
    check(
        returned.isEmpty()
            || (returned.contains("未提供网页搜索的完成结果") && returned.contains("没有自动")),
        "return receipt does not infer browser completion from RESULT_CANCELED: " + returned);
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(DRAFT);
          return null;
        });
    quiet();
    SystemClock.sleep(200);
    check(
        launches.size() == before + 1 && DRAFT.equals(draft()),
        "no automatic retry or late draft overwrite");
    ui(
        () -> {
          method(chat, "close").invoke(chat);
          method(chat, "open").invoke(chat);
          return null;
        });
    check(
        DRAFT.equals(draft()) && history.equals(field(chat, "history").toString()),
        "reopening preserves local draft and model-history isolation");
  }

  private void automaticIsRejected() throws Exception {
    stage = "automatic replay is rejected";
    newChat();
    int before = launches.size();
    String command = "打开网页搜索不得自动发起";
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(command);
          method(chat, "send", boolean.class).invoke(chat, false);
          return null;
        });
    SystemClock.sleep(200);
    check(
        launches.size() == before && command.equals(draft()),
        "automatic send cannot launch a browser and retains draft");
    quiet();
  }

  private void newChat() throws Exception {
    ui(
        () -> {
          method(chat, "newChat").invoke(chat);
          return null;
        });
    check(ownedChats.add((String) field(chat, "sessionId")), "new owned chat");
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private void addModel() throws Exception {
    Class<?> type =
        activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
    Constructor<?> c = type.getDeclaredConstructor(String.class, String.class, String.class);
    c.setAccessible(true);
    Object config =
        c.newInstance("https://127.0.0.1:" + trap.getLocalPort(), "qa-browser-not-called", KEY);
    Object profile =
        method(credentials, "saveProfile", String.class, String.class, type, boolean.class)
            .invoke(credentials, null, "QA 网页本地交接", config, true);
    ownedProfiles.add((String) field(profile, "id"));
  }

  private List<?> profiles() throws Exception {
    return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
  }

  private void quiet() throws Exception {
    try (Socket ignored = trap.accept()) {
      throw new IllegalStateException("Native search contacted model");
    } catch (SocketTimeoutException expected) {
      check(true, "no model request");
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
      for (Object p : profiles())
        check(
            ownedProfiles.contains(field(p, "id"))
                && KEY.equals(field(field(p, "config"), "apiKey")),
            "exact owned model before cleanup");
      for (Object p : new ArrayList<Object>(profiles()))
        method(credentials, "delete", String.class).invoke(credentials, field(p, "id"));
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
      check(edit.commit(), "owned chats removed, previous selection restored");
    }
  }

  private void check(boolean value, String reason) {
    if (!value) throw new IllegalStateException(reason);
    assertions++;
  }

  private void waitFor(Callable<Boolean> condition, String reason) throws Exception {
    long end = SystemClock.elapsedRealtime() + 6000;
    do {
      if (condition.call()) {
        check(true, reason);
        return;
      }
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < end);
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
    Field f = owner.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(owner);
  }

  private static Method method(Object owner, String name, Class<?>... args) throws Exception {
    Method m = owner.getClass().getDeclaredMethod(name, args);
    m.setAccessible(true);
    return m;
  }
}
