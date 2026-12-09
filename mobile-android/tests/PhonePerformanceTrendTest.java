package local.ai.anywhere;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static local.ai.anywhere.PhonePerformanceTrend.*;

/** Real sampling orchestration, deterministic values/clock, and an interrupted real worker wait. */
public final class PhonePerformanceTrendTest {
    private static int checks;
    private static final long GIB = 1024L * 1024 * 1024;
    public static void main(String[] args) throws Exception {
        timing(); focus(); memory(); thermal(); power(); missing(); cancellation();
        System.out.println("PhonePerformanceTrendTest: " + checks + " checks passed (two actual observations, monotonic timing, units/missing states, interrupted worker; no device claim)");
    }

    private static void timing() throws Exception {
        Fake source = new Fake(); source.readCost = 150; source.extraSleep = 475;
        PhoneChatDiagnostics.Result result = collect(source, "overview");
        check(source.reads == 2 && source.sleeps == 1, "exactly two observations, one wait");
        check(source.requestedSleep == 2850, "first sample cost included in requested spacing");
        check(result.text.contains("3.475 秒（单调时钟）"), "report actual spacing including scheduling delay, not requested delay");
        check(result.text.startsWith("本机性能复查 · 综合") && result.text.contains("第一次：") && result.text.contains("第二次："), "identified points and actual timestamps");
        check(!result.partial, "supported complete fields");
        Fake slow = new Fake(); slow.readCost = 4500;
        check(collect(slow, "memory").text.contains("4.500 秒") && slow.sleeps == 0, "slow first read does not add a fictional fixed interval");
        Fake wallJump = new Fake(); wallJump.wallBackwards = true;
        String report = collect(wallJump, "overview").text;
        check(report.contains("3.000 秒") && report.contains("发生回拨"), "wall clock changes do not affect interval");
        PhoneChatDiagnostics.Result backwards = describe(Focus.OVERVIEW, point(20, complete()), point(10, complete()));
        check(backwards.partial && backwards.text.contains("不能比较变化") && !backwards.text.contains("可用内存变化："), "invalid monotonic order does not produce a difference");
    }

    private static void focus() throws Exception {
        for (String name : new String[] {"memory", "thermal", "power", "overview"}) {
            Fake source = new Fake(); String report = collect(source, name).text;
            check(source.focus == Focus.of(name), "source receives exact requested focus " + name);
            check(report.contains("运行内存总量") == source.focus.memory(), "memory fields limited to requested focus " + name);
            check(report.contains("系统热限制等级") == source.focus.thermal(), "thermal fields limited to requested focus " + name);
            check(report.contains("电池瞬时电流") == source.focus.power(), "current fields limited to requested focus " + name);
            check(report.contains("第一次 → 第二次"), "readings retain observation order " + name);
        }
        for (String invalid : new String[] {null, "", "MEMORY", "battery", "memory; command", "overview "}) {
            Fake source = new Fake(); boolean rejected = false;
            try { collect(source, invalid); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected && source.reads == 0 && source.sleeps == 0, "invalid focus rejected before sampling");
        }
        Fake main = new Fake(); main.main = true;
        try { collect(main, "memory"); throw new AssertionError("main thread was allowed"); }
        catch (IllegalStateException expected) { check(main.reads == 0 && main.sleeps == 0, "main thread fails before reading or waiting"); }
    }

    private static void memory() {
        Readings a = new Readings(new Memory(8 * GIB, GIB, GIB / 2, false), null, null, null);
        Readings b = new Readings(new Memory(8 * GIB, GIB / 4, GIB / 2, true), null, null, null);
        PhoneChatDiagnostics.Result report = describe(Focus.MEMORY, point(0, a), point(3000, b));
        check(!report.partial && report.text.contains("1.00 GiB → 256.0 MiB"), "binary memory units");
        check(report.text.contains("系统低内存告警：否 → 是"), "use actual system low-memory warning");
        check(report.text.contains("系统低内存阈值：512.0 MiB → 512.0 MiB"), "actual OS threshold shown");
        check(report.text.contains("可用内存变化：−768.0 MiB"), "actual decrease only");
        String increasing = describe(Focus.MEMORY, point(0, b), point(3000, a)).text;
        check(increasing.contains("可用内存变化：+768.0 MiB"), "actual increase only");
        check(describe(Focus.MEMORY, point(0, a), point(3000, a)).text.contains("可用内存变化：0.0 MiB"), "unchanged memory is a real zero");
        Readings different = new Readings(new Memory(16 * GIB, 2 * GIB, GIB, false), null, null, null);
        String changedTotal = describe(Focus.MEMORY, point(0, a), point(3000, different)).text;
        check(changedTotal.contains("内存总量不同") && !changedTotal.contains("可用内存变化："), "different memory totals cannot be compared as one same-capacity reading");
        Memory invalid = new Memory(100, 101, -1, true);
        check(invalid.available == null && invalid.threshold == null && Boolean.TRUE.equals(invalid.low), "bad capacities missing but independent real warning retained");
        Memory zero = new Memory(100, 0, 0, false);
        check(zero.available == 0 && zero.threshold == 0 && new Memory(0, 0, 0, null).total == null, "valid zero not confused with unsupported total");
    }

    private static void thermal() {
        for (int level = 0; level <= 6; level++) {
            Readings sample = new Readings(null, battery(300, 3, 0, -1000), level, false);
            PhoneChatDiagnostics.Result report = describe(Focus.THERMAL, point(0, sample), point(3000, sample));
            check(!report.partial && report.text.contains("系统热限制等级：" + level + " · "), "all valid system thermal levels " + level);
            check(report.text.contains("电池温度：30.0 °C") && report.text.contains("不是 CPU 温度"), "battery temperature cannot be called CPU temperature " + level);
        }
        check(new Readings(null, null, -1, null).thermalStatus == null && new Readings(null, null, 7, null).thermalStatus == null, "invalid thermal status omitted");
        Readings cool = new Readings(null, battery(-50, 3, 0, 0), 0, true);
        String report = describe(Focus.THERMAL, point(0, cool), point(3000, cool)).text;
        check(report.contains("-5.0 °C") && report.contains("未报告热限制不保证"), "negative valid temperature and unreported thermal limits are explicit");
    }

    private static void power() {
        Readings discharging = new Readings(null, battery(390, 3, 0, -123456), null, false);
        Readings charging = new Readings(null, battery(400, 2, 2, 2500000), null, true);
        PhoneChatDiagnostics.Result result = describe(Focus.POWER, point(0, discharging), point(3000, charging));
        check(!result.partial && result.text.contains("-123.456 mA（净流出） → +2500.000 mA（净流入）"), "microampere current becomes signed milliampere values");
        check(result.text.contains("正在放电 → 正在充电") && result.text.contains("未接电源 → USB"), "charging state and power source shown independently");
        check(result.text.contains("不应把此区间视为持续放电或持续充电"), "changed charging endpoint cannot imply sustained drain");
        check(result.text.contains("省电模式：否 → 是"), "actual power saver change");
        check(result.text.contains("不能估算每小时耗电") && result.text.contains("未变也不等于未耗电"), "no battery-life extrapolation from three seconds");
        String same = describe(Focus.POWER, point(0, discharging), point(3000, discharging)).text;
        check(same.contains("两个端点的充电状态和电源相同；没有监测中途变化"), "matching endpoints do not claim no middle event");
        Readings zero = new Readings(null, battery(0, 4, 1, 0), null, false);
        String zeroText = describe(Focus.POWER, point(0, zero), point(3000, zero)).text;
        check(zeroText.contains("+0.000 mA（零瞬时电流）") && zeroText.contains("0.0 °C"), "real zero current/temperature retained");
        check(new Battery(Integer.MIN_VALUE, 3, 4, 0, 5, 4, null).percent == 75, "sticky level scale fallback");
        check(new Battery(60, 3, 4, 0, 5, 4, null).percent == 60, "BatteryManager valid capacity takes precedence");
        check(new Battery(0, null, null, 0, 5, 4, null).percent == 0, "empty battery is a real zero");
        for (int source : new int[] {0, 1, 2, 4, 8}) check(new Battery(50, null, null, 0, 3, source, 0).plugged == source, "known power source " + source);
        for (int state : new int[] {2, 3, 4, 5}) check(new Battery(50, null, null, 0, state, 0, 0).status == state, "known battery state " + state);
    }

    private static void missing() throws Exception {
        for (long raw : new long[] {Long.MIN_VALUE, Integer.MIN_VALUE, (long) Integer.MIN_VALUE - 1,
                (long) Integer.MAX_VALUE + 1, Long.MAX_VALUE})
            check(PhoneChatDiagnostics.batteryPropertyValue(raw) == null, "unsupported or out-of-int-range battery property stays absent: " + raw);
        for (int raw : new int[] {0, 100, -1, -250000, 250000, Integer.MIN_VALUE + 1, Integer.MAX_VALUE})
            check(PhoneChatDiagnostics.batteryPropertyValue(raw).intValue() == raw, "real signed integer battery property is preserved: " + raw);
        check(PhoneChatDiagnostics.batteryProperty(null, 4) == null, "missing BatteryManager is absent");
        Integer unsupported = PhoneChatDiagnostics.batteryPropertyValue(Long.MIN_VALUE);
        Battery fallback = new Battery(unsupported, 3, 4, 300, 3, 0, unsupported);
        check(fallback.percent == 75 && fallback.current == null, "Android 8.x unsupported values allow capacity fallback but never fabricate zero current");
        check(PhoneChatDiagnostics.batteryReading(unsupported == null ? -1 : unsupported, 3, 4, 300, 4000, 3).text.contains("75%"),
                "immediate diagnostics use the same capacity fallback as the trend");
        check(PhoneChatDiagnostics.batteryReading(unsupported == null ? -1 : unsupported, null, null, 300, 4000, 3).partial,
                "immediate diagnostics do not fabricate zero battery when both APIs are unavailable");
        Battery invalid = new Battery(Integer.MIN_VALUE, 5, 0, Integer.MIN_VALUE, 1, -1, Integer.MIN_VALUE);
        check(invalid.percent == null && invalid.temperature == null && invalid.status == null && invalid.plugged == null && invalid.current == null, "unavailable sentinels never become measurements");
        for (Focus focus : Focus.values()) {
            PhoneChatDiagnostics.Result report = describe(focus, point(0, Readings.empty()), point(3000, Readings.empty()));
            check(report.partial && report.text.contains("未获取 → 未获取") && report.text.contains("未获取不代表 0 或正常"), "missing values explicit for " + focus);
            check(!report.text.contains("NaN") && !report.text.contains("2147483648"), "sentinels cannot leak " + focus);
        }
        Readings missingCurrent = new Readings(null, new Battery(50, null, null, 300, 3, 0, Integer.MIN_VALUE), 0, false);
        PhoneChatDiagnostics.Result partly = describe(Focus.POWER, point(0, complete()), point(3000, missingCurrent));
        check(partly.partial && partly.text.contains("mA（净流出） → 未获取"), "one missing endpoint never reused from earlier sample");
        PhoneChatDiagnostics.Result thermal = describe(Focus.THERMAL, point(0, missingCurrent), point(3000, missingCurrent));
        check(!thermal.partial, "missing unrequested current does not make thermal sample partial");
        Fake absent = new Fake(); absent.empty = true;
        check(collect(absent, "memory").partial && absent.reads == 2, "missing first point still permits independent second point");
    }

    private static void cancellation() throws Exception {
        Fake pre = new Fake(); Thread.currentThread().interrupt();
        try { collect(pre, "overview"); throw new AssertionError("pre-cancel allowed"); }
        catch (InterruptedException expected) { check(pre.reads == 0, "pre-cancel does not sample"); }
        finally { Thread.interrupted(); }
        for (int stage : new int[] {1, 2}) {
            Fake source = new Fake(); source.cancelRead = stage;
            try { collect(source, "overview"); throw new AssertionError("late cancel allowed"); }
            catch (InterruptedException expected) { check(source.reads == stage, "cancel after point " + stage + " produces no result or further sample"); }
            finally { Thread.interrupted(); }
        }
        CountDownLatch sleeping = new CountDownLatch(1); AtomicReference<Object> result = new AtomicReference<>();
        Fake source = new Fake() {
            @Override public void sleep(long millis) throws InterruptedException { sleeping.countDown(); Thread.sleep(millis); }
        };
        Thread worker = new Thread(() -> { try { result.set(collect(source, "overview")); } catch (Throwable failure) { result.set(failure); } }, "trend-cancellation-test");
        worker.start();
        check(sleeping.await(5, TimeUnit.SECONDS), "worker reached actual interruptible wait after first observation");
        worker.interrupt(); worker.join(5000);
        check(!worker.isAlive() && result.get() instanceof InterruptedException && source.reads == 1, "interrupt ends wait with no second observation or report");
    }

    private static Point point(long elapsed, Readings readings) { return new Point(1700000000000L + elapsed, elapsed, readings); }
    private static Battery battery(int temperature, int status, int plugged, int current) { return new Battery(60, null, null, temperature, status, plugged, current); }
    private static Readings complete() { return new Readings(new Memory(8 * GIB, 2 * GIB, GIB / 2, false), battery(300, 3, 0, -250000), 0, false); }
    static class Fake implements Source {
        long elapsed = 100, readCost, extraSleep, requestedSleep; int reads, sleeps, cancelRead;
        boolean main, wallBackwards, empty; Focus focus;
        public boolean mainThread() { return main; }
        public long elapsedMillis() { return elapsed; }
        public long wallMillis() { return 1700000000000L + (wallBackwards && reads > 0 ? -10000 : elapsed); }
        public Readings read(Focus focus) { this.focus = focus; reads++; elapsed += readCost; if (reads == cancelRead) Thread.currentThread().interrupt(); return empty ? null : complete(); }
        public void sleep(long millis) throws InterruptedException { sleeps++; requestedSleep += millis; elapsed += millis + extraSleep; }
    }
    private static void check(boolean value, String name) { if (!value) throw new AssertionError(name); checks++; }
}
