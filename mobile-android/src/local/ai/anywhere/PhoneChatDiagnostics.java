package local.ai.anywhere;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.StatFs;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fixed, read-only local diagnostics. Call collect on a worker thread after the UI preview/consent step. */
final class PhoneChatDiagnostics {
    enum Kind { DEVICE, MEMORY, STORAGE, BATTERY, THERMAL, MIKA, PERFORMANCE, NETWORK }

    static final class Result {
        final String text;
        final boolean partial;

        Result(String text, boolean partial) {
            this.text = text;
            this.partial = partial;
        }
    }

    private static final String[] MIKA_PACKAGES = {"com.wangzan101.mika.dev", "com.wangzan101.mika"};
    // No input text, paths, arguments or model-generated commands enter this command.
    private static final String MIKA_STATUS_COMMAND =
            "failed=0\n"
            + "for pkg in com.wangzan101.mika.dev com.wangzan101.mika; do\n"
            + "  echo \"MIKA_PACKAGE:$pkg\"\n"
            + "  if /system/bin/pidof \"$pkg\" >/dev/null; then\n"
            + "    report=$(/system/bin/content call --uri \"content://$pkg.helper\" --method phone_status)\n"
            + "    if [ $? = 0 ]; then echo \"$report\"; else echo MIKA_QUERY_FAILED; failed=1; fi\n"
            + "  else echo MIKA_NOT_RUNNING; fi\n"
            + "done\nexit \"$failed\"";
    private static final Pattern FIELD = Pattern.compile("(?:^|[\\s{,])(mode|state|attached|reason)=([a-z_]+)(?=[,}\\s]|$)");

    static Kind match(String input) {
        if (input == null) return null;
        String text = input.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty() || text.length() > 160 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) return null;
        if (text.equals("/手机")) return Kind.PERFORMANCE;
        if (text.startsWith("/手机 ") || text.startsWith("/手机\t")) {
            String arg = text.substring(3).trim();
            if (arg.equals("状态")) return Kind.PERFORMANCE;
            if (arg.equals("设备")) return Kind.DEVICE;
            if (arg.equals("内存")) return Kind.MEMORY;
            if (arg.equals("存储")) return Kind.STORAGE;
            if (arg.equals("电池")) return Kind.BATTERY;
            if (arg.equals("温度")) return Kind.THERMAL;
            if (arg.equals("网络")) return Kind.NETWORK;
            if (arg.equals("mika")) return Kind.MIKA;
            return null;
        }
        if (text.startsWith("/")) return null;
        String compact = text.replaceAll("\\s+", "");
        if (containsAny(compact, "电脑", "计算机", "服务器", "云端", "远程", "别人", "他人", "他的", "她的", "它的",
                "他们", "她们", "朋友", "同事", "客户", "父亲", "母亲", "爸爸", "妈妈", "你的", "你们",
                "写一", "写篇", "写个", "文章", "作文", "文案", "代码", "脚本", "教程", "原理", "源码", "翻译", "介绍",
                "不要", "别查", "不用", "不需要", "不想", "假设", "假如", "如果", "举例", "模拟", "推荐", "选购",
                "清理", "删除", "卸载", "重启", "升级", "更换", "购买", "怎么做", "如何做", "怎么查", "如何查", "是什么意思", "是什么东西",
                "帮我安装", "帮我开启", "帮我关闭", "帮我设置", "帮我优化", "执行", "`", ";", "；")) return null;
        // Network questions use a full-sentence allowlist. A request for deeper/model analysis stays a model request.
        if (containsAny(compact, "网络", "断网", "没网", "上网", "上不了网", "联网", "wifi", "wi-fi", "无线网")) {
            return networkQuestion(compact) ? Kind.NETWORK : null;
        }
        boolean query = containsAny(compact, "查", "看", "检测", "诊断", "多少", "几度", "剩", "是否", "有没有", "是不是", "吗", "么", "如何", "怎样", "怎么样", "状态", "为什么", "咋", "什么原因", "正常", "？", "?");
        if (!query) return null;
        if (compact.matches(".*(?<!我)的(?:手机|设备|mika).*")) return null;
        if (compact.contains("mika")) {
            if (!compact.matches("(?:请|帮我|给我|我想|想知道|现在|当前|查一下|查查|查询|查看|检查|看一下|看看|看下|检测|诊断|一下|我的|本机|手机上的|手机里|这台手机上的)*mika.*")) return null;
            return containsAny(compact, "状态", "运行", "连接", "连上", "启动", "在线", "正常", "断开", "模式", "装了", "安装了") ? Kind.MIKA : null;
        }
        boolean phone = containsAny(compact, "我的手机", "这台手机", "这部手机", "本机", "这台设备", "我的设备")
                || compact.matches("(?:请|帮我|给我|我想|想知道|现在|当前|为什么|怎么|怎样|查一下|查查|查询|查看|检查|看一下|看看|看下|检测|诊断|一下|这|这个|本)*手机.*");
        if (compact.contains("手机") && !phone) return null;
        if (phone && containsAny(compact, "型号", "安卓版本", "android版本", "系统版本", "厂商", "品牌", "什么设备")) return Kind.DEVICE;
        boolean memory = containsAny(compact, "内存", "ram");
        boolean storage = containsAny(compact, "存储", "储存", "磁盘", "剩余空间", "可用空间");
        boolean battery = containsAny(compact, "电池", "电量", "充电");
        boolean thermal = containsAny(compact, "温度", "温控", "几度");
        if (containsAny(compact, "卡顿", "发烫", "发热", "很卡", "好卡", "为什么卡", "怎么这么卡", "为什么这么卡")) {
            return phone || compact.startsWith("为什么") || compact.startsWith("怎么") ? Kind.PERFORMANCE : null;
        }
        if (!phone && !compact.matches("(?:请|帮我|给我|现在|当前|查一下|查查|查看|看看|看下|查询|检查|检测)*(?:内存|ram|存储|储存|磁盘|电池|电量|温度|温控|剩余空间|可用空间).+")) return null;
        int count = (memory ? 1 : 0) + (storage ? 1 : 0) + (battery ? 1 : 0) + (thermal ? 1 : 0);
        if (count > 1) return Kind.PERFORMANCE;
        if (memory) return Kind.MEMORY;
        if (storage) return Kind.STORAGE;
        if (battery) return Kind.BATTERY;
        if (thermal) return Kind.THERMAL;
        return phone && containsAny(compact, "状态", "运行情况", "诊断", "检测") ? Kind.PERFORMANCE : null;
    }

    static boolean requiresRoot(Kind kind) { return kind == Kind.MIKA; }

    private static boolean networkQuestion(String compact) {
        String text = compact.replace("wi-fi", "wifi").replaceAll("[？?！!。]+$", "")
                .replaceFirst("^(?:请|麻烦)?(?:帮我|给我)?", "");
        String phone = "(?:我的手机|这台手机|这部手机|手机|本机|这台设备)";
        if (text.matches("(?:查一下|查查|查询|查看|检查|检测|看看|看一下|看下)(?:一下)?(?:" + phone
                + "的?)?(?:网络|联网|wifi)(?:连接)?(?:状态|情况|是否正常)?(?:一下)?")) return true;
        if (text.matches(phone + "的?(?:网络|联网|wifi)(?:连接)?(?:状态|情况|正常吗|怎么样|如何|是否正常|有没有问题)")) return true;
        if (text.matches("(?:为什么|怎么)?" + phone + "(?:为什么|怎么)?(?:突然)?(?:断网|没网|没有网络|上不了网|不能上网|无法上网|连不上网)(?:了|吗|呢)?")) return true;
        if (text.matches(phone + "(?:能上网吗|能联网吗|联网了吗|有网络吗)")) return true;
        if (text.matches("(?:为什么|怎么)?(?:" + phone + "的?|我的)?(?:wifi|无线网)(?:明明)?(?:已经)?(?:连着|连上了|连接了|已连接|连接上了|连上|已连上)(?:却|但|但是|还是|也)?(?:上不了网|不能上网|无法上网|没网)(?:了|吗|呢)?")) return true;
        return text.matches("(?:为什么|怎么)?" + phone + "(?:明明)?(?:已经)?(?:连着|连上了|连接了|已连接|连接上了|连上|已连上)(?:wifi|无线网)(?:却|但|但是|还是|也)?(?:上不了网|不能上网|无法上网|没网)(?:了|吗|呢)?");
    }

    static Result collect(Context context, Kind kind) {
        if (context == null || kind == null) throw new IllegalArgumentException("context and kind are required");
        if (kind == Kind.NETWORK) {
            PhoneNetworkStatus.Snapshot snapshot = PhoneNetworkStatus.read(context);
            return new Result(snapshot.format(), snapshot.partial);
        }
        Report report = new Report();
        report.add("本机采样 · " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.CHINA).format(new Date()));
        switch (kind) {
            case DEVICE:
                report.add("厂商：" + deviceValue(Build.MANUFACTURER) + "；型号：" + deviceValue(Build.MODEL) + "。");
                report.add("Android 版本：" + deviceValue(Build.VERSION.RELEASE) + "（API " + Build.VERSION.SDK_INT + "）。");
                if (unknownDeviceValue(Build.MANUFACTURER) || unknownDeviceValue(Build.MODEL) || unknownDeviceValue(Build.VERSION.RELEASE)) report.partial = true;
                break;
            case MEMORY: memory(context, report); break;
            case STORAGE: storage(context, report); break;
            case BATTERY: battery(context, report); break;
            case THERMAL: battery(context, report); thermal(context, report); break;
            case MIKA: mika(context, report); break;
            case PERFORMANCE:
                memory(context, report);
                storage(context, report);
                battery(context, report);
                thermal(context, report);
                report.add("这是一次即时采样，不能单独确定卡顿或发热原因；电池温度不等于 CPU 温度。");
                break;
        }
        if (report.partial) report.add("部分数据未获取；未获取不代表数值为 0 或状态正常。");
        return new Result(report.text.toString(), report.partial);
    }

    private static void memory(Context context, Report report) {
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) { report.missing("运行内存：系统未提供。"); return; }
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            report.include(memoryReading(info.totalMem, info.availMem, info.lowMemory));
        } catch (RuntimeException failure) { report.missing("运行内存：读取失败。"); }
    }

    static Result memoryReading(long total, long available, boolean lowMemory) {
        if (total <= 0 || available < 0 || available > total) return new Result("运行内存：系统未提供有效容量。", true);
        return new Result("运行内存：可用 " + bytes(available) + " / 总计 " + bytes(total)
                + "；总量减可用量 " + bytes(total - available) + "（不等于应用独占内存）。系统低内存状态：" + (lowMemory ? "是。" : "否。"), false);
    }

    private static void storage(Context context, Report report) {
        try {
            StatFs fs = new StatFs(context.getFilesDir().getAbsolutePath());
            report.include(storageReading(fs.getTotalBytes(), fs.getAvailableBytes()));
        } catch (RuntimeException failure) { report.missing("内部存储：读取失败。"); }
    }

    static Result storageReading(long total, long available) {
        if (total <= 0 || available < 0 || available > total) return new Result("内部存储：系统未提供有效容量。", true);
        return new Result("内部存储（应用所在数据分区）：可用 " + bytes(available) + " / 总计 " + bytes(total)
                + "；已占用 " + bytes(total - available) + "。", false);
    }

    static String bytes(long value) {
        if (value < 0) return "未获取";
        if (value >= 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.2f GiB", value / (1024.0 * 1024 * 1024));
        return String.format(Locale.ROOT, "%.1f MiB", value / (1024.0 * 1024));
    }

    private static void battery(Context context, Report report) {
        Integer capacity = null;
        try {
            BatteryManager manager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            capacity = batteryProperty(manager, BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (RuntimeException ignored) { /* The sticky battery broadcast is the independent fallback. */ }
        Intent intent;
        try { intent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); }
        catch (RuntimeException failure) { intent = null; }
        Integer level = extra(intent, BatteryManager.EXTRA_LEVEL);
        Integer scale = extra(intent, BatteryManager.EXTRA_SCALE);
        Integer temperature = extra(intent, BatteryManager.EXTRA_TEMPERATURE);
        Integer voltage = extra(intent, BatteryManager.EXTRA_VOLTAGE);
        Integer status = extra(intent, BatteryManager.EXTRA_STATUS);
        report.include(batteryReading(capacity == null ? -1 : capacity, level, scale, temperature, voltage, status));
    }

    /** Android 8.x getIntProperty narrows the unsupported Long.MIN_VALUE to a misleading zero. */
    static Integer batteryProperty(BatteryManager manager, int property) {
        if (manager == null) return null;
        try { return batteryPropertyValue(manager.getLongProperty(property)); }
        catch (RuntimeException unavailable) { return null; }
    }

    static Integer batteryPropertyValue(long value) {
        if (value == Long.MIN_VALUE || value == Integer.MIN_VALUE || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) return null;
        return Integer.valueOf((int) value);
    }

    private static Integer extra(Intent intent, String key) {
        return intent != null && intent.hasExtra(key) ? intent.getIntExtra(key, Integer.MIN_VALUE) : null;
    }

    static Result batteryReading(int capacity, Integer level, Integer scale, Integer temperature, Integer voltage, Integer status) {
        Report report = new Report();
        if (capacity < 0 || capacity > 100) {
            capacity = level != null && scale != null && scale > 0 && level >= 0 && level <= scale
                    ? (int) Math.round(level * 100.0 / scale) : -1;
        }
        if (capacity >= 0) report.add("电量：" + capacity + "% 。");
        else report.missing("电量：未获取（系统未提供有效读数）。");
        String charge;
        switch (status == null ? -1 : status) {
            case 2: charge = "正在充电"; break;
            case 3: charge = "正在放电"; break;
            case 4: charge = "未充电"; break;
            case 5: charge = "已充满"; break;
            default: charge = null;
        }
        if (charge == null) report.missing("充电状态：未获取。");
        else report.add("充电状态：" + charge + "。");
        if (temperature == null || temperature == Integer.MIN_VALUE) report.missing("电池温度：未获取。");
        else report.add(String.format(Locale.ROOT, "电池温度：%.1f °C（电池传感器，不是 CPU 温度）。", temperature / 10.0));
        if (voltage == null || voltage <= 0) report.missing("电池电压：未获取。");
        else report.add(String.format(Locale.ROOT, "电池电压：%.3f V。", voltage / 1000.0));
        return new Result(report.text.toString(), report.partial);
    }

    private static void thermal(Context context, Report report) {
        PowerManager manager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (manager == null) { report.missing("系统热状态及省电模式：系统未提供。"); return; }
        if (Build.VERSION.SDK_INT < 29) report.missing("系统热状态：Android 10 以下不支持此接口。");
        else {
            try {
                String label = thermalLabel(manager.getCurrentThermalStatus());
                if (label == null) report.missing("系统热状态：系统返回未知等级。");
                else report.add("系统热状态：" + label + "（系统报告的热限制等级，不是温度读数）。");
            } catch (RuntimeException failure) { report.missing("系统热状态：读取失败或设备不支持。"); }
        }
        try { report.add("省电模式：" + (manager.isPowerSaveMode() ? "已开启。" : "未开启。")); }
        catch (RuntimeException failure) { report.missing("省电模式：读取失败。"); }
    }

    static String thermalLabel(int status) {
        switch (status) {
            case 0: return "未报告热限制";
            case 1: return "轻度";
            case 2: return "中度";
            case 3: return "严重";
            case 4: return "临界";
            case 5: return "紧急";
            case 6: return "即将因过热关机";
            default: return null;
        }
    }

    private static void mika(Context context, Report report) {
        boolean[] installed = new boolean[MIKA_PACKAGES.length];
        for (int i = 0; i < MIKA_PACKAGES.length; i++) {
            try {
                context.getPackageManager().getPackageInfo(MIKA_PACKAGES[i], 0);
                installed[i] = true;
                report.add(mikaName(i) + "：已安装。");
            } catch (PackageManager.NameNotFoundException absent) { report.add(mikaName(i) + "：未安装。"); }
            catch (RuntimeException failure) { report.missing(mikaName(i) + "：安装状态读取失败。"); }
        }
        if (!installed[0] && !installed[1]) return;
        report.include(mikaReading(LocalShell.command(MIKA_STATUS_COMMAND, true, LocalShell.COMMAND_TIMEOUT_MS).run(), installed));
    }

    static Result mikaReading(LocalShell.Result shell, boolean[] installed) {
        if (shell.status == LocalShell.Status.START_FAILED) return new Result("Mika 连接状态：无法启动 Root 命令；请检查本机 su 与 AI Anywhere 的 Root 授权。", true);
        if (shell.status == LocalShell.Status.TIMED_OUT) return new Result("Mika 连接状态：读取超时（30 秒），未取得完整状态。", true);
        if (shell.status == LocalShell.Status.CANCELLED) return new Result("Mika 连接状态：读取已取消。", true);
        if (shell.truncated) return new Result("Mika 连接状态：返回内容不完整，无法确认。", true);
        Report report = new Report();
        for (int i = 0; i < MIKA_PACKAGES.length; i++) {
            if (!installed[i]) continue;
            String marker = "MIKA_PACKAGE:" + MIKA_PACKAGES[i] + "\n";
            int start = shell.output.indexOf(marker);
            if (start < 0) { report.missing(mikaName(i) + "：未取得运行状态，Root 授权或状态查询失败。"); continue; }
            start += marker.length();
            int end = shell.output.indexOf("MIKA_PACKAGE:", start);
            String section = shell.output.substring(start, end < 0 ? shell.output.length() : end);
            if (section.trim().equals("MIKA_NOT_RUNNING")) { report.add(mikaName(i) + "：主进程未运行；尚未读取助手连接状态，请先打开 Mika。"); continue; }
            String mode = null, state = null, attached = null, reason = null;
            Matcher fields = FIELD.matcher(section);
            while (fields.find()) {
                String key = fields.group(1);
                String value = fields.group(2);
                if (key.equals("mode")) mode = value;
                if (key.equals("state")) state = value;
                if (key.equals("attached")) attached = value;
                if (key.equals("reason")) reason = value;
            }
            String modeText = "root".equals(mode) ? "Root" : "wireless".equals(mode) ? "无线调试" : "usb".equals(mode) ? "USB 命令" : "none".equals(mode) ? "未设置" : null;
            String stateText = "running".equals(state) ? "运行中" : "connecting".equals(state) ? "连接中" : "not_paired".equals(state) ? "未配对" : "wireless_off".equals(state) ? "无线调试已关闭" : "failed".equals(state) ? "连接失败" : null;
            if (modeText == null || stateText == null || !("true".equals(attached) || "false".equals(attached)) || section.contains("MIKA_QUERY_FAILED")) {
                report.missing(mikaName(i) + "：主进程已运行，助手状态未获取；可能未提供 phone_status 接口或查询失败。");
            } else {
                report.add(mikaName(i) + "：模式 " + modeText + "；状态 " + stateText + "；助手" + ("true".equals(attached) ? "已连接。" : "未连接。"));
                if ("failed".equals(state)) report.add("失败原因：" + mikaFailure(reason) + "。");
            }
        }
        if (shell.exitCode != 0 && !report.partial) report.missing("Mika 状态命令未正常完成，以上读数可能不完整。");
        return new Result(report.text.toString(), report.partial);
    }

    private static String mikaName(int index) { return index == 0 ? "Mika 开发版" : "Mika"; }
    static String mikaFailure(String reason) {
        if ("root_unavailable".equals(reason)) return "Mika 未找到可用的 Root 入口";
        if ("root_denied".equals(reason)) return "Mika 的 Root 授权被拒绝";
        if ("root_timeout".equals(reason)) return "Mika 等待 Root 授权或助手启动超时";
        if ("root_start_failed".equals(reason)) return "Mika 无法通过 Root 启动助手";
        return "未提供可识别的失败原因";
    }
    private static boolean unknownDeviceValue(String value) { return value == null || value.trim().isEmpty() || value.equalsIgnoreCase("unknown"); }
    private static String deviceValue(String value) { return unknownDeviceValue(value) ? "未获取" : value; }
    private static boolean containsAny(String text, String... values) {
        for (String value : values) if (text.contains(value)) return true;
        return false;
    }

    private static final class Report {
        final StringBuilder text = new StringBuilder();
        boolean partial;
        void add(String line) { if (text.length() > 0) text.append('\n'); text.append(line); }
        void missing(String line) { partial = true; add(line); }
        void include(Result reading) { add(reading.text); partial |= reading.partial; }
    }

    private PhoneChatDiagnostics() {}
}
