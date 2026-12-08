package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Chat -> select -> Android provider -> model -> visible answer, confined to a synthetic AVD calendar. */
public final class LocalAgentCalendarChatSmoke extends Instrumentation {
    private static final String KEY = "calendar-chat-fixture-only";
    private static final String QUESTION = "请查询我选择的日历，整理 2028 年 2 月 27 日到 3 月 4 日的日程。";
    private String stage = "emulator";

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle report = new Bundle();
        SSLSocketFactory original = HttpsURLConnection.getDefaultSSLSocketFactory();
        Object credentials = null;
        boolean seeded = false;
        try {
            require(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Android SDK"), "test emulator required");
            Activity activity = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere",
                    "local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Object chat = field(activity, "localAgentUi");
            credentials = field(chat, "credentials");
            require(method(credentials, "load").invoke(credentials) == null && !((Boolean)field(activity, "ready")), "isolated chat with no model must be selected");
            SSLContext tls = ChatModelFixture.tls(getContext());
            stage = "create_synthetic_calendar";
            try (LocalAgentCalendarSmoke.Fixture data = LocalAgentCalendarSmoke.newFixture(this);
                 ServerSocket server = tls.getServerSocketFactory().createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
                server.setSoTimeout(45000);
                HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
                Class<?> config = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                Constructor<?> constructor = config.getDeclaredConstructor(String.class, String.class, String.class);
                constructor.setAccessible(true);
                method(credentials, "save", config).invoke(credentials, constructor.newInstance(
                        "https://127.0.0.1:" + server.getLocalPort(), "qa-calendar", KEY));
                seeded = true;
                AtomicReference<Throwable> failure = new AtomicReference<>();
                String answer = "日历中有「" + data.titleA + "」和全天事项「" + data.allDayTitle + "」。";
                Thread responder = new Thread(() -> {
                    try {
                        for (int round = 0; round < 3; round++) {
                            final int current = round;
                            ChatModelFixture.exchange(server, KEY, request -> respond(current, data, answer, request));
                        }
                    } catch (Throwable error) { failure.set(error); }
                }, "calendar-chat-fixture");
                responder.setDaemon(true);
                responder.start();
                stage = "open_and_send_chat";
                AtomicReference<Throwable> uiError = new AtomicReference<>();
                runOnMainSync(() -> {
                    try {
                        method(chat, "open").invoke(chat);
                        method(chat, "newChat").invoke(chat);
                        ((EditText)field(chat, "input")).setText(QUESTION);
                        require(((View)field(chat, "send")).performClick(), "chat send control unavailable");
                    } catch (Throwable error) { uiError.set(error); }
                });
                if (uiError.get() != null) throw new IllegalStateException("starting chat", uiError.get());
                stage = "select_calendar_in_chat";
                LocalAgentCalendarSmoke.chooseFixtureCalendar(this, data.calendarAName);
                stage = "model_reads_calendar_receipt";
                responder.join(50000);
                if (failure.get() != null) throw new IllegalStateException("fixture", failure.get());
                require(!responder.isAlive(), "three chat round trips must finish");
                long deadline = SystemClock.elapsedRealtime()+8000;
                while (SystemClock.elapsedRealtime() < deadline) {
                    waitForIdleSync();
                    if (!((Boolean)field(chat, "running"))) break;
                    SystemClock.sleep(60);
                }
                JSONArray transcript = (JSONArray)field(chat, "transcript");
                require(!((Boolean)field(chat, "running")) && answer.equals(transcript.getJSONObject(transcript.length()-1).optString("text")),
                        "calendar answer was not committed to the active chat");
                report.putInt("https_requests", 3);
                report.putBoolean("selected_calendar_only", true);
                report.putBoolean("provider_titles_in_chat", true);
            }
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            report.putString("stage", stage);
            for (int i=0; error!=null && i<4; i++,error=error.getCause()) report.putString("error_"+i, error.toString());
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(original);
            try { if (seeded) method(credentials, "clear").invoke(credentials); }
            catch (Exception error) { report.putBoolean("ok", false); report.putString("cleanup", error.toString()); }
        }
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private static JSONObject respond(int round, LocalAgentCalendarSmoke.Fixture fixture, String answer, JSONObject request) throws Exception {
        JSONArray messages = request.getJSONArray("messages");
        JSONObject last = messages.getJSONObject(messages.length()-1);
        JSONObject reply = new JSONObject().put("role","assistant").put("content","");
        if (round == 0) {
            require(QUESTION.equals(last.optString("content")), "start from the user's chat question");
            JSONArray defs = request.getJSONArray("tools");
            require(defs.toString().contains("select_system_calendar") && defs.toString().contains("read_calendar_events"), "calendar tools registered for this chat");
        } else {
            require("tool".equals(last.optString("role")) && ("cal"+(round-1)).equals(last.optString("tool_call_id")), "missing matching tool result");
        }
        if (round == 2) {
            String receipt = last.getString("content");
            require(receipt.contains(fixture.titleA) && receipt.contains(fixture.allDayTitle) && receipt.contains(fixture.recurringTitle),
                    "selected calendar timed, all-day, and recurring records missing");
            require(!messages.toString().contains(fixture.titleB) && !receipt.contains(fixture.calendarBName), "other calendar leaked into chat");
            return reply.put("content", answer);
        }
        JSONObject arguments = new JSONObject();
        if (round == 1) {
            require(last.getString("content").contains(fixture.calendarAName), "read must follow the selected calendar receipt");
            arguments.put("start_date","2028-02-27").put("end_date","2028-03-05").put("cursor","");
        }
        JSONObject fn = new JSONObject().put("name", round==0 ? "select_system_calendar" : "read_calendar_events")
                .put("arguments", arguments.toString());
        return reply.put("tool_calls", new JSONArray().put(new JSONObject().put("id","cal"+round).put("type","function").put("function",fn)));
    }

    private static Method method(Object owner, String name, Class<?>... types) throws Exception {
        Method m = owner.getClass().getDeclaredMethod(name, types); m.setAccessible(true); return m;
    }
    private static Object field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner);
    }
    private static void require(boolean ok, String detail) { if (!ok) throw new IllegalStateException(detail); }
}
