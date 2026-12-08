package local.ai.anywhere;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** User-scheduled one-time notifications. Delivery runs locally, including after reboot. */
public final class LocalAgentReminders extends BroadcastReceiver {
    static final String OPEN = "local.ai.anywhere.OPEN_LOCAL_REMINDERS";
    private static final String CHANNEL = "local_agent_reminders_v1";
    private static final String FIRE = "local.ai.anywhere.LOCAL_REMINDER";
    private static final int LIMIT = 100;

    static final class Entry {
        final String id, title;
        final long at;
        Entry(String id, String title, long at) { this.id = id; this.title = title; this.at = at; }
        String when() { return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())); }
    }

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("local-agent-reminders", Context.MODE_PRIVATE);
    }

    static List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        for (java.util.Map.Entry<String,?> row : store(context).getAll().entrySet()) {
            String value = (String) row.getValue();
            int split = value.indexOf('\n');
            entries.add(new Entry(row.getKey(), value.substring(split + 1), Long.parseLong(value.substring(0, split))));
        }
        entries.sort(Comparator.comparingLong(entry -> entry.at));
        return entries;
    }

    static boolean notificationsEnabled(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        if (channel == null) {
            channel = new NotificationChannel(CHANNEL, "手机 Agent 提醒", NotificationManager.IMPORTANCE_DEFAULT);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            manager.createNotificationChannel(channel);
        }
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static Entry add(Context context, String title, long at) {
        if (title.trim().isEmpty() || title.length() > 200) throw new IllegalArgumentException("提醒内容须为 1–200 字。");
        if (at <= System.currentTimeMillis()) throw new IllegalArgumentException("请选择未来的时间。");
        if (!notificationsEnabled(context)) throw new IllegalStateException("请先在「设备工具 → 本机提醒」开启提醒通知。");
        SharedPreferences prefs = store(context);
        if (prefs.getAll().size() >= LIMIT) throw new IllegalStateException("待提醒项目已达 100 项。");
        Entry entry = new Entry(UUID.randomUUID().toString(), title.trim(), at);
        if (!prefs.edit().putString(entry.id, at + "\n" + entry.title).commit()) throw new IllegalStateException("未能保存提醒。");
        try { arm(context, entry); }
        catch (RuntimeException error) { prefs.edit().remove(entry.id).commit(); throw error; }
        return entry;
    }

    static boolean remove(Context context, String id) {
        SharedPreferences prefs = store(context);
        if (!prefs.contains(id)) return false;
        if (!prefs.edit().remove(id).commit()) throw new IllegalStateException("未能删除提醒。");
        context.getSystemService(AlarmManager.class).cancel(pending(context, id));
        return true;
    }

    private static PendingIntent pending(Context context, String id) {
        Intent intent = new Intent(context, LocalAgentReminders.class).setAction(FIRE)
                .setData(Uri.fromParts("aia-local-reminder", id, null));
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private static void arm(Context context, Entry entry) {
        context.getSystemService(AlarmManager.class).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, entry.at, pending(context, entry.id));
    }

    static void restore(Context context) {
        for (Entry entry : list(context)) arm(context, entry);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            restore(context);
            return;
        }
        if (!FIRE.equals(intent.getAction()) || intent.getData() == null) return;
        String id = intent.getData().getSchemeSpecificPart();
        for (Entry entry : list(context)) if (entry.id.equals(id)) {
            if (entry.at > System.currentTimeMillis()) { arm(context, entry); return; }
            if (notificationsEnabled(context)) {
                Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                Notification notice = new Notification.Builder(context, CHANNEL)
                        .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle("手机 Agent 提醒")
                        .setContentText(entry.title).setStyle(new Notification.BigTextStyle().bigText(entry.title))
                        .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
                        .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build();
                context.getSystemService(NotificationManager.class).notify(id, 1, notice);
            }
            remove(context, id);
            return;
        }
    }
}
