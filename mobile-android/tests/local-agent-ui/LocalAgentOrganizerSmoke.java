package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/** Android Intent contract checks only. Never launches an organizer or inserts/updates provider data. */
public final class LocalAgentOrganizerSmoke extends Instrumentation {
    private int assertions;
    private String stage="emulator_guard";
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle report=new Bundle(); TimeZone original=TimeZone.getDefault();
        try {
            require(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Android SDK"),"isolated emulator required");
            Context target=getTargetContext();
            require("local.ai.anywhere".equals(target.getPackageName()),"expected target package");
            Class<?> organizer=target.getClassLoader().loadClass("local.ai.anywhere.LocalAgentOrganizer");
            Class<?> options=target.getClassLoader().loadClass("local.ai.anywhere.LocalAgentAlarmOptions");
            Method recurringIntent=method(options,"intent",org.json.JSONObject.class);
            Method describe=method(options,"describe",Intent.class);
            org.json.JSONObject custom=new org.json.JSONObject().put("time","19:45").put("label","QA 练习")
                    .put("days",new org.json.JSONArray(Arrays.asList("SUN","TUE","THU"))).put("vibrate",false);
            Intent recurring=(Intent)recurringIntent.invoke(null,custom);
            require(recurring.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS).equals(Arrays.asList(Calendar.TUESDAY,Calendar.THURSDAY,Calendar.SUNDAY)),
                    "arbitrary weekday selection in Android weekday numbering");
            require(recurring.hasExtra(AlarmClock.EXTRA_VIBRATE) && !recurring.getBooleanExtra(AlarmClock.EXTRA_VIBRATE,true),"explicit vibration off");
            String summary=(String)describe.invoke(null,recurring);
            require(summary.contains("周二、周四、周日 19:45") && summary.contains("振动关闭"),"displayed confirmation matches scheduled days and vibration");
            custom.put("vibrate",true); recurring=(Intent)recurringIntent.invoke(null,custom);
            require(recurring.getBooleanExtra(AlarmClock.EXTRA_VIBRATE,false),"explicit vibration on");
            rejected(recurringIntent,custom.put("vibrate","false"));
            custom.put("vibrate",false);
            for (String[] invalid : new String[][]{{},{"MON","MON"},{"MONDAY"},{"1"}})
                rejected(recurringIntent,custom.put("days",new org.json.JSONArray(Arrays.asList(invalid))));
            report.putBoolean("custom_weekdays_and_vibration_intent",true);
            Method alarm=method(organizer,"weekdayAlarm",String.class,String.class);
            Method draft=method(organizer,"eventDraft");
            Method allDay=method(organizer,"allDay",String.class,LocalDate.class,LocalDate.class,String.class,String.class);
            Method view=method(organizer,"viewDate",LocalDate.class);
            stage="weekday_alarm_intent";
            Intent weekdays=(Intent)alarm.invoke(null,"07:35","QA 工作日闹钟草稿");
            require(AlarmClock.ACTION_SET_ALARM.equals(weekdays.getAction()),"weekday alarm action");
            require(weekdays.getIntExtra(AlarmClock.EXTRA_HOUR,-1)==7 && weekdays.getIntExtra(AlarmClock.EXTRA_MINUTES,-1)==35,"weekday clock parsed");
            require("QA 工作日闹钟草稿".equals(weekdays.getStringExtra(AlarmClock.EXTRA_MESSAGE)),"alarm label retained");
            require(weekdays.hasExtra(AlarmClock.EXTRA_SKIP_UI) && !weekdays.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI,true),"alarm never requests skipping user UI");
            ArrayList<Integer> days=weekdays.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS);
            require(days!=null && days.equals(Arrays.asList(Calendar.MONDAY,Calendar.TUESDAY,Calendar.WEDNESDAY,Calendar.THURSDAY,Calendar.FRIDAY)),"exactly Monday through Friday, correct Android day numbers");
            Intent midnight=(Intent)alarm.invoke(null,"00:00","QA midnight");
            require(midnight.getIntExtra(AlarmClock.EXTRA_HOUR,-1)==0 && midnight.getIntExtra(AlarmClock.EXTRA_MINUTES,-1)==0,"midnight accepted");
            Intent end=(Intent)alarm.invoke(null,"23:59","QA end of day");
            require(end.getIntExtra(AlarmClock.EXTRA_HOUR,-1)==23 && end.getIntExtra(AlarmClock.EXTRA_MINUTES,-1)==59,"last minute accepted");
            for(String invalid:new String[]{"24:00","07:60","7:35","07:35:00","not a clock"}) rejected(alarm,invalid,"QA invalid");

            stage="all_day_utc_contract_and_calendar_boundaries";
            Intent blank=(Intent)draft.invoke(null);
            require(Intent.ACTION_INSERT.equals(blank.getAction()) && CalendarContract.Events.CONTENT_URI.equals(blank.getData()),"event opens insert draft for calendar provider");
            require("vnd.android.cursor.dir/event".equals(blank.getType()),"event draft has calendar MIME type");
            String[][] ranges={{"2026-03-08","2026-03-08"},{"2026-03-07","2026-03-09"},{"2026-11-01","2026-11-01"},
                    {"2026-10-31","2026-11-02"},{"2028-02-29","2028-02-29"},{"2028-02-28","2028-03-01"},{"2026-12-31","2027-01-01"}};
            for(String zone:new String[]{"UTC","America/New_York","Europe/Berlin","Pacific/Apia"}) {
                // This only changes the instrumentation process's Java default; it does not change device settings.
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                require(ZoneId.systemDefault().equals(ZoneId.of(zone)),"test process timezone applied");
                for(String[] range:ranges) {
                    LocalDate first=LocalDate.parse(range[0]),last=LocalDate.parse(range[1]);
                    Intent event=(Intent)allDay.invoke(null,"QA 全天草稿",first,last,"QA 地点","仅测试 Intent\n不创建数据");
                    require(Intent.ACTION_INSERT.equals(event.getAction()) && CalendarContract.Events.CONTENT_URI.equals(event.getData()),"all-day remains unlaunched calendar insert draft");
                    require(event.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY,false),"all-day flag enabled");
                    long begin=event.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,Long.MIN_VALUE);
                    long finish=event.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME,Long.MIN_VALUE);
                    require(begin==first.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),"all-day first date is UTC midnight independent of local DST");
                    require(finish==last.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),"inclusive last date converted to exclusive next UTC midnight");
                    require((finish-begin)==(java.time.temporal.ChronoUnit.DAYS.between(first,last)+1)*86_400_000L,"all-day span has whole UTC dates, never 23/25 hour DST days");
                    require("QA 全天草稿".equals(event.getStringExtra(CalendarContract.Events.TITLE))
                            && "QA 地点".equals(event.getStringExtra(CalendarContract.Events.EVENT_LOCATION))
                            && "仅测试 Intent\n不创建数据".equals(event.getStringExtra(CalendarContract.Events.DESCRIPTION)),"draft fields preserved");
                }
            }
            rejected(allDay,"QA reverse",LocalDate.of(2028,3,1),LocalDate.of(2028,2,29),"","");

            stage="view_date_local_noon_and_resolution";
            for(String zone:new String[]{"UTC","America/New_York","Europe/Berlin","Pacific/Apia"}) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                for(String day:new String[]{"2026-03-08","2026-11-01","2028-02-29","2026-12-31"}) {
                    LocalDate date=LocalDate.parse(day); Intent targetDate=(Intent)view.invoke(null,date);
                    require(Intent.ACTION_VIEW.equals(targetDate.getAction()) && "time/epoch".equals(targetDate.getType()),"calendar view action and MIME");
                    require("content".equals(targetDate.getData().getScheme()) && CalendarContract.CONTENT_URI.getAuthority().equals(targetDate.getData().getAuthority()),"calendar view provider URI");
                    List<String> segments=targetDate.getData().getPathSegments();
                    require(segments.size()==2 && "time".equals(segments.get(0)),"calendar time path");
                    ZonedDateTime parsed=Instant.ofEpochMilli(ContentUris.parseId(targetDate.getData())).atZone(ZoneId.of(zone));
                    require(parsed.toLocalDate().equals(date) && parsed.getHour()==12 && parsed.getMinute()==0,"URI epoch round-trips to requested local day at noon, including DST/leap day");
                    require(!targetDate.hasExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME),"viewing date does not build a new event");
                }
            }
            TimeZone.setDefault(original);
            Intent sample=(Intent)allDay.invoke(null,"QA resolve-only",LocalDate.of(2028,2,29),LocalDate.of(2028,2,29),"","");
            Intent date=(Intent)view.invoke(null,LocalDate.of(2028,2,29));
            resolution(target,weekdays,"weekday_alarm",report);
            resolution(target,sample,"all_day_draft",report);
            resolution(target,date,"view_date",report);
            report.putBoolean("data_created",false); report.putBoolean("activities_launched",false);
            report.putBoolean("ok",true);
        } catch(Throwable error) {
            report.putBoolean("ok",false);report.putString("stage",stage);
            for(int i=0;error!=null && i<4;i++,error=error.getCause())report.putString("error_"+i,error.getClass().getSimpleName()+": "+error.getMessage());
        } finally {TimeZone.setDefault(original);}
        report.putInt("assertions",assertions);finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void resolution(Context context,Intent intent,String key,Bundle report) {
        List<ResolveInfo> handlers=context.getPackageManager().queryIntentActivities(intent,PackageManager.MATCH_DEFAULT_ONLY);
        report.putInt(key+"_visible_handlers",handlers.size());
        report.putBoolean(key+"_resolves",intent.resolveActivity(context.getPackageManager())!=null);
        for(ResolveInfo handler:handlers)require(handler.activityInfo!=null && handler.activityInfo.exported && handler.activityInfo.enabled,"visible matching handler can accept an external intent");
        // No handler on a minimal image is a capability observation, not a successful organizer integration.
        if(handlers.isEmpty())report.putString(key+"_resolution_note","no visible matching handler on this image; intent construction passed, no activity started");
    }
    private void rejected(Method method,Object...arguments)throws Exception {
        try{method.invoke(null,arguments);throw new IllegalStateException("invalid input unexpectedly accepted");}
        catch(InvocationTargetException error){require(error.getCause() instanceof IllegalArgumentException,"invalid input rejected at production boundary");}
    }
    private static Method method(Class<?> type,String name,Class<?>...arguments)throws Exception {Method method=type.getDeclaredMethod(name,arguments);method.setAccessible(true);return method;}
    private void require(boolean value,String why){assertions++;if(!value)throw new IllegalStateException(why);}
}
