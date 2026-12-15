package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Button;
import android.widget.EditText;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercises the installed APK's actual phone-agent composer without a relay or model call. */
public final class SendFlightSmoke extends Instrumentation {
    private boolean bubblesOnly, keyboardOnly, sheetsOnly, longOnly, attachmentOnly;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        bubblesOnly = args != null && "true".equals(args.getString("bubblesOnly"));
        keyboardOnly = args != null && "true".equals(args.getString("keyboardOnly"));
        sheetsOnly = args != null && "true".equals(args.getString("sheetsOnly"));
        longOnly = args != null && "true".equals(args.getString("longOnly"));
        attachmentOnly = args != null && "true".equals(args.getString("attachmentOnly"));
        start();
    }
    private Object chat;
    private Button send;
    private EditText input;
    private final int[] center = new int[2];
    private long down;

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            boolean device = DeviceQa.isolated(this);
            if (device) check(longOnly || keyboardOnly || sheetsOnly || bubblesOnly, "select a device fixture");
            else check(java.util.Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains("x86_64"),
                    "use an isolated Android emulator");
            Activity activity = device ? DeviceQa.launch(this, keyboardOnly)
                    : startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(
                    "local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            check(!(Boolean)field(activity,"ready"),"test requires a disconnected computer");
            if (sheetsOnly) {
                verifySheets(activity, result);
                finish(Activity.RESULT_OK, result);
                return;
            }
            chat=field(activity,"localAgentUi");
            ui(() -> { call(chat,"open"); call(chat,"newChat"); return null; });
            awaitLayout((View) field(chat, "rows"), 0);
            if (longOnly || attachmentOnly) {
                if (longOnly) verifyLongChat(activity, result);
                else verifyAttachment(activity, result);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (keyboardOnly) {
                verifyKeyboard(activity, result);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (!bubblesOnly) verifyDrafts(result);
            verifyBubbleLayout(result);
            verifyReading(result);
            if (bubblesOnly) {
                result.putString("result", "PASS: compact bubbles, inline receipts, reading position, selection, jump and composer");
                finish(Activity.RESULT_OK, result);
                return;
            }
            send=(Button)field(chat,"send"); input=(EditText)field(chat,"input");
            ui(() -> { input.setText(""); send.getLocationOnScreen(center);
                center[0]+=send.getWidth()/2; center[1]+=send.getHeight()/2; return null; });
            int before=users(); gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_UP,0);
            check(users()==before,"disabled button started a send");
            ui(() -> { input.setText("/手机自检"); return null; });
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_MOVE,-65);
            SystemClock.sleep(160); gesture(MotionEvent.ACTION_CANCEL,-65);
            check(users()==before && "/手机自检".contentEquals(input.getText()),"cancel consumed the draft");
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_MOVE,-65);
            SystemClock.sleep(160); gesture(MotionEvent.ACTION_UP,-65);
            SystemClock.sleep(130); capture("flight");
            long until=SystemClock.uptimeMillis()+5000;
            while(!hasReceived() && SystemClock.uptimeMillis()<until)SystemClock.sleep(30);
            check(hasReceived(),"local completion should mark the outgoing bubble");
            boolean reduced=Settings.Global.getFloat(activity.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f;
            check(ui(() -> (Boolean)field(send,"reduced"))==reduced,"motion did not follow system preference");
            SystemClock.sleep(720); capture("confirmed");
            check(users()==before+1 && input.length()==0,"drag should submit exactly one message");
            View chatScroll = (View) field(chat, "scroll");
            ui(() -> { chatScroll.scrollTo(0,0); input.setText("/手机自检"); return null; });
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_UP,0);
            SystemClock.sleep(240); check(users()==before+2,"tap should submit exactly one message");
            awaitLayout(chatScroll, 0);
            check(!chatScroll.canScrollVertically(1), "sending a message should return to latest");
            verifyRoundFeedback();
            verifyAssistantReceipts(activity);
            verifyRoomReceipts(activity);
            verifyRoomToolApprovals(activity);
            verifyAgyQuota(activity);
            result.putString("result","PASS: single and double anchored to own bubbles, refresh, foreign and partial receipts, model rounds, work/idle, click, drag, cancel, reduced="+reduced);
            finish(Activity.RESULT_OK,result);
        } catch(Throwable e) { result.putString("failure",android.util.Log.getStackTraceString(e)); finish(Activity.RESULT_CANCELED,result); }
    }
    // Run with -e keyboardOnly true on a landscape emulator with the soft keyboard enabled.
    private void verifySheets(Activity activity, Bundle result) throws Exception {
        Object sheet = ui(() -> {
            call(activity, "connection");
            return field(activity, "connectionDialog");
        });
        ViewGroup content = (ViewGroup) field(sheet, "content");
        EditText url = (EditText) content.getChildAt(1);
        View panel = (View) field(sheet, "panel");
        View scroll = (View) field(sheet, "scroller");
        View primary = (View) field(sheet, "primary");
        awaitLayout(panel, 700);
        int full = panel.getHeight();
        ui(() -> {
            check(url.length() == 0, "requires a fresh emulator without a configured server");
            url.getLocationOnScreen(center);
            center[0] += url.getWidth() / 2;
            center[1] += url.getHeight() / 2;
            return null;
        });
        gesture(MotionEvent.ACTION_DOWN, 0);
        gesture(MotionEvent.ACTION_UP, 0);
        awaitLayout(panel, 1200);
        int small = panel.getHeight();
        check(small < full, "open the soft keyboard on a small emulator");
        check(contains(scroll, url) && contains(panel, primary), "keyboard clipped the server form");
        ui(() -> { primary.performClick(); return null; });
        awaitLayout(panel, 900);
        TextView error = (TextView) field(sheet, "error");
        check(error.isShown() && contains(panel, error) && contains(panel, primary)
                && contains(scroll, url), "validation hid the address or controls");
        ui(() -> {
            url.setText("https://example.org");
            activity.getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(url.getWindowToken(), 0);
            return null;
        });
        awaitLayout(panel, 1000);
        check(panel.getHeight() == full && scroll.getScrollY() == 0
                        && contains(scroll, url) && contains(panel, primary),
                "dialog kept keyboard bounds after dismissal");
        check(!error.isShown() && "https://example.org".contentEquals(url.getText()),
                "editing the server retained the old validation error");
        result.putString("sheet", full + "," + small + "," + panel.getHeight());
        if (DeviceQa.isolated(this)) DeviceQa.capture(this, panel, "connection-settings");
        ui(() -> { call(sheet, "dismiss"); return null; });
        if (DeviceQa.isolated(this)) {
            StringBuilder openings = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                awaitLayout(activity.getWindow().getDecorView(), 120);
                long start = SystemClock.elapsedRealtime();
                Object reopened = ui(() -> {
                    call(activity, "connection");
                    Object one = field(activity, "connectionDialog");
                    call(activity, "connection");
                    check(one == field(activity, "connectionDialog"), "double tap opened two sheets");
                    return one;
                });
                ViewGroup fields = (ViewGroup) field(reopened, "content");
                awaitLayout(fields, 0);
                openings.append(SystemClock.elapsedRealtime() - start).append(",");
                ui(() -> {
                    check("https://example.org".contentEquals(((EditText) fields.getChildAt(1)).getText()),
                            "reopening lost the draft server");
                    View link = findText(fields, "使用配对链接");
                    while (!link.isClickable()) link = (View) link.getParent();
                    link.performClick();
                    check(findText(fields, "扫码配对").isShown(), "legacy pairing link inactive");
                    ((View) field(reopened, "secondary")).performClick();
                    return null;
                });
            }
            result.putString("connectionOpenMs", openings.toString());
            awaitLayout(activity.getWindow().getDecorView(), 120);
            Object actions = ui(() -> {
                call(activity, "openActions");
                Object first = field(activity, "actionsSheet");
                call(activity, "openActions");
                check(first == field(activity, "actionsSheet"), "double tap stacked the settings menu");
                return first;
            });
            View menu = (View) field(actions, "panel");
            awaitLayout(menu, 180);
            ui(() -> {
                check(menu.hasWindowFocus(), "settings menu did not take focus");
                call(actions, "dismiss");
                return null;
            });
            awaitLayout(activity.getWindow().getDecorView(), 180);
            check(ui(() -> activity.hasWindowFocus() && field(activity, "actionsSheet") == null),
                    "settings menu retained focus after dismissal");
            result.putString("singleActionsSheet", "true");
        }

        // Exercise the real dialog with local counters. No network, download or installation.
        Object updates = field(activity, "appUpdates");
        Class<?> type = Class.forName("local.ai.anywhere.UpdateRelease");
        java.lang.reflect.Constructor<?> init = type.getDeclaredConstructor(
                String.class, String.class, String.class, long.class, String.class);
        init.setAccessible(true);
        long total = 40L * 1024 * 1024;
        Object release = init.newInstance("0.9.6", "", "", total, null);
        Method show = updates.getClass().getDeclaredMethod("downloadProgress", type);
        show.setAccessible(true);
        Object callback = ui(() -> show.invoke(updates, release));
        Method report = show.getReturnType().getDeclaredMethod("report", boolean.class, long.class);
        report.setAccessible(true);
        android.app.AlertDialog progress = (android.app.AlertDialog) field(updates, "dialog");
        View root = progress.getWindow().getDecorView();
        report.invoke(callback, false, total / 4);
        awaitLayout(root, 500);
        check(findText(root, "本站 · 25%\n10.0 / 40.0 MB") != null, "incorrect progress");
        if (!DeviceQa.isolated(this)) capture("download-progress");
        report.invoke(callback, true, 0L);
        awaitLayout(root, 0);
        check(findText(root, "正在连接 GitHub…") != null, "fallback did not reset progress");
        report.invoke(callback, true, total / 2);
        awaitLayout(root, 180);
        check(findText(root, "GitHub · 50%\n20.0 / 40.0 MB") != null, "fallback progress missing");
        ui(() -> { progress.cancel(); return null; });
        report.invoke(callback, true, total);
        ui(() -> { check(!progress.isShowing(), "late progress restored dialog"); return null; });
        result.putString("result", "PASS: server address, keyboard, validation, download progress and cancellation");
    }

    private boolean contains(View parent, View child) throws Exception {
        return ui(() -> {
            int[] outer = new int[2], inner = new int[2];
            parent.getLocationOnScreen(outer);
            child.getLocationOnScreen(inner);
            return child.isShown() && child.getHeight() > 0 && inner[1] >= outer[1]
                    && inner[1] + child.getHeight() <= outer[1] + parent.getHeight();
        });
    }

    private void verifyKeyboard(Activity activity, Bundle result) throws Exception {
        EditText editor = (EditText) field(chat, "input");
        View composer = (View) field(chat, "composer");
        View model = (View) field(chat, "modelButton");
        String id = (String) field(chat, "sessionId");
        android.view.inputmethod.InputMethodManager ime = activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
        View panel = (View) composer.getParent();
        int originalHeight = panel.getHeight();
        long ready = SystemClock.uptimeMillis() + 5000;
        while (!editor.hasWindowFocus() && SystemClock.uptimeMillis() < ready) SystemClock.sleep(40);
        ui(() -> {
            editor.getLocationOnScreen(center);
            center[0] += editor.getWidth() / 2;
            center[1] += editor.getHeight() / 2;
            return null;
        });
        gesture(MotionEvent.ACTION_DOWN, 0);
        gesture(MotionEvent.ACTION_UP, 0);
        long until = SystemClock.uptimeMillis() + 10000;
        while (panel.getHeight() >= originalHeight && SystemClock.uptimeMillis() < until) SystemClock.sleep(50);
        result.putString("viewport", originalHeight + "," + panel.getHeight() + "," + editor.hasFocus());
        if (panel.getHeight() >= originalHeight) capture("keyboard-missing");
        check(panel.getHeight() < originalHeight, "keyboard did not open");
        awaitLayout(editor, 0);
        String text = "AIA-095-draft---test-wrap-longer-draft-with-letters-and-many-words-on-phone-landscape-continue-typing-in-the-editor-and-save-draft-again-please-continue-and-more";
        android.view.inputmethod.InputConnection connection = ui(() ->
                editor.onCreateInputConnection(new android.view.inputmethod.EditorInfo()));
        for (int i = 0; i < text.length(); i += 8) {
            String chunk = text.substring(i, Math.min(i + 8, text.length()));
            check(ui(() -> connection.commitText(chunk, 1)), "IME refused text");
        }
        awaitLayout(editor, 0);
        check(text.contentEquals(editor.getText()), "IME changed the draft");
        check(composer.getBottom() <= panel.getHeight() - panel.getPaddingBottom(), "keyboard clipped the composer");
        check(composer.getTop() >= panel.getPaddingTop(), "draft above visible panel");
        result.putString("keyboard", text.length() + "," + panel.getHeight() + "," + composer.getHeight());
        capture("keyboard-open");
        ui(() -> ime.hideSoftInputFromWindow(editor.getWindowToken(), 0));
        until = SystemClock.uptimeMillis() + 10000;
        while (panel.getHeight() != originalHeight && SystemClock.uptimeMillis() < until) SystemClock.sleep(50);
        // Insets return before the IME finishes sliding off screen.
        awaitLayout(editor, 600);
        check(panel.getHeight() == originalHeight && model.isShown(), "header did not return after typing");
        capture("keyboard-closed");
        check(ui(() -> text.contentEquals(reopen(id).getText())), "keyboard draft not restored");
        result.putString("result", "PASS: keyboard input, composer bounds, model, restored draft");
    }

    private void verifyDrafts(Bundle result) throws Exception {
        ui(() -> {
            String id = (String) field(chat, "sessionId");
            SharedPreferences store = (SharedPreferences) field(chat, "store");
            JSONArray log = (JSONArray) field(chat, "transcript");
            JSONArray history = (JSONArray) field(chat, "history");
            StringBuilder words = new StringBuilder();
            for (int i = 0; i < 12; i++) words.append("逐条核对设备上的变更记录与检查结果。");
            String paragraph = words.toString();
            for (int i = 0; i < 60; i++) {
                String role = i % 2 == 0 ? "user" : "assistant";
                log.put(new JSONObject().put("role", role).put("text", paragraph));
                history.put(new JSONObject().put("role", role).put("content", paragraph));
            }
            call(chat, "save");
            EditText editor = (EditText) field(chat, "input");
            String value = "保留这份未发送的草稿，切换对话后再继续编辑。";
            int rewrites = 0;
            String saved = store.getString("chat:" + id, "");
            long started = SystemClock.elapsedRealtimeNanos();
            for (int i = 0; i < value.length(); i++) {
                editor.append(value, i, i + 1);
                String current = store.getString("chat:" + id, "");
                if (!saved.equals(current)) rewrites++;
                saved = current;
            }
            result.putString("editing", value.length() + "," + rewrites + "," + (SystemClock.elapsedRealtimeNanos() - started) / 1000);
            call(chat, "newChat");
            check(((EditText) field(chat, "input")).length() == 0, "draft leaked to another chat");
            EditText restored = reopen(id);
            check(value.contentEquals(restored.getText()), "draft lost on chat switch");
            restored.setText("");
            check(reopen(id).length() == 0, "cleared draft came back");
            check(((JSONArray) field(chat, "transcript")).length() == 60, "draft modified history");
            check(rewrites == 0, "typing rewrote the entire transcript");
            call(chat, "newChat");
            return null;
        });
        awaitLayout((View) field(chat, "rows"), 0);
    }

    private EditText reopen(String id) throws Exception {
        call(chat, "dismissChat");
        Method load = chat.getClass().getDeclaredMethod("load", String.class);
        load.setAccessible(true);
        load.invoke(chat, id);
        call(chat, "showChat");
        return (EditText) field(chat, "input");
    }

    private void verifyBubbleLayout(Bundle result) throws Exception {
        Object previous = field(chat, "transcript");
        ViewGroup rows = (ViewGroup) field(chat, "rows");
        JSONArray sample = new JSONArray()
                .put(new JSONObject().put("role", "user").put("text", "你好"))
                .put(new JSONObject().put("role", "assistant").put("text", "你好！"))
                .put(new JSONObject().put("role", "user").put("text", "你好").put("sentAt", 1).put("receivedAt", 2))
                .put(new JSONObject().put("role", "assistant").put("text", "你好！有什么可以帮你？"));
        try {
            ui(() -> { set(chat, "transcript", sample); call(chat, "render"); return null; });
            captureBubbles(rows, "bubbles");
            ui(() -> {
                int width = rows.getWidth();
                View old = rows.getChildAt(0), reply = rows.getChildAt(1), sent = rows.getChildAt(2);
                result.putString("widths", width + "," + old.getWidth() + "," + reply.getWidth() + "," + sent.getWidth());
                check(width > 0 && old.getWidth() < width / 2 && sent.getWidth() < width / 2, "short sent bubble fills row");
                check(old.getRight() == width && sent.getRight() == width, "sent bubble not end aligned");
                check(reply.getLeft() == 0 && reply.getWidth() < width / 2, "short reply not compact");
                check(findReceipt(old, "已发出") == null && findReceipt(old, "对方已收到") == null, "invented receipt");
                checkInline(sent, "你好", "对方已收到");
                return null;
            });
            String attachment = "请检查附件中的修订记录，按日期列出每项变更并标出需要复核的条目。\n"
                    + "【已附加 PDF 项目进度及验收报告.pdf，附件不保存到聊天记录】";
            ui(() -> {
                sample.put(new JSONObject().put("role", "user").put("text", attachment).put("sentAt", 1));
                call(chat, "render");
                return null;
            });
            captureBubbles(rows, "bubbles-long");
            ui(() -> {
                View last = rows.getChildAt(4);
                TextView text = (TextView) findText(last, attachment);
                result.putString("wrapped", last.getWidth() + "," + text.getLineCount());
                check(last.getRight() == rows.getWidth() && last.getWidth() <= Math.round(rows.getWidth() * .8f),
                        "long message exceeds the chat width limit");
                check(text.isTextSelectable() && text.getLineCount() > 1 && text.getLayout().getHeight() <= text.getHeight(),
                        "wrapped text clipped or not selectable");
                check(last.getBottom() < rows.getHeight(), "bubble touches the composer");
                checkInline(last, attachment, "已发出");
                return null;
            });
        } finally {
            ui(() -> { set(chat, "transcript", previous); call(chat, "render"); return null; });
            awaitLayout(rows, 0);
        }
    }

    private void captureBubbles(View rows, String name) throws Exception {
        View scroll = (View) rows.getParent();
        long fade = bubblesOnly ? scroll.getScrollBarDefaultDelayBeforeFade() + scroll.getScrollBarFadeDuration() : 0;
        awaitLayout(rows, fade);
        capture(name);
    }

    // The composer animates continuously. Wait for layout to draw, not for the main queue to go idle.
    private void awaitLayout(View view, long delay) throws Exception {
        CountDownLatch drawn = new CountDownLatch(1);
        view.postOnAnimationDelayed(() -> view.postOnAnimation(drawn::countDown), delay);
        check(drawn.await(5, TimeUnit.SECONDS), "chat frame not rendered");
    }

    private static void checkInline(View bubble, String value, String label) {
        View text = findText(bubble, value), mark = findReceipt(bubble, label);
        check(text != null && mark != null && mark.getWidth() > 0, "missing text or receipt");
        int[] t = new int[2], m = new int[2], b = new int[2];
        text.getLocationInWindow(t); mark.getLocationInWindow(m); bubble.getLocationInWindow(b);
        check(m[0] >= t[0] + text.getWidth() && m[0] + mark.getWidth() <= b[0] + bubble.getWidth(),
                "receipt overlaps text or overflows bubble");
        TextView body = (TextView) text;
        int lastLine = t[1] + body.getLayout().getLineTop(body.getLineCount() - 1);
        check(m[1] + mark.getHeight() > lastLine && m[1] < t[1] + text.getHeight()
                && m[1] + mark.getHeight() <= b[1] + bubble.getHeight(), "receipt not beside final line");
    }

    private void verifyLongChat(Activity activity, Bundle result) throws Exception {
        SharedPreferences prefs = (SharedPreferences) field(activity, "prefs");
        boolean initial = (Boolean) ui(() -> {
            Method mode = activity.getClass().getDeclaredMethod("showFullProcess");
            mode.setAccessible(true);
            return mode.invoke(activity);
        });
        SharedPreferences store = (SharedPreferences) field(chat, "store");
        String id = (String) field(chat, "sessionId");
        JSONArray messages = new JSONArray(), log = new JSONArray();
        for (int i = 1; i <= 200; i++) {
            String question = "第 " + i + " 次验收";
            String answer = "已核对测试记录 " + i + "，切换网络后可以继续查看之前的结果。";
            log.put(new JSONObject().put("role", "user").put("text", question));
            if (i % 4 == 0) log.put(new JSONObject().put("role", "event").put("text", "正在核对 " + i));
            log.put(new JSONObject().put("role", "assistant").put("text", answer));
            messages.put(new JSONObject().put("role", "user").put("content", question));
            messages.put(new JSONObject().put("role", "assistant").put("content", answer));
        }
        messages.put(new JSONObject().put("role", "system").put("content", field(chat, "MEMORY_MARKER") + "PRIVATE_MEMORY"));
        messages.put(new JSONObject().put("role", "user").put("content", "附件").put("_localImage","PRIVATE_DATA"));
        ViewGroup rows = (ViewGroup) field(chat, "rows");
        android.widget.ScrollView scroll = (android.widget.ScrollView) field(chat, "scroll");
        try {
            ui(() -> {
                prefs.edit().putBoolean("agentFullProcess", true).apply();
                set(chat, "history", messages);
                set(chat, "transcript", log);
                call(chat, "save");
                long started = android.os.Debug.threadCpuTimeNanos();
                for (int i = 0; i < 8; i++) call(chat, "save");
                result.putLong("saveCpuUs", (android.os.Debug.threadCpuTimeNanos() - started) / 1000);
                String saved = store.getString("chat:" + id, "");
                check(!saved.contains("PRIVATE_") && new JSONObject(saved).getJSONArray("history").length() == 401,
                        "memory or attachment leaked, or history lost");
                check(messages.toString().contains("PRIVATE_DATA"), "active input mutated");
                long renderStart = android.os.SystemClock.elapsedRealtimeNanos();
                rows.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                    public boolean onPreDraw() {
                        rows.getViewTreeObserver().removeOnPreDrawListener(this);
                        result.putLong("firstLayoutUs", (android.os.SystemClock.elapsedRealtimeNanos() - renderStart) / 1000);
                        return true;
                    }
                });
                started = android.os.Debug.threadCpuTimeNanos();
                call(chat, "render");
                result.putLong("renderCpuUs", (android.os.Debug.threadCpuTimeNanos() - started) / 1000);
                return null;
            });
            awaitLayout(rows, 0);
            result.putInt("initialRows", rows.getChildCount());
            check(result.getLong("firstLayoutUs") > 0, "missing first layout");
            check(!scroll.canScrollVertically(1) && findText(rows,"第 200 次验收") != null, "not showing latest messages");
            check(rows.getChildCount() <= 65 && findText(rows,"第 1 次验收") == null, "built entire long transcript");
            String marker = "第 186 次验收";
            int anchor = ui(() -> {
                View bubble = (View) findText(rows, marker).getParent();
                scroll.scrollTo(0, bubble.getTop() + 7);
                return bubble.getTop() - scroll.getScrollY();
            });
            for (boolean full : new boolean[] {false, true}) {
                ui(() -> {
                    prefs.edit().putBoolean("agentFullProcess", full).apply();
                    call(chat, "refreshProcessView");
                    return null;
                });
                awaitLayout(rows, 0);
                View bubble = (View) findText(rows, marker).getParent();
                check(bubble.getTop() - scroll.getScrollY() == anchor, "filter moved the reader");
                check((findText(rows, "正在核对 188") != null) == full, "process filter ignored");
            }
            if (DeviceQa.isolated(this)) {
                for (int pass = 0; pass < 3; pass++) swipeEarlier(scroll, rows, result, pass);
                verifyFling(scroll, rows, result);
            }
            View pivot = rows.getChildAt(2);
            int before = ui(() -> {
                scroll.scrollTo(0, 0);
                return pivot.getTop() - scroll.getScrollY();
            });
            awaitLayout(rows, 180);
            check(rows.getChildCount() > 65 && pivot.getTop() - scroll.getScrollY() == before,
                    "prepending messages changed the reading position");
            result.putInt("pageDelta", pivot.getTop() - scroll.getScrollY() - before);
            capture("older-anchored");
            Button jump = (Button) field(scroll, "latest");
            android.graphics.Rect target = new android.graphics.Rect(), messagesArea = new android.graphics.Rect();
            ui(() -> {
                check(jump.getGlobalVisibleRect(target) && scroll.getGlobalVisibleRect(messagesArea)
                                && !android.graphics.Rect.intersects(target, messagesArea),
                        "jump button covers chat messages");
                return null;
            });
            for (int page = 0; page < 9 && findText(rows, "第 1 次验收") == null; page++) {
                ui(() -> { scroll.scrollTo(0, 0); return null; });
                awaitLayout(rows, 100);
            }
            check(rows.getChildCount() == log.length() && findText(rows, "第 1 次验收") != null,
                    "some older messages were lost or duplicated");
            ui(() -> { scroll.scrollTo(0, 0); return null; });
            awaitLayout(rows, 0);
            capture("older-first");
            ui(() -> { check(jump.performClick(), "jump button inactive"); return null; });
            awaitLayout(rows, 250);
            check(!scroll.canScrollVertically(1) && !jump.isShown(), "could not jump back from first page");
            check(new JSONObject(store.getString("chat:" + id, "")).getJSONArray("transcript").length() == 450,
                    "view paging rewrote history");
            result.putInt("totalRows", rows.getChildCount());
            result.putString("result", "PASS: lazy first page, prepend, process filter, history, private data");
        } finally {
            prefs.edit().putBoolean("agentFullProcess", initial).apply();
        }
    }

    private void swipeEarlier(View scroll, ViewGroup rows, Bundle result, int pass) throws Exception {
        int count = rows.getChildCount();
        View pivot = rows.getChildAt(3);
        float density = scroll.getResources().getDisplayMetrics().density;
        int[] point = new int[2], offset = {Integer.MIN_VALUE};
        StringBuffer trace = new StringBuffer();
        int[] delta = { Integer.MIN_VALUE };
        ui(() -> {
            check(scroll.hasWindowFocus(), "swipe needs chat focus");
            scroll.scrollTo(0, Math.round((pass == 1 ? 155 : 160) * density));
            scroll.getLocationOnScreen(point);
            scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
                trace.append(' ').append(y).append('/').append(pivot.getTop()).append('/').append(rows.getChildCount());
                if (oldY > 72 * density && y <= 72 * density) offset[0] = pivot.getTop() - y;
                if (rows.getChildCount() > count && offset[0] != Integer.MIN_VALUE && delta[0] == Integer.MIN_VALUE) {
                    delta[0] = pivot.getTop() - y - offset[0];
                }
            });
            return null;
        });
        awaitLayout(scroll, 160);
        long start = SystemClock.uptimeMillis();
        // Allow for touch slop on the first move, then cross the paging threshold exactly once
        // and hold the pointer still. A second drag after crossing is real motion, not drift.
        int[] distance = pass == 1 ? new int[] {0,30,60,90,120,120} : new int[] {0,16,48,72,136,136,136,136};
        for (int i = 0; i < distance.length; i++) {
            MotionEvent motion = MotionEvent.obtain(start, SystemClock.uptimeMillis(),
                    i == 0 ? MotionEvent.ACTION_DOWN : i == distance.length - 1 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE,
                    point[0] + scroll.getWidth() / 2f, point[1] + scroll.getHeight() * .35f + distance[i] * density, 0);
            motion.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            sendPointerSync(motion);
            motion.recycle();
            if (i == 4) awaitLayout(rows, 280);
            else SystemClock.sleep(pass == 2 ? 12 : 24);
            trace.append(" #").append(i);
        }
        awaitLayout(rows, 90);
        ui(() -> { scroll.setOnScrollChangeListener(null); return null; });
        result.putString("swipeTrace" + pass, trace.toString());
        check(offset[0] != Integer.MIN_VALUE && rows.getChildCount() > count, "swipe didn't load a page");
        int shift = pivot.getTop() - scroll.getScrollY() - offset[0];
        result.putInt("swipeDelta" + pass, delta[0]);
        result.putInt("afterRelease" + pass, shift);
        check(delta[0] == 0 && shift == 0, "page drift during swipe");
    }

    private void verifyFling(View scroll, ViewGroup rows, Bundle result) throws Exception {
        int[] point = new int[2];
        ui(() -> {
            scroll.scrollTo(0, rows.getHeight() / 2);
            scroll.getLocationOnScreen(point);
            return null;
        });
        awaitLayout(rows, 120);
        long downAt = SystemClock.uptimeMillis();
        for (int i = 0; i <= 6; i++) {
            MotionEvent event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(),
                    i == 0 ? MotionEvent.ACTION_DOWN : i == 6 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE,
                    point[0] + scroll.getWidth() * .5f, point[1] + scroll.getHeight() * (.25f + .06f * i), 0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            sendPointerSync(event);
            event.recycle();
            if (i < 6) SystemClock.sleep(16);
        }
        int atRelease = scroll.getScrollY();
        awaitLayout(rows, 160);
        int coast = atRelease - scroll.getScrollY();
        result.putInt("flingPx", coast);
        check(coast > 0, "quick release should preserve momentum");
        ui(() -> { ((android.widget.ScrollView) scroll).fling(0); return null; });
        awaitLayout(rows, 80);
    }

    private void verifyAttachment(Activity activity, Bundle result) throws Exception {
        EditText draft = (EditText) field(chat, "input");
        View composer = (View) field(chat, "composer");
        View panel = (View) composer.getParent();
        View rows = (View) field(chat, "rows");
        View scroll = (View) field(chat, "scroll");
        View row = (View) field(chat, "attachmentRow");
        View remove = (View) field(chat, "removeAttachment");
        int originalHeight = panel.getLayoutParams().height;
        int fullHeight = panel.getHeight();
        android.view.inputmethod.InputMethodManager ime = activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
        String text = "请核对附件中的任务安排。\n第一项\n第二项\n第三项\n原始草稿要保留。";
        ui(() -> {
            JSONArray log = new JSONArray().put(new JSONObject().put("role","assistant").put("text","请把文档发给我。"));
            set(chat, "transcript", log);
            call(chat, "render");
            Class<?> type = Class.forName("local.ai.anywhere.LocalAgentAttachment");
            java.lang.reflect.Constructor<?> ctor = type.getDeclaredConstructor(String.class, String.class);
            ctor.setAccessible(true);
            Method attach = chat.getClass().getDeclaredMethod("showAttachment", type);
            attach.setAccessible(true);
            attach.invoke(chat, ctor.newInstance("项目交付进度与验收报告-第一阶段-技术组修订-20261215-终版.txt", "测试附件"));
            draft.setText(text);
            draft.setSelection(text.length());
            draft.requestFocus();
            if (!keyboardOnly) {
                panel.getLayoutParams().height = Math.round(134 * draft.getResources().getDisplayMetrics().density);
                panel.requestLayout();
            }
            return null;
        });
        if (keyboardOnly) {
            awaitLayout(rows, 250);
            ui(() -> ime.showSoftInput(draft, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
            long until = SystemClock.uptimeMillis() + 10000;
            while (panel.getHeight() >= fullHeight && SystemClock.uptimeMillis() < until) SystemClock.sleep(60);
            check(panel.getHeight() < fullHeight, "keyboard did not open for attachment");
        }
        awaitLayout(rows, keyboardOnly ? 850 : 300);
        capture("attachment-tight");
        result.putString("attachment", panel.getHeight()+","+scroll.getHeight()+","+row.getHeight()+","+composer.getHeight());
        TextView message = (TextView) findText(rows, "请把文档发给我。");
        int top = message.getTop() + message.getTotalPaddingTop() - scroll.getScrollY();
        result.putString("visibleText", top + "," + (top + message.getLayout().getHeight()) + "," + scroll.getHeight());
        check(top >= 0 && top + message.getLayout().getHeight() <= scroll.getHeight(),
                "last line of the message is clipped above the attachment");
        check(row.isShown() && remove.isShown() && row.getTop() >= panel.getPaddingTop() && scroll.getHeight() >= draft.getLineHeight(),
                "attachment hides conversation or removal button");
        check(composer.getBottom() <= panel.getHeight() - panel.getPaddingBottom() && ((View) field(chat, "send")).isEnabled(),
                "send controls clipped or disabled");
        ui(() -> {
            if (keyboardOnly) ime.hideSoftInputFromWindow(draft.getWindowToken(), 0);
            panel.getLayoutParams().height = originalHeight;
            panel.requestLayout();
            panel.requestFocus();
            return null;
        });
        awaitLayout(rows, 750);
        capture("attachment-normal");
        check(panel.getHeight() == fullHeight && ((View)field(chat,"modelButton")).isShown()
                && text.contentEquals(draft.getText()) && row.isShown(), "draft, model or attachment lost on resize");
        ui(() -> { remove.performClick(); return null; });
        awaitLayout(rows, 0);
        check(!row.isShown() && text.contentEquals(draft.getText()) && field(chat, "selectedAttachment") == null,
                "remove attachment also discarded the draft");
        result.putString("result", "PASS: long attachment label, draft, keyboard bounds and removal");
    }

    private void verifyReading(Bundle result) throws Exception {
        ViewGroup rows = (ViewGroup) field(chat, "rows");
        android.widget.ScrollView scroll = (android.widget.ScrollView) field(chat, "scroll");
        EditText draft = (EditText) field(chat, "input");
        ViewGroup composer = (ViewGroup) field(chat, "composer");
        Object previous = field(chat, "transcript");
        Object previousFlight = field(chat, "flightRow");
        String previousDraft = draft.getText().toString();
        JSONArray sample = new JSONArray();
        for (int i = 1; i <= 30; i++) {
            sample.put(new JSONObject().put("role","user").put("text","第 " + i + " 条记录"));
            sample.put(new JSONObject().put("role","assistant").put("text","横竖屏切换后，继续阅读上次看到的段落。"));
        }
        JSONObject last = new JSONObject().put("role","user").put("text","收到请回复").put("sentAt",1);
        sample.put(last);
        try {
            ui(() -> {
                set(chat, "transcript", sample);
                set(chat, "flightRow", last);
                call(chat, "render");
                return null;
            });
            awaitLayout(rows, 0);
            int emptyHeight = composer.getHeight();
            result.putString("composer", emptyHeight + "," + composer.getWidth());
            // Earlier rows may be paged out. Follow a message by identity even after prepends.
            JSONObject selected = sample.getJSONObject(41);
            TextView paragraph = ui(() -> {
                check(!scroll.canScrollVertically(1) && scroll.canScrollVertically(-1), "chat did not start at bottom");
                TextView text = rows.findViewWithTag(selected);
                check(text != null, "assistant paragraph not loaded");
                scroll.scrollTo(0, text.getTop());
                android.text.Selection.setSelection((android.text.Spannable) text.getText(), 0, 4);
                return text;
            });
            awaitLayout(rows, 0);
            int offset = scroll.getScrollY();
            ui(() -> {
                call(chat, "markLocalReceipt");
                call(chat, "render");
                return null;
            });
            awaitLayout(rows, 0);
            int afterReceipt = scroll.getScrollY();
            ui(() -> {
                sample.put(new JSONObject().put("role","event").put("text","检查列表"));
                call(chat, "render");
                sample.put(new JSONObject().put("role","assistant").put("text","已完成检查，结果保存在本机。"));
                call(chat, "render");
                return null;
            });
            captureBubbles(rows, "reading");
            result.putString("scroll", offset + "," + afterReceipt + "," + scroll.getScrollY());
            check(offset > 0 && offset == afterReceipt && offset == scroll.getScrollY(), "updates moved the reader");
            check(paragraph == rows.findViewWithTag(selected) && paragraph.getSelectionStart() == 0 && paragraph.getSelectionEnd() == 4,
                    "updates rebuilt selected text");
            check(findReceipt(rows.findViewWithTag(last), "对方已收到") != null, "receipt lost on append");
            Button latest = (Button) field(scroll, "latest");
            check(latest.isShown() && "有新消息".contentEquals(latest.getContentDescription()), "unread reply not indicated");
            check(draft.getMaxLines() == 1 && composer.getHeight() <= Math.round(58 * draft.getResources().getDisplayMetrics().density),
                    "empty composer is taller than one row");
            check(findReceipt(composer,"添加图片或文件") != null && findReceipt(composer,"语音输入") != null,
                    "attachment or microphone missing an accessible name");
            ui(() -> { draft.setText("第一行\n第二行\n第三行\n第四行\n第五行\n第六行"); return null; });
            awaitLayout(rows, 0);
            check(draft.getMaxLines() == 5 && draft.getLineCount() >= 6 && composer.getHeight() > emptyHeight,
                    "composer did not expand for a real draft");
            check(scroll.getScrollY() == offset, "draft expansion moved the reader");
            // Reproduce the 134 dp left above a landscape keyboard, independent of the emulator's IME.
            View panel = (View) composer.getParent();
            int previousHeight = panel.getLayoutParams().height;
            ui(() -> {
                draft.requestFocus();
                panel.getLayoutParams().height = Math.round(134 * draft.getResources().getDisplayMetrics().density);
                panel.requestLayout();
                return null;
            });
            awaitLayout(rows, 0);
            awaitLayout(rows, 0);
            result.putString("compactDraft", draft.getMaxLines() + "," + draft.getLineCount() + ","
                    + scroll.getHeight() + "," + composer.getHeight() + "," + panel.getHeight());
            check(draft.getMaxLines() <= 2 && draft.getLineCount() >= 6 && scroll.getHeight() > 0,
                    "keyboard left no space to read");
            check(composer.getBottom() <= panel.getHeight() - panel.getPaddingBottom()
                    && composer.getTop() >= panel.getPaddingTop(), "keyboard clipped composer controls");
            ui(() -> {
                panel.getLayoutParams().height = previousHeight;
                panel.requestLayout();
                panel.requestFocus();
                return null;
            });
            awaitLayout(rows, 0);
            awaitLayout(rows, 0);
            check(draft.getMaxLines() == 5 && scroll.getScrollY() == offset, "keyboard changed draft or reading position");
            ui(() -> {
                draft.setText("");
                scroll.fling(-5000);
                latest.performClick();
                return null;
            });
            awaitLayout(rows, 0);
            SystemClock.sleep(220);
            check(!scroll.canScrollVertically(1) && !latest.isShown() && composer.getHeight() == emptyHeight,
                    "jump or composer collapse failed");
            ui(() -> {
                sample.put(new JSONObject().put("role","assistant").put("text","接着看最新一条。"));
                call(chat, "render");
                return null;
            });
            awaitLayout(rows, 0);
            check(!scroll.canScrollVertically(1) && !latest.isShown(), "new updates no longer follow bottom");
            ui(() -> {
                scroll.scrollTo(0, offset);
                sample.put(new JSONObject().put("role","user").put("text","后台队列"));
                call(chat, "render");
                return null;
            });
            awaitLayout(rows, 0);
            check(scroll.getScrollY() == offset && "回到最新".contentEquals(latest.getContentDescription()),
                    "queued question interrupted reading or appeared as a reply");
        } finally {
            ui(() -> {
                set(chat, "transcript", previous);
                set(chat, "flightRow", previousFlight);
                draft.setText(previousDraft);
                call(chat, "render");
                return null;
            });
            awaitLayout(rows, 0);
        }
    }

    private void verifyAssistantReceipts(Activity activity) throws Exception {
        Object assistant=field(activity,"assistantChats");
        ui(() -> {
            Method open=assistant.getClass().getDeclaredMethod("openChat", String.class, String.class);
            open.setAccessible(true); open.invoke(assistant,"qa-flight","QA assistant");
            return null;
        });
        waitForIdleSync();
        ui(() -> {
            Method remember=assistant.getClass().getDeclaredMethod("rememberTurn",JSONObject.class);
            Method render=assistant.getClass().getDeclaredMethod("render",boolean.class);
            remember.setAccessible(true); render.setAccessible(true);
            JSONObject turn=new JSONObject().put("clientMessageId","qa-assistant")
                    .put("text","收件状态测试").put("createdAt",System.currentTimeMillis()-60000);
            View list=(View)field(assistant,"messages");
            for(String state:new String[]{"pending","failed","pending","completed"}) {
                remember.invoke(assistant,turn.put("status",state));
                render.invoke(assistant,false);
                String mark=state.equals("completed")?"已完成":"已发出";
                check(findReceipt(list,mark)!=null,"expected assistant receipt: "+state);
            }
            remember.invoke(assistant,turn.put("status","failed").put("receivedAt",System.currentTimeMillis()));
            render.invoke(assistant,false);
            check(findReceipt(list,"对方已收到")!=null,"response failure revoked previous delivery");
            render.invoke(assistant,false);
            check(findReceipt(list,"对方已收到")!=null,"history refresh lost receipt");
            return null;
        });
        waitForIdleSync(); capture("assistant-received");
        ui(() -> {call(assistant,"closeChat");return null;});
    }

    private boolean hasReceived() throws Exception {
        return ui(()-> findReceipt((View)field(chat,"rows"),"对方已收到")!=null);
    }

    private static View findReceipt(View root,String label) {
        if (label.contentEquals(root.getContentDescription()==null?"":root.getContentDescription())) return root;
        if(root instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++) {
                View node=findReceipt(group.getChildAt(i),label); if(node!=null)return node;
            }
        }
        return null;
    }

    private static View findText(View root, String label) {
        if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findText(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void verifyRoundFeedback() throws Exception {
        Object listener=ui(()->{
            set(chat,"running",true);
            call(chat,"updateControls");
            check((Boolean)field(field(chat,"composer"),"taskRunning"),"running task left the border idle");
            Method create=null;
            for(Method m:chat.getClass().getDeclaredMethods()) if(m.getName().equals("listener"))create=m;
            create.setAccessible(true);
            return create.invoke(chat,field(chat,"runId"),field(chat,"sessionId"),"",null,-1L,null,"");
        });
        Object beam=field(chat,"composer");
        boolean reduced=ui(()->(Boolean)field(beam,"reduced"));
        double before=ui(()->(Double)field(beam,"travelSeconds"));
        SystemClock.sleep(1100);
        if(reduced) check(before==ui(()->(Double)field(beam,"travelSeconds")),"reduced motion still animated the border");
        else check(ui(()->(Double)field(beam,"speed"))>.8,"busy border did not accelerate");
        Method status=listener.getClass().getDeclaredMethod("onStatus",String.class); status.setAccessible(true);
        for(String line:new String[]{"正在请求模型（第 1/6 轮）…","执行工具 1/6：测试工具","正在请求模型（第 2/6 轮）…"}) {
            status.invoke(listener,line); waitForIdleSync();
            ui(()->{
                TextView banner=(TextView)field(chat,"status");
                if(line.startsWith("执行"))check(banner.getVisibility()==View.VISIBLE&&line.contentEquals(banner.getText()),"tool feedback hidden");
                else check(banner.getVisibility()!=View.VISIBLE&&!((JSONArray)field(chat,"transcript")).toString().contains(line),"model round leaked");
                return null;
            });
        }
        ui(()->{set(chat,"running",false);call(chat,"updateControls");
            check(!(Boolean)field(field(chat,"composer"),"taskRunning"),"completed task left border running");return null;});
        SystemClock.sleep(900);
        if(!reduced) check(ui(()->(Double)field(beam,"speed"))<.55,"idle border did not slow down");
    }

    private void verifyRoomReceipts(Activity activity)throws Exception {
        Object room=field(activity,"researchRoom");
        ui(()->{
            set(room,"account","qa-owner");set(room,"ready",true);
            Method open=room.getClass().getDeclaredMethod("open",boolean.class);
            open.setAccessible(true);open.invoke(room,false);return null;
        });waitForIdleSync();
        ui(()->{
            set(room, "directory", new JSONObject().put("replyOptions",new JSONObject()));
            Method add=room.getClass().getDeclaredMethod("addDiscussionCard",JSONObject.class,java.util.List.class,java.util.Map.class);
            add.setAccessible(true);ViewGroup list=(ViewGroup)field(room,"transcript");
            JSONObject message=new JSONObject().put("id","fixture").put("text","多人会话回执")
                .put("authorName","演示成员").put("createdAt",1).put("targetDeviceIds",new JSONArray().put("agent-a").put("agent-b"));
            JSONObject task = new JSONObject().put("id","qa-task").put("targetDeviceId","agent-a")
                    .put("roomAgentName","QA Agent").put("status","running");
            for (String phase : new String[]{"foreign","sent","received","completed"}) {
                list.removeAllViews();
                boolean own = !"foreign".equals(phase);
                message.put("authorId",own ? "qa-owner" : "other");
                if ("received".equals(phase) || "completed".equals(phase)) message.put("receivedAt",1);
                if ("completed".equals(phase)) task.put("status","completed").put("result","已收到");
                add.invoke(room,message,java.util.Collections.singletonList(task),java.util.Collections.emptyMap());
                ViewGroup thread=(ViewGroup)list.getChildAt(0);
                check(thread.getChildCount()==2,"reply detached from its root message");
                android.widget.LinearLayout.LayoutParams post=(android.widget.LinearLayout.LayoutParams)thread.getChildAt(0).getLayoutParams();
                android.widget.LinearLayout.LayoutParams reply=(android.widget.LinearLayout.LayoutParams)thread.getChildAt(1).getLayoutParams();
                check(own ? post.getMarginStart()>0 && post.getMarginEnd()==0 : post.getMarginEnd()>0 && post.getMarginStart()==0,"message on wrong side");
                check(reply.getMarginStart()==0 && reply.getMarginEnd()>0,"agent reply on wrong side");
                View bubble = thread.getChildAt(0);
                if (!own) {
                    check(findReceipt(bubble,"已发出")==null && findReceipt(bubble,"对方已收到")==null
                            && findReceipt(bubble,"已完成")==null, "another user's message gained ticks");
                } else if ("completed".equals(phase)) {
                    check(findReceipt(bubble,"已完成")!=null, "completed room receipt missing");
                } else if ("received".equals(phase)) {
                    check(findReceipt(bubble,"对方已收到")!=null, "missing room receipt");
                } else {
                    check(findReceipt(bubble,"已发出")!=null && findReceipt(bubble,"对方已收到")==null,
                            "partial delivery gained double ticks");
                }
            }
            return null;
        });
        waitForIdleSync(); capture("room-received");
    }

    private void verifyAgyQuota(Activity activity)throws Exception {
        ui(()->{
            Object account=field(activity,"accounts");
            Method open=account.getClass().getDeclaredMethod("openQuota",String.class);
            open.setAccessible(true);open.invoke(account,"agy");
            JSONObject entry=new JSONObject().put("limitName","Gemini").put("primary",
                    new JSONObject().put("usedPercent",50.2).put("windowDurationMins",10080));
            JSONObject unknown=new JSONObject().put("limitName","Claude").put("unavailableReason","missing_window");
            set(account,"quotaLoaded",true);
            set(account,"quotaData",new JSONObject().put("rateLimitsByLimitId",new JSONObject().put("gemini",entry).put("unknown",unknown)));
            call(account,"renderQuota");
            ViewGroup panel=(ViewGroup)field(account,"quotaPanel");
            check(panel.getChildCount()==3,"unexpected quota rows");
            ViewGroup row=(ViewGroup)panel.getChildAt(1);
            check(row.getChildCount()==2 && row.getContentDescription().toString().contains("49.8%"),"missing percentage ring");
            check(panel.getChildAt(2) instanceof TextView && ((TextView)panel.getChildAt(2)).getText().toString().contains("没有数据"),"missing quota shown as a ring");
            return null;
        });
        waitForIdleSync();capture("agy-quota");
    }

    private void verifyRoomToolApprovals(Activity activity) throws Exception {
        Object room = field(activity, "researchRoom");
        ui(() -> {
            Method block = room.getClass().getDeclaredMethod("buildReplyBlock", JSONObject.class, int.class);
            block.setAccessible(true);
            JSONObject approval = new JSONObject().put("id", "room-approval").put("decision", JSONObject.NULL)
                    .put("summary", "Search public test documentation");
            JSONObject task = new JSONObject().put("id", "room-task").put("roomAgentName", "Tool agent")
                    .put("status", "running").put("approval", approval);
            set(room, "project", new JSONObject().put("id", "room-project"));
            set(room, "directory", new JSONObject().put("canApproveRoomTools", false));
            View member = (View) block.invoke(room, task, 0);
            check(findText(member, "等待团队所有者审批工具调用") != null, "member cannot see pending tool approval");
            check(findText(member, "允许一次") == null && findText(member, "拒绝") == null
                    && findText(member, approval.getString("summary")) == null, "approval controls or details leaked to member");
            set(room, "directory", new JSONObject().put("canApproveRoomTools", true));
            View owner = (View) block.invoke(room, task, 0);
            check(findText(owner, "允许一次") instanceof Button && findText(owner, "拒绝") instanceof Button
                    && findText(owner, approval.getString("summary")) != null, "owner tool actions missing");
            task.put("status", "failed").put("result", "collab_room_tool_denied");
            View denied = (View) block.invoke(room, task, 0);
            check(findText(denied, "回复失败 · 工具调用未获批准，本轮没有生成回复") != null,
                    "tool denial displayed as an opaque reply");
            check(findText(denied, "允许一次") == null, "finished approval remained actionable");
            task.put("result", "collab_room_no_final_reply");
            View emptyReply = (View) block.invoke(room, task, 0);
            check(findText(emptyReply, "回复失败 · 助手已结束本轮，但没有生成回复正文") != null,
                    "empty reply did not show a helpful failure");
            return null;
        });
    }

    private static void set(Object owner,String name,Object value)throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }

    private int users() throws Exception {
        return ui(() -> { JSONArray rows=(JSONArray)field(chat,"transcript"); int n=0;
            for(int i=0;i<rows.length();i++)if("user".equals(rows.getJSONObject(i).optString("role")))n++; return n; });
    }
    private void gesture(int action,int offset) {
        if(action==MotionEvent.ACTION_DOWN)down=SystemClock.uptimeMillis();
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,center[0]+offset,center[1],0);
        sendPointerSync(e);e.recycle();
    }
    private void capture(String name) throws Exception {
        if (DeviceQa.isolated(this)) {
            DeviceQa.capture(this, (View) field(chat, "composer"), name);
            return;
        }
        Bitmap screen=getUiAutomation().takeScreenshot();
        check(screen!=null,"screenshot unavailable");
        File out=new File(getTargetContext().getExternalFilesDir(null),"send-flight-qa");out.mkdirs();
        try(FileOutputStream f=new FileOutputStream(new File(out,name+".png"))) {screen.compress(Bitmap.CompressFormat.PNG,100,f);}
        screen.recycle();
    }
    private <T>T ui(Callable<T> action)throws Exception {FutureTask<T> f=new FutureTask<>(action);runOnMainSync(f);return f.get();}
    private static Object field(Object owner,String name)throws Exception {Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
    private static void call(Object owner,String name)throws Exception {Method m=owner.getClass().getDeclaredMethod(name);m.setAccessible(true);m.invoke(owner);}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
