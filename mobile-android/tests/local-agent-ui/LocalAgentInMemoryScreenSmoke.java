package local.ai.anywhere.qa;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** Device smoke with a fresh, in-memory runner. No model profiles, saved chats, or network transport. */
public final class LocalAgentInMemoryScreenSmoke extends Instrumentation {
    private static final String APP = "local.ai.anywhere";
    private static final String MODEL = "in-memory-screen-qa";
    private Activity activity;
    private Object tools, turn, call;
    private volatile int requests;
    private volatile String fixtureFailure;
    private Bitmap settingsReference;
    private String settingsPackage, stage = "start", selection;
    private boolean hostReturn;
    private final Bundle report = new Bundle();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        selection = args == null ? "all" : args.getString("mode", "all");
        hostReturn = args != null && Boolean.parseBoolean(args.getString("hostReturn", "false"));
        report.putBoolean("host_returns_from_settings", hostReturn);
        mark("instrumentation_created");
        start();
    }

    @Override public void onStart() {
        try {
            check(selection.matches("all|shell|discard|send"), "mode must be all, shell, discard or send");
            mark("instrumentation_started");
            Intent main = new Intent(Intent.ACTION_MAIN).setClassName(APP, APP + ".MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ActivityMonitor monitor = addMonitor(APP + ".MainActivity",null,false);
            try {
                mark("launching_main");
                getTargetContext().startActivity(main);
                activity = monitor.waitForActivityWithTimeout(4000);
                if (activity == null) {
                    mark("waiting_for_host_main");
                    Bundle hint = new Bundle();
                    hint.putString("host_command", "adb shell am start -W -a android.intent.action.MAIN -f 0x10000000 -n local.ai.anywhere/.MainActivity");
                    sendStatus(1,hint);
                    activity = monitor.waitForActivityWithTimeout(90000);
                }
                check(activity != null, "host did not start MainActivity");
            } finally { removeMonitor(monitor); }
            mark("main_attached");
            await(() -> ui(() -> Boolean.TRUE.equals(field(activity,"foreground")) && !activity.isFinishing() && !activity.isDestroyed()),
                    "MainActivity was attached but never resumed");
            tools = ui(() -> create(type("LocalAgentTools"), new Class<?>[]{activity.getClass()}, activity));
            for (String step : new String[]{"shell", "discard", "send"}) {
                if (selection.equals("all") || selection.equals(step)) runTurn(step);
            }
            report.putBoolean("ok", true);
        } catch (Throwable e) {
            report.putString("stage", stage);
            if (fixtureFailure != null) report.putString("fixture_error",fixtureFailure);
            for (int i = 0; e != null && i < 5; i++, e = e.getCause()) report.putString("error_" + i, String.valueOf(e));
        } finally {
            try {
                if (call != null) invoke(call, "cancel");
                if (turn != null) ui(() -> invoke(turn, "close"));
                if (!hostReturn && onSettings()) getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            } catch (Exception e) { report.putString("cleanup_error", String.valueOf(e)); }
            if (settingsReference != null) settingsReference.recycle();
        }
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void runTurn(String step) throws Exception {
        mark(step + "_start");
        boolean shell = step.equals("shell"), send = step.equals("send");
        final String expectedModel = shell ? deviceModel() : "";
        fixtureFailure = null;
        String tool = shell ? "read_diagnostic_query" : "view_phone_screen";
        String prompt = shell ? "请用手机 Shell 执行 getprop ro.product.model。" : "请查看我现在的手机页面。";
        CountDownLatch done = new CountDownLatch(1);
        Object[] outcome = new Object[2];
        Class<?> provider = type("LocalAgentRunner$Provider"), config = type("LocalAgentRunner$Config");
        Method factory = config.getDeclaredMethod("forRelay", provider, String.class, String.class, String.class);
        factory.setAccessible(true);
        Object profile = factory.invoke(null, provider.getEnumConstants()[0], "https://fixture.invalid", "pc-model:fixture", MODEL);
        turn = ui(() -> method(tools, "beginTurn", String.class, type("LocalAgentHistoryRead"), config, String.class, boolean.class)
                .invoke(tools, prompt, null, profile, MODEL, true));
        requests = 0;
        Object relay = proxy("LocalAgentRunner$RelayTransport", (obj, fn, args) -> {
            if (!"complete".equals(fn.getName())) throw new AssertionError("unexpected transport call");
            check(MODEL.equals(args[2]) && "pc-model:fixture".equals(args[1]), "wrong model");
            JSONObject req = (JSONObject)args[3], message = new JSONObject().put("role", "assistant");
            int round = ++requests;
            if (round == 1) {
                check(req.getJSONArray("tools").toString().contains("\"" + tool + "\"") && !req.toString().contains("data:image/"), "tool unavailable or unexpected initial image");
                JSONObject arguments = new JSONObject();
                if (shell) arguments.put("query", "getprop ro.product.model");
                JSONObject function = new JSONObject().put("name",tool).put("arguments",arguments.toString());
                message.put("content","").put("tool_calls",new JSONArray().put(new JSONObject().put("type","function").put("id","qa_" + step).put("function",function)));
            } else {
                check(round == 2, "unexpected extra model request");
                JSONArray turns = req.getJSONArray("messages");
                JSONObject reply = turns.getJSONObject(turns.length() - 1);
                check("tool".equals(reply.optString("role")), "missing tool receipt");
                String result = reply.optString("content");
                if (!shell) report.putString(step + "_tool_receipt", result.substring(0, Math.min(300,result.length())));
                if (shell) {
                    report.putString("shell_receipt",result.substring(0,Math.min(350,result.length())));
                    boolean outputMatches = false;
                    for (String line : result.split("\n")) if (line.trim().equals(expectedModel)) outputMatches = true;
                    check(outputMatches && result.contains("ro.product.model") && result.contains("EXITED"), "real getprop output mismatch");
                }
                else if (send) compareScreen(turns);
                else check(result.contains("丢弃") && !req.toString().contains("data:image/"), "discard produced image or missing receipt");
                message.put("content", "QA-" + step + "-OK");
            }
            JSONObject choice = new JSONObject().put("message", message).put("finish_reason", round == 1 ? "tool_calls" : "stop");
            return create(type("LocalAgentRunner$RelayResponse"), new Class<?>[]{int.class,JSONObject.class,String.class,String.class},
                    200, new JSONObject().put("choices",new JSONArray().put(choice)), "", "");
        });
        Object runner = create(type("LocalAgentRunner"), new Class<?>[]{config,type("LocalAgentRunner$ToolDispatcher"),type("LocalAgentRunner$RelayTransport")},profile,turn,relay);
        Object listener = proxy("LocalAgentRunner$Listener", (obj, fn, args) -> {
            if ("onComplete".equals(fn.getName())) { outcome[0] = args[0]; done.countDown(); }
            if ("onError".equals(fn.getName())) { outcome[1] = args[0]; done.countDown(); }
            return null;
        });
        JSONArray input = new JSONArray().put(new JSONObject().put("role","user").put("content",prompt));
        call = method(runner,"run",JSONArray.class,type("LocalAgentRunner$Listener")).invoke(runner,input,listener);
        mark(step + "_consent");
        if (shell) {
            // Some builds already authorize this exact app-UID diagnostic for an explicit question.
            await(() -> done.getCount() == 0 || ui(() -> {
                Object pending = field(tools,"pending");
                android.app.AlertDialog dialog = pending == null ? null : (android.app.AlertDialog)field(pending,"dialog");
                if (dialog == null || !dialog.isShowing()) return false;
                return dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
            }), "missing local Shell consent");
        } else {
            await(() -> APP.equals(activePackage()), "test app must be active");
            LocalAgentCalendarSmoke.click(this, "允许本次截图");
            mark(step + "_wait_capture_start");
            Object captureDialog = ui(() -> field(field(turn,"screen"), "dialog"));
            check(captureDialog != null, "missing capture dialog");
            Object capture = field(captureDialog,"capture");
            await(() -> {
                synchronized (capture) { if (Boolean.TRUE.equals(field(capture,"started"))) return true; }
                check(done.getCount()!=0 && !ui(() -> Boolean.TRUE.equals(field(captureDialog,"closed"))), "screen request closed before capture");
                return false;
            }, "capture worker did not start after consent");
            report.putBoolean(step + "_capture_started",true);
            Intent display = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
            settingsPackage = display.resolveActivity(activity.getPackageManager()).getPackageName();
            ui(() -> { activity.startActivity(display); invoke(tools, "onPause"); return null; });
            mark(step + "_settings");
            await(this::onSettings, "display settings did not open");
            if (send) {
                SystemClock.sleep(700);
                check(onSettings(), "settings lost foreground");
                settingsReference = getUiAutomation().takeScreenshot();
                check(settingsReference != null, "missing settings reference");
                if (settingsReference.getConfig() == Bitmap.Config.HARDWARE) {
                    Bitmap readable = settingsReference.copy(Bitmap.Config.ARGB_8888,false);
                    settingsReference.recycle(); settingsReference = readable;
                    check(settingsReference != null,"cannot read settings reference");
                }
            }
            mark(step + "_settings_wait_8s");
            // MIUI can suspend the app while Settings is visible. Return before awaiting app callbacks.
            if (!hostReturn) {
                SystemClock.sleep(8000);
                mark(step + "_return");
                if (onSettings()) {
                    check(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK),"cannot leave Settings");
                } else check(APP.equals(activePackage()),"unexpected foreground; not changing Root-manager permissions");
            }
            await(() -> APP.equals(activePackage()) && ui(() -> Boolean.TRUE.equals(field(activity,"foreground"))), "did not return to app");
            ui(() -> invoke(tools, "onResume"));
            mark(step + "_preview");
            await(() -> ui(() -> {
                if (field(captureDialog,"jpeg")!=null) return true;
                if (Boolean.TRUE.equals(field(captureDialog,"closed")) || done.getCount()==0) {
                    Object screen=field(turn,"screen");
                    String reason=String.valueOf(field(screen,"receipt"));
                    report.putString(step+"_capture_status",reason.substring(0,Math.min(300,reason.length())));
                    throw new IllegalStateException("capture ended without a preview; see capture_status");
                }
                return false;
            }), "no JPEG after returning to the phone Agent");
            LocalAgentCalendarSmoke.click(this, send ? "发送这张图" : "丢弃截图");
        }
        mark(step + "_reply");
        check(done.await(15, TimeUnit.SECONDS), "runner timed out");
        check(outcome[1] == null && outcome[0] != null && requests == 2, outcome[1] == null ? "missing result" : "runner: " + field(outcome[1],"code"));
        check(("QA-" + step + "-OK").equals(field(outcome[0],"text")), "wrong final reply");
        check(!field(outcome[0],"messages").toString().contains("_localImage"), "screen retained in history");
        report.putBoolean(step + "_verified",true);
        report.putInt(step + "_model_requests",requests);
        ui(() -> invoke(turn,"close")); turn = null; call = null;
    }

    private void compareScreen(JSONArray turns) throws Exception {
        int images = 0;
        for (int i = 0; i < turns.length(); i++) {
            JSONObject turn = turns.getJSONObject(i);
            JSONArray parts = turn.optJSONArray("content");
            if (parts == null) continue;
            for (int j = 0; j < parts.length(); j++) {
                JSONObject image = parts.getJSONObject(j).optJSONObject("image_url");
                if (image == null) continue;
                String prefix = "data:image/jpeg;base64,", uri = image.getString("url");
                check("user".equals(turn.getString("role")) && uri.startsWith(prefix), "incorrect photo envelope");
                byte[] bytes = Base64.decode(uri.substring(prefix.length()), Base64.DEFAULT);
                Bitmap photo = BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                check(photo != null && settingsReference != null, "image decode failed");
                try {
                    int matches = 0;
                    for (int y = 2; y <= 18; y++) for (int x = 2; x <= 18; x++) {
                        int a=photo.getPixel(photo.getWidth()*x/20,photo.getHeight()*y/20);
                        int b=settingsReference.getPixel(settingsReference.getWidth()*x/20,settingsReference.getHeight()*y/20);
                        if (Math.abs(Color.red(a)-Color.red(b))+Math.abs(Color.green(a)-Color.green(b))+Math.abs(Color.blue(a)-Color.blue(b)) < 80) matches++;
                    }
                    double score = (double)matches / (17*17);
                    report.putDouble("settings_pixel_match",score);
                    report.putInt("jpeg_width",photo.getWidth()); report.putInt("jpeg_height",photo.getHeight());
                    check(score > .85, "wrong page in image");
                } finally { photo.recycle(); }
                images++;
            }
        }
        check(images == 1, "expected one settings screenshot");
    }

    private String activePackage() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return root == null ? "" : String.valueOf(root.getPackageName());
    }
    private void mark(String name) {
        stage = name;
        Bundle progress = new Bundle(); progress.putString("stage",name);
        sendStatus(1,progress);
    }
    private boolean onSettings() { return settingsPackage != null && settingsPackage.equals(activePackage()); }
    private Class<?> type(String name) throws Exception { return activity.getClassLoader().loadClass(APP + "." + name); }
    private Object proxy(String name, InvocationHandler handler) throws Exception {
        if ("LocalAgentRunner$RelayTransport".equals(name)) {
            InvocationHandler responder = handler;
            handler = (obj,fn,args) -> {
                try { return responder.invoke(obj,fn,args); }
                catch (Throwable error) {
                    fixtureFailure = error.getClass().getSimpleName() + ": " + error.getMessage();
                    throw new IOException("In-memory model fixture failed",error);
                }
            };
        }
        return Proxy.newProxyInstance(activity.getClassLoader(),new Class<?>[]{type(name)},handler);
    }
    private static String deviceModel() throws Exception {
        Process process = new ProcessBuilder("/system/bin/getprop","ro.product.model").start();
        try {
            check(process.waitFor(5,TimeUnit.SECONDS) && process.exitValue()==0,"could not read model reference");
            try (BufferedReader reader=new BufferedReader(new InputStreamReader(process.getInputStream(),"UTF-8"))) {
                String value=reader.readLine();
                check(value!=null && !value.trim().isEmpty(),"empty ro.product.model");
                return value.trim();
            }
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }
    private static Object create(Class<?> type, Class<?>[] signature, Object... args) throws Exception {
        Constructor<?> ctor = type.getDeclaredConstructor(signature); ctor.setAccessible(true); return ctor.newInstance(args);
    }
    private static Object field(Object owner,String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }
    private static Method method(Object owner,String name,Class<?>... signature) throws Exception {
        Method method = owner.getClass().getDeclaredMethod(name,signature); method.setAccessible(true); return method;
    }
    private static Object invoke(Object owner,String name) throws Exception { return method(owner,name).invoke(owner); }
    private <T>T ui(Callable<T> action) throws Exception { FutureTask<T> task = new FutureTask<>(action); runOnMainSync(task); return task.get(); }
    private static void await(Callable<Boolean> test,String message) throws Exception {
        long until=SystemClock.elapsedRealtime()+35000;
        do { if (test.call()) return; SystemClock.sleep(90); } while (SystemClock.elapsedRealtime()<until);
        throw new IllegalStateException(message);
    }
    private static void check(boolean ok,String message) { if (!ok) throw new IllegalStateException(message); }
}
