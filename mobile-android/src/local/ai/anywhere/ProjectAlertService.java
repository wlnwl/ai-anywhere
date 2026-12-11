package local.ai.anywhere;

import android.app.*;
import android.content.*;
import android.os.IBinder;
import android.widget.Toast;

/** Optional, user-started live channel. Periodic delivery does not require this service. */
public final class ProjectAlertService extends Service {
    static volatile boolean running;
    private volatile boolean closed;
    private Thread worker;
    static void start(Context app) {
        try {
            ProjectAlerts.prefs(app).edit().putBoolean("live",true).apply();
            app.startForegroundService(new Intent(app,ProjectAlertService.class));
        } catch (RuntimeException unavailable) {
            ProjectAlerts.prefs(app).edit().putBoolean("live",false).apply();
            Toast.makeText(app,"系统限制了实时提醒，仍可定期补收。",Toast.LENGTH_LONG).show();
        }
    }
    static void stop(Context app) {
        ProjectAlerts.prefs(app).edit().putBoolean("live",false).apply();
        app.stopService(new Intent(app,ProjectAlertService.class));
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        final String channel="project_live";
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(channel,"后台实时提醒",NotificationManager.IMPORTANCE_LOW));
        startForeground(527333,new Notification.Builder(this,channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true)
            .setContentTitle("AI Anywhere · 后台实时提醒")
            .setContentText("在「更多操作 → 通知」中可以关闭").setContentIntent(ProjectAlertJob.open(this)).build());
        if (worker==null) {
            running=true;
            worker=new Thread(()->{
                long retry=3000;
                while(!closed && ProjectAlerts.prefs(this).getBoolean("live",false)) {
                    long start=android.os.SystemClock.elapsedRealtime();
                    boolean ok=ProjectAlertJob.poll(this,true);
                    long delay=ok ? Math.max(0,1000-android.os.SystemClock.elapsedRealtime()+start) : retry;
                    retry=ok?3000:Math.min(60000,retry*2);
                    try { Thread.sleep(delay); } catch (InterruptedException done) {break;}
                }
                if (!closed) stopSelf();
            },"project-live");
            worker.start();
        }
        return START_STICKY;
    }
    @Override public void onTimeout(int startId,int type) { stopSelf(); }
    @Override public void onDestroy(){
        closed=true;running=false;
        if (worker!=null)worker.interrupt();
        ProjectAlerts.prefs(this).edit().putBoolean("live",false).apply();
        super.onDestroy();
    }
}
