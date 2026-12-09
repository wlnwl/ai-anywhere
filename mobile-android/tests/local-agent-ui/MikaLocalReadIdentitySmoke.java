package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.widget.TextView;

import java.util.UUID;

/** Runs in the QA app's own UID, never in the authorized AI Anywhere UID. */
public final class MikaLocalReadIdentitySmoke extends Instrumentation {
    private int assertions;

    @Override
    public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override
    public void onStart() {
        Bundle report = new Bundle();
        ProbeActivity probe = null;
        try {
            check(
                    Build.FINGERPRINT.contains("generic")
                            || Build.MODEL.contains("sdk_gphone")
                            || Build.MODEL.contains("Android SDK"),
                    "identity probe runs only on an isolated emulator");
            check(
                    "local.ai.anywhere.localagentqa".equals(getTargetContext().getPackageName()),
                    "identity probe targets the independent QA package");
            check(
                    Process.myUid()
                            != getTargetContext()
                                    .getPackageManager()
                                    .getApplicationInfo("local.ai.anywhere", 0)
                                    .uid,
                    "identity probe actually executes under a different Android UID");
            check(
                    getTargetContext()
                                    .getPackageManager()
                                    .checkSignatures(
                                            "local.ai.anywhere", "local.ai.anywhere.localagentqa")
                            == 0,
                    "same signing certificate alone does not grant a different package access");
            Uri provider = Uri.parse("content://com.wangzan101.mika.dev.localread");
            Bundle forged = new Bundle();
            forged.putString("package", "local.ai.anywhere");
            forged.putString("callingPackage", "local.ai.anywhere");
            forged.putInt(
                    "uid",
                    getTargetContext()
                            .getPackageManager()
                            .getApplicationInfo("local.ai.anywhere", 0)
                            .uid);
            forged.putString("nonce", UUID.randomUUID().toString());
            for (Bundle extras : new Bundle[] {null, forged}) {
                boolean rejected;
                try {
                    Bundle result =
                            getTargetContext()
                                    .getContentResolver()
                                    .call(provider, "metadata", null, extras);
                    rejected =
                            result != null
                                    && !result.getBoolean("ok")
                                    && result.getInt("status") >= 400;
                } catch (SecurityException expected) {
                    rejected = true;
                }
                check(
                        rejected,
                        "foreign UID cannot read metadata or forge authorized identity in extras");
            }
            for (boolean forgedFields : new boolean[] {false, true}) {
                probe =
                        (ProbeActivity)
                                startActivitySync(
                                        new Intent(getTargetContext(), ProbeActivity.class)
                                                .putExtra("forge", forgedFields)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                long deadline = SystemClock.elapsedRealtime() + 12000;
                while (!probe.returned && SystemClock.elapsedRealtime() < deadline)
                    SystemClock.sleep(50);
                check(
                        probe.returned && probe.resultCode == Activity.RESULT_CANCELED,
                        "authorization Activity rejects the foreign package with valid or forged"
                                + " request fields");
                check(
                        probe.result == null || !probe.result.getBooleanExtra("granted", false),
                        "foreign caller receives no grant capability");
                ProbeActivity completed = probe;
                runOnMainSync(completed::finish);
                probe = null;
            }
            report.putBoolean("different_uid_same_certificate_rejected", true);
            report.putBoolean("forged_package_uid_extras_rejected", true);
            report.putBoolean("activity_no_grant", true);
            report.putBoolean("ok", true);
        } catch (Throwable error) {
            report.putBoolean("ok", false);
            for (int i = 0; error != null && i < 5; i++, error = error.getCause())
                report.putString("error_" + i, error.toString());
        } finally {
            if (probe != null) {
                ProbeActivity finished = probe;
                runOnMainSync(finished::finish);
            }
        }
        report.putInt("assertions", assertions);
        finish(report.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
    }

    private void check(boolean value, String why) {
        if (!value) throw new IllegalStateException(why);
        assertions++;
    }

    public static final class ProbeActivity extends Activity {
        volatile boolean returned;
        volatile int resultCode;
        volatile Intent result;

        @Override
        protected void onCreate(Bundle saved) {
            super.onCreate(saved);
            TextView text = new TextView(this);
            text.setText("Isolated caller identity probe");
            setContentView(text);
            Intent request =
                    new Intent("com.wangzan101.mika.action.AUTHORIZE_LOCAL_READ")
                            .setClassName(
                                    "com.wangzan101.mika.dev",
                                    "com.wangzan101.mika.localread.LocalReadAuthorizationActivity")
                            .putExtra("nonce", UUID.randomUUID().toString());
            if (getIntent().getBooleanExtra("forge", false))
                request.putExtra("package", "local.ai.anywhere")
                        .putExtra("callingPackage", "local.ai.anywhere");
            startActivityForResult(request, 42);
        }

        @Override
        protected void onActivityResult(int request, int code, Intent data) {
            super.onActivityResult(request, code, data);
            if (request == 42) {
                resultCode = code;
                result = data;
                returned = true;
            }
        }
    }
}
