package local.ai.anywhere.qa;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

/** Verify registered actions and exercise the real settings menu on the dedicated AVD. */
public final class LocalAgentSystemScreensSmoke extends Instrumentation {
    private int checks;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            LocalAgentCalendarSmoke.guard(this);
            Activity main = startActivitySync(new Intent(Intent.ACTION_MAIN)
                    .setClassName("local.ai.anywhere", "local.ai.anywhere.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Class<?> type = main.getClassLoader().loadClass("local.ai.anywhere.LocalAgentSystemScreen");
            Method from = type.getDeclaredMethod("from", String.class), intent = type.getDeclaredMethod("intent");
            from.setAccessible(true);
            intent.setAccessible(true);
            String[][] expected = {
                {"sound", Settings.ACTION_SOUND_SETTINGS}, {"battery_saver", Settings.ACTION_BATTERY_SAVER_SETTINGS},
                {"apps", Settings.ACTION_APPLICATION_SETTINGS}, {"date_time", Settings.ACTION_DATE_SETTINGS},
                {"language", Settings.ACTION_LOCALE_SETTINGS}, {"device_info", Settings.ACTION_DEVICE_INFO_SETTINGS},
                {"location", Settings.ACTION_LOCATION_SOURCE_SETTINGS}, {"accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS}
            };
            for (String[] pair : expected) {
                Intent actual = (Intent) intent.invoke(from.invoke(null, pair[0]));
                check(pair[1].equals(actual.getAction()) && actual.getData() == null && actual.getExtras() == null,
                        "fixed Android action for " + pair[0]);
            }
            click("打开手机 Agent，无需连接电脑");
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");
            click("系统设置");
            click("关闭");
            check("local.ai.anywhere".equals(foregroundPackage()), "closing the menu leaves AIA foreground");
            LocalAgentCalendarSmoke.chatOption(this, "设备工具");
            click("系统设置");
            exercise("声音", Settings.ACTION_SOUND_SETTINGS);
            exercise("日期和时间", Settings.ACTION_DATE_SETTINGS);
            result.putInt("assertions", checks);
            result.putBoolean("sound_date_settings_foreground_and_back", true);
            result.putBoolean("ok", true);
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError error) {
            result.putString("failure", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void exercise(String label, String action) {
        ActivityMonitor monitor = addMonitor(new IntentFilter(action), null, false);
        try {
            click(label);
            await(() -> "com.android.settings".equals(foregroundPackage()), "Android Settings opened for " + label);
            check(monitor.getHits() == 1, "exactly one matching intent for " + label);
            check(getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK), "pressed system Back");
            await(() -> "local.ai.anywhere".equals(foregroundPackage()), "back to AIA");
        } finally { removeMonitor(monitor); }
    }

    private String foregroundPackage() {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return root == null ? "" : String.valueOf(root.getPackageName());
    }

    private void click(String label) {
        long end = SystemClock.elapsedRealtime() + 12000;
        while (SystemClock.elapsedRealtime() < end) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            AccessibilityNodeInfo hit = find(root, label);
            while (hit != null) {
                if (hit.isClickable() && hit.isVisibleToUser() && hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                hit = hit.getParent();
            }
            AccessibilityNodeInfo scroll = find(root, null);
            if (scroll != null) scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            SystemClock.sleep(100);
        }
        throw new AssertionError("missing menu control " + label);
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String label) {
        if (node == null) return null;
        if (label == null ? node.isScrollable() && node.isVisibleToUser() :
                (label.equals(String.valueOf(node.getText())) || label.equals(String.valueOf(node.getContentDescription()))
                || String.valueOf(node.getContentDescription()).startsWith(label + "，")) && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo hit = find(node.getChild(i), label);
            if (hit != null) return hit;
        }
        return null;
    }

    private void await(BooleanSupplier condition, String description) {
        long end = SystemClock.elapsedRealtime() + 10000;
        while (!condition.getAsBoolean() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(65);
        check(condition.getAsBoolean(), description);
    }
    private void check(boolean ok, String description) { if (!ok) throw new AssertionError(description); checks++; }
}
