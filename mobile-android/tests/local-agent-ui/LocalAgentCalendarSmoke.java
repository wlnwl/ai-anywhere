package local.ai.anywhere.qa;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/** Real CalendarProvider fixtures and production Tools consent, confined to an isolated Android AVD. */
public final class LocalAgentCalendarSmoke extends Instrumentation {
    private String stage = "emulator_guard", mode;
    private int assertions;
    private Object tools, token;
    private Method execute, begin;
    @Override public void onCreate(Bundle args) { super.onCreate(args); mode=args==null?null:args.getString("calendar"); start(); }
    @Override public void onStart() {
        Bundle report=new Bundle(); Fixture fixture=null;
        try {
            guard(this);
            stage="create_provider_fixture"; fixture=newFixture(this);
            check(fixture.event(fixture.timedEvent).getString("title").equals(fixture.titleA),"real provider timed event exists");
            check(fixture.event(fixture.otherEvent).getLong("calendar_id")==fixture.calendarB,"separate calendar fixture exists");
            check(fixture.event(fixture.allDayEvent).getInt("all_day")==1,"real all-day fixture exists");
            check("FREQ=DAILY;COUNT=3".equals(fixture.event(fixture.recurringEvent).getString("rrule")),"real recurring fixture exists");
            check(fixture.instanceCount(fixture.calendarA)==5,"real CalendarProvider expands recurrence into three occurrences");
            if (!"fixture".equals(mode)) runTools(fixture,report);
            report.putBoolean("fixture_real_provider",true);report.putBoolean("ok",true);
        } catch(Throwable error) {
            report.putBoolean("ok",false); report.putString("stage",stage);
            for(int i=0;error!=null&&i<5;i++,error=error.getCause()) report.putString("error_"+i,error.getClass().getSimpleName()+": "+error.getMessage());
        } finally {
            if(fixture!=null) try { fixture.close(); report.putBoolean("fixture_cleaned",true); }
            catch(Exception error) { report.putBoolean("ok",false);report.putString("cleanup_error",String.valueOf(error)); }
        }
        report.putInt("assertions",assertions);finish(report.getBoolean("ok")?Activity.RESULT_OK:Activity.RESULT_CANCELED,report);
    }
    private void runTools(Fixture fixture, Bundle report)throws Exception {
        stage="open_normal_tool_host";
        Activity app=startActivitySync(new Intent().setClassName("local.ai.anywhere","local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        check(!(Boolean)field(app,"ready")&&((String)field(app,"server")).isEmpty(),"isolated app must have no relay account");
        Object chat=field(app,"localAgentUi");onMain(()->method(chat,"open").invoke(chat));
        tools=field(chat,"tools");
        Class<?> cancel=app.getClassLoader().loadClass("local.ai.anywhere.LocalAgentRunner$Cancellation");
        token=Proxy.newProxyInstance(cancel.getClassLoader(),new Class<?>[]{cancel},(proxy,m,args)->m.getName().equals("isCancelled")?false:null);
        execute=method(tools,"execute",String.class,JSONObject.class,cancel);begin=method(tools,"beginTurn",String.class);
        turn("查询虚构测试日历");
        check(call("read_calendar_events",query()).contains("尚未选择"),"read requires explicit selected calendar");
        stage="cancel_calendar_selection";
        FutureTask<String> choosing=async("select_system_calendar",new JSONObject());click(this,"取消");
        String cancelled=choosing.get(8,TimeUnit.SECONDS);
        check(cancelled.contains("取消")||cancelled.contains("未取得"),"selection cancellation is reported");
        check(call("read_calendar_events",query()).contains("尚未选择"),"cancelled selection grants no event query scope");
        stage="runtime_permission_and_select";
        choosing=async("select_system_calendar",new JSONObject());chooseFixtureCalendar(this,fixture.calendarAName);
        JSONObject selected=new JSONObject(choosing.get(10,TimeUnit.SECONDS));
        check(selected.getBoolean("selected")&&selected.getString("calendar").equals(fixture.calendarAName),"actual chosen calendar receipt");
        check(app.checkSelfPermission(Manifest.permission.READ_CALENDAR)==PackageManager.PERMISSION_GRANTED,"READ_CALENDAR obtained through normal UI");
        check(!selected.toString().contains(fixture.account)&&!selected.has("calendar_id"),"local account/id omitted from tool receipt");
        stage="multiple_reads_and_calendar_isolation";
        JSONObject first=new JSONObject(call("read_calendar_events",query()));
        JSONArray events=first.getJSONArray("events");
        check(events.length()==5&&first.isNull("next_cursor"),"selected provider has timed/all-day and three recurring occurrences");
        check(!first.toString().contains(fixture.titleB)&&!first.toString().contains(fixture.calendarBName),"other calendar excluded");
        JSONObject original=findEvent(first,fixture.titleA),allDay=findEvent(first,fixture.allDayTitle),recurring=findEvent(first,fixture.recurringTitle);
        String originalHandle=original.getString("event_handle");
        check(originalHandle.matches("[0-9a-f-]{36}")&&!original.has("event_id"),"event uses opaque current-turn handle");
        check(original.getBoolean("can_reschedule")&&!original.getBoolean("recurring"),"ordinary event can be rescheduled");
        check(allDay.getBoolean("all_day")&&"2028-02-29".equals(allDay.getString("start"))&&"2028-03-01".equals(allDay.getString("end")),"leap all-day dates preserve UTC exclusive end");
        check(recurring.getBoolean("recurring")&&!recurring.getBoolean("can_reschedule"),"recurring entries explicitly read-only for reschedule");
        JSONObject day=new JSONObject(call("read_calendar_events",new JSONObject().put("start_date","2028-02-29").put("end_date","2028-03-01").put("cursor","")));
        check(day.getJSONArray("events").length()==2&&day.toString().contains(fixture.allDayTitle),"second normal tool read reuses selection");
        stage="cancel_create_never_writes";
        String cancelledTitle="QA cancelled create "+fixture.account;
        FutureTask<String> writing=async("create_calendar_event",create(cancelledTitle,"2028-03-02T15:00:00+08:00","2028-03-02T16:00:00+08:00",false));
        click(this,"取消");check(writing.get(8,TimeUnit.SECONDS).contains("取消"),"cancel receipt");
        check(fixture.eventId(cancelledTitle)==-1&&fixture.instanceCount(fixture.calendarA)==5,"cancel leaves real provider unchanged");
        stage="create_confirm_and_independent_readback";
        String createdTitle="QA tool created "+fixture.account;
        writing=async("create_calendar_event",create(createdTitle,"2028-03-02T15:00:00+08:00","2028-03-02T16:00:00+08:00",false));
        String written=approve(writing,"创建日程");JSONObject receipt=new JSONObject(written);
        check(receipt.getBoolean("verified")&&"created".equals(receipt.getString("status")),"tool creation verified receipt");
        check(app.checkSelfPermission(Manifest.permission.WRITE_CALENDAR)==PackageManager.PERMISSION_GRANTED,"WRITE_CALENDAR obtained through normal confirmation path");
        long createdId=fixture.eventId(createdTitle);check(createdId>=0,"independent provider query finds created event");
        JSONObject actual=fixture.event(createdId);
        check(actual.getLong("calendar_id")==fixture.calendarA&&actual.getLong("start")==Instant.parse("2028-03-02T07:00:00Z").toEpochMilli(),"create stored exact selected calendar and time");
        check(actual.getLong("end")==Instant.parse("2028-03-02T08:00:00Z").toEpochMilli()&&actual.getInt("all_day")==0,"create exact provider end and type");
        stage="cancel_reschedule_never_writes";
        long oldStart=fixture.event(fixture.timedEvent).getLong("start");
        writing=async("reschedule_calendar_event",move(originalHandle,"2028-03-01T09:00:00+08:00","2028-03-01T10:00:00+08:00"));
        click(this,"取消");check(writing.get(8,TimeUnit.SECONDS).contains("取消"),"reschedule cancellation receipt");
        check(fixture.event(fixture.timedEvent).getLong("start")==oldStart,"cancel does not change provider time");
        stage="reschedule_confirm_and_independent_readback";
        writing=async("reschedule_calendar_event",move(originalHandle,"2028-03-01T09:00:00+08:00","2028-03-01T10:00:00+08:00"));
        receipt=new JSONObject(approve(writing,"确认改期"));
        check(receipt.getBoolean("verified")&&"rescheduled".equals(receipt.getString("status")),"normal tool reschedule verified");
        actual=fixture.event(fixture.timedEvent);
        check(actual.getLong("start")==Instant.parse("2028-03-01T01:00:00Z").toEpochMilli()&&actual.getLong("end")==Instant.parse("2028-03-01T02:00:00Z").toEpochMilli(),"independent provider confirms changed start/end");
        check(actual.getString("title").equals(fixture.titleA)&&actual.getLong("calendar_id")==fixture.calendarA,"reschedule preserves title and calendar");
        rejected("reschedule_calendar_event",move(originalHandle,"2028-03-02T09:00:00+08:00","2028-03-02T10:00:00+08:00"),"本轮");
        stage="recurring_change_rejected";
        rejected("reschedule_calendar_event",move(recurring.getString("event_handle"),"2028-03-02T09:00:00+08:00","2028-03-02T10:00:00+08:00"),"周期");
        check("FREQ=DAILY;COUNT=3".equals(fixture.event(fixture.recurringEvent).getString("rrule")),"recurring series unchanged");
        stage="all_day_create_and_move";
        String allDayCreated="QA all-day created "+fixture.account;
        writing=async("create_calendar_event",create(allDayCreated,"2028-03-03","2028-03-04",true));
        receipt=new JSONObject(approve(writing,"创建日程"));check(receipt.getBoolean("verified"),"all-day tool creation verified");
        actual=fixture.event(fixture.eventId(allDayCreated));
        check(actual.getInt("all_day")==1&&actual.getString("time_zone").equals("UTC")
                &&actual.getLong("start")==Instant.parse("2028-03-03T00:00:00Z").toEpochMilli()
                &&actual.getLong("end")==Instant.parse("2028-03-04T00:00:00Z").toEpochMilli(),"all-day saved UTC midnight/exclusive end in provider");
        writing=async("reschedule_calendar_event",move(allDay.getString("event_handle"),"2028-03-04","2028-03-05"));
        receipt=new JSONObject(approve(writing,"确认改期"));check(receipt.getBoolean("verified"),"all-day reschedule verified");
        check(fixture.event(fixture.allDayEvent).getLong("start")==Instant.parse("2028-03-04T00:00:00Z").toEpochMilli(),"all-day reschedule independent provider readback");
        stage="provider_change_expires_confirmation";
        String stale=findEvent(new JSONObject(call("read_calendar_events",query())),createdTitle).getString("event_handle");
        writing=async("reschedule_calendar_event",move(stale,"2028-03-03T09:00:00+08:00","2028-03-03T10:00:00+08:00"));
        waitVisible("确认日程改期？");fixture.changeTitle(createdId,createdTitle+" changed independently");
        try {
            String staleReceipt=approve(writing,"确认改期");
            check(staleReceipt.contains("stale")&&!new JSONObject(staleReceipt).optBoolean("verified"),"changed provider event rejected");
        } catch(java.util.concurrent.ExecutionException expected) {
            check(expected.getCause() instanceof IllegalArgumentException&&expected.getCause().getMessage().contains("变化"),"actual changed provider invalidates pending confirmation");
        }
        check(fixture.event(createdId).getLong("start")==Instant.parse("2028-03-02T07:00:00Z").toEpochMilli(),"stale confirmation does not change actual provider time");
        stage="changed_calendar_rejects_old_event_handle";
        String freshA=findEvent(new JSONObject(call("read_calendar_events",query())),fixture.titleA).getString("event_handle");
        choosing=async("select_system_calendar",new JSONObject());chooseFixtureCalendar(this,fixture.calendarBName);choosing.get(8,TimeUnit.SECONDS);
        JSONObject onlyB=new JSONObject(call("read_calendar_events",query()));
        check(onlyB.getJSONArray("events").length()==1&&onlyB.toString().contains(fixture.titleB)&&!onlyB.toString().contains(fixture.titleA),"changing selection reads only B");
        rejected("reschedule_calendar_event",move(freshA,"2028-03-02T09:00:00+08:00","2028-03-02T10:00:00+08:00"),"本轮");
        rejected("reschedule_calendar_event",move(Long.toString(fixture.otherEvent),"2028-03-02T09:00:00+08:00","2028-03-02T10:00:00+08:00"),"本轮");
        stage="new_turn_expires_handles_and_pending_confirmation";
        String oldB=findEvent(onlyB,fixture.titleB).getString("event_handle");turn("新的独立日历提问");
        check(call("read_calendar_events",query()).contains("尚未选择"),"next turn has no automatic selected calendar");
        choosing=async("select_system_calendar",new JSONObject());chooseFixtureCalendar(this,fixture.calendarAName);choosing.get(8,TimeUnit.SECONDS);
        rejected("reschedule_calendar_event",move(oldB,"2028-03-02T09:00:00+08:00","2028-03-02T10:00:00+08:00"),"本轮");
        String expiredTitle="QA expired confirmation "+fixture.account;
        writing=async("create_calendar_event",create(expiredTitle,"2028-03-03T09:00:00+08:00","2028-03-03T10:00:00+08:00",false));
        waitVisible("确认创建日程？");turn("又一个独立问题");
        check(writing.get(8,TimeUnit.SECONDS).contains("取消"),"changing turn cancels old confirmation");
        check(fixture.eventId(expiredTitle)==-1,"expired confirmation cannot write provider");
        report.putBoolean("normal_runtime_permissions",true);report.putBoolean("selected_calendar_only",true);report.putBoolean("multiple_tool_reads",true);
        report.putBoolean("created_and_rescheduled_in_provider",true);report.putBoolean("cancel_no_write",true);report.putBoolean("opaque_cross_calendar_and_turn_handles",true);
        report.putBoolean("all_day_utc_and_recurring_read_only",true);
    }

    private JSONObject query()throws Exception {return new JSONObject().put("start_date","2028-02-27").put("end_date","2028-03-05").put("cursor","");}
    private JSONObject create(String title,String start,String end,boolean allDay)throws Exception {return new JSONObject().put("title",title).put("start",start).put("end",end).put("time_zone","Asia/Singapore").put("all_day",allDay);}
    private JSONObject move(String event,String start,String end)throws Exception {return new JSONObject().put("event",event).put("start",start).put("end",end).put("time_zone","Asia/Singapore");}
    private JSONObject findEvent(JSONObject result,String title)throws Exception {
        JSONArray events=result.getJSONArray("events");for(int i=0;i<events.length();i++)if(title.equals(events.getJSONObject(i).getString("title")))return events.getJSONObject(i);
        throw new IllegalStateException("missing selected fixture event "+title);
    }
    private String call(String name,JSONObject arguments)throws Exception {
        try{return(String)execute.invoke(tools,name,arguments,token);}catch(InvocationTargetException error){if(error.getCause() instanceof Exception)throw(Exception)error.getCause();throw error;}
    }
    private FutureTask<String> async(String name,JSONObject arguments) {
        FutureTask<String> work=new FutureTask<>(()->call(name,arguments));Thread worker=new Thread(work,"qa-calendar-tool");worker.setDaemon(true);worker.start();return work;
    }
    private String approve(FutureTask<String> work,String control)throws Exception {
        click(this,control);long until=SystemClock.elapsedRealtime()+10000;
        while(!work.isDone()&&SystemClock.elapsedRealtime()<until) {
            AccessibilityNodeInfo allow=findNode(getUiAutomation().getRootInActiveWindow(),false,"Allow","允许");
            while(allow!=null){if(allow.isClickable()&&allow.isEnabled()&&allow.performAction(AccessibilityNodeInfo.ACTION_CLICK))break;allow=allow.getParent();}
            SystemClock.sleep(60);
        }
        return work.get(2,TimeUnit.SECONDS);
    }
    private void rejected(String name,JSONObject arguments,String reason)throws Exception {
        try {String value=call(name,arguments);check(value.contains(reason)&&!value.contains("\"verified\":true"),"invalid scoped operation rejected");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains(reason),"correct scoped rejection reason: "+expected.getMessage());}
    }
    private void turn(String question)throws Exception {onMain(()->begin.invoke(tools,question));}
    private void waitVisible(String label){long until=SystemClock.elapsedRealtime()+8000;while(SystemClock.elapsedRealtime()<until){if(findNode(getUiAutomation().getRootInActiveWindow(),false,label)!=null)return;SystemClock.sleep(60);}throw new IllegalStateException("missing dialog "+label);}
    private interface MainWork{void run()throws Exception;}
    private void onMain(MainWork work)throws Exception {AtomicReference<Exception> error=new AtomicReference<>();runOnMainSync(()->{try{work.run();}catch(Exception failed){error.set(failed);}});if(error.get()!=null)throw error.get();}
    private static Method method(Object target,String name,Class<?>...types)throws Exception {Method m=target.getClass().getDeclaredMethod(name,types);m.setAccessible(true);return m;}

    public static Fixture newFixture(Instrumentation owner)throws Exception {
        guard(owner);
        Fixture fixture=new Fixture(owner);
        owner.getUiAutomation().adoptShellPermissionIdentity(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR);
        try {
            fixture.calendarA=fixture.insertCalendar(fixture.calendarAName);
            fixture.calendarB=fixture.insertCalendar(fixture.calendarBName);
            fixture.timedEvent=fixture.insertEvent(fixture.calendarA,fixture.titleA,"2028-02-28T01:00:00Z","2028-02-28T02:00:00Z",false,false);
            fixture.otherEvent=fixture.insertEvent(fixture.calendarB,fixture.titleB,"2028-02-28T03:00:00Z","2028-02-28T04:00:00Z",false,false);
            fixture.allDayEvent=fixture.insertEvent(fixture.calendarA,fixture.allDayTitle,"2028-02-29T00:00:00Z","2028-03-01T00:00:00Z",true,false);
            fixture.recurringEvent=fixture.insertEvent(fixture.calendarA,fixture.recurringTitle,"2028-02-27T01:00:00Z",null,false,true);
            return fixture;
        } catch(Exception failed) { fixture.cleanup(); throw failed; }
        finally {owner.getUiAutomation().dropShellPermissionIdentity();}
    }
    public static final class Fixture implements AutoCloseable {
        private final Instrumentation owner;
        private final ContentResolver resolver;
        public final String account, calendarAName,calendarBName,titleA,titleB,allDayTitle,recurringTitle;
        public long calendarA=-1,calendarB=-1,timedEvent=-1,otherEvent=-1,allDayEvent=-1,recurringEvent=-1;
        private Fixture(Instrumentation owner) {
            this.owner=owner; resolver=owner.getTargetContext().getContentResolver();
            String id=UUID.randomUUID().toString().substring(0,8);
            account="local-agent-calendar-qa-"+id+"@invalid";
            calendarAName="AI Anywhere QA Calendar A "+id;calendarBName="AI Anywhere QA Calendar B "+id;
            titleA="QA selected timed "+id;titleB="QA other calendar "+id;
            allDayTitle="QA leap-day all-day "+id;recurringTitle="QA repeated "+id;
        }
        private Uri sync(Uri uri) { return uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME,account)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL).build(); }
        private long insertCalendar(String name) {
            ContentValues values=new ContentValues();
            values.put(CalendarContract.Calendars.ACCOUNT_NAME,account);values.put(CalendarContract.Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL);
            values.put(CalendarContract.Calendars.NAME,name);values.put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,name);
            values.put(CalendarContract.Calendars.OWNER_ACCOUNT,account);values.put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,CalendarContract.Calendars.CAL_ACCESS_OWNER);
            values.put(CalendarContract.Calendars.CALENDAR_COLOR,0xff4074d8);values.put(CalendarContract.Calendars.CALENDAR_TIME_ZONE,"Asia/Singapore");
            values.put(CalendarContract.Calendars.VISIBLE,1);values.put(CalendarContract.Calendars.SYNC_EVENTS,1);
            Uri uri=resolver.insert(sync(CalendarContract.Calendars.CONTENT_URI),values);
            require(uri!=null,"fixture calendar insertion failed");return ContentUris.parseId(uri);
        }
        private long insertEvent(long calendar,String title,String start,String end,boolean allDay,boolean recurring) {
            ContentValues values=new ContentValues();values.put(CalendarContract.Events.CALENDAR_ID,calendar);
            values.put(CalendarContract.Events.TITLE,title);values.put(CalendarContract.Events.DESCRIPTION,"Synthetic isolated-emulator test event; no real account.");
            values.put(CalendarContract.Events.DTSTART,Instant.parse(start).toEpochMilli());
            values.put(CalendarContract.Events.EVENT_TIMEZONE,allDay?"UTC":"Asia/Singapore");values.put(CalendarContract.Events.ALL_DAY,allDay?1:0);
            if(recurring) {values.put(CalendarContract.Events.DURATION,"PT1H");values.put(CalendarContract.Events.RRULE,"FREQ=DAILY;COUNT=3");}
            else values.put(CalendarContract.Events.DTEND,Instant.parse(end).toEpochMilli());
            Uri uri=resolver.insert(CalendarContract.Events.CONTENT_URI,values);require(uri!=null,"fixture event insertion failed");return ContentUris.parseId(uri);
        }
        public JSONObject event(long eventId)throws Exception {
            owner.getUiAutomation().adoptShellPermissionIdentity(Manifest.permission.READ_CALENDAR);
            try(Cursor cursor=resolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,eventId),
                    new String[]{CalendarContract.Events.CALENDAR_ID,CalendarContract.Events.TITLE,CalendarContract.Events.DTSTART,CalendarContract.Events.DTEND,
                            CalendarContract.Events.ALL_DAY,CalendarContract.Events.EVENT_TIMEZONE,CalendarContract.Events.RRULE},null,null,null)) {
                require(cursor!=null&&cursor.moveToFirst(),"fixture event missing");
                return new JSONObject().put("calendar_id",cursor.getLong(0)).put("title",cursor.getString(1)).put("start",cursor.getLong(2))
                        .put("end",cursor.isNull(3)?JSONObject.NULL:cursor.getLong(3)).put("all_day",cursor.getInt(4))
                        .put("time_zone",cursor.getString(5)).put("rrule",cursor.isNull(6)?JSONObject.NULL:cursor.getString(6));
            } finally {owner.getUiAutomation().dropShellPermissionIdentity();}
        }
        public long eventId(String title)throws Exception {
            owner.getUiAutomation().adoptShellPermissionIdentity(Manifest.permission.READ_CALENDAR);
            try(Cursor cursor=resolver.query(CalendarContract.Events.CONTENT_URI,new String[]{CalendarContract.Events._ID},
                    CalendarContract.Events.CALENDAR_ID+"=? AND "+CalendarContract.Events.TITLE+"=? AND "+CalendarContract.Events.DELETED+"=0",
                    new String[]{Long.toString(calendarA),title},null)) {
                return cursor!=null&&cursor.moveToFirst()?cursor.getLong(0):-1;
            } finally {owner.getUiAutomation().dropShellPermissionIdentity();}
        }
        public void changeTitle(long eventId,String title)throws Exception {
            JSONObject before=event(eventId);require(before.getLong("calendar_id")==calendarA||before.getLong("calendar_id")==calendarB,"only this fixture's events may change");
            owner.getUiAutomation().adoptShellPermissionIdentity(Manifest.permission.WRITE_CALENDAR);
            try {ContentValues values=new ContentValues();values.put(CalendarContract.Events.TITLE,title);
                require(resolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI,eventId),values,null,null)==1,"fixture mutation failed");
            } finally {owner.getUiAutomation().dropShellPermissionIdentity();}
        }
        public int instanceCount(long calendar)throws Exception {
            owner.getUiAutomation().adoptShellPermissionIdentity(Manifest.permission.READ_CALENDAR);
            Uri.Builder uri=CalendarContract.Instances.CONTENT_URI.buildUpon();
            ContentUris.appendId(uri,Instant.parse("2028-02-26T00:00:00Z").toEpochMilli());ContentUris.appendId(uri,Instant.parse("2028-03-06T00:00:00Z").toEpochMilli());
            try(Cursor cursor=resolver.query(uri.build(),new String[]{CalendarContract.Instances.EVENT_ID},CalendarContract.Instances.CALENDAR_ID+"=?",new String[]{Long.toString(calendar)},null)) {
                require(cursor!=null,"fixture instances missing");return cursor.getCount();
            } finally {owner.getUiAutomation().dropShellPermissionIdentity();}
        }
        public void close()throws Exception {
            guard(owner);owner.getUiAutomation().adoptShellPermissionIdentity(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR);
            try {cleanup();}finally{owner.getUiAutomation().dropShellPermissionIdentity();}
        }
        private void cleanup() {
            for(long id:new long[]{calendarA,calendarB}) if(id>=0) {
                Uri uri=CalendarContract.Calendars.CONTENT_URI;
                String selection=CalendarContract.Calendars._ID+"=? AND "+CalendarContract.Calendars.ACCOUNT_NAME+"=? AND "+CalendarContract.Calendars.ACCOUNT_TYPE+"=?";
                String[] arguments={Long.toString(id),account,CalendarContract.ACCOUNT_TYPE_LOCAL};
                resolver.delete(sync(uri),selection,arguments);
                try(Cursor cursor=resolver.query(uri,new String[]{CalendarContract.Calendars._ID},selection,arguments,null)) {
                    require(cursor!=null&&cursor.getCount()==0,"fixture calendar was not removed");
                }
            }
        }
    }

    public static void guard(Instrumentation owner) {
        require(Build.FINGERPRINT.contains("generic")||Build.MODEL.contains("sdk_gphone")||Build.MODEL.contains("Android SDK"),"isolated emulator required");
        require("local.ai.anywhere".equals(owner.getTargetContext().getPackageName()),"expected isolated target package");
    }
    static void chatOption(Instrumentation owner, String label) {
        click(owner, "手机 Agent 对话选项");
        click(owner, label);
        owner.waitForIdleSync();
    }

    public static void click(Instrumentation owner,String... labels) {
        long deadline=SystemClock.elapsedRealtime()+9000;
        do {
            AccessibilityNodeInfo node=findNode(owner.getUiAutomation().getRootInActiveWindow(),false,labels);
            while(node!=null) {if(node.isClickable()&&node.isEnabled()&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return;node=node.getParent();}
            SystemClock.sleep(60);
        }while(SystemClock.elapsedRealtime()<deadline);
        throw new IllegalStateException("missing control "+labels[0]);
    }
    public static void chooseFixtureCalendar(Instrumentation owner,String name) {
        long until=SystemClock.elapsedRealtime()+12000;
        while(SystemClock.elapsedRealtime()<until) {
            AccessibilityNodeInfo root=owner.getUiAutomation().getRootInActiveWindow();
            AccessibilityNodeInfo choice=findNode(root,true,name,"选用日历："+name);
            if(choice!=null) {
                while(choice!=null) {if(choice.isClickable()&&choice.isEnabled()&&choice.performAction(AccessibilityNodeInfo.ACTION_CLICK)){click(owner,"用于本轮查询");return;}choice=choice.getParent();}
            }
            AccessibilityNodeInfo allow=findNode(root,false,"选择日历","Allow","允许","ALLOW");
            while(allow!=null) {if(allow.isClickable()&&allow.isEnabled()&&allow.performAction(AccessibilityNodeInfo.ACTION_CLICK))break;allow=allow.getParent();}
            SystemClock.sleep(80);
        }
        throw new IllegalStateException("fixture calendar picker unavailable: "+name);
    }
    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo node,boolean prefix,String...labels) {
        if(node==null)return null;
        for(String label:labels) for(CharSequence value:new CharSequence[]{node.getText(),node.getContentDescription()})
            if(value!=null&&(prefix?value.toString().startsWith(label):value.toString().equalsIgnoreCase(label)))return node;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo found=findNode(node.getChild(i),prefix,labels);if(found!=null)return found;}
        return null;
    }
    private static Object field(Object obj,String name)throws Exception {Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(obj);}
    private void check(boolean ok,String why){assertions++;require(ok,why);}
    private static void require(boolean ok,String why){if(!ok)throw new IllegalStateException(why);}
}
