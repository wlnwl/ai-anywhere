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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** User-scheduled local notifications. Calendar recurrence is independent of the model. */
public final class LocalAgentReminders extends BroadcastReceiver {
    static final String OPEN = "local.ai.anywhere.OPEN_LOCAL_REMINDERS";
    private static final String CHANNEL = "local_agent_reminders_v1";
    private static final String FIRE = "local.ai.anywhere.LOCAL_REMINDER";
    private static final Object LOCK = new Object();

    static final class Entry {
        final String id, title;
        final long at;
        final LocalAgentReminderPlan plan;
        Entry(LocalAgentReminderPlan plan) { this.plan = plan; id = plan.id; title = plan.title; at = plan.at; }
        String when() { return plan.when(); }
    }

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("local-agent-reminders", Context.MODE_PRIVATE);
    }

    private static LocalAgentReminderLedger ledger(Context context) {
        SharedPreferences prefs = store(context);
        return new LocalAgentReminderLedger(new LocalAgentReminderLedger.Store() {
            public Map<String,?> all() { return prefs.getAll(); }
            public boolean write(Map<String,String> values, Set<String> remove) {
                SharedPreferences.Editor edit = prefs.edit();
                for (String id : remove) edit.remove(id);
                for (Map.Entry<String,String> value : values.entrySet()) edit.putString(value.getKey(), value.getValue());
                return edit.commit();
            }
        });
    }

    static List<Entry> list(Context context) {
        synchronized (LOCK) {
            List<Entry> entries = new ArrayList<>();
            for (LocalAgentReminderPlan plan : ledger(context).list()) entries.add(new Entry(plan));
            return entries;
        }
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
        return save(context, LocalAgentReminderPlan.once(UUID.randomUUID().toString(), title, at), null);
    }

    static Entry addRecurring(Context context, String title, String repeat, String clock, String zone, int weekday) {
        return save(context, LocalAgentReminderPlan.recurring(UUID.randomUUID().toString(), title, repeat, clock, zone, weekday, System.currentTimeMillis()), null);
    }

    /** expected is the exact version the user reviewed; null creates a new ID. */
    static Entry save(Context context, LocalAgentReminderPlan plan, LocalAgentReminderPlan expected) {
        synchronized (LOCK) {
            if (!notificationsEnabled(context)) throw new IllegalStateException("请先在「设备工具 → 本机提醒」开启提醒通知。");
            LocalAgentReminderLedger ledger = ledger(context);
            if (expected == null) ledger.save(plan, false, System.currentTimeMillis());
            else ledger.replace(plan, expected, System.currentTimeMillis());
            Entry entry = new Entry(plan);
            try { arm(context, entry); }
            catch (RuntimeException error) { throw new IllegalStateException("提醒已保存，但系统未能安排通知。请重新打开应用重试。", error); }
            return entry;
        }
    }

    static boolean remove(Context context, String id) {
        synchronized (LOCK) {
            if (!ledger(context).remove(id)) return false;
            context.getSystemService(AlarmManager.class).cancel(pending(context, id));
            context.getSystemService(NotificationManager.class).cancel(id, 1);
            return true;
        }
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
        synchronized (LOCK) {
            // A disabled channel leaves the due item saved; reopening after enabling catches up once.
            if (!notificationsEnabled(context)) return;
            try { for (Entry entry : list(context)) arm(context, entry); }
            catch (IllegalArgumentException | IllegalStateException | SecurityException error) {
                android.util.Log.w("LocalAgentReminders", "Unable to restore saved reminders; data retained.");
            }
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())
                || Intent.ACTION_TIME_CHANGED.equals(intent.getAction()) || Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())) {
            restore(context);
            return;
        }
        if (!FIRE.equals(intent.getAction()) || intent.getData() == null || !"aia-local-reminder".equals(intent.getData().getScheme())) return;
        String id = intent.getData().getSchemeSpecificPart();
        synchronized (LOCK) {
            if (!notificationsEnabled(context)) return;
            try {
                LocalAgentReminderLedger ledger = ledger(context);
                LocalAgentReminderPlan current = ledger.get(id);
                if (current == null) return;
                long now = System.currentTimeMillis();
                if (current.at > now) { arm(context, new Entry(current)); return; }
                // Commit before notify: duplicate broadcasts / process restart cannot re-claim this occurrence.
                LocalAgentReminderPlan entry = ledger.claim(id, now);
                if (entry == null) return;
                LocalAgentReminderPlan next = ledger.get(id);
                if (next != null) try { arm(context, new Entry(next)); }
                catch (IllegalArgumentException | IllegalStateException | SecurityException error) {
                    android.util.Log.w("LocalAgentReminders", "Next occurrence remains saved; alarm registration failed.");
                }
                Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                Notification notice = new Notification.Builder(context, CHANNEL)
                        .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle("手机 Agent 提醒")
                        .setContentText(entry.title).setStyle(new Notification.BigTextStyle().bigText(entry.title))
                        .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
                        .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build();
                context.getSystemService(NotificationManager.class).notify(id, 1, notice);
            } catch (IllegalArgumentException | IllegalStateException | SecurityException error) {
                android.util.Log.w("LocalAgentReminders", "Unable to deliver reminder; no repeated delivery attempt for a claimed occurrence.");
            }
        }
    }
}
