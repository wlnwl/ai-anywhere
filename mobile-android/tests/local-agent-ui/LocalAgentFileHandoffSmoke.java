package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.io.OutputStream;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real system SAF, a distinct receiving UID and synthetic exact-byte file handoffs. */
public final class LocalAgentFileHandoffSmoke extends Instrumentation {
  private static final String PACKAGE = FileHandoffFixtureProvider.PACKAGE;
  private static final String KEY = "isolated-file-handoff-model";
  private static final String DRAFT = "文件选择期间另写的草稿，保留而不提交。";
  private final AtomicInteger assertions = new AtomicInteger(), requests = new AtomicInteger();
  private final Set<String> ownedChats = new LinkedHashSet<>(),
      ownedProfiles = new LinkedHashSet<>();
  private Activity activity;
  private Object chat, credentials;
  private SharedPreferences chats;
  private ServerSocket server;
  private Uri source;
  private String nonce, fileName, previousChat, stage = "guard";
  private boolean receiptOwned;
  private int handoffs;

  @Override
  public void onCreate(Bundle args) {
    super.onCreate(args);
    start();
  }

  @Override
  public void onStart() {
    Bundle report = new Bundle();
    SSLSocketFactory oldTls = HttpsURLConnection.getDefaultSSLSocketFactory();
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
          "no real account or model configuration replaced");
      ui(
          () -> {
            method(chat, "open").invoke(chat);
            return null;
          });
      nonce = UUID.randomUUID().toString().replace("-", "");
      receipt("begin", null);
      receiptOwned = true;
      check(
          receipt("status", null).getInt("uid") != Process.myUid(),
          "receiver actually has a separate Android UID");
      makeFile();
      check(
          !probe(source).getBoolean("readable"),
          "receiving UID cannot read source MediaStore file before any grant");
      SSLContext tls = ChatModelFixture.tls(getContext());
      HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
      server =
          tls.getServerSocketFactory().createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
      server.setSoTimeout(22000);

      nativeRound(false, true, false, false);
      nativeRound(true, true, false, false);
      nativeRound(false, false, false, false);
      receipt("enable_alias", null);
      try {
        nativeRound(false, false, true, false);
        nativeRound(true, true, true, false);
      } finally {
        receipt("restore_alias", null);
      }
      addModel();
      nativeRound(false, false, false, true);
      modelRound(false, "approved");
      modelRound(true, "approved");
      modelRound(false, "cancel_picker");
      modelRound(true, "cancel_preview");
      modelRound(false, "no_handler");

      check(requests.get() == 10, "exactly ten model HTTP requests, none from native commands");
      check(
          handoffs == 5 && receipt("status", null).getInt("count") == handoffs,
          "only five explicitly confirmed share/open handoffs reached receiver");
      report.putBoolean("real_saf_selection", true);
      report.putBoolean("separate_uid_exact_bytes_and_mime", true);
      report.putBoolean("read_only_temporary_uri_grants", true);
      report.putBoolean("no_uri_filename_or_content_to_model", true);
      report.putBoolean("cancel_and_no_handler_zero_handoff", true);
      report.putBoolean("share_and_view_distinct_explicit_components", true);
      report.putBoolean("native_history_and_new_draft_preserved", true);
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
      HttpsURLConnection.setDefaultSSLSocketFactory(oldTls);
    }
    report.putInt("assertions", assertions.get());
    report.putInt("https_requests", requests.get());
    report.putInt("confirmed_handoffs", handoffs);
    finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
  }

  private void makeFile() throws Exception {
    fileName = "aia-file-qa-" + nonce + ".bin";
    ContentValues values = new ContentValues();
    values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
    values.put(MediaStore.Downloads.MIME_TYPE, FileHandoffFixtureProvider.MIME);
    values.put(MediaStore.Downloads.RELATIVE_PATH, "Download/");
    values.put(MediaStore.Downloads.IS_PENDING, 1);
    source =
        activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
    check(source != null, "only this test's synthetic Downloads file created");
    try (OutputStream output = activity.getContentResolver().openOutputStream(source)) {
      check(output != null, "owned source is writable by creator");
      output.write(FileHandoffFixtureProvider.payload());
    }
    ContentValues visible = new ContentValues();
    visible.put(MediaStore.Downloads.IS_PENDING, 0);
    check(
        activity.getContentResolver().update(source, visible, null, null) == 1,
        "synthetic file published to normal SAF Downloads");
  }

  private void nativeRound(boolean open, boolean approve, boolean multiple, boolean configured)
      throws Exception {
    stage =
        "native_"
            + (open ? "open" : "share")
            + "_"
            + (multiple ? "multiple" : "single")
            + "_"
            + approve;
    progress(stage);
    newChat();
    String before = field(chat, "history").toString();
    int count = handoffs;
    String command =
        configured ? "/分享文件 " + PACKAGE : open ? "用 " + PACKAGE + " 打开文件" : "把文件分享到 " + PACKAGE;
    submit(command);
    chooseFile(false);
    clickContains("选择文件接收应用：");
    if (multiple) {
      waitNode("选择文件处理入口", false);
      if (!approve) {
        click("取消");
        check(
            receipt("status", null).getInt("count") == count,
            "cancelled native component choice has zero handoff");
        quiet("cancelled native component choice");
        return;
      }
      clickContains(FileHandoffFixtureProvider.ALTERNATE);
    }
    Uri selected = preview(open);
    if (approve) {
      click("交给此应用" + (open ? "打开" : "分享"));
      verifyReceiver(
          open,
          selected,
          multiple
              ? FileHandoffFixtureProvider.ALTERNATE
              : FileHandoffFixtureActivity.class.getName());
      returnFromReceiver(selected);
    } else click("取消");
    check(
        receipt("status", null).getInt("count") == count + (approve ? 1 : 0),
        "native handoff requires the final user confirmation");
    check(
        before.equals(field(chat, "history").toString()) && DRAFT.equals(draft()),
        "native file UI preserves model history and independent draft");
    quiet("native file command is local even with a configured model");
  }

  private void modelRound(boolean open, String scenario) throws Exception {
    stage = "model_" + (open ? "open" : "share") + "_" + scenario;
    progress(stage);
    newChat();
    int before = handoffs;
    String question = "请按验收步骤让我选择一个文件，然后交给指定 QA 应用" + (open ? "查看。" : "处理。");
    String toolName = open ? "open_file_in_app" : "share_file_to_app";
    String target = scenario.equals("no_handler") ? "local.ai.anywhere" : PACKAGE;
    String finalAnswer =
        scenario.equals("approved") ? "QA 仅确认系统接受文件交接，没有确认发送、发布或后续操作。" : "QA 本次没有交接文件。";
    CountDownLatch interactionDone = new CountDownLatch(1);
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
                      assertPrivate(request);
                      JSONArray messages = request.getJSONArray("messages");
                      check(
                          question.equals(
                              messages.getJSONObject(messages.length() - 1).getString("content")),
                          "actual chat question reaches model");
                      check(
                          request.getJSONArray("tools").toString().contains(toolName),
                          "normal wire exposes requested fixed file tool");
                      return tool(toolName, target);
                    });
                ChatModelFixture.exchange(
                    server,
                    KEY,
                    request -> {
                      requests.incrementAndGet();
                      assertPrivate(request);
                      JSONArray messages = request.getJSONArray("messages");
                      JSONObject result = messages.getJSONObject(messages.length() - 1);
                      check(
                          "tool".equals(result.getString("role"))
                              && "file-handoff".equals(result.getString("tool_call_id")),
                          "same model turn receives paired file handoff result");
                      String text = result.getString("content");
                      if (scenario.equals("approved"))
                        check(
                            text.contains("系统已接受") && text.contains("未确认"),
                            "model receives handoff-only result, never a claim that a message was"
                                + " sent");
                      else
                        check(
                            !text.contains("系统已接受")
                                && (text.contains("取消")
                                    || text.contains("没有")
                                    || text.contains("未")),
                            "cancel/no-handler result never falsely claims accepted handoff");
                      check(
                          interactionDone.await(12, TimeUnit.SECONDS),
                          "real UI interaction completed before final synthetic answer");
                      return new JSONObject().put("role", "assistant").put("content", finalAnswer);
                    });
              } catch (Throwable error) {
                failure.set(error);
              }
            },
            "file-handoff-loopback-model");
    responder.setDaemon(true);
    responder.start();
    try {
      submit(question);
      chooseFile(scenario.equals("cancel_picker"));
      if (!scenario.equals("cancel_picker")) {
        if (!scenario.equals("no_handler")) {
          Uri selected = preview(open);
          if (scenario.equals("approved")) {
            click("交给此应用" + (open ? "打开" : "分享"));
            verifyReceiver(open, selected, FileHandoffFixtureActivity.class.getName());
            returnFromReceiver(selected);
          } else click("取消");
        }
      }
      interactionDone.countDown();
      responder.join(18000);
      if (failure.get() != null)
        throw new IllegalStateException("file HTTPS fixture", failure.get());
      check(!responder.isAlive(), "expected model exchanges completed");
      waitFor(
          () -> !(Boolean) field(chat, "running") && finalAnswer.equals(lastAnswer()),
          "model continues with actual handoff or cancellation receipt");
      check(
          handoffs == before + (scenario.equals("approved") ? 1 : 0),
          "only approved model request started receiving application");
      check(DRAFT.equals(draft()), "model handoff preserves independent composer draft");
      assertNoPrivateText(field(chat, "history").toString());
      quiet("one explicit model handoff cannot replay or post extra requests");
    } catch (Exception error) {
      interactionDone.countDown();
      if (failure.get() != null)
        throw new IllegalStateException("file HTTPS fixture before UI failure", failure.get());
      throw error;
    }
  }

  private void chooseFile(boolean cancel) throws Exception {
    progress("choose_file " + cancel);
    waitNode("选择单个文件", false);
    click("选择单个文件");
    waitFor(
        () -> activePackage().contains("documentsui"), "actual Android SAF chooser is foreground");
    if (cancel) {
      check(
          getUiAutomation()
              .performGlobalAction(
                  android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK),
          "user cancels real system file picker");
      waitFor(
          () -> "local.ai.anywhere".equals(activePackage()),
          "picker cancellation returns to requesting app");
      return;
    }
    if (find(getUiAutomation().getRootInActiveWindow(), fileName, false) == null) {
      clickAny("Show roots", "Open navigation drawer", "显示根目录");
      clickAny("Downloads", "下载");
    }
    click(fileName);
    waitFor(
        () -> "local.ai.anywhere".equals(activePackage()),
        "actual selected file URI returns through Activity result");
  }

  private Uri preview(boolean open) throws Exception {
    waitNode("确认" + (open ? "打开" : "分享") + "文件", false);
    String text = screen();
    check(
        text.contains(fileName)
            && text.contains(FileHandoffFixtureProvider.MIME)
            && text.contains(PACKAGE)
            && text.contains("8192"),
        "final local confirmation displays exact name, real MIME, size and target package");
    check(!text.contains("content://"), "raw source URI is not rendered in confirmation");
    Object document = field(fileUi(), "document");
    Uri uri = (Uri) field(field(document, "backend"), "uri");
    check(
        "content".equals(uri.getScheme()) && uri.getAuthority().contains("documents"),
        "file came from real SAF document URI");
    check(
        !probe(uri).getBoolean("readable"),
        "separate receiving UID cannot read selected URI before confirmation");
    return uri;
  }

  private Object fileUi() throws Exception {
    for (Object host : new Object[] {chat, field(chat, "tools")})
      for (Field value : host.getClass().getDeclaredFields())
        if (value.getType().getSimpleName().equals("LocalAgentFileShareUi")) {
          value.setAccessible(true);
          Object ui = value.get(host);
          if (ui != null && field(ui, "document") != null) return ui;
        }
    throw new IllegalStateException("No actual selected document scope in native/tool file UI");
  }

  private void verifyReceiver(boolean open, Uri selected, String component) throws Exception {
    handoffs++;
    waitFor(
        () ->
            receipt("status", null).getInt("count") == handoffs
                && receipt("status", null).getBoolean("foreground")
                && PACKAGE.equals(activePackage())
                && find(getUiAutomation().getRootInActiveWindow(), "合成文件接收器", false) != null,
        "actual independent receiver started");
    Bundle result = receipt("status", null);
    check(PACKAGE.equals(activePackage()), "exact receiving package is foreground");
    check(
        (PACKAGE + "/" + component).equals(result.getString("component")),
        "only selected explicit component receives file");
    check(
        (open ? Intent.ACTION_VIEW : Intent.ACTION_SEND).equals(result.getString("action")),
        "open and share use distinct actual Android actions");
    check(
        FileHandoffFixtureProvider.MIME.equals(result.getString("type")),
        "intent carries provider's actual MIME");
    check(
        result.getBoolean("readable")
            && result.getInt("bytes") == 8192
            && FileHandoffFixtureProvider.digest(FileHandoffFixtureProvider.payload())
                .equals(result.getString("sha256")),
        "receiver independently opened stream and read all exact synthetic bytes");
    check(
        result.getInt("clip_count") == 1 && selected.toString().equals(result.getString("clip")),
        "single ClipData carries the same selected URI");
    check(
        selected.toString().equals(result.getString(open ? "data" : "stream"))
            && result.getString(open ? "stream" : "data").isEmpty(),
        "VIEW data or SEND stream is exact, without a second unintended file path");
    int flags = result.getInt("flags");
    check(
        (flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
            && (flags
                    & (Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))
                == 0,
        "handoff grants only temporary read access, never write, persistent or prefix access");
    check(
        Process.myUserHandle().toString().equals(result.getString("user")),
        "handoff remains within current Android user");
  }

  private void returnFromReceiver(Uri selected) throws Exception {
    click("返回 AI Anywhere");
    waitFor(
        () ->
            "local.ai.anywhere".equals(activePackage())
                && !receipt("status", null).getBoolean("foreground"),
        "receiver finishes and original chat becomes foreground");
    waitFor(
        () -> !probe(selected).getBoolean("readable"),
        "temporary recipient URI grant ends with receiving Activity");
  }

  private void assertPrivate(JSONObject request) throws Exception {
    assertNoPrivateText(request.getJSONArray("messages").toString());
  }

  private void assertNoPrivateText(String text) {
    check(
        !text.contains("content://")
            && !text.contains(fileName)
            && !text.contains(source.toString()),
        "source URI and filename never enter model messages or persisted model history");
    String encoded =
        android.util.Base64.encodeToString(
            FileHandoffFixtureProvider.payload(), android.util.Base64.NO_WRAP);
    check(
        !text.contains(encoded.substring(0, 100)),
        "binary document body is not uploaded to the model");
  }

  private Bundle receipt(String command, Bundle extras) {
    return activity
        .getContentResolver()
        .call(FileHandoffFixtureProvider.URI, command, nonce, extras);
  }

  private Bundle probe(Uri uri) {
    Bundle args = new Bundle();
    args.putString("uri", uri.toString());
    return receipt("probe", args);
  }

  private void addModel() throws Exception {
    Class<?> type =
        activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
    Constructor<?> constructor =
        type.getDeclaredConstructor(String.class, String.class, String.class);
    constructor.setAccessible(true);
    Object config =
        constructor.newInstance(
            "https://127.0.0.1:" + server.getLocalPort(), "qa-file-handoff", KEY);
    Object profile =
        method(credentials, "saveProfile", String.class, String.class, type, boolean.class)
            .invoke(credentials, null, "QA 文件模型", config, true);
    ownedProfiles.add((String) field(profile, "id"));
  }

  private List<?> profiles() throws Exception {
    return (List<?>) field(method(credentials, "snapshot").invoke(credentials), "profiles");
  }

  private void newChat() throws Exception {
    ui(
        () -> {
          method(chat, "newChat").invoke(chat);
          return null;
        });
    check(ownedChats.add((String) field(chat, "sessionId")), "new fixture-owned chat");
  }

  private void submit(String text) throws Exception {
    ui(
        () -> {
          ((EditText) field(chat, "input")).setText(text);
          check(((View) field(chat, "send")).performClick(), "normal chat Send clicked");
          ((EditText) field(chat, "input")).setText(DRAFT);
          return null;
        });
  }

  private String draft() throws Exception {
    return ui(() -> ((EditText) field(chat, "input")).getText().toString());
  }

  private String lastAnswer() throws Exception {
    return ui(
        () -> {
          JSONArray rows = (JSONArray) field(chat, "transcript");
          for (int i = rows.length() - 1; i >= 0; i--)
            if ("assistant".equals(rows.getJSONObject(i).optString("role")))
              return rows.getJSONObject(i).optString("text");
          return "";
        });
  }

  private static JSONObject tool(String name, String target) throws Exception {
    return new JSONObject()
        .put("role", "assistant")
        .put("content", "")
        .put(
            "tool_calls",
            new JSONArray()
                .put(
                    new JSONObject()
                        .put("id", "file-handoff")
                        .put("type", "function")
                        .put(
                            "function",
                            new JSONObject()
                                .put("name", name)
                                .put(
                                    "arguments",
                                    new JSONObject().put("package", target).toString()))));
  }

  private void cleanup() throws Exception {
    if (activity != null && activePackage().contains("documentsui")) {
      getUiAutomation()
          .performGlobalAction(
              android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
      if (activePackage().contains("documentsui"))
        getUiAutomation()
            .performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
      waitFor(
          () -> "local.ai.anywhere".equals(activePackage()),
          "owned system picker closed before cleanup");
    }
    if (activity != null
        && PACKAGE.equals(activePackage())
        && find(getUiAutomation().getRootInActiveWindow(), "合成文件接收器", false) != null) {
      click("返回 AI Anywhere");
      waitFor(
          () -> "local.ai.anywhere".equals(activePackage()),
          "owned receiver finished before cleanup");
    }
    if (chat != null)
      ui(
          () -> {
            method(chat, "close").invoke(chat);
            return null;
          });
    if (source != null) {
      try (Cursor row =
          activity
              .getContentResolver()
              .query(source, new String[] {MediaStore.Downloads.DISPLAY_NAME}, null, null, null)) {
        check(
            row != null && row.moveToFirst() && fileName.equals(row.getString(0)),
            "cleanup owns exact synthetic source row");
      }
      check(
          activity.getContentResolver().delete(source, null, null) == 1,
          "synthetic Downloads file removed");
    }
    if (receiptOwned) {
      Bundle clean = receipt("clear", null);
      check(
          clean.getInt("count") == 0
              && clean.getString("stream").isEmpty()
              && clean.getString("data").isEmpty(),
          "receiver temporary observations cleared");
      check(
          clean.getInt("alias_state")
              == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
          "optional file alias returned to disabled default");
    }
    if (credentials != null && !ownedProfiles.isEmpty()) {
      for (Object profile : profiles())
        check(
            ownedProfiles.contains(field(profile, "id"))
                && KEY.equals(field(field(profile, "config"), "apiKey")),
            "only owned synthetic profile may be removed");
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
      check(edit.commit(), "owned chats removed and original selection restored");
    }
  }

  private void quiet(String why) throws Exception {
    server.setSoTimeout(250);
    try (Socket ignored = server.accept()) {
      throw new IllegalStateException("unexpected model HTTP: " + why);
    } catch (SocketTimeoutException expected) {
      check(true, why);
    } finally {
      server.setSoTimeout(22000);
    }
  }

  private void click(String label) {
    clickAny(label);
  }

  private void clickContains(String label) {
    clickMatch(true, label);
  }

  private void clickAny(String... labels) {
    clickMatch(false, labels);
  }

  private void clickMatch(boolean contains, String... labels) {
    progress("click " + labels[0]);
    long until = SystemClock.elapsedRealtime() + 10000;
    do {
      ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
      AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
      if (root != null) nodes.add(root);
      int visited = 0;
      while (!nodes.isEmpty() && visited++ < 1600) {
        AccessibilityNodeInfo item = nodes.remove();
        for (String label : labels) {
          boolean matches = false;
          for (CharSequence value :
              new CharSequence[] {item.getText(), item.getContentDescription()})
            matches |=
                item.isVisibleToUser()
                    && value != null
                    && (contains
                        ? value.toString().contains(label)
                        : value.toString().equalsIgnoreCase(label));
          if (!matches) continue;
          AccessibilityNodeInfo candidate = item;
          for (int ancestor = 0; candidate != null && ancestor < 32; ancestor++) {
            if (candidate.isVisibleToUser()
                && candidate.isEnabled()
                && candidate.isClickable()
                && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
              assertions.incrementAndGet();
              return;
            }
            candidate = candidate.getParent();
          }
        }
        for (int i = 0; i < item.getChildCount(); i++) {
          AccessibilityNodeInfo child = item.getChild(i);
          if (child != null) nodes.add(child);
        }
      }
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < until);
    throw new IllegalStateException("missing clickable " + labels[0] + "\n" + screen());
  }

  private AccessibilityNodeInfo waitNode(String text, boolean contains) {
    long until = SystemClock.elapsedRealtime() + 14000;
    do {
      AccessibilityNodeInfo node = find(getUiAutomation().getRootInActiveWindow(), text, contains);
      if (node != null) return node;
      SystemClock.sleep(60);
    } while (SystemClock.elapsedRealtime() < until);
    throw new IllegalStateException("missing native text " + text + "\n" + screen());
  }

  private static AccessibilityNodeInfo find(
      AccessibilityNodeInfo root, String text, boolean contains) {
    ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
    if (root != null) queue.add(root);
    int count = 0;
    while (!queue.isEmpty() && count++ < 1600) {
      AccessibilityNodeInfo node = queue.remove();
      for (CharSequence value : new CharSequence[] {node.getText(), node.getContentDescription()})
        if (node.isVisibleToUser()
            && value != null
            && (contains
                ? value.toString().contains(text)
                : value.toString().equalsIgnoreCase(text))) return node;
      for (int i = 0; i < node.getChildCount(); i++) {
        AccessibilityNodeInfo child = node.getChild(i);
        if (child != null) queue.add(child);
      }
    }
    return null;
  }

  private String screen() {
    StringBuilder text = new StringBuilder();
    ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
    AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
    if (root != null) queue.add(root);
    int count = 0;
    while (!queue.isEmpty() && count++ < 1600) {
      AccessibilityNodeInfo node = queue.remove();
      if (node.getText() != null) text.append(node.getText()).append('\n');
      if (node.getContentDescription() != null)
        text.append(node.getContentDescription()).append('\n');
      for (int i = 0; i < node.getChildCount(); i++) {
        AccessibilityNodeInfo child = node.getChild(i);
        if (child != null) queue.add(child);
      }
    }
    return text.toString();
  }

  private String activePackage() {
    AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
    return root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
  }

  private void waitFor(Callable<Boolean> condition, String why) throws Exception {
    long until = SystemClock.elapsedRealtime() + 14000;
    do {
      if (condition.call()) {
        check(true, why);
        return;
      }
      SystemClock.sleep(50);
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

  private void check(boolean okay, String why) {
    if (!okay) throw new IllegalStateException(why);
    assertions.incrementAndGet();
  }

  private void progress(String value) {
    Bundle trace = new Bundle();
    trace.putString("file_stage", value);
    sendStatus(1, trace);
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
