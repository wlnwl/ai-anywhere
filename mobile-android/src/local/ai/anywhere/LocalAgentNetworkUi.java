package local.ai.anywhere;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Foreground, offline observations around a user-operated Android network settings screen. */
final class LocalAgentNetworkUi {
    static final int SETTINGS_REQUEST = 0x2741;
    private final MainActivity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SettingsReturn settingsReturn = new SettingsReturn();
    private DialogUi.Sheet sheet;
    private TextView body, changes;
    private View recheck;
    private BooleanSupplier current;
    private Consumer<String> receipt;
    private PhoneNetworkStatus.Snapshot latest;
    private Thread sampling;
    private long generation;

    LocalAgentNetworkUi(MainActivity activity) { this.activity = activity; }

    static Intent settingsIntent(Context context) {
        if (Build.VERSION.SDK_INT >= 29) {
            Intent panel = new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY);
            if (panel.resolveActivity(context.getPackageManager()) != null) return panel;
        }
        return new Intent(Settings.ACTION_WIFI_SETTINGS);
    }

    static boolean isNetworkFailure(LocalAgentRunner.Code code) {
        return code == LocalAgentRunner.Code.NETWORK || code == LocalAgentRunner.Code.TIMEOUT;
    }

    void open(BooleanSupplier current, Consumer<String> receipt) {
        close(); this.current = current; this.receipt = receipt;
        if (!current.getAsBoolean()) return;
        sheet = activity.popupUi.create("本机检查", "网络检查", "只读取 Android 提供的当前网络状态，不测速或连接外部网站。设置由你在系统页面调整；返回后会重新检查，观察变化不代表问题已修复。");
        body = activity.popupUi.label("正在读取本机网络状态…"); body.setTextIsSelectable(true);
        body.setContentDescription("网络状态快照"); sheet.content.addView(body);
        changes = activity.popupUi.label("首次检查尚未完成。"); changes.setTextIsSelectable(true);
        changes.setContentDescription("网络检查变化"); sheet.content.addView(changes);
        recheck = activity.popupUi.actionLink("重新检查", "再读一次本机状态，与上次采样比较", () -> sample("手动重新检查", true));
        sheet.content.addView(recheck);
        sheet.content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) {}
            public void onViewDetachedFromWindow(View view) { close(); }
        });
        sheet.setPrimary("打开系统网络设置", this::openSettings);
        sheet.setSecondary("关闭", this::close); sheet.show(); sample("首次网络检查", false);
    }

    private boolean live() {
        return sheet != null && sheet.dialog.isShowing() && current != null && current.getAsBoolean()
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private void sample(String reason, boolean record) {
        if (!live() || sampling != null || !activity.foreground) return;
        long request = ++generation;
        PhoneNetworkStatus.Snapshot before = latest;
        sheet.setError(null); sheet.setBusy(true, "正在读取网络状态…"); recheck.setEnabled(false);
        sampling = new Thread(() -> {
            PhoneNetworkStatus.Snapshot observed = null;
            try { observed = PhoneNetworkStatus.read(activity.getApplicationContext()); }
            catch (RuntimeException unavailable) { /* Show a fixed message while retaining the last actual observation. */ }
            PhoneNetworkStatus.Snapshot after = observed;
            handler.post(() -> {
                if (request != generation || !live()) return;
                sampling = null; sheet.setBusy(false, null); recheck.setEnabled(true);
                if (after == null) { sheet.setError("本次网络状态未能读取，上次读数没有被替换。请重试。"); return; }
                latest = after; body.setText(after.format());
                String comparison = before == null ? "首次采样；打开系统设置或点“重新检查”后可比较变化。" : after.changesSince(before);
                changes.setText(reason + "\n" + comparison);
                if (record && receipt != null) receipt.accept("本机网络复查\n" + reason + "\n" + comparison
                        + "\n\n上次检查\n" + (before == null ? "没有取得基准读数。" : before.format())
                        + "\n\n本次检查\n" + after.format());
            });
        }, "local-agent-network-check");
        sampling.start();
    }

    private void openSettings() {
        if (!live() || !activity.foreground || sampling != null) return;
        if (!settingsReturn.opened()) return;
        sheet.setError(null); sheet.setBusy(true, "等待从系统网络设置返回…"); recheck.setEnabled(false);
        try {
            activity.startActivityForResult(settingsIntent(activity), SETTINGS_REQUEST);
            changes.setText("已请求打开系统网络设置。请自行调整或直接返回；返回后会重新读取实际状态。");
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            settingsReturn.clear(); sheet.setBusy(false, null); recheck.setEnabled(true);
            sheet.setError("系统没有可打开的网络设置，或限制了此入口。没有更改网络，可继续重新检查。");
        }
    }

    void pause() { settingsReturn.left(); }
    void resume() {
        if (!live()) { if (sheet != null) close(); return; }
        if (settingsReturn.consume(activity.foreground)) sample("从系统网络设置返回后重新检查", true);
    }
    boolean onActivityResult(int request, int result, Intent data) {
        if (request != SETTINGS_REQUEST) return false;
        // Settings panels commonly return RESULT_CANCELED even when a user changed a setting.
        settingsReturn.left(); resume(); return true;
    }
    void close() {
        generation++; settingsReturn.clear();
        if (sampling != null) { sampling.interrupt(); sampling = null; }
        DialogUi.Sheet closing = sheet; sheet = null; latest = null; current = null; receipt = null;
        if (closing != null) closing.dismiss();
    }

    /** A real return, whether delivered by result or resume, permits exactly one fresh observation. */
    static final class SettingsReturn {
        private boolean waiting, left;
        boolean opened() { if (waiting) return false; waiting = true; left = false; return true; }
        void left() { if (waiting) left = true; }
        boolean consume(boolean foreground) {
            if (!waiting || !left || !foreground) return false;
            clear(); return true;
        }
        void clear() { waiting = false; left = false; }
    }
}
