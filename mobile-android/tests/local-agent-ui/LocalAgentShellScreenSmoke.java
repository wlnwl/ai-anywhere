package local.ai.anywhere.qa;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercise the real chat composer, consent sheets, system Settings, and model request on an empty QA user. */
public final class LocalAgentShellScreenSmoke extends Instrumentation {
    private static final String KEY = "loopback-fixture-only", MODEL = "screen-fixture";
    private Activity activity;
    private Object chat, credentials;
    private String stage = "guard", profile;
    private boolean isolated;
    private int requests, width, height;
    private double similarity;
    private Bitmap reference;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        isolated = args != null && "yes".equals(args.getString("isolated"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        SSLSocketFactory previous = HttpsURLConnection.getDefaultSSLSocketFactory();
        try {
            require(isolated, "supply isolated=yes only on a dedicated emulator or fresh Android test user");
            activity = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere",
                    "local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = get(activity, "localAgentUi"); credentials = get(chat, "credentials");
            require(!(Boolean)get(activity, "ready") && ((String)get(activity, "server")).isEmpty(), "connected account");
            require(((List<?>)get(invoke(credentials, "snapshot"), "profiles")).isEmpty(), "existing model configuration");
            require(!activity.getSharedPreferences("local_agent_chats", 0).contains("index"), "existing chats");
            SSLContext tls = ChatModelFixture.tls(getContext());
            HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
            try (ServerSocket server = tls.getServerSocketFactory().createServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
                server.setSoTimeout(35000);
                Class<?> config = activity.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Config");
                Constructor<?> ctor = config.getDeclaredConstructor(String.class,String.class,String.class);
                ctor.setAccessible(true);
                Object saved = method(credentials, "saveProfile",String.class,String.class,config,boolean.class)
                        .invoke(credentials,null,"QA 本机模型",ctor.newInstance("https://127.0.0.1:"+server.getLocalPort()+"/v1/chat/completions",MODEL,KEY),true);
                profile = (String)get(saved, "id");
                ui(() -> {invoke(chat, "open"); invoke(chat, "newChat"); return null;});
                for (String kind : new String[]{"shell","discard","send"}) exercise(server,kind);
            }
            result.putBoolean("shell_read_real_model",true);
            result.putBoolean("discard_excluded_pixels",true);
            result.putInt("confirmed_jpeg_width",width); result.putInt("confirmed_jpeg_height",height);
            result.putDouble("settings_pixel_match",similarity);
            result.putInt("loopback_model_requests",requests); result.putBoolean("ok",true);
        } catch (Throwable e) {
            result.putString("stage",stage);
            for(int i=0;e!=null && i<5;i++,e=e.getCause()) result.putString("error_"+i,String.valueOf(e));
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(previous);
            if(reference!=null) reference.recycle();
            if(profile!=null) try {method(credentials,"delete",String.class).invoke(credentials,profile);} catch(Exception e){result.putString("cleanup_error",String.valueOf(e));}
        }
        finish(result.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED,result);
    }

    private void exercise(ServerSocket server,String kind) throws Exception {
        stage=kind+"_model";
        boolean shell=kind.equals("shell"), send=kind.equals("send");
        String tool=shell?"read_diagnostic_query":"view_phone_screen";
        FutureTask<Void> responder=new FutureTask<>(() -> {
            ChatModelFixture.exchange(server,KEY,request -> {
                requests++;
                JSONArray available=request.getJSONArray("tools");
                boolean found=false;
                for(int i=0;i<available.length();i++) if(tool.equals(available.getJSONObject(i).getJSONObject("function").getString("name"))) found=true;
                require(found && MODEL.equals(request.getString("model")),"missing tool or wrong recipient");
                require(!request.toString().contains("data:image/"),"unexpected image in first request");
                JSONObject args=new JSONObject();
                if(shell) args.put("query","getprop ro.product.model");
                JSONObject fn=new JSONObject().put("name",tool).put("arguments",args.toString());
                return new JSONObject().put("role","assistant").put("content","").put("tool_calls",new JSONArray()
                        .put(new JSONObject().put("type","function").put("id","test_"+kind).put("function",fn)));
            });
            ChatModelFixture.exchange(server,KEY,request -> {
                requests++;
                JSONArray turns=request.getJSONArray("messages");
                JSONObject reply=turns.getJSONObject(turns.length()-1);
                require("tool".equals(reply.optString("role")),"no tool receipt");
                String content=reply.optString("content");
                if(shell) require(content.contains(Build.MODEL),"shell did not return this device model: "+content);
                else if(send) verifyImage(turns);
                else require(content.contains("丢弃")&&!request.toString().contains("data:image/"),"discard leaked an image");
                return new JSONObject().put("role","assistant").put("content","QA-"+kind+"-OK");
            });
            return null;
        });
        Thread worker=new Thread(responder,"local-screen-qa-https"); worker.setDaemon(true); worker.start();
        String prompt=shell?"请用手机 Shell 执行 getprop ro.product.model，告诉我输出。":"请查看我的手机当前页面，告诉我屏幕上显示了什么。";
        ui(() -> {((EditText)get(chat,"input")).setText(prompt); require(((View)get(chat,"send")).performClick(),"composer send"); return null;});
        stage=kind+"_consent";
        LocalAgentCalendarSmoke.click(this,shell?"继续":"允许本次截图");
        if(!shell) {
            stage=kind+"_settings";
            ui(() -> {activity.startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS)); return null;});
            waitFor(() -> {
                AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
                return root!=null && "com.android.settings".contentEquals(root.getPackageName());
            },"display settings did not open");
            SystemClock.sleep(600);
            if(send) {
                reference=getUiAutomation().takeScreenshot();
                require(reference!=null,"missing settings reference");
            }
            waitFor(() -> {
                Object turn=get(get(chat,"tools"),"turnTools");
                if(turn==null)return true;
                Object capture=get(get(turn,"screen"),"dialog");
                return capture!=null && (get(capture,"jpeg")!=null || Boolean.TRUE.equals(get(capture,"closed")));
            },"no capture result on settings");
            require(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK),"return to chat");
            stage=kind+"_preview";
            LocalAgentCalendarSmoke.click(this,send?"发送这张图":"丢弃截图");
        }
        stage=kind+"_delivery";
        responder.get(30,java.util.concurrent.TimeUnit.SECONDS);
        waitFor(() -> ui(() -> !Boolean.TRUE.equals(get(chat,"running")) && get(chat,"transcript").toString().contains("QA-"+kind+"-OK")), "chat did not show final reply");
        require(!get(chat,"history").toString().contains("data:image/"),"image remained in history");
    }

    private void verifyImage(JSONArray turns) throws Exception {
        int images=0;
        for(int i=0;i<turns.length();i++) {
            JSONObject turn=turns.getJSONObject(i);
            JSONArray parts=turn.optJSONArray("content");
            if(parts==null)continue;
            for(int j=0;j<parts.length();j++) {
                JSONObject img=parts.getJSONObject(j).optJSONObject("image_url");
                if(img==null)continue;
                images++;
                String prefix="data:image/jpeg;base64,", uri=img.getString("url");
                require("user".equals(turn.getString("role")) && uri.startsWith(prefix),"image sent with wrong role or format");
                byte[] bytes=Base64.decode(uri.substring(prefix.length()),Base64.DEFAULT);
                Bitmap actual=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                require(actual!=null && reference!=null,"invalid JPEG or reference");
                width=actual.getWidth(); height=actual.getHeight();
                int matched=0, total=0;
                for(int y=2;y<=18;y++)for(int x=2;x<=18;x++) {
                    int a=actual.getPixel(width*x/20,height*y/20), b=reference.getPixel(reference.getWidth()*x/20,reference.getHeight()*y/20);
                    if(Math.abs(Color.red(a)-Color.red(b))+Math.abs(Color.green(a)-Color.green(b))+Math.abs(Color.blue(a)-Color.blue(b))<80)matched++;
                    total++;
                }
                similarity=(double)matched/total;
                actual.recycle();
                require(similarity>0.85,"JPEG does not match displayed settings: "+similarity);
            }
        }
        require(images==1,"expected exactly one image");
    }
    private static void waitFor(Callable<Boolean> state,String reason) throws Exception {
        long end=SystemClock.elapsedRealtime()+20000;
        do {if(state.call())return;SystemClock.sleep(100);}while(SystemClock.elapsedRealtime()<end);
        throw new AssertionError(reason);
    }
    private <T>T ui(Callable<T> work)throws Exception {FutureTask<T> call=new FutureTask<>(work);runOnMainSync(call);return call.get();}
    private static Method method(Object owner,String name,Class<?>... types)throws Exception {
        Method m=owner.getClass().getDeclaredMethod(name,types);m.setAccessible(true);return m;
    }
    private static Object invoke(Object owner,String name)throws Exception {return method(owner,name).invoke(owner);}
    private static Object get(Object owner,String name)throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    private static void require(boolean good,String reason){if(!good)throw new AssertionError(reason);}
}
