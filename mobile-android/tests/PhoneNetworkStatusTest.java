package local.ai.anywhere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static local.ai.anywhere.PhoneNetworkStatus.*;

/** Exercises the sampling decision and interpretation itself, without Android framework stubs. */
public final class PhoneNetworkStatusTest {
    private static int checks;
    public static void main(String[] args) {
        available(); unavailable(); switching(); comparison();
        System.out.println("PhoneNetworkStatusTest passed (" + checks + " checks)");
    }

    private static void available() {
        Fake source = new Fake("network-a", "network-a");
        List<Transport> original = new ArrayList<>(Arrays.asList(Transport.VPN, Transport.WIFI, Transport.WIFI));
        source.caps = new Capabilities(original, true, true, false, false);
        original.clear();
        Snapshot value = read(source);
        check(value.state == State.AVAILABLE && !value.partial, "complete snapshot");
        check(value.sampledAtMillis == source.time, "actual source time retained");
        check(value.transports.equals(Arrays.asList(Transport.WIFI, Transport.VPN)), "all transports retained, stable set, defensive copy");
        check(value.internet && value.validated && !value.captivePortal && !value.metered, "independent capability values");
        check(source.activeCalls == 2 && source.capCalls == 1 && source.saverCalls == 1, "one bounded sample, default checked twice");
        boolean immutable = false;
        try { value.transports.clear(); } catch (UnsupportedOperationException expected) { immutable = true; }
        check(immutable, "snapshot transports immutable");
        check(value.format().startsWith("本机网络采样 · "), "stable human-readable heading");
        check(value.format().contains("Wi-Fi、VPN") && value.format().contains("不代表其他应用"), "multiple transports scoped to app");
        check(value.format().contains("不保证某个网站或模型服务可达") && value.format().contains("模型设置 → 测试模型"), "validated does not promise service reachability");
        check(!value.format().contains("network-a"), "internal network identifier never formatted");

        for (int bits = 0; bits < 16; bits++) {
            boolean internet = (bits & 1) != 0, validated = (bits & 2) != 0, portal = (bits & 4) != 0, metered = (bits & 8) != 0;
            Fake f = new Fake("n", "n"); f.caps = new Capabilities(Collections.singletonList(Transport.CELLULAR), internet, validated, portal, metered);
            Snapshot s = read(f);
            check(s.internet == internet && s.validated == validated && s.captivePortal == portal && s.metered == metered,
                    "preserve system facts without inferring from transport or another flag: " + bits);
            check(s.format().contains("登录门户（CAPTIVE_PORTAL）：" + (portal ? "是" : "否")), "portal formatting " + bits);
            if (portal) check(s.format().contains("按系统网络提示完成登录"), "portal guidance has priority " + bits);
            else if (!validated && internet) check(s.format().contains("可能仍在验证"), "unvalidated is not a definitive failure");
        }
        for (DataSaver state : DataSaver.values()) {
            Fake f = new Fake("n", "n"); f.saver = state;
            Snapshot s = read(f);
            check(s.dataSaver == state && s.partial == (state == DataSaver.UNKNOWN), "Data Saver enum and completeness " + state);
            if (state == DataSaver.ENABLED) check(s.format().contains("本应用后台使用按流量计费网络受限（不表示当前前台连接被阻止）"), "background restriction not blamed for foreground failure");
            if (state == DataSaver.WHITELISTED) check(s.format().contains("获准后台使用"), "whitelisted distinct from disabled");
        }
        Fake noType = new Fake("n", "n"); noType.caps = new Capabilities(Collections.<Transport>emptyList(), false, false, false, true);
        check(read(noType).format().contains("未报告已识别的传输类型"), "unrecognized transport not guessed");
    }

    private static void unavailable() {
        Fake absent = new Fake(null, null);
        Snapshot none = read(absent);
        check(none.state == State.NO_DEFAULT_NETWORK && !none.partial && absent.capCalls == 0, "known absence is not unreadable and no null capability query");
        check(none.internet == null && none.validated == null && none.captivePortal == null && none.metered == null, "absent facts stay unknown not false");
        check(none.format().contains("或默认网络被系统阻止") && none.format().contains("选择可用网络"), "blocked app and offline not conflated");
        Fake missing = new Fake("n", "n"); missing.caps = null;
        Snapshot unreadable = read(missing);
        check(unreadable.state == State.UNAVAILABLE && unreadable.partial && unreadable.validated == null, "missing capabilities remain unreadable");
        for (int stage = 1; stage <= 3; stage++) {
            for (boolean security : new boolean[] {true, false}) {
                Fake f = new Fake("n", "n"); f.failStage = stage; f.security = security;
                Snapshot s = read(f);
                check(s.state == State.UNAVAILABLE && s.partial && s.transports.isEmpty() && s.internet == null, "read failure never leaks stale facts " + stage + "/" + security);
                check(!s.format().contains("sensitive-ssid") && s.format().contains(security ? "不允许" : "读取失败"), "fixed exception text " + stage + "/" + security);
                check(s.dataSaver == DataSaver.DISABLED, "independent data saver still sampled " + stage + "/" + security);
            }
        }
        Fake saverFailure = new Fake("n", "n"); saverFailure.failSaver = true;
        Snapshot independent = read(saverFailure);
        check(independent.state == State.AVAILABLE && independent.internet && independent.partial && independent.dataSaver == DataSaver.UNKNOWN,
                "data saver failure does not erase network facts");
        check(independent.format().contains("流量节省：未获取"), "missing background policy explicit");
    }

    private static void switching() {
        for (Object[] ids : new Object[][] {{"a", "b"}, {null, "b"}, {"a", null}}) {
            Fake f = new Fake(ids[0], ids[1]); Snapshot s = read(f);
            check(s.state == State.CHANGING && s.partial, "network switch detected " + Arrays.toString(ids));
            check(s.internet == null && s.validated == null && s.transports.isEmpty(), "switched networks do not combine stale capabilities " + Arrays.toString(ids));
            check(s.format().contains("请稍后重新读取"), "switch asks for fresh observation");
        }
        Fake same = new Fake(new String("n"), new String("n"));
        check(read(same).state == State.AVAILABLE, "network identity uses value equality like Android Network");
    }

    private static void comparison() {
        Fake f = new Fake("a", "a"); Snapshot first = read(f);
        check(first.changesSince(null).contains("首次采样"), "first observation");
        f = new Fake("a", "a"); f.time += 1000; Snapshot same = read(f);
        check(same.changesSince(first).contains("可观察的网络状态未变化"), "timestamp-only change not diagnosed as network change");
        check(same.changesSince(first).contains("不代表网络已修复"), "return from settings is not success");
        f = new Fake("b", "b"); f.time += 1000; Snapshot other = read(f);
        check(other.changesSince(first).contains("系统默认网络已更换"), "same capabilities on new network detected without revealing identity");
        f = new Fake("a", "a"); f.time += 1000;
        f.caps = new Capabilities(Arrays.asList(Transport.CELLULAR, Transport.VPN), false, false, true, true);
        f.saver = DataSaver.ENABLED; String changed = read(f).changesSince(first);
        for (String field : new String[] {"传输类型", "互联网能力", "系统联网验证", "登录门户", "按流量计费", "流量节省"}) check(changed.contains(field + "："), "compare " + field);
        f = new Fake(null, null); f.time += 1000;
        check(read(f).changesSince(first).contains("默认网络：存在 → 本应用没有可见"), "connection loss scoped to application");
        f = new Fake("n", "n"); f.caps = null; f.time += 1000;
        check(read(f).changesSince(first).contains("不能比较其连接能力"), "partial result not treated as values changing to false");
        f = new Fake("a", "b"); f.time += 1000;
        check(read(f).changesSince(first).contains("不能比较其连接能力"), "switching sample cannot prove recovery");
        check(first.changesSince(same).contains("时钟顺序发生变化"), "reversed timestamps explicitly incomparable");
    }

    private static final class Fake implements Source {
        final Object before, after;
        int activeCalls, capCalls, saverCalls, failStage;
        boolean security, failSaver;
        long time = 1_700_000_000_000L;
        Capabilities caps = new Capabilities(Collections.singletonList(Transport.WIFI), true, true, false, false);
        DataSaver saver = DataSaver.DISABLED;
        Fake(Object before, Object after) { this.before = before; this.after = after; }
        public Object activeNetwork() { activeCalls++; fail(activeCalls == 1 ? 1 : 3); return activeCalls == 1 ? before : after; }
        public Capabilities capabilities(Object network) { capCalls++; fail(2); return caps; }
        public DataSaver dataSaver() { saverCalls++; if (failSaver) throw new SecurityException("sensitive-ssid"); return saver; }
        public long now() { return time; }
        private void fail(int stage) {
            if (failStage == stage) { if (security) throw new SecurityException("sensitive-ssid"); throw new IllegalStateException("sensitive-ssid"); }
        }
    }
    private static void check(boolean value, String description) { checks++; if (!value) throw new AssertionError(description); }
}
