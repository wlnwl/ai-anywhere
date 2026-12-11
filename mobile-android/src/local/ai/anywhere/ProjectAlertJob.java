package local.ai.anywhere;

import android.app.*;
import android.app.job.*;
import android.content.*;
import java.io.*;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

public final class ProjectAlertJob extends JobService {
    static final int JOB=527331, ALERT=527332;
    private static final AtomicBoolean polling=new AtomicBoolean();
    private volatile boolean cancelled;
    static void schedule(Context app) {
        JobScheduler js=app.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB)==null) js.schedule(new JobInfo.Builder(JOB,new ComponentName(app, ProjectAlertJob.class))
            .setPersisted(true).setPeriodic(15*60*1000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
    }
    static synchronized void disable(Context app) {
        ProjectAlertService.stop(app);
        ProjectAlerts.prefs(app).edit().clear().apply();
        app.getSystemService(JobScheduler.class).cancel(JOB);
        app.getSystemService(NotificationManager.class).cancel(ALERT);
    }
    static void refresh(Context app) {
        if (ProjectAlertService.running || !polling.compareAndSet(false,true)) return;
        Context context=app.getApplicationContext();
        new Thread(()->{
            try { poll(context,false); }
            finally {polling.set(false);}
        },"project-catchup").start();
    }
    @Override public boolean onStartJob(JobParameters params) {
        cancelled=false;
        new Thread(()->{
            boolean success=ProjectAlertService.running || poll(this,false);
            if (!cancelled) jobFinished(params,!success);
        },"project-job").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { cancelled=true;return true; }

    static boolean poll(Context context,boolean wait) {
        SharedPreferences prefs=ProjectAlerts.prefs(context);
        String origin=prefs.getString("origin",""), token=prefs.getString("credential","");
        if (token.isEmpty() || !origin.startsWith("https://")) return true;
        long cursor=prefs.getLong("since",0);
        HttpsURLConnection req=null;
        try {
            URL relay=new URL(origin);
            if (relay.getUserInfo()!=null || relay.getHost().isEmpty() || !relay.getPath().isEmpty()
                    || relay.getQuery()!=null || relay.getRef()!=null) return false;
            req=(HttpsURLConnection)new URL(relay,"/api/task-alerts?since="+cursor+(wait?"&wait=1":"")).openConnection();
            req.setInstanceFollowRedirects(false);
            req.setConnectTimeout(10000);
            req.setReadTimeout(wait ? 35000 : 15000);
            req.setUseCaches(false);
            req.setRequestProperty("Authorization","Bearer "+token);
            int code=req.getResponseCode();
            if (code==401 || code==403) {
                synchronized(ProjectAlertJob.class) {
                    if(token.equals(prefs.getString("credential",""))) disable(context);
                }
                return true;
            }
            if (code!=200) return false;
            try (InputStream body=req.getInputStream(); ByteArrayOutputStream data=new ByteArrayOutputStream()){
                byte[] buf=new byte[1024];
                for (int n;(n=body.read(buf))!=-1;){
                    if (data.size()+n>4096) return false;
                    data.write(buf,0,n);
                }
                JSONObject payload=new JSONObject(data.toString("UTF-8"));
                long seq=payload.getLong("seq");
                JSONObject counts=payload.getJSONObject("counts");
                synchronized(ProjectAlertJob.class) {
                    if (!token.equals(prefs.getString("credential","")) || cursor!=prefs.getLong("since",0) ||
                        (wait && !prefs.getBoolean("live",false))) return true;
                    if (seq!=cursor) {
                        if (seq>cursor && !notify(context,counts)) return false;
                        prefs.edit().putLong("since",seq).apply();
                    }
                }
                return true;
            }
        } catch (Exception ignored) {return false;}
        finally {if(req!=null)req.disconnect();}
    }

    static PendingIntent open(Context context) {
        Intent intent=new Intent(context, MainActivity.class).setAction(ProjectAlerts.OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context,ALERT,intent,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static boolean notify(Context context, JSONObject counts) {
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled() || !context.getSharedPreferences("task_notifications",MODE_PRIVATE).getBoolean("enabled",false)) return false;
        StringBuilder text=new StringBuilder();
        append(text,counts,"approval","待审批");
        append(text,counts,"input","待确认");
        append(text,counts,"failed","受阻");
        append(text,counts,"completed","已完成");
        if (text.length()==0) return true;
        manager.createNotificationChannel(new NotificationChannel(ProjectAlerts.CHANNEL,"项目进展",NotificationManager.IMPORTANCE_DEFAULT));
        manager.notify(ALERT,new Notification.Builder(context,ProjectAlerts.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("AI Anywhere · 任务指挥中心")
            .setContentText(text).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open(context))
            .setAutoCancel(true).build());
        return true;
    }
    private static void append(StringBuilder b,JSONObject counts,String key,String title){
        int count=counts.optInt(key,0);
        if(count>0) b.append(b.length()>0?" · ":"").append(title).append(" ").append(count);
    }
}
