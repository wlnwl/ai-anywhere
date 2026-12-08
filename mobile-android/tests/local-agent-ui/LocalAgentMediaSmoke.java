package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.SystemClock;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

public final class LocalAgentMediaSmoke extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle report = new Bundle();
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        Messenger receipts = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            if (message.what == MediaFixture.RECEIPT && message.getData().getInt("playerPid") != Process.myPid())
                events.offer(message.getData().getString("event"));
            return true;
        }));
        ServiceConnection connection = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) {
                Message hello = Message.obtain(null, MediaFixture.START); hello.replyTo = receipts;
                try { new Messenger(binder).send(hello); } catch (android.os.RemoteException error) { events.offer("disconnected"); }
            }
            public void onServiceDisconnected(ComponentName name) { events.offer("disconnected"); }
        };
        Context target = getTargetContext();
        boolean bound = false;
        String stage = "guard";
        try {
            check(Build.MODEL.contains("Android SDK") || Build.MODEL.contains("sdk_gphone") || Build.FINGERPRINT.contains("generic"), "isolated emulator required");
            Activity activity = startActivitySync(new Intent().setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Object tools = field(field(activity, "localAgentUi"), "tools");
            Class<?> cancel = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Cancellation");
            Object token = Proxy.newProxyInstance(cancel.getClassLoader(), new Class<?>[]{cancel},
                    (proxy, method, args) -> "isCancelled".equals(method.getName()) ? false : null);
            Method execute = tools.getClass().getDeclaredMethod("execute", String.class, JSONObject.class, cancel);
            execute.setAccessible(true);
            stage = "separate_player";
            Intent intent = new Intent().setClassName("local.ai.anywhere.localagentqa", "local.ai.anywhere.qa.MediaFixture");
            bound = target.bindService(intent, connection, Context.BIND_AUTO_CREATE);
            check(bound && "ready".equals(events.poll(5, TimeUnit.SECONDS)), "QA playback service did not become active");
            for (String action : new String[]{"pause","play","next","previous"}) {
                stage = action;
                waitForIdleSync();
                FutureTask<String> work = new FutureTask<>(() -> (String)execute.invoke(tools, "control_media_playback", new JSONObject().put("action",action), token));
                new Thread(work,"qa-media-command").start();
                long deadline = SystemClock.elapsedRealtime() + 6000;
                AlertDialog[] prompt = {null};
                while (prompt[0] == null && SystemClock.elapsedRealtime() < deadline) {
                    runOnMainSync(() -> {
                        try { Object pending = field(tools,"pending"); if (pending != null) prompt[0]=(AlertDialog)field(pending,"dialog"); }
                        catch (Exception error) { throw new RuntimeException(error); }
                    });
                    if (prompt[0] == null) SystemClock.sleep(40);
                }
                check(prompt[0] != null, "shipping consent dialog unavailable");
                runOnMainSync(() -> prompt[0].getButton(AlertDialog.BUTTON_POSITIVE).performClick());
                check(work.get(5, TimeUnit.SECONDS).contains("媒体按键"), "missing tool receipt");
                check(action.equals(events.poll(5,TimeUnit.SECONDS)), "external playback session did not receive " + action);
                if (action.equals("play")) {
                    String sample = (String)execute.invoke(tools, "read_media_status",new JSONObject(),token);
                    check(sample.contains("正在播放") && sample.contains("媒体音量"), "actual active audio and volume read");
                }
            }
            report.putInt("external_session_receipts",4); report.putBoolean("ok",true);
        } catch (Throwable error) {
            report.putString("stage",stage); report.putString("error",String.valueOf(error)); report.putBoolean("ok",false);
        } finally { if (bound) target.unbindService(connection); }
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }
    private static Object field(Object obj,String name) throws Exception {
        Field f=obj.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(obj);
    }
    private static void check(boolean ok,String why) { if (!ok) throw new IllegalStateException(why); }
}
