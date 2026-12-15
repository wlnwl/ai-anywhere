package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Device checks operate only on two disposable, test-only packages. */
final class DeviceQa {
    private static final String TARGET = "local.ai.anywhere.deviceqa";

    static boolean isolated(Instrumentation test) {
        if (!TARGET.equals(test.getTargetContext().getPackageName())) return false;
        if (!(TARGET + ".runner").equals(test.getContext().getPackageName())
                || (test.getTargetContext().getApplicationInfo().flags & ApplicationInfo.FLAG_TEST_ONLY) == 0
                || (test.getContext().getApplicationInfo().flags & ApplicationInfo.FLAG_TEST_ONLY) == 0) {
            throw new AssertionError("requires the disposable device QA pair");
        }
        return true;
    }

    static void orient(Instrumentation test, Activity activity, boolean landscape) {
        int orientation = landscape ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        test.runOnMainSync(() -> {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            activity.setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        });
        long end = SystemClock.uptimeMillis() + 5000;
        while (activity.getResources().getConfiguration().orientation != orientation) {
            if (SystemClock.uptimeMillis() > end) throw new AssertionError("orientation not applied");
            SystemClock.sleep(40);
        }
        // Configuration can change before the rotation and the input window settle.
        // Require a visible, focused frame, then recheck after the transition.
        View decor = activity.getWindow().getDecorView();
        CountDownLatch ready = new CountDownLatch(1);
        decor.postOnAnimation(new Runnable() {
            long focusedSince;
            public void run() {
                long now = SystemClock.uptimeMillis();
                if (now >= end) return;
                if (decor.isShown() && decor.hasWindowFocus() && decor.isLaidOut()
                        && (decor.getWidth() > decor.getHeight()) == landscape) {
                    if (focusedSince == 0) focusedSince = now;
                    if (now - focusedSince >= 250) { ready.countDown(); return; }
                } else focusedSince = 0;
                decor.postOnAnimation(this);
            }
        });
        try {
            if (!ready.await(5, TimeUnit.SECONDS)) throw new AssertionError("QA window did not receive input focus");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    static Activity launch(Instrumentation test, boolean landscape) throws Exception {
        if (!isolated(test)) throw new AssertionError("QA target only");
        String entry = "local.ai.anywhere.MainActivity";
        Instrumentation.ActivityMonitor monitor = test.addMonitor(entry, null, false);
        // MIUI can refuse a background startActivitySync indefinitely. Launch the test task in
        // the foreground from the instrumentation shell, without changing app permissions.
        try (android.os.ParcelFileDescriptor descriptor = test.getUiAutomation()
                .executeShellCommand("am start -a android.intent.action.MAIN -n " + TARGET + "/" + entry)) {
            Activity activity = test.waitForMonitorWithTimeout(monitor, 12000);
            if (activity == null) throw new AssertionError("QA foreground activity did not start");
            orient(test, activity, landscape);
            return activity;
        } finally {
            test.removeMonitor(monitor);
        }
    }

    // Capture only the disposable app's view. Never read the user's keyboard or notification shade.
    static void capture(Instrumentation test, View view, String name) throws Exception {
        if (!isolated(test)) throw new AssertionError("device capture requires QA target");
        View root = view.getRootView();
        Bitmap[] image = new Bitmap[1];
        test.runOnMainSync(() -> {
            android.graphics.Rect visible = new android.graphics.Rect();
            root.getWindowVisibleDisplayFrame(visible);
            int[] location = new int[2];
            root.getLocationOnScreen(location);
            visible.offset(-location[0], -location[1]);
            if (!visible.intersect(0, 0, root.getWidth(), root.getHeight())) return;
            image[0] = Bitmap.createBitmap(visible.width(), visible.height(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(image[0]);
            canvas.translate(-visible.left, -visible.top);
            root.draw(canvas);
        });
        if (image[0] == null) throw new AssertionError("no visible app content");
        File dir = new File(test.getTargetContext().getExternalFilesDir(null), "send-flight-qa");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            image[0].compress(Bitmap.CompressFormat.PNG, 100, out);
        } finally {
            image[0].recycle();
        }
    }
}
