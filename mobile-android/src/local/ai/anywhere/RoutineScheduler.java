package local.ai.anywhere;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Platform-scheduled public-page checks; never starts an Agent or an arbitrary command. */
public final class RoutineScheduler extends BroadcastReceiver {
  static final String OPEN = "local.ai.anywhere.OPEN_LOCAL_WORKSPACE";
  static final String CHANNEL = "local_price_conditions_v1";
  static final int JOB = 0x4a7107;
  private static final Object CHANGES = new Object();

  static RoutineStore store(Context context) {
    return new RoutineStore(context.getNoBackupFilesDir());
  }

  static boolean notificationsEnabled(Context context) {
    NotificationManager manager = context.getSystemService(NotificationManager.class);
    if (manager.getNotificationChannel(CHANNEL) == null) {
      NotificationChannel channel =
          new NotificationChannel(CHANNEL, "本机价格提醒", NotificationManager.IMPORTANCE_DEFAULT);
      channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
      manager.createNotificationChannel(channel);
    }
    return manager.areNotificationsEnabled()
        && manager.getNotificationChannel(CHANNEL).getImportance()
            != NotificationManager.IMPORTANCE_NONE;
  }

  static void restore(Context context) {
    try {
      sync(context);
    } catch (IOException | RuntimeException error) {
      android.util.Log.w("RoutineScheduler", "Saved conditions retained; scheduling unavailable.");
    }
  }

  static RoutineStore.Entry setEnabled(Context context, String id, boolean enabled)
      throws IOException {
    synchronized (CHANGES) {
      RoutineStore.Entry result = store(context).enable(id, enabled, System.currentTimeMillis());
      sync(context);
      return result;
    }
  }

  static boolean remove(Context context, String id) throws IOException {
    synchronized (CHANGES) {
      boolean removed = store(context).remove(id);
      context.getSystemService(NotificationManager.class).cancel("price:" + id, 1);
      sync(context);
      return removed;
    }
  }

  static void sync(Context context) throws IOException {
    boolean active = false;
    for (RoutineStore.Entry entry : store(context).list()) active |= entry.enabled;
    JobScheduler scheduler = context.getSystemService(JobScheduler.class);
    if (!active) {
      scheduler.cancel(JOB);
      return;
    }
    JobInfo existing = scheduler.getPendingJob(JOB);
    if (existing != null) return;
    JobInfo job =
        new JobInfo.Builder(JOB, new ComponentName(context, RoutineJobService.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(15 * 60_000L)
            .setPersisted(true)
            .build();
    if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS)
      throw new IOException("条件已保存，但系统未能安排后台检查。请稍后重开小工具页。");
  }

  static RoutineStore.Observation check(
      Context context, RoutineStore.Entry entry, BooleanSupplier current) throws IOException {
    PricePageReader.Price price = null;
    String failure = "";
    if (!current.getAsBoolean()) throw new java.io.InterruptedIOException("已停止。");
    try {
      price = PricePageReader.read(entry.url);
    } catch (IOException | IllegalArgumentException error) {
      failure = error.getMessage() == null ? "本次价格未获取。" : error.getMessage();
    }
    if (!current.getAsBoolean() || Thread.currentThread().isInterrupted())
      throw new java.io.InterruptedIOException("已停止。");
    if (!notificationsEnabled(context)) throw new IOException("通知未开启，条件仍保留，未消耗本次提醒。");
    synchronized (CHANGES) {
      if (!current.getAsBoolean() || Thread.currentThread().isInterrupted())
        throw new java.io.InterruptedIOException("已停止。");
      RoutineStore.Observation observation =
          store(context).observe(entry, price, failure, System.currentTimeMillis());
      if (observation.notify) {
        RoutineStore.Entry saved = observation.entry;
        Intent open =
            new Intent(context, MainActivity.class)
                .setAction(OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        String body =
            saved.name
                + "\n页面报告："
                + saved.currency
                + " "
                + saved.lastPrice
                + "；已达到比基准 "
                + saved.baseline
                + " "
                + saved.condition()
                + " 的条件。\n此项已停止。购买前请自行核对商品、规格与结算价。";
        Notification notice =
            new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("商品价格条件已达到")
                .setContentText(saved.name)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(
                    PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build();
        // At-most-once: a process death after claim may omit a notification, never repeats it.
        context.getSystemService(NotificationManager.class).notify("price:" + saved.id, 1, notice);
      }
      return observation;
    }
  }

  @Override
  public void onReceive(Context context, Intent intent) {
    if (intent != null
        && (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
            || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))) restore(context);
  }
}
