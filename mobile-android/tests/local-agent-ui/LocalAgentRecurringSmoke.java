package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/** Isolated emulator only. Actual AlarmManager -> notification plus native edit/cancel UI. */
public final class LocalAgentRecurringSmoke extends Instrumentation {
    private int assertions;
    private String stage="emulator_guard";
    private final List<String> owned=new ArrayList<>();
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle report=new Bundle(); Activity activity=null; Class<?> reminders=null;
        try {
            require(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Android SDK"),"isolated emulator required");
            activity=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync(); final Activity app=activity;
            require(!(Boolean)field(app,"ready") && ((String)field(app,"server")).isEmpty(),"unconnected fixture app required");
            Object credentials=field(field(app,"localAgentUi"),"credentials");
            require(method(credentials.getClass(),"load").invoke(credentials)==null,"no configured real provider permitted");
            reminders=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentReminders"); final Class<?> host=reminders;
            require((Boolean)method(host,"notificationsEnabled",Context.class).invoke(null,app),"notification permission/channel required");
            SharedPreferences prefs=app.getSharedPreferences("local-agent-reminders",0);
            NotificationManager nm=app.getSystemService(NotificationManager.class);
            stage="legacy_0820_migration_and_real_delivery";
            String legacy="qa-legacy-"+UUID.randomUUID(); owned.add(legacy);
            long oldAt=System.currentTimeMillis()+1800;
            require(prefs.edit().putString(legacy,oldAt+"\nQA old 0.8.20 once").commit(),"legacy fixture stored");
            method(host,"restore",Context.class).invoke(null,app);
            JSONObject migrated=new JSONObject(prefs.getString(legacy,""));
            require(migrated.getInt("version")==2 && migrated.getLong("at")==oldAt && migrated.getString("repeat").equals("once"),"legacy identity and instant retained");
            StatusBarNotification oldNotice=awaitNotice(nm,legacy);
            require("QA old 0.8.20 once".contentEquals(oldNotice.getNotification().extras.getCharSequence("android.text")),"legacy notice actually delivered");
            require(!prefs.contains(legacy),"once removed durably after claim");
            duplicate(app,host,legacy);
            require(notice(nm,legacy).getPostTime()==oldNotice.getPostTime(),"duplicate once broadcast did not notify again");
            nm.cancel(legacy,1);

            stage="recurring_real_delivery_next_occurrence";
            String title="QA recurring original";
            String clock=DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(System.currentTimeMillis()+3_600_000L).atZone(ZoneId.of("UTC")));
            Object entry=method(host,"addRecurring",Context.class,String.class,String.class,String.class,String.class,int.class)
                    .invoke(null,app,title,"daily",clock,"UTC",0);
            String id=(String)field(entry,"id"); owned.add(id);
            JSONObject cycle=new JSONObject(prefs.getString(id,""));
            require(cycle.getString("repeat").equals("daily") && cycle.getString("zone").equals("UTC"),"production recurring creation persisted rule");
            // Accelerate this fictional occurrence only; recurrence calculation and actual alarm delivery remain production code.
            long due=System.currentTimeMillis()+1800;
            cycle.put("at",due); require(prefs.edit().putString(id,cycle.toString()).commit(),"accelerated fixture due saved");
            method(host,"restore",Context.class).invoke(null,app);
            StatusBarNotification recurring=awaitNotice(nm,id);
            require(title.contentEquals(recurring.getNotification().extras.getCharSequence("android.text")),"recurring notification actually delivered");
            JSONObject after=new JSONObject(prefs.getString(id,""));
            require(after.getLong("at")>System.currentTimeMillis() && after.getString("repeat").equals("daily") && after.getString("clock").equals(clock),"next calendar occurrence durably retained");
            long next=after.getLong("at"); duplicate(app,host,id);
            require(new JSONObject(prefs.getString(id,"")).getLong("at")==next && notice(nm,id).getPostTime()==recurring.getPostTime(),"duplicate delivery neither advances nor posts again");
            Object receiver=host.getConstructor().newInstance();
            ui(() -> { method(host,"onReceive",Context.class,Intent.class).invoke(receiver,app,new Intent(Intent.ACTION_MY_PACKAGE_REPLACED)); return null; });
            ui(() -> { method(host,"onReceive",Context.class,Intent.class).invoke(receiver,app,new Intent(Intent.ACTION_BOOT_COMPLETED)); return null; });
            require(new JSONObject(prefs.getString(id,"")).getLong("at")==next,"upgrade/boot restore retains next slot without duplicate");

            stage="native_ui_edit_and_cancel";
            Class<?> editor=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentReminderUi");
            Constructor<?> ctor=editor.getDeclaredConstructor(app.getClass()); ctor.setAccessible(true);
            Object panel=ctor.newInstance(app);
            ui(() -> {method(editor,"open").invoke(panel);return null;});
            click(title); click("调整提醒");
            AccessibilityNodeInfo input=awaitNode(title,"android.widget.EditText");
            Bundle text=new Bundle();text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"QA recurring edited");
            require(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text),"native title field edited");
            click("每天"); click("每周"); click("保存提醒");
            waitForIdleSync(); JSONObject edited=new JSONObject(prefs.getString(id,""));
            require(edited.getString("title").equals("QA recurring edited") && edited.getString("repeat").equals("weekly"),"native save changes content and recurrence under same ID");
            require(edited.getString("zone").equals("UTC") && edited.getInt("weekday")>=1 && edited.getInt("weekday")<=7,"edit preserves explicit time zone with valid weekday");
            click("QA recurring edited"); click("取消提醒"); waitForIdleSync();
            require(!prefs.contains(id) && notice(nm,id)==null,"native cancel removes saved rule and visible notification");
            duplicate(app,host,id); method(host,"restore",Context.class).invoke(null,app);
            require(!prefs.contains(id) && notice(nm,id)==null,"cancel survives stale alarm and restore");
            report.putBoolean("real_notification_delivery",true); report.putBoolean("next_occurrence_retained",true);
            report.putBoolean("legacy_migration",true); report.putBoolean("native_edit_cancel",true);
            report.putBoolean("accelerated_fixture_due",true); report.putBoolean("ok",true);
        } catch(Throwable error) {
            report.putBoolean("ok",false);report.putString("stage",stage);
            for(int i=0;error!=null && i<4;i++,error=error.getCause()) report.putString("error_"+i,error.getClass().getSimpleName()+": "+error.getMessage());
        } finally {
            if(activity!=null && reminders!=null) for(String id:owned) try {
                method(reminders,"remove",Context.class,String.class).invoke(null,activity,id);
                activity.getSystemService(NotificationManager.class).cancel(id,1);
            } catch(Exception cleanup) {report.putBoolean("ok",false);report.putString("cleanup","failed");}
        }
        report.putInt("assertions",assertions);finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void duplicate(Activity activity,Class<?> host,String id)throws Exception {
        Object receiver=host.getConstructor().newInstance();
        Intent fire=new Intent("local.ai.anywhere.LOCAL_REMINDER").setData(Uri.fromParts("aia-local-reminder",id,null));
        ui(() -> {method(host,"onReceive",Context.class,Intent.class).invoke(receiver,activity,fire);return null;});
        SystemClock.sleep(150);
    }
    private StatusBarNotification awaitNotice(NotificationManager manager,String id)throws Exception {
        long end=SystemClock.elapsedRealtime()+90000;
        do {StatusBarNotification value=notice(manager,id);if(value!=null)return value;SystemClock.sleep(200);}while(SystemClock.elapsedRealtime()<end);
        throw new IllegalStateException("notification deadline");
    }
    private static StatusBarNotification notice(NotificationManager manager,String id){for(StatusBarNotification notice:manager.getActiveNotifications())if(id.equals(notice.getTag()))return notice;return null;}
    private void click(String label)throws Exception {
        AccessibilityNodeInfo node=awaitNode(label,null);
        while(node!=null && !node.isClickable())node=node.getParent();
        require(node!=null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"click "+label);waitForIdleSync();SystemClock.sleep(120);
    }
    private AccessibilityNodeInfo awaitNode(String label,String type)throws Exception {
        long end=SystemClock.elapsedRealtime()+5000;
        do {AccessibilityNodeInfo found=find(getUiAutomation().getRootInActiveWindow(),label,type);if(found!=null)return found;SystemClock.sleep(80);}while(SystemClock.elapsedRealtime()<end);
        throw new IllegalStateException("UI label not found: "+label);
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String label,String type){
        if(root==null)return null;
        if((type==null || type.contentEquals(root.getClassName())) && ((root.getText()!=null && label.contentEquals(root.getText())) || (root.getContentDescription()!=null && label.contentEquals(root.getContentDescription()))))return root;
        for(int i=0;i<root.getChildCount();i++){AccessibilityNodeInfo child=find(root.getChild(i),label,type);if(child!=null)return child;}return null;
    }
    private <T>T ui(Callable<T> action)throws Exception {AtomicReference<T> result=new AtomicReference<>();AtomicReference<Exception> failure=new AtomicReference<>();runOnMainSync(()->{try{result.set(action.call());}catch(Exception error){failure.set(error);}});if(failure.get()!=null)throw failure.get();return result.get();}
    private static Object field(Object value,String name)throws Exception {Field field=value.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(value);}
    private static Method method(Class<?> value,String name,Class<?>...args)throws Exception {Method method=value.getDeclaredMethod(name,args);method.setAccessible(true);return method;}
    private void require(boolean value,String why){assertions++;if(!value)throw new IllegalStateException(why);}
}
