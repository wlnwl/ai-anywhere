package local.ai.anywhere;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;

/** One-shot local reminder records only. No model, notification, network or external action. */
public final class MiniAppRecordScheduler extends BroadcastReceiver {
    static final String FIRE = "local.ai.anywhere.MINI_APP_RECORD_DUE";
    private static final Object LOCK = new Object();
    private static PendingIntent pending(Context context) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, MiniAppRecordScheduler.class).setAction(FIRE), PendingIntent.FLAG_IMMUTABLE);
    }
    static void sync(Context context) throws IOException {
        synchronized (LOCK) {
            long at = new MiniAppsStore(context.getNoBackupFilesDir()).nextScheduledAt();
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            if (at == 0) alarms.cancel(pending(context));
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Math.max(System.currentTimeMillis() + 1000, at), pending(context));
        }
    }
    static void restore(Context context) {
        new Thread(() -> { try { sync(context); } catch (IOException | RuntimeException failure) {
            android.util.Log.w("MiniAppRecordScheduler", "Saved local schedule retained; reopen the mini app to retry.");
        } }, "mini-app-reschedule").start();
    }
    static long time(String text, ZoneId zone, long now) {
        try {
            LocalDateTime value = LocalDateTime.parse(text, DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT));
            if (zone.getRules().getValidOffsets(value).size() != 1) throw new IllegalArgumentException();
            long at = value.atZone(zone).toInstant().toEpochMilli();
            if (at <= now || at - now > 366L * 86400000L) throw new IllegalArgumentException();
            return at;
        } catch (RuntimeException invalid) { throw new IllegalArgumentException("请输入未来一年内的本地时间，格式为 yyyy-MM-dd HH:mm；夏令时重复或不存在的时刻请换一个时间。"); }
    }
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!(FIRE.equals(action) || Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action))) return;
        PendingResult result = goAsync();
        new Thread(() -> {
            try {
                synchronized (LOCK) {
                    if (FIRE.equals(action)) new MiniAppsStore(context.getNoBackupFilesDir()).fireDue(System.currentTimeMillis());
                    sync(context);
                }
            } catch (IOException | RuntimeException failure) {
                android.util.Log.w("MiniAppRecordScheduler", "Local record was not confirmed; saved schedule retained.");
            } finally { result.finish(); }
        }, "mini-app-record-due").start();
    }
}
