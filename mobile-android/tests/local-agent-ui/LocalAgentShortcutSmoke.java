package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.EditText;
import java.lang.reflect.Field;

/** Runs the OS-indexed shortcut with launcher flags on the isolated QA emulator. */
public final class LocalAgentShortcutSmoke extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        ActivityMonitor monitor = null;
        try {
            require("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE), "expected test emulator");
            Context context = getTargetContext();
            ShortcutInfo shortcut = null;
            for (ShortcutInfo item : context.getSystemService(ShortcutManager.class).getManifestShortcuts()) {
                if ("phone_agent".equals(item.getId())) shortcut = item;
            }
            require(shortcut != null && shortcut.isEnabled() && shortcut.isDeclaredInManifest(), "indexed shortcut");
            require("手机 Agent".contentEquals(shortcut.getShortLabel()), "launcher label");
            Intent launch = shortcut.getIntent();
            require(launch != null && launch.getComponent() != null &&
                    launch.getComponent().getClassName().equals("local.ai.anywhere.PhoneAgentShortcut"), "indexed destination");
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            monitor = addMonitor("local.ai.anywhere.MainActivity", null, false);
            context.startActivity(launch);
            Activity main = waitForMonitorWithTimeout(monitor, 10000);
            require(main != null, "shortcut opens MainActivity");
            waitForIdleSync();
            Object chat = field(main, "localAgentUi");
            Dialog dialog = (Dialog) field(chat, "dialog");
            require(dialog != null && dialog.isShowing(), "cold launch opened phone chat");
            EditText input = (EditText) field(chat, "input");
            String previousDraft = input.getText().toString();
            String marker = "LOCAL_SHORTCUT_DRAFT";
            String history = field(chat, "history").toString();
            String transcript = field(chat, "transcript").toString();
            String session = field(chat, "sessionId").toString();
            try {
                runOnMainSync(() -> input.setText(marker));
                // Detect actual onNewIntent delivery, not merely a still-visible previous dialog.
                runOnMainSync(() -> main.setIntent(new Intent(Intent.ACTION_MAIN)));
                context.startActivity(new Intent(launch).putExtra(Intent.EXTRA_TEXT, "UNSENT_SHORTCUT_EXTRA"));
                long deadline = SystemClock.uptimeMillis() + 10000;
                while (!launch.getAction().equals(main.getIntent().getAction()) && SystemClock.uptimeMillis() < deadline) {
                    waitForIdleSync();
                    SystemClock.sleep(50);
                }
                require(launch.getAction().equals(main.getIntent().getAction()) && !main.isDestroyed(), "warm intent reached original Activity");
                require(dialog == field(chat, "dialog") && dialog.isShowing(), "chat stays open");
                require(session.equals(field(chat, "sessionId")) && marker.contentEquals(input.getText()), "same chat and draft");
                require(history.equals(field(chat, "history").toString()) && transcript.equals(field(chat, "transcript").toString())
                        && !(Boolean) field(chat, "running"), "nothing sent or started");
            } finally {
                runOnMainSync(() -> input.setText(previousDraft));
            }
            result.putBoolean("cold_open_and_warm_draft_preserved", true);
            result.putBoolean("ok", true);
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError error) {
            result.putString("failure", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (monitor != null) removeMonitor(monitor);
        }
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
