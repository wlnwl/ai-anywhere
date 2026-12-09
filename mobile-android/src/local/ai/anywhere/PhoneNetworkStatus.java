package local.ai.anywhere;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** One local observation of this app's default network. No traffic, identifiers or active probes. */
final class PhoneNetworkStatus {
    enum State { AVAILABLE, NO_DEFAULT_NETWORK, CHANGING, UNAVAILABLE }
    enum Transport {
        WIFI("Wi-Fi"), CELLULAR("移动网络"), ETHERNET("以太网"), BLUETOOTH("蓝牙"),
        VPN("VPN"), WIFI_AWARE("Wi-Fi Aware"), LOWPAN("低功耗网络"), USB("USB"), THREAD("Thread"), SATELLITE("卫星网络");
        final String label;
        Transport(String label) { this.label = label; }
    }
    enum DataSaver { DISABLED, ENABLED, WHITELISTED, UNKNOWN }

    static final class Snapshot {
        final long sampledAtMillis;
        final State state;
        final List<Transport> transports;
        final Boolean internet, validated, captivePortal, metered;
        final DataSaver dataSaver;
        final boolean partial;
        // Kept only in memory for comparison. Never formatted, persisted or sent to a model.
        private final Object network;
        private final String reason;

        private Snapshot(long time, State state, Object network, Capabilities caps, DataSaver saver, String reason) {
            this.sampledAtMillis = time;
            this.state = state;
            this.network = network;
            this.transports = caps == null ? Collections.<Transport>emptyList() : caps.transports;
            this.internet = caps == null ? null : caps.internet;
            this.validated = caps == null ? null : caps.validated;
            this.captivePortal = caps == null ? null : caps.captivePortal;
            this.metered = caps == null ? null : caps.metered;
            this.dataSaver = saver;
            this.reason = reason;
            this.partial = state == State.UNAVAILABLE || state == State.CHANGING || saver == DataSaver.UNKNOWN;
        }

        String format() {
            StringBuilder out = new StringBuilder("本机网络采样 · ").append(time(sampledAtMillis));
            out.append("\n范围：AI Anywhere 当前可见的默认网络（不代表其他应用）。");
            out.append("\n默认网络：").append(stateLabel(state)).append('。');
            if (state == State.AVAILABLE) {
                out.append("\n传输类型：").append(transportText(transports)).append('。');
                out.append("\n互联网能力（INTERNET）：").append(yesNo(internet));
                out.append("；系统联网验证（VALIDATED）：").append(yesNo(validated)).append('。');
                out.append("\n登录门户（CAPTIVE_PORTAL）：").append(yesNo(captivePortal));
                out.append("；按流量计费：").append(yesNo(metered)).append('。');
                if (Boolean.TRUE.equals(captivePortal)) out.append("\n建议：系统检测到登录门户，请按系统网络提示完成登录后重新检查。");
                else if (Boolean.TRUE.equals(validated)) out.append("\n建议：系统已验证此网络；若仅模型不可用，可在「模型设置 → 测试模型」检查该模型服务。");
                else if (Boolean.TRUE.equals(internet)) out.append("\n建议：网络配置支持互联网但系统尚未验证，可能仍在验证，请稍后重新检查；此值不能单独确定故障原因。");
                else out.append("\n建议：系统未报告互联网能力，请在系统设置检查所选网络后重新读取。");
            } else out.append("\n传输类型、互联网能力、联网验证、登录门户和计费状态：未获取。");
            if (state == State.NO_DEFAULT_NETWORK) out.append("\n建议：请在系统网络设置中选择可用网络后重新检查。");
            if (!reason.isEmpty()) out.append('\n').append(reason);
            out.append("\n流量节省：").append(saverText(dataSaver)).append('。');
            out.append("\nINTERNET 表示网络配置支持互联网；VALIDATED 是系统验证结果，不保证某个网站或模型服务可达。");
            out.append("\n仅读取系统状态，未主动访问外部网络；不能据此判断其他应用或整部手机均已断网。");
            return out.toString();
        }

        String changesSince(Snapshot before) {
            if (before == null) return "这是首次采样，尚无前次读数可比较。";
            if (sampledAtMillis < before.sampledAtMillis) return "采样时钟顺序发生变化，请重新采样后比较。";
            List<String> changes = new ArrayList<>();
            if (state != before.state) changes.add("默认网络：" + stateLabel(before.state) + " → " + stateLabel(state));
            if (state == State.AVAILABLE && before.state == State.AVAILABLE) {
                if (!Objects.equals(network, before.network)) changes.add("系统默认网络已更换");
                if (!transports.equals(before.transports)) changes.add("传输类型：" + transportText(before.transports) + " → " + transportText(transports));
                changed(changes, "互联网能力", before.internet, internet);
                changed(changes, "系统联网验证", before.validated, validated);
                changed(changes, "登录门户", before.captivePortal, captivePortal);
                changed(changes, "按流量计费", before.metered, metered);
            } else if (state == State.UNAVAILABLE || state == State.CHANGING
                    || before.state == State.UNAVAILABLE || before.state == State.CHANGING) {
                changes.add("有一次网络状态未完整读取，不能比较其连接能力");
            }
            if (dataSaver != before.dataSaver) changes.add("流量节省：" + saverText(before.dataSaver) + " → " + saverText(dataSaver));
            String prefix = "前后采样（" + time(before.sampledAtMillis) + " → " + time(sampledAtMillis) + "）：";
            return prefix + (changes.isEmpty() ? "可观察的网络状态未变化。" : String.join("；", changes) + "。")
                    + "设置页返回不代表网络已修复。";
        }
    }

    /** Primitive boundary shared by Android and JVM tests; contains no framework getters or raw output. */
    static final class Capabilities {
        final List<Transport> transports;
        final boolean internet, validated, captivePortal, metered;
        Capabilities(List<Transport> transports, boolean internet, boolean validated, boolean captivePortal, boolean metered) {
            EnumSet<Transport> sorted = EnumSet.noneOf(Transport.class);
            sorted.addAll(transports);
            this.transports = Collections.unmodifiableList(new ArrayList<>(sorted));
            this.internet = internet; this.validated = validated; this.captivePortal = captivePortal; this.metered = metered;
        }
    }

    interface Source {
        Object activeNetwork();
        Capabilities capabilities(Object network);
        DataSaver dataSaver();
        long now();
    }

    static Snapshot read(Context context) {
        if (context == null) throw new IllegalArgumentException("context is required");
        final ConnectivityManager manager;
        try { manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE); }
        catch (RuntimeException unavailable) {
            return new Snapshot(System.currentTimeMillis(), State.UNAVAILABLE, null, null, DataSaver.UNKNOWN, "系统网络服务读取失败。");
        }
        if (manager == null) return new Snapshot(System.currentTimeMillis(), State.UNAVAILABLE, null, null, DataSaver.UNKNOWN, "系统未提供网络服务。");
        return read(new Source() {
            public Object activeNetwork() { return manager.getActiveNetwork(); }
            public Capabilities capabilities(Object network) {
                NetworkCapabilities c = manager.getNetworkCapabilities((Network) network);
                if (c == null) return null;
                List<Transport> types = new ArrayList<>();
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) types.add(Transport.WIFI);
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) types.add(Transport.CELLULAR);
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) types.add(Transport.ETHERNET);
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) types.add(Transport.BLUETOOTH);
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) types.add(Transport.VPN);
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)) types.add(Transport.WIFI_AWARE);
                if (Build.VERSION.SDK_INT >= 27 && c.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)) types.add(Transport.LOWPAN);
                if (Build.VERSION.SDK_INT >= 31 && c.hasTransport(NetworkCapabilities.TRANSPORT_USB)) types.add(Transport.USB);
                if (Build.VERSION.SDK_INT >= 35 && c.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) types.add(Transport.THREAD);
                if (Build.VERSION.SDK_INT >= 35 && c.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)) types.add(Transport.SATELLITE);
                // Derive metering from the same capabilities snapshot, not a second active-network lookup.
                return new Capabilities(types, c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                        c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                        c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                        !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            }
            public DataSaver dataSaver() {
                switch (manager.getRestrictBackgroundStatus()) {
                    case ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED: return DataSaver.DISABLED;
                    case ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED: return DataSaver.ENABLED;
                    case ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED: return DataSaver.WHITELISTED;
                    default: return DataSaver.UNKNOWN;
                }
            }
            public long now() { return System.currentTimeMillis(); }
        });
    }

    static Snapshot read(Source source) {
        State state; Object network = null; Capabilities caps = null; String reason = "";
        try {
            network = source.activeNetwork();
            caps = network == null ? null : source.capabilities(network);
            Object after = source.activeNetwork();
            if (!Objects.equals(network, after)) {
                state = State.CHANGING; network = null; caps = null;
                reason = "采样期间默认网络发生切换，请稍后重新读取。";
            } else if (network == null) state = State.NO_DEFAULT_NETWORK;
            else if (caps == null) { state = State.UNAVAILABLE; reason = "系统暂未提供此默认网络的能力信息，请重新读取。"; }
            else state = State.AVAILABLE;
        } catch (SecurityException denied) {
            state = State.UNAVAILABLE; network = null; caps = null; reason = "系统不允许本应用读取网络状态。";
        } catch (RuntimeException unavailable) {
            state = State.UNAVAILABLE; network = null; caps = null; reason = "系统网络状态读取失败，请重新读取。";
        }
        DataSaver saver;
        try { saver = source.dataSaver(); }
        catch (RuntimeException unavailable) { saver = DataSaver.UNKNOWN; }
        return new Snapshot(source.now(), state, network, caps, saver, reason);
    }

    private static String stateLabel(State state) {
        switch (state) {
            case AVAILABLE: return "存在";
            case NO_DEFAULT_NETWORK: return "本应用没有可见的默认网络，或默认网络被系统阻止";
            case CHANGING: return "采样期间发生切换";
            default: return "状态不可读";
        }
    }
    private static String saverText(DataSaver state) {
        switch (state) {
            case DISABLED: return "未开启";
            case ENABLED: return "已开启，本应用后台使用按流量计费网络受限（不表示当前前台连接被阻止）";
            case WHITELISTED: return "已开启，本应用获准后台使用按流量计费网络";
            default: return "未获取";
        }
    }
    private static String transportText(List<Transport> transports) {
        List<String> labels = new ArrayList<>();
        for (Transport type : transports) labels.add(type.label);
        return labels.isEmpty() ? "系统未报告已识别的传输类型" : String.join("、", labels);
    }
    private static String time(long millis) { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.CHINA).format(new Date(millis)); }
    private static String yesNo(Boolean value) { return value == null ? "未获取" : value ? "是" : "否"; }
    private static void changed(List<String> changes, String label, Boolean before, Boolean after) {
        if (!Objects.equals(before, after)) changes.add(label + "：" + yesNo(before) + " → " + yesNo(after));
    }
}
