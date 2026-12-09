package local.ai.anywhere;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.widget.CheckBox;
import android.widget.TimePicker;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/** An explicitly configured daily routine; background work only posts a user notification. */
final class NativeCheckins {
    static final String OPEN="local.ai.anywhere.OPEN_NATIVE_CHECKINS", FIRE="local.ai.anywhere.NATIVE_CHECKINS_FIRE";
    static final String[] PACKAGES={"com.taobao.taobao","com.jingdong.app.mall","com.eg.android.AlipayGphone"};
    static final String[] NAMES={"淘宝","京东","支付宝"};
    private static final String CHANNEL="native_checkins_v1";
    private static final Object LOCK=new Object();
    private static final int NOTIFICATION=8401, PERMISSION=0x7411;
    private final MainActivity activity;
    private DialogUi.Sheet sheet;
    NativeCheckins(MainActivity activity){this.activity=activity;}
    static SharedPreferences prefs(Context context){return context.getSharedPreferences("native-checkins",Context.MODE_PRIVATE);}
    static boolean known(String pkg){return Arrays.asList(PACKAGES).contains(pkg);}
    static String label(String pkg){for(int i=0;i<PACKAGES.length;i++)if(PACKAGES[i].equals(pkg))return NAMES[i];return "应用";}
    static String today(){return LocalDate.now().toString();}
    static boolean due(Context context,String pkg){
        if(!known(pkg))return false;
        SharedPreferences p=prefs(context);
        if(!p.getBoolean("enabled",false)||!p.getStringSet("apps",java.util.Collections.emptySet()).contains(pkg))return false;
        LocalTime now=LocalTime.now(); return now.getHour()*60+now.getMinute()>=p.getInt("minute",480);
    }
    static boolean autoEligible(Context context,String pkg){return due(context,pkg)&&!today().equals(prefs(context).getString("checked:"+pkg,""));}
    static boolean attempted(Context context,String pkg){return today().equals(prefs(context).getString("attempt:"+pkg,""));}
    static boolean claimClick(Context context,String pkg){
        synchronized(LOCK){if(!due(context,pkg)||attempted(context,pkg))return false;return prefs(context).edit().putString("attempt:"+pkg,today()).putString("checked:"+pkg,today()).putString("result:"+pkg,"已开始一次签到交互，尚未确认结果；如进程中断，请在应用内核对，不自动重复。").commit();}
    }
    static void record(Context context,String pkg,String message){if(!known(pkg))return;synchronized(LOCK){prefs(context).edit().putString("checked:"+pkg,today()).putString("result:"+pkg,message).commit();}}
    static long nextAt(long now,int minute,String zone){
        if(minute<0||minute>=1440)throw new IllegalArgumentException("时间无效。");
        ZonedDateTime current=java.time.Instant.ofEpochMilli(now).atZone(ZoneId.of(zone));
        ZonedDateTime next=current.toLocalDate().atTime(minute/60,minute%60).atZone(current.getZone());
        if(!next.isAfter(current))next=current.toLocalDate().plusDays(1).atTime(minute/60,minute%60).atZone(current.getZone());
        return next.toInstant().toEpochMilli();
    }
    static void restore(Context context){
        SharedPreferences p=prefs(context);AlarmManager alarms=context.getSystemService(AlarmManager.class);
        PendingIntent pending=PendingIntent.getBroadcast(context,NOTIFICATION,new Intent(context,NativeCheckinReceiver.class).setAction(FIRE),PendingIntent.FLAG_IMMUTABLE);
        if(!p.getBoolean("enabled",false)){alarms.cancel(pending);return;}
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,nextAt(System.currentTimeMillis(),p.getInt("minute",480),ZoneId.systemDefault().getId()),pending);
        boolean remaining=false;for(String pkg:PACKAGES)if(due(context,pkg)&&!today().equals(p.getString("checked:"+pkg,"")))remaining=true;
        if(remaining)notifyPending(context);
    }
    static void notifyPending(Context context){
        SharedPreferences saved=prefs(context);
        if(!saved.getBoolean("enabled",false)||today().equals(saved.getString("notified_day","")))return;
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"每日签到例程",NotificationManager.IMPORTANCE_DEFAULT);channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);manager.createNotificationChannel(channel);
        if(!manager.areNotificationsEnabled())return;
        Intent open=new Intent(context,MainActivity.class).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try{if(!saved.edit().putString("notified_day",today()).commit())return;manager.notify(NOTIFICATION,new Notification.Builder(context,CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle("每日签到待核对")
                .setContentText("解锁后打开签到例程，逐个进入你配置的应用。")
                .setContentIntent(PendingIntent.getActivity(context,NOTIFICATION,open,PendingIntent.FLAG_IMMUTABLE)).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build());}
        catch(SecurityException unavailable){/* Configuration remains visible in the workspace. */}
    }
    void open(){
        close();SharedPreferences p=prefs(activity);
        DialogUi.Sheet view=activity.popupUi.create("本机可见例程","每天签到","仅在手机已解锁、所选应用当前可见时查找精确的签到入口。不会登录、付款、领券、下单或读取账户凭据；页面不支持时停止。后台只发通知，不保证系统按分钟准时唤起。");sheet=view;
        CheckBox enabled=new CheckBox(activity);enabled.setText("启用我选择的每日签到例程");enabled.setChecked(p.getBoolean("enabled",false));view.content.addView(enabled);
        TimePicker clock=new TimePicker(activity);clock.setIs24HourView(true);int minute=p.getInt("minute",480);clock.setHour(minute/60);clock.setMinute(minute%60);view.content.addView(clock);
        Set<String> configured=p.getStringSet("apps",java.util.Collections.emptySet());CheckBox[] apps=new CheckBox[PACKAGES.length];
        for(int i=0;i<PACKAGES.length;i++){
            final String pkg=PACKAGES[i];CheckBox check=new CheckBox(activity);check.setText(NAMES[i]);check.setChecked(configured.contains(pkg));apps[i]=check;view.content.addView(check);
            String checked=p.getString("checked:"+pkg,"");String result=p.getString("result:"+pkg,"尚无执行回执");
            view.content.addView(activity.popupUi.label((checked.isEmpty()?"":checked+" · ")+result));
            if(configured.contains(pkg))view.content.addView(activity.popupUi.actionLink("打开"+label(pkg)+"并检查签到","仅尝试已保存的例程；在应用内找到可见签到页面后核对回执",()->{
                if(!activity.foreground)return;
                String failure=NativeCheckinAccessibilityService.startFromUi(activity,pkg);
                if(failure!=null)view.setError(failure);
            }));
        }
        view.content.addView(activity.popupUi.actionLink("开启签到无障碍服务","系统开关：AI Anywhere 每日签到；仅授权上述三个应用的可见签到流程",()->{
            try{activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}catch(RuntimeException unavailable){view.setError("系统无障碍设置不可用。");}
        }));
        view.content.addView(activity.popupUi.actionLink("允许签到通知","后台不能打开应用时，通过通知由你继续",()->{
            if(Build.VERSION.SDK_INT>=33)activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},PERMISSION);
            else try{activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,activity.getPackageName()));}catch(RuntimeException unavailable){view.setError("系统通知设置不可用。");}
        }));
        view.setPrimary("保存例程",()->{
            Set<String> selected=new LinkedHashSet<>();for(int i=0;i<apps.length;i++)if(apps[i].isChecked())selected.add(PACKAGES[i]);
            if(enabled.isChecked()&&selected.isEmpty()){view.setError("请至少明确选择一个应用。");return;}
            if(!p.edit().putBoolean("enabled",enabled.isChecked()).putStringSet("apps",selected).putInt("minute",clock.getHour()*60+clock.getMinute()).commit()){view.setError("例程保存失败，未改变系统调度。");return;}
            if(!enabled.isChecked())NativeCheckinAccessibilityService.cancel();
            try{restore(activity);view.dismiss();open();activity.notice("例程已保存。开启无障碍服务和通知后，系统会按可用条件继续；保存不会立即点击任何应用。");}
            catch(RuntimeException unavailable){view.setError("设置已保存，但系统调度不可用。可从本页手动检查，未触发应用操作。");}
        });
        view.setSecondary("关闭",view::dismiss);view.show();
    }
    boolean onRequestPermissionsResult(int code){return code==PERMISSION;}
    void resume(){if(sheet!=null&&sheet.dialog.isShowing())open();}
    void close(){if(sheet!=null){sheet.dismiss();sheet=null;}}
}
