package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.json.JSONArray;
import org.json.JSONObject;

/** Loopback-only synthetic model asks for two readings through the production chat send path. */
public final class LocalAgentDeviceSmoke extends Instrumentation {
    private String stage = "emulator";
    private String reminderMode;
    private static final String RESTART_FIXTURE = "AI Anywhere QA · simulated force-stop recovery";
    private static final String TEST_KEY = "emulator-fixture-only";
    private static final String ANSWER = "模拟服务已收到本机内存和型号。";
    @Override public void onCreate(Bundle args) { super.onCreate(args); reminderMode=args==null ? null : args.getString("reminder"); start(); }
    @Override public void onStart() {
        Bundle report = new Bundle();
        SSLSocketFactory before = HttpsURLConnection.getDefaultSSLSocketFactory();
        Object credentials = null;
        boolean seeded = false;
        try {
            check(Build.MODEL.contains("Android SDK") || Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone"));
            Activity activity = startActivitySync(new Intent(Intent.ACTION_MAIN)
                    .setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            check(!(Boolean) field(activity,"ready") && ((String)field(activity,"server")).isEmpty());
            if ("seed".equals(reminderMode) || "verify".equals(reminderMode)) {
                stage = "force_stop_recovery_" + reminderMode;
                Class<?> reminders = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentReminders");
                if ("seed".equals(reminderMode)) {
                    method(reminders,"add",Context.class,String.class,long.class).invoke(null,activity,RESTART_FIXTURE,System.currentTimeMillis()+12000L);
                } else {
                    NotificationManager nm = activity.getSystemService(NotificationManager.class);
                    boolean delivered = false;
                    long until = SystemClock.elapsedRealtime()+90000;
                    while (!delivered && SystemClock.elapsedRealtime()<until) {
                        for (StatusBarNotification n : nm.getActiveNotifications()) {
                            if (RESTART_FIXTURE.contentEquals(n.getNotification().extras.getCharSequence("android.text",""))) {
                                delivered=true; nm.cancel(n.getTag(),n.getId());
                            }
                        }
                        if (!delivered) SystemClock.sleep(450);
                    }
                    check(delivered);
                }
                report.putString("reminder",reminderMode); report.putBoolean("ok",true);
                finish(Activity.RESULT_OK,report); return;
            }
            Object chat = field(activity,"localAgentUi");
            credentials = field(chat,"credentials");
            check(method(credentials.getClass(),"load").invoke(credentials) == null);
            stage = "local_tls";
            SSLContext tls = context();
            try (ServerSocket server = tls.getServerSocketFactory().createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
                server.setSoTimeout(18000);
                // Confined to this instrumentation process, pinned to its own generated test certificate.
                HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
                AtomicReference<Throwable> failure = new AtomicReference<>();
                Thread fixture = new Thread(() -> {
                    try { for (int round = 0; round < 3; round++) exchange(server, round); }
                    catch (Throwable error) { failure.set(error); }
                });
                fixture.start();
                Class<?> config = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                Constructor<?> ctor = config.getDeclaredConstructor(String.class,String.class,String.class); ctor.setAccessible(true);
                Object value = ctor.newInstance("https://127.0.0.1:" + server.getLocalPort(),"fixture",TEST_KEY);
                method(credentials.getClass(),"save",config).invoke(credentials,value);
                seeded = true;
                stage = "real_chat_submit";
                ui(() -> {
                    View entry = find(activity.getWindow().getDecorView(),"打开手机 Agent，无需连接电脑");
                    check(entry != null && entry.performClick());
                    View panel = ((Dialog)field(chat,"dialog")).getWindow().getDecorView();
                    check(find(panel,"新建").performClick());
                    ((EditText)field(chat,"input")).setText("/排查 手机卡顿的原因");
                    check(((View)field(chat,"send")).performClick());
                });
                stage = "fixture_tool_round_trips";
                fixture.join(48000);
                if (failure.get() != null) throw new IllegalStateException("fixture", failure.get());
                check(!fixture.isAlive());
                long until = SystemClock.elapsedRealtime() + 7000;
                final boolean[] running = {true};
                while (running[0] && SystemClock.elapsedRealtime() < until) {
                    ui(() -> running[0] = (Boolean)field(chat,"running")); SystemClock.sleep(55);
                }
                JSONArray transcript = (JSONArray)field(chat,"transcript");
                check(ANSWER.equals(transcript.getJSONObject(transcript.length()-1).getString("text")));
                report.putInt("https_requests",3); report.putInt("real_device_reads",2);
            }
            stage = "notification_delivery";
            Class<?> reminders = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentReminders");
            check((Boolean)method(reminders,"notificationsEnabled",Context.class).invoke(null,activity));
            Method add = method(reminders,"add",Context.class,String.class,long.class);
            Method remove = method(reminders,"remove",Context.class,String.class);
            Object later = add.invoke(null,activity,"fixture cancellation",System.currentTimeMillis()+86400000L);
            String id = (String)field(later,"id");
            check((Boolean)remove.invoke(null,activity,id) && !(Boolean)remove.invoke(null,activity,id));
            Object soon = add.invoke(null,activity,"fixture due notification",System.currentTimeMillis()+2000L);
            id = (String)field(soon,"id");
            NotificationManager nm = activity.getSystemService(NotificationManager.class);
            long deadline = SystemClock.elapsedRealtime()+90000;
            boolean shown = false;
            while (!shown && SystemClock.elapsedRealtime() < deadline) {
                for (StatusBarNotification n : nm.getActiveNotifications()) if (id.equals(n.getTag())) shown = true;
                if (!shown) SystemClock.sleep(400);
            }
            check(shown && !(Boolean)remove.invoke(null,activity,id)); nm.cancel(id,1);
            report.putBoolean("reminder_cancel_and_delivery",true);
            report.putBoolean("ok",true);
        } catch (Throwable error) {
            report.putBoolean("ok",false); report.putString("stage",stage);
            for (int i=0; error!=null && i<4; i++,error=error.getCause()) {
                report.putString("error_"+i,error.getClass().getSimpleName()+" at "+error.getStackTrace()[0].getLineNumber());
            }
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(before);
            if (seeded) try { method(credentials.getClass(),"clear").invoke(credentials); }
            catch (Exception e) { report.putBoolean("ok",false); report.putString("cleanup","failed"); }
        }
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED,report);
    }
    private SSLContext context() throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        char[] password = "fixture-only".toCharArray();
        try (InputStream in = getContext().getAssets().open("loopback-test.p12")) { store.load(in,password); }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); keys.init(store,password);
        final X509Certificate fixture = (X509Certificate)store.getCertificate("fixture");
        X509TrustManager pinned = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c,String a) throws java.security.cert.CertificateException { throw new java.security.cert.CertificateException(); }
            public void checkServerTrusted(X509Certificate[] c,String a) throws java.security.cert.CertificateException {
                if (c.length != 1 || !fixture.equals(c[0])) throw new java.security.cert.CertificateException();
            }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[]{fixture}; }
        };
        SSLContext tls = SSLContext.getInstance("TLS"); tls.init(keys.getKeyManagers(),new TrustManager[]{pinned},null); return tls;
    }
    private static void exchange(ServerSocket server,int round) throws Exception {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(7000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            check(line(in).equals("POST /v1/chat/completions HTTP/1.1"));
            int size = -1; boolean auth = false;
            for (String h; !(h=line(in)).isEmpty();) {
                String[] p = h.split(":",2);
                if ("content-length".equalsIgnoreCase(p[0])) size=Integer.parseInt(p[1].trim());
                if ("authorization".equalsIgnoreCase(p[0])) auth=("Bearer "+TEST_KEY).equals(p[1].trim());
            }
            check(auth && size>0 && size<240000);
            byte[] body = new byte[size];
            new java.io.DataInputStream(in).readFully(body);
            JSONObject data = new JSONObject(new String(body,StandardCharsets.UTF_8));
            JSONArray messages=data.getJSONArray("messages");
            JSONObject last=messages.getJSONObject(messages.length()-1);
            if (round == 0) check(data.getJSONArray("tools").toString().contains("read_diagnostic_query") && "user".equals(last.optString("role")));
            else {
                check("tool".equals(last.getString("role")) && ("probe"+(round-1)).equals(last.getString("tool_call_id")));
                String text = last.getString("content");
                check(text.contains("退出码：0") && (round == 1 ? text.matches("(?s).*MemTotal:\\s+[1-9][0-9]+ kB.*") : text.contains(Build.MODEL)));
            }
            JSONObject msg = new JSONObject().put("role","assistant").put("content",round == 2 ? ANSWER : "");
            if (round < 2) {
                String query = round == 0 ? "cat /proc/meminfo | head -n 1" : "getprop ro.product.model";
                JSONObject fn = new JSONObject().put("name","read_diagnostic_query").put("arguments",new JSONObject().put("query",query).toString());
                msg.put("tool_calls",new JSONArray().put(new JSONObject().put("id","probe"+round).put("type","function").put("function",fn)));
            }
            byte[] result = new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",msg)
                    .put("finish_reason",round==2 ? "stop" : "tool_calls"))).toString().getBytes(StandardCharsets.UTF_8);
            OutputStream out=socket.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "+result.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(result); out.flush();
        }
    }
    private static String line(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (;;) { int c=in.read(); if(c<0) throw new EOFException(); if(c==10) break; if(c!=13) b.write(c); check(b.size()<8192); }
        return b.toString("US-ASCII");
    }
    interface Action { void run() throws Exception; }
    private void ui(Action step) throws Exception {
        AtomicReference<Exception> failure=new AtomicReference<>();
        runOnMainSync(() -> { try { step.run(); } catch(Exception e) { failure.set(e); } });
        if(failure.get()!=null) throw failure.get();
    }
    private static Object field(Object owner,String name) throws Exception {
        Field f=owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner);
    }
    private static Method method(Class<?> type,String name,Class<?>... args) throws Exception {
        Method m=type.getDeclaredMethod(name,args); m.setAccessible(true); return m;
    }
    private static void check(boolean condition) { if (!condition) throw new IllegalStateException("fixture assertion"); }
    private static View find(View view,String label) {
        if ((view.getContentDescription()!=null && label.contentEquals(view.getContentDescription()))
                || (view instanceof TextView && label.contentEquals(((TextView)view).getText()))) return view;
        if(view instanceof ViewGroup) for(int i=0; i<((ViewGroup)view).getChildCount(); i++) {
            View child=find(((ViewGroup)view).getChildAt(i),label); if(child!=null) return child;
        }
        return null;
    }
}
