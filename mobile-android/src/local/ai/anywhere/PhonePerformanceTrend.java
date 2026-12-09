package local.ai.anywhere;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;

/** Two foreground observations through public Android APIs; no monitoring or causal diagnosis. */
final class PhonePerformanceTrend {
    static final long INTERVAL_MILLIS = 3000;

    enum Focus {
        MEMORY("内存"), THERMAL("温度"), POWER("耗电"), OVERVIEW("综合");
        final String label;
        Focus(String label) { this.label = label; }
        boolean memory() { return this == MEMORY || this == OVERVIEW; }
        boolean thermal() { return this == THERMAL || this == OVERVIEW; }
        boolean power() { return this == POWER || this == OVERVIEW; }
        static Focus of(String value) {
            for (Focus focus : values()) if (focus.name().toLowerCase(Locale.ROOT).equals(value)) return focus;
            throw new IllegalArgumentException("性能复查只支持 memory、thermal、power 或 overview。");
        }
    }

    static PhoneChatDiagnostics.Result collect(Context context, String focus) throws InterruptedException {
        if (context == null) throw new IllegalArgumentException("需要本机应用环境。");
        return collect(new AndroidSource(context), focus);
    }

    /** Small clock/read seam exercises the same timing and formatting on the host JVM. */
    interface Source {
        boolean mainThread();
        long elapsedMillis();
        long wallMillis();
        Readings read(Focus focus) throws InterruptedException;
        void sleep(long millis) throws InterruptedException;
    }

    static PhoneChatDiagnostics.Result collect(Source source, String value) throws InterruptedException {
        Focus focus = Focus.of(value);
        interrupted();
        if (source.mainThread()) throw new IllegalStateException("性能复查必须在后台工作线程采样。");
        Point before = point(source, focus);
        long remaining;
        while ((remaining = INTERVAL_MILLIS - (source.elapsedMillis() - before.elapsed)) > 0) {
            interrupted(); source.sleep(remaining);
        }
        interrupted();
        Point after = point(source, focus);
        PhoneChatDiagnostics.Result result = describe(focus, before, after);
        interrupted();
        return result;
    }

    private static Point point(Source source, Focus focus) throws InterruptedException {
        interrupted();
        long elapsed = source.elapsedMillis(), wall = source.wallMillis();
        Readings readings = source.read(focus);
        interrupted();
        return new Point(wall, elapsed, readings == null ? Readings.empty() : readings);
    }

    static final class Point {
        final long wall, elapsed;
        final Readings readings;
        Point(long wall, long elapsed, Readings readings) { this.wall = wall; this.elapsed = elapsed; this.readings = readings; }
    }

    static final class Readings {
        final Memory memory;
        final Battery battery;
        final Integer thermalStatus;
        final Boolean powerSave;
        Readings(Memory memory, Battery battery, Integer thermalStatus, Boolean powerSave) {
            this.memory = memory; this.battery = battery;
            this.thermalStatus = thermalStatus != null && thermalStatus >= 0 && thermalStatus <= 6 ? thermalStatus : null;
            this.powerSave = powerSave;
        }
        static Readings empty() { return new Readings(null, null, null, null); }
    }

    static final class Memory {
        final Long total, available, threshold;
        final Boolean low;
        Memory(long total, long available, long threshold, Boolean low) {
            this.total = total > 0 ? Long.valueOf(total) : null;
            this.available = total > 0 && available >= 0 && available <= total ? Long.valueOf(available) : null;
            this.threshold = total > 0 && threshold >= 0 && threshold <= total ? Long.valueOf(threshold) : null;
            this.low = low;
        }
    }

    static final class Battery {
        final Integer percent, temperature, status, plugged, current;
        Battery(Integer capacity, Integer level, Integer scale, Integer temperature, Integer status, Integer plugged, Integer current) {
            Integer percentage = capacity != null && capacity >= 0 && capacity <= 100 ? capacity : null;
            if (percentage == null && level != null && scale != null && scale > 0 && level >= 0 && level <= scale)
                percentage = (int) Math.round(level * 100.0 / scale);
            this.percent = percentage;
            this.temperature = property(temperature);
            this.status = status != null && (status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_DISCHARGING || status == BatteryManager.BATTERY_STATUS_NOT_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL) ? status : null;
            this.plugged = plugged != null && (plugged == 0 || plugged == 1 || plugged == 2 || plugged == 4 || plugged == 8) ? plugged : null;
            this.current = property(current);
        }
    }

    static PhoneChatDiagnostics.Result describe(Focus focus, Point before, Point after) {
        Report report = new Report(); Readings a = before.readings, b = after.readings;
        report.add("本机性能复查 · " + focus.label);
        report.add("第一次：" + time(before.wall) + "；第二次：" + time(after.wall) + "。");
        long elapsed = after.elapsed - before.elapsed;
        if (elapsed > 0) report.add(String.format(Locale.ROOT, "两次采样实际间隔：%.3f 秒（单调时钟）。", elapsed / 1000.0));
        else { report.partial = true; report.add("两次采样的单调时间无有效先后，不能比较变化。"); }
        report.add("读数顺序：第一次 → 第二次。");
        if (focus.memory()) {
            Memory x = a.memory, y = b.memory;
            report.pair("运行内存总量", bytes(x == null ? null : x.total), bytes(y == null ? null : y.total));
            report.pair("可用运行内存", bytes(x == null ? null : x.available), bytes(y == null ? null : y.available));
            report.pair("系统低内存告警", yes(x == null ? null : x.low), yes(y == null ? null : y.low));
            report.pair("系统低内存阈值", bytes(x == null ? null : x.threshold), bytes(y == null ? null : y.threshold));
            if (elapsed > 0 && x != null && y != null && x.available != null && y.available != null) {
                if (Objects.equals(x.total, y.total)) report.add("可用内存变化：" + signedBytes(y.available - x.available) + "。");
                else report.add("两次系统内存总量不同，不计算可用内存差值。");
            }
            report.add("可用内存包含系统可回收资源，不能据此认定某个应用占用或泄漏；告警采用系统报告值。");
        }
        if (focus.thermal()) {
            report.pair("系统热限制等级", thermal(a.thermalStatus), thermal(b.thermalStatus));
            report.pair("电池温度", temperature(a.battery), temperature(b.battery));
            report.add("热限制等级不是温度；电池温度不是 CPU 温度。未报告热限制不保证设备没有发热或降速。");
        }
        if (focus.power()) {
            report.pair("电量", percent(a.battery), percent(b.battery));
            report.pair("电池瞬时电流", current(a.battery), current(b.battery));
            if (!focus.thermal()) report.pair("电池温度", temperature(a.battery), temperature(b.battery));
            report.add("电流单位 mA；正值为净流入电池，负值为净流出，0 为系统报告的零瞬时电流。");
            report.add("两个短时端点不能估算每小时耗电或续航；电量百分比未变也不等于未耗电。");
        }
        if (focus.power() || focus.thermal()) {
            report.pair("充电状态", status(a.battery), status(b.battery));
            report.pair("外接电源", plugged(a.battery), plugged(b.battery));
            report.pair("省电模式", yes(a.powerSave), yes(b.powerSave));
            if (a.battery != null && b.battery != null && a.battery.status != null && b.battery.status != null
                    && a.battery.plugged != null && b.battery.plugged != null) {
                boolean changed = !a.battery.status.equals(b.battery.status) || !a.battery.plugged.equals(b.battery.plugged);
                report.add(changed ? "两个端点的充电状态或电源不同，不应把此区间视为持续放电或持续充电。"
                        : "两个端点的充电状态和电源相同；没有监测中途变化。");
            } else report.add("至少一个端点的充电状态或电源未获取，不能判断区间充放电条件是否一致。");
        }
        if (before.wall > after.wall) report.add("设备日期时间在采样期间发生回拨；间隔仍使用单调时钟。");
        if (report.partial) report.add("部分数据未获取或设备不支持；未获取不代表 0 或正常。");
        return new PhoneChatDiagnostics.Result(report.text.toString(), report.partial);
    }

    private static Integer property(Integer value) { return value == null || value == Integer.MIN_VALUE ? null : value; }
    private static String bytes(Long value) { return value == null ? null : PhoneChatDiagnostics.bytes(value); }
    private static String signedBytes(long value) { return (value > 0 ? "+" : value < 0 ? "−" : "") + PhoneChatDiagnostics.bytes(Math.abs(value)); }
    private static String yes(Boolean value) { return value == null ? null : value ? "是" : "否"; }
    private static String percent(Battery battery) { return battery == null || battery.percent == null ? null : battery.percent + "%"; }
    private static String temperature(Battery battery) { return battery == null || battery.temperature == null ? null : String.format(Locale.ROOT, "%.1f °C（电池）", battery.temperature / 10.0); }
    private static String thermal(Integer status) { return status == null ? null : status + " · " + PhoneChatDiagnostics.thermalLabel(status); }
    private static String current(Battery battery) {
        if (battery == null || battery.current == null) return null;
        return String.format(Locale.ROOT, "%+.3f mA（%s）", battery.current / 1000.0,
                battery.current > 0 ? "净流入" : battery.current < 0 ? "净流出" : "零瞬时电流");
    }
    private static String status(Battery battery) {
        if (battery == null || battery.status == null) return null;
        switch (battery.status) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "正在充电";
            case BatteryManager.BATTERY_STATUS_DISCHARGING: return "正在放电";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "未充电";
            case BatteryManager.BATTERY_STATUS_FULL: return "已充满";
            default: return null;
        }
    }
    private static String plugged(Battery battery) {
        if (battery == null || battery.plugged == null) return null;
        switch (battery.plugged) { case 0: return "未接电源"; case 1: return "交流电源"; case 2: return "USB"; case 4: return "无线充电"; case 8: return "底座"; default: return null; }
    }
    private static String time(long millis) { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS z", Locale.CHINA).format(new Date(millis)); }
    private static void interrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("性能复查已取消。");
    }
    private static final class Report {
        final StringBuilder text = new StringBuilder(); boolean partial;
        void add(String value) { if (text.length() > 0) text.append('\n'); text.append(value); }
        void pair(String name, String first, String second) {
            if (first == null || second == null) partial = true;
            add(name + "：" + (first == null ? "未获取" : first) + " → " + (second == null ? "未获取" : second) + "。");
        }
    }

    private static final class AndroidSource implements Source {
        private final Context context;
        AndroidSource(Context context) { this.context = context; }
        public boolean mainThread() { return Looper.myLooper() == Looper.getMainLooper(); }
        public long elapsedMillis() { return SystemClock.elapsedRealtime(); }
        public long wallMillis() { return System.currentTimeMillis(); }
        public void sleep(long millis) throws InterruptedException { Thread.sleep(millis); }
        public Readings read(Focus focus) throws InterruptedException {
            Memory memory = null; Battery battery = null; Integer thermal = null; Boolean saver = null;
            interrupted();
            if (focus.memory()) {
                try {
                    ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                    if (manager != null) {
                        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo(); manager.getMemoryInfo(info);
                        memory = new Memory(info.totalMem, info.availMem, info.threshold, info.lowMemory);
                    }
                } catch (RuntimeException unavailable) { /* Fixed missing values, never expose platform exception text. */ }
            }
            interrupted();
            if (focus.thermal() || focus.power()) {
                Intent intent = null; Integer capacity = null, current = null;
                try { intent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); }
                catch (RuntimeException unavailable) { }
                if (focus.power()) {
                    BatteryManager manager = null;
                    try { manager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE); }
                    catch (RuntimeException unavailable) { }
                    if (manager != null) {
                        capacity = PhoneChatDiagnostics.batteryProperty(manager, BatteryManager.BATTERY_PROPERTY_CAPACITY);
                        current = PhoneChatDiagnostics.batteryProperty(manager, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    }
                }
                battery = new Battery(capacity, extra(intent, BatteryManager.EXTRA_LEVEL), extra(intent, BatteryManager.EXTRA_SCALE),
                        extra(intent, BatteryManager.EXTRA_TEMPERATURE), extra(intent, BatteryManager.EXTRA_STATUS),
                        extra(intent, BatteryManager.EXTRA_PLUGGED), current);
                interrupted();
                PowerManager manager = null;
                try { manager = (PowerManager) context.getSystemService(Context.POWER_SERVICE); }
                catch (RuntimeException unavailable) { }
                if (manager != null) {
                    if (focus.thermal() && Build.VERSION.SDK_INT >= 29) {
                        try { thermal = manager.getCurrentThermalStatus(); }
                        catch (RuntimeException unavailable) { }
                    }
                    try { saver = manager.isPowerSaveMode(); }
                    catch (RuntimeException unavailable) { }
                }
            }
            interrupted();
            return new Readings(memory, battery, thermal, saver);
        }
        private static Integer extra(Intent intent, String key) {
            return intent != null && intent.hasExtra(key) ? property(intent.getIntExtra(key, Integer.MIN_VALUE)) : null;
        }
    }
}
