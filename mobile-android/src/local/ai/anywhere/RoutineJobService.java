package local.ai.anywhere;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** One short serial batch. Android controls actual timing and may defer it in idle mode. */
public final class RoutineJobService extends JobService {
  private volatile Thread worker;

  @Override
  public boolean onStartJob(JobParameters parameters) {
    if (worker != null) return false;
    Thread run =
        new Thread(
            () -> {
              Thread self = Thread.currentThread();
              try {
                if (RoutineScheduler.notificationsEnabled(this))
                  for (RoutineStore.Entry entry : RoutineScheduler.store(this).list()) {
                    if (worker != self || self.isInterrupted()) break;
                    if (entry.enabled && entry.nextAt <= System.currentTimeMillis())
                      RoutineScheduler.check(
                          this, entry, () -> worker == self && !self.isInterrupted());
                  }
              } catch (java.io.IOException | RuntimeException error) {
                android.util.Log.w(
                    "RoutineJobService", "Price check incomplete; saved conditions retained.");
              } finally {
                new android.os.Handler(getMainLooper())
                    .post(
                        () -> {
                          if (worker == self) {
                            worker = null;
                            jobFinished(parameters, false);
                            RoutineScheduler.restore(this);
                          }
                        });
              }
            },
            "local-price-check");
    worker = run;
    run.start();
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters parameters) {
    Thread run = worker;
    worker = null;
    if (run != null) run.interrupt();
    return true;
  }

  @Override
  public void onDestroy() {
    Thread run = worker;
    worker = null;
    if (run != null) run.interrupt();
    super.onDestroy();
  }
}
