package local.ai.anywhere;

import android.app.AlarmManager;
import android.app.AutomaticZenRule;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.service.notification.Condition;
import android.service.notification.ConditionProviderService;

public final class QuietPeriod extends ConditionProviderService {
  private static final String NAME = "local_quiet_period";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences(NAME, MODE_PRIVATE);
  }

  private static Uri condition(Context c, long end) {
    return new Uri.Builder()
        .scheme("condition")
        .authority(c.getPackageName())
        .appendPath("quiet")
        .appendPath(Long.toString(end))
        .build();
  }

  private static Condition state(Uri uri, boolean active) {
    return new Condition(
        uri, "AI Anywhere 限时勿扰", active ? Condition.STATE_TRUE : Condition.STATE_FALSE);
  }

  @Override
  public void onConnected() {
    restore(this);
  }

  @Override
  public void onSubscribe(Uri uri) {
    long end = prefs(this).getLong("end", 0);
    notifyCondition(
        state(uri, uri.equals(condition(this, end)) && end > System.currentTimeMillis()));
  }

  @Override
  public void onUnsubscribe(Uri uri) {}

  static boolean granted(Context c) {
    return c.getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted();
  }

  private static PendingIntent alarm(Context c) {
    return PendingIntent.getBroadcast(
        c,
        27132,
        new Intent(c, Expiry.class),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  static long ends(Context c) {
    return prefs(c).getLong("end", 0);
  }

  static void start(Context c, long end) {
    if (end <= System.currentTimeMillis()) throw new IllegalArgumentException("结束时间已过");
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    stop(c);
    Uri uri = condition(c, end);
    AutomaticZenRule rule =
        new AutomaticZenRule(
            "AI Anywhere 限时勿扰",
            new ComponentName(c, QuietPeriod.class),
            uri,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            true);
    String id = nm.addAutomaticZenRule(rule);
    if (id == null) throw new IllegalStateException("系统未创建勿扰规则");
    if (!prefs(c).edit().putString("id", id).putLong("end", end).commit()) {
      nm.removeAutomaticZenRule(id);
      throw new IllegalStateException("无法保存结束时间");
    }
    try {
      schedule(c, end);
      if (Build.VERSION.SDK_INT >= 29) nm.setAutomaticZenRuleState(id, state(uri, true));
      else requestRebind(new ComponentName(c, QuietPeriod.class));
    } catch (RuntimeException error) {
      stop(c);
      throw error;
    }
  }

  private static void schedule(Context c, long end) {
    AlarmManager alarms = c.getSystemService(AlarmManager.class);
    if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
      alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarm(c));
    else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, alarm(c));
  }

  static void stop(Context c) {
    String id = prefs(c).getString("id", "");
    if (!id.isEmpty()) {
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm.getAutomaticZenRule(id) != null && !nm.removeAutomaticZenRule(id))
        throw new IllegalStateException("系统未移除限时勿扰");
    }
    prefs(c).edit().clear().apply();
    c.getSystemService(AlarmManager.class).cancel(alarm(c));
  }

  static void restore(Context c) {
    long end = ends(c);
    if (end == 0 || !granted(c)) return;
    try {
      if (end <= System.currentTimeMillis()) stop(c);
      else schedule(c, end);
    } catch (RuntimeException e) {
      android.util.Log.w("QuietPeriod", "Could not reconcile rule", e);
    }
  }

  public static final class Expiry extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
      restore(c);
    }
  }
}
