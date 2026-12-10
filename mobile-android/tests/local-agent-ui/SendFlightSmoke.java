package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.EditText;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercises the installed APK's actual phone-agent composer without a relay or model call. */
public final class SendFlightSmoke extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private Object chat;
    private Button send;
    private EditText input;
    private final int[] center = new int[2];
    private long down;

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            check(java.util.Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains("x86_64"),
                    "use an isolated Android emulator");
            Activity activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(
                    "local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            check(!(Boolean)field(activity,"ready"),"test requires a disconnected computer");
            chat=field(activity,"localAgentUi");
            ui(() -> { call(chat,"open"); call(chat,"newChat"); return null; });
            waitForIdleSync();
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
            while(ui(() -> ((Number)field(send,"acknowledged")).longValue())==0 && SystemClock.uptimeMillis()<until)SystemClock.sleep(30);
            check(ui(() -> ((Number)field(send,"acknowledged")).longValue())>0,"no real local handler completion");
            boolean reduced=Settings.Global.getFloat(activity.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f;
            check(ui(() -> (Boolean)field(send,"reduced"))==reduced,"motion did not follow system preference");
            SystemClock.sleep(720); capture("confirmed");
            check(users()==before+1 && input.length()==0,"drag should submit exactly one message");
            ui(() -> { input.setText("/手机自检"); return null; });
            gesture(MotionEvent.ACTION_DOWN,0); gesture(MotionEvent.ACTION_UP,0);
            SystemClock.sleep(240); check(users()==before+2,"tap should submit exactly one message");
            // A late unrelated ack must not confirm the current message; a failed send must clear the animation.
            ui(() -> {
                Method begin=send.getClass().getDeclaredMethod("begin",String.class,EditText.class,String.class);
                begin.setAccessible(true); begin.invoke(send,"qa-unknown",input,"");
                Method confirm=send.getClass().getDeclaredMethod("confirm",String.class);
                confirm.setAccessible(true); confirm.invoke(send,"qa-old");
                check(((Number)field(send,"acknowledged")).longValue()==0,"foreign ack accepted");
                Method reject=send.getClass().getDeclaredMethod("reject",String.class);
                reject.setAccessible(true); reject.invoke(send,"qa-unknown");
                check("".equals(field(send,"key")),"rejected send still active");
                return null;
            });
            verifyAssistantReceipts(activity);
            result.putString("result","PASS: disabled, cancelled drag, single drag/tap dispatch, local acceptance, stale ack, rejection, assistant failed/pending/completed turns, reduced="+reduced);
            finish(Activity.RESULT_OK,result);
        } catch(Throwable e) { result.putString("failure",android.util.Log.getStackTraceString(e)); finish(Activity.RESULT_CANCELED,result); }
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
            Button button=(Button)field(assistant,"send");
            EditText draft=(EditText)field(assistant,"input");
            Method begin=button.getClass().getDeclaredMethod("begin",String.class,EditText.class,String.class);
            Method remember=assistant.getClass().getDeclaredMethod("rememberTurn",JSONObject.class);
            begin.setAccessible(true); remember.setAccessible(true);
            JSONObject turn=new JSONObject().put("clientMessageId","qa-assistant");
            begin.invoke(button,"qa-assistant",draft,"");
            remember.invoke(assistant,turn.put("status","failed"));
            check("".equals(field(button,"key")) && ((Number)field(button,"acknowledged")).longValue()==0,
                    "a failed assistant turn displayed send confirmation");
            for(String status : new String[]{"pending","completed"}) {
                begin.invoke(button,"qa-assistant",draft,"");
                check(((Number)field(button,"acknowledged")).longValue()==0,"confirmation before receipt");
                remember.invoke(assistant,turn.put("status",status));
                check(((Number)field(button,"acknowledged")).longValue()>0,"valid assistant receipt missing");
                remember.invoke(assistant,turn.put("status","failed"));
                check("".equals(field(button,"key")),"later failure did not clear the pending confirmation");
            }
            return null;
        });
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
