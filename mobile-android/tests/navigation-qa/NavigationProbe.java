package local.ai.anywhere.navigationqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;

/** Runs only after normal Settings UI enabled the service. Never changes system settings itself. */
public final class NavigationProbe extends Instrumentation {
    private UiAutomation automation;
    private Activity activity;
    private Object chat;
    private String ownedId, previousId;
    private SharedPreferences chats;
    private int checks;
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            check(shell("getprop ro.kernel.qemu").trim().equals("1"), "dedicated emulator only");
            String enabled = Settings.Secure.getString(getTargetContext().getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            check(enabled != null && enabled.contains("local.ai.anywhere.NativeAppNavigationService"), "service enabled beforehand using normal system UI");
            String brightness = Settings.System.getString(getTargetContext().getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            String timeout = Settings.System.getString(getTargetContext().getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT);
            activity = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            chat = field(activity, "localAgentUi");
            chats = activity.getSharedPreferences("local_agent_chats", 0); previousId = chats.getString("selected", "");
            check(!(Boolean)field(chat, "running") && field(chat, "selectedAttachment") == null, "no active task or media replaced");
            ui(() -> { method(chat, "open").invoke(chat); method(chat, "newChat").invoke(chat); return null; });
            ownedId = (String)field(chat, "sessionId");
            check(!ownedId.equals(previousId), "isolated new native chat");
            String history = field(chat, "history").toString();
            waitFor(() -> (Boolean)field(activity, "foreground"), 5000, "native composer foreground");
            ui(() -> {
                ((EditText)field(chat, "input")).setText("/应用 在 设置 点 Display");
                check(((View)field(chat, "send")).performClick(), "real human Send button");
                return null;
            });
            waitFor(() -> visible("Display") && visible("Brightness level"), 19000, "actual Display page and brightness row");
            String activities = shell("dumpsys activity activities");
            String resumed = "";
            for (String line : activities.split("\n")) if (line.contains("mResumedActivity") || line.contains("topResumedActivity")) resumed += line.trim() + "\n";
            check(resumed.contains("com.android.settings") && (resumed.contains("DisplaySettings") || resumed.contains("SubSettings")), "actual system Display settings component");
            result.putString("resumed_settings", resumed);
            waitFor(() -> field(chat, "transcript").toString().contains("核对到页面标题"), 19000, "real accessibility navigation receipt");
            check(history.equals(field(chat, "history").toString()), "navigation not sent to model history");
            check(!(Boolean)field(chat, "running"), "no model run");
            check(java.util.Objects.equals(brightness, Settings.System.getString(getTargetContext().getContentResolver(), Settings.System.SCREEN_BRIGHTNESS)), "brightness unchanged");
            check(java.util.Objects.equals(timeout, Settings.System.getString(getTargetContext().getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT)), "screen timeout unchanged");
            result.putBoolean("actual_settings_display", true);
            result.putBoolean("display_values_unchanged", true);
            result.putBoolean("ok", true);
        } catch (Throwable error) {
            result.putBoolean("ok", false);
            for (int i = 0; error != null && i < 4; i++, error = error.getCause()) result.putString("error_" + i, error.toString());
            try { if (chat != null) result.putString("local_receipt", field(chat, "transcript").toString()); } catch (Exception ignored) {}
        } finally {
            try {
                if (activity != null) ui(() -> { activity.startActivity(new Intent().setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity").addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)); return null; });
                if (chat != null) ui(() -> { method(chat, "close").invoke(chat); return null; });
                if (ownedId != null && chats != null) {
                    JSONArray old = new JSONArray(chats.getString("index", "[]")), kept = new JSONArray();
                    for (int i = 0; i < old.length(); i++) if (!ownedId.equals(old.getString(i))) kept.put(old.getString(i));
                    SharedPreferences.Editor edit = chats.edit().remove("chat:" + ownedId).putString("index", kept.toString());
                    if (previousId == null || previousId.isEmpty()) edit.remove("selected"); else edit.putString("selected", previousId);
                    check(edit.commit(), "only own test chat removed and original selection restored");
                }
            } catch (Exception cleanup) { result.putBoolean("ok", false); result.putString("cleanup", cleanup.toString()); }
        }
        result.putInt("assertions", checks);
        finish(result.getBoolean("ok") ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }
    private boolean visible(String text) {
        AccessibilityNodeInfo root = automation.getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (!"com.android.settings".contentEquals(root.getPackageName())) return false;
            for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
                try { if (node.isVisibleToUser() && text.contentEquals(node.getText() == null ? "" : node.getText())) return true; } finally { node.recycle(); }
            }
            return false;
        } finally { root.recycle(); }
    }
    private String shell(String command) throws Exception {
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            ByteArrayOutputStream output = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int count;
            while ((count = input.read(buffer)) != -1) { if (output.size() + count > 2000000) throw new IllegalStateException("bounded shell evidence"); output.write(buffer, 0, count); }
            return output.toString("UTF-8");
        }
    }
    private void waitFor(Callable<Boolean> condition, long millis, String label) throws Exception {
        long end = SystemClock.elapsedRealtime() + millis;
        do { if (condition.call()) { check(true, label); return; } SystemClock.sleep(100); } while (SystemClock.elapsedRealtime() < end);
        throw new IllegalStateException("timeout: " + label);
    }
    private <T> T ui(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>(); AtomicReference<Exception> error = new AtomicReference<>();
        runOnMainSync(() -> { try { result.set(action.call()); } catch (Exception failure) { error.set(failure); } });
        if (error.get() != null) throw error.get(); return result.get();
    }
    private void check(boolean value, String label) { if (!value) throw new IllegalStateException(label); checks++; }
    private static Object field(Object owner, String name) throws Exception { Field f = owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner); }
    private static Method method(Object owner, String name) throws Exception { Method m = owner.getClass().getDeclaredMethod(name); m.setAccessible(true); return m; }
}
