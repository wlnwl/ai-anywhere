package local.ai.anywhere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** A small read-only query language, not a general shell. Never execute the original input. */
final class DiagnosticPipeline {
    final String command;
    final boolean root;

    private static final String[] PROPERTIES = {
            "ro.product.manufacturer", "ro.product.brand", "ro.product.model",
            "ro.product.cpu.abi", "ro.product.cpu.abilist", "ro.build.version.release",
            "ro.build.version.sdk", "ro.build.version.security_patch"
    };
    private static final String[] PROC_FILES = {
            "/proc/meminfo", "/proc/loadavg", "/proc/uptime",
            "/proc/pressure/cpu", "/proc/pressure/memory", "/proc/pressure/io"
    };
    private static final String[] BATTERY_FILES = {
            "/sys/class/power_supply/battery/capacity", "/sys/class/power_supply/battery/temp",
            "/sys/class/power_supply/battery/status"
    };
    // Values are constrained too: no vendor-provided names, identifiers or arbitrary text pass through.
    private static final String BATTERY_FIELDS =
            "^[[:space:]]*((AC powered|USB powered|Wireless powered|Dock powered|present): (true|false)"
            + "|(Max charging current|Max charging voltage|Charge counter|status|health|level|scale|voltage|temperature): -?[0-9]+)[[:space:]]*$";
    private static final String THERMAL_STATUS =
            "s/^[[:space:]]*Thermal Status: ([0-6])[[:space:]]*$/thermal_status=\\1/p";
    private static final String THERMAL_TEMPERATURE =
            "s/^[[:space:]]*Temperature[{]mValue=(-?[0-9]+([.][0-9]+)?), mType=(-?[0-9]+), mName=[^,}]*, mStatus=([0-6])[}][[:space:]]*$/temperature_c=\\1 type=\\3 severity=\\4/p";

    private DiagnosticPipeline(String command, boolean root) {
        this.command = command;
        this.root = root;
    }

    static DiagnosticPipeline parse(String input) {
        List<List<String>> stages = tokenize(input);
        List<String> source = stages.get(0);
        boolean root = false;
        String command;
        switch (source.get(0)) {
            case "getprop":
                require(source.size() == 2 && in(source.get(1), PROPERTIES), "getprop 只允许帮助中列出的公开属性");
                command = executable(source);
                break;
            case "cat":
                require(source.size() == 2, "cat 只允许一个固定诊断文件");
                require(in(source.get(1), BATTERY_FILES) || in(source.get(1), PROC_FILES), "不允许读取此文件");
                // Android app SELinux denies these proc/sysfs files; meminfo remains public.
                root = !source.get(1).equals("/proc/meminfo");
                command = executable(source);
                break;
            case "df":
                require(source.equals(Arrays.asList("df", "-k", "/data")), "只允许 df -k /data");
                command = executable(source);
                break;
            case "uptime":
                require(source.size() == 1, "uptime 不接受参数");
                command = executable(source);
                break;
            case "wm":
                require(source.size() == 2 && in(source.get(1), "size", "density"), "wm 只允许 size 或 density 查询");
                root = true;
                command = executable(source);
                break;
            case "settings":
                require(source.size() == 4 && source.get(1).equals("get"), "settings 只允许固定 get 查询");
                boolean system = source.get(2).equals("system")
                        && in(source.get(3), "screen_brightness", "screen_brightness_mode", "screen_off_timeout", "accelerometer_rotation", "volume_music", "volume_ring");
                boolean global = source.get(2).equals("global")
                        && in(source.get(3), "low_power", "airplane_mode_on", "wifi_on", "bluetooth_on", "mobile_data");
                require(system || global, "不允许读取此设置");
                // The CLI resolves the current Android user through a privileged system call.
                // Hard-coding --user 0 would silently read a different user's system settings.
                root = true;
                command = executable(source);
                break;
            case "dumpsys":
                require(source.size() == 2 && in(source.get(1), "battery", "thermalservice"), "dumpsys 只允许去敏后的 battery 或 thermalservice");
                root = true;
                // Suppress raw service errors as well; an empty result means no readable matching fields.
                command = executable(source) + " 2>/dev/null";
                if (source.get(1).equals("battery")) {
                    command += " | " + executable(Arrays.asList("grep", "-E", "--", BATTERY_FIELDS));
                } else {
                    command += " | " + executable(Arrays.asList("sed", "-n", "-E", "-e", THERMAL_STATUS, "-e", THERMAL_TEMPERATURE));
                }
                break;
            default: throw invalid("不允许的数据源；请使用帮助中的只读查询");
        }
        for (int i = 1; i < stages.size(); i++) command += " | " + filter(stages.get(i));
        return new DiagnosticPipeline(command, root);
    }

    private static String filter(List<String> tokens) {
        switch (tokens.get(0)) {
            case "grep": {
                boolean insensitive = false, fixed = false;
                int i = 1;
                while (i < tokens.size() && tokens.get(i).startsWith("-")) {
                    String option = tokens.get(i++);
                    if (option.equals("--")) break;
                    if (option.equals("-i") && !insensitive) insensitive = true;
                    else if (option.equals("-F") && !fixed) fixed = true;
                    else throw invalid("grep 只允许 -i、-F 和一个字面搜索串");
                }
                require(i == tokens.size() - 1 && tokens.get(i).length() <= 160, "grep 必须有一个至多 160 字符的字面搜索串");
                List<String> rebuilt = new ArrayList<>(Arrays.asList("grep", "-F"));
                if (insensitive) rebuilt.add("-i");
                rebuilt.add("--");
                rebuilt.add(tokens.get(i));
                return executable(rebuilt);
            }
            case "head":
            case "tail":
                require(tokens.size() == 3 && tokens.get(1).equals("-n") && tokens.get(2).matches("[1-9][0-9]{0,2}"), "head/tail 只允许 -n 1..200");
                require(Integer.parseInt(tokens.get(2)) <= 200, "head/tail 最多返回 200 行");
                return executable(tokens);
            case "wc":
                require(tokens.equals(Arrays.asList("wc", "-l")), "只允许 wc -l");
                return executable(tokens);
            default: throw invalid("管道只允许 grep、head、tail、wc 过滤，不能读取第二个数据源");
        }
    }

    private static List<List<String>> tokenize(String input) {
        require(input != null && !input.trim().isEmpty() && input.length() <= 1024, "查询必须为 1..1024 字符");
        List<List<String>> stages = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        char quote = 0;
        boolean started = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            require((!Character.isISOControl(c) || c == '\t') && Character.getType(c) != Character.FORMAT
                    && "$`\\;&<>()".indexOf(c) < 0, "不允许执行替换、重定向、脚本或控制字符");
            if (quote != 0) {
                if (c == quote) quote = 0;
                else token.append(c);
            } else if (c == '\'' || c == '"') {
                quote = c;
                started = true;
            } else if (c == ' ' || c == '\t' || c == '|') {
                if (started) { tokens.add(token.toString()); token.setLength(0); started = false; }
                if (c == '|') {
                    require(!tokens.isEmpty() && stages.size() < 4, "管道不能为空，最多包含一个源和四个过滤器");
                    stages.add(tokens);
                    tokens = new ArrayList<>();
                }
            } else {
                token.append(c);
                started = true;
            }
        }
        require(quote == 0, "引号未闭合");
        if (started) tokens.add(token.toString());
        require(!tokens.isEmpty(), "管道不能为空");
        stages.add(tokens);
        return stages;
    }

    private static String executable(List<String> tokens) {
        StringBuilder command = new StringBuilder(quoted("/system/bin/" + tokens.get(0)));
        for (int i = 1; i < tokens.size(); i++) command.append(' ').append(quoted(tokens.get(i)));
        return command.toString();
    }

    private static String quoted(String token) { return "'" + token.replace("'", "'\"'\"'") + "'"; }
    private static boolean in(String value, String... values) { return Arrays.asList(values).contains(value); }
    private static void require(boolean condition, String message) { if (!condition) throw invalid(message); }
    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message); }

    static String toolHelp() {
        return "在手机 Shell 运行一条只读查询，返回命令、身份、退出码和输出。只传 query，由手机核定 Root 并处理授权。支持：\n"
                + "getprop 加一个属性：" + String.join("、", PROPERTIES) + "\n"
                + "cat 加一个文件：" + String.join("、", PROC_FILES) + "、" + String.join("、", BATTERY_FILES) + "\n"
                + "df -k /data；uptime；wm size；wm density；dumpsys battery；dumpsys thermalservice。\n"
                + "settings get system 后接 screen_brightness、screen_brightness_mode、screen_off_timeout、accelerometer_rotation、volume_music 或 volume_ring；"
                + "settings get global 后接 low_power、airplane_mode_on、wifi_on、bluetooth_on 或 mobile_data。\n"
                + "可接至多四段管道：grep [-i] [-F] 字面值，head/tail -n 1..200，wc -l。例如 cat /proc/meminfo | grep MemAvailable。"
                + "meminfo、df -k 单位 KiB，battery temperature 单位 0.1 °C。空输出代表未获取匹配数据。";
    }

    static String help() {
        return "手机只读诊断语法（不是通用 Shell）：一个数据源，后接最多四个过滤器，用 | 分隔。\n"
                + "数据源：\n"
                + "getprop " + String.join(" / ", PROPERTIES) + "（每次只选一个属性）\n"
                + "cat " + String.join(" / ", PROC_FILES) + "（每次只选一个文件；仅 meminfo 无需 Root，其他需要 Root；运行时间可用普通权限 uptime）\n"
                + "cat " + String.join(" / ", BATTERY_FILES) + "（Root；每次只选一个文件）\n"
                + "df -k /data；uptime；wm size；wm density（wm 需要 Root）\n"
                + "settings get system screen_brightness / screen_brightness_mode / screen_off_timeout / accelerometer_rotation / volume_music / volume_ring（Root；每次只选一个键）\n"
                + "settings get global low_power / airplane_mode_on / wifi_on / bluetooth_on / mobile_data（Root；每次只选一个键）\n"
                + "dumpsys battery；dumpsys thermalservice（Root，仅返回固定诊断字段，隐藏名称和其他输出）\n"
                + "过滤器：grep [-i] [-F] [--] '字面搜索串'；head -n 1..200；tail -n 1..200；wc -l。grep 始终按字面搜索；无正则、文件参数或远端目标。\n"
                + "示例：\n"
                + "getprop ro.product.model\n"
                + "cat /proc/meminfo | grep -F 'MemAvailable'\n"
                + "df -k /data | tail -n 1\n"
                + "dumpsys battery | grep -i 'temperature'\n"
                + "dumpsys thermalservice | grep -F 'type=0' | head -n 10\n"
                + "settings get system screen_brightness\n"
                + "单位：meminfo/df -k 为 KiB；battery temp/temperature 为 0.1 °C；thermalservice temperature_c 为 °C；screen_off_timeout 为毫秒。\n"
                + "settings 返回存储的设置值，不保证网络已连通或硬件当前状态；音量档位不是百分比，null 表示该键未提供值。\n"
                + "空输出或失败表示未获取匹配数据，不代表 0 或正常。Root 由数据源决定，不能用 su 提升任意命令。";
    }
}
