package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/** Pure Java main test, following the Android module's existing test convention. */
public final class DiagnosticPipelineTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        sources();
        filters();
        rejected();
        malformedInputs();
        if (args.length == 1) sanitizers(args[0]);
        check(DiagnosticPipeline.help().contains("空输出") && DiagnosticPipeline.help().contains("0.1 °C"), "help explains absent data and units");
        for (String line : DiagnosticPipeline.help().split("\n")) {
            if (line.equals("getprop ro.product.model") || line.equals("settings get system screen_brightness") || line.contains(" | ") && !line.startsWith("手机")) {
                DiagnosticPipeline.parse(line);
                checks++;
            }
        }
        System.out.println("DiagnosticPipelineTest passed (" + checks + " checks)");
    }

    private static void sources() {
        for (String property : new String[] {"ro.product.manufacturer", "ro.product.brand", "ro.product.model", "ro.product.cpu.abi",
                "ro.product.cpu.abilist", "ro.build.version.release", "ro.build.version.sdk", "ro.build.version.security_patch"}) {
            plan("getprop " + property, "'/system/bin/getprop' '" + property + "'", false);
        }
        for (String path : new String[] {"/proc/meminfo", "/proc/loadavg", "/proc/uptime", "/proc/pressure/cpu", "/proc/pressure/memory", "/proc/pressure/io"}) {
            plan("cat " + path, "'/system/bin/cat' '" + path + "'", !path.equals("/proc/meminfo"));
        }
        for (String property : new String[] {"capacity", "temp", "status"}) {
            String path = "/sys/class/power_supply/battery/" + property;
            plan("cat " + path, "'/system/bin/cat' '" + path + "'", true);
        }
        plan("df -k /data", "'/system/bin/df' '-k' '/data'", false);
        plan("uptime", "'/system/bin/uptime'", false);
        plan("wm size", "'/system/bin/wm' 'size'", true);
        plan("wm density", "'/system/bin/wm' 'density'", true);
        for (String setting : new String[] {"screen_brightness", "screen_brightness_mode", "screen_off_timeout", "accelerometer_rotation", "volume_music", "volume_ring"}) {
            plan("settings get system " + setting, "'/system/bin/settings' 'get' 'system' '" + setting + "'", true);
        }
        for (String setting : new String[] {"low_power", "airplane_mode_on", "wifi_on", "bluetooth_on", "mobile_data"}) {
            plan("settings get global " + setting, "'/system/bin/settings' 'get' 'global' '" + setting + "'", true);
        }
        DiagnosticPipeline battery = DiagnosticPipeline.parse("dumpsys battery");
        check(battery.root, "battery service requires Root");
        check(battery.command.startsWith("'/system/bin/dumpsys' 'battery' 2>/dev/null | '/system/bin/grep' '-E' '--' '"), "battery is filtered before user stages");
        check(battery.command.contains("-?[0-9]+") && battery.command.contains("true|false"), "battery values constrained to numbers and booleans");
        check(!battery.command.contains("serial") && !battery.command.contains("technology"), "no arbitrary vendor text fields");
        DiagnosticPipeline thermal = DiagnosticPipeline.parse("dumpsys thermalservice | head -n 2");
        check(thermal.root, "thermal service requires Root");
        check(thermal.command.startsWith("'/system/bin/dumpsys' 'thermalservice' 2>/dev/null | '/system/bin/sed' '-n' '-E'"), "thermal only emitted by fixed sed extraction");
        check(thermal.command.contains("temperature_c=\\1 type=\\3 severity=\\4/p") && thermal.command.endsWith(" | '/system/bin/head' '-n' '2'"), "thermal excludes sensor name before filtering");
    }

    private static void filters() {
        plan("cat /proc/meminfo | grep MemAvailable", "'/system/bin/cat' '/proc/meminfo' | '/system/bin/grep' '-F' '--' 'MemAvailable'", false);
        plan("cat /proc/meminfo | grep -i -F 'mem total'", "'/system/bin/cat' '/proc/meminfo' | '/system/bin/grep' '-F' '-i' '--' 'mem total'", false);
        plan("cat /proc/meminfo|grep -F -i \"mem total\"", "'/system/bin/cat' '/proc/meminfo' | '/system/bin/grep' '-F' '-i' '--' 'mem total'", false);
        plan("uptime | grep -F -- '-n'", "'/system/bin/uptime' | '/system/bin/grep' '-F' '--' '-n'", false);
        plan("uptime | grep -- --help", "'/system/bin/uptime' | '/system/bin/grep' '-F' '--' '--help'", false);
        plan("uptime | grep 'a|b'", "'/system/bin/uptime' | '/system/bin/grep' '-F' '--' 'a|b'", false);
        plan("uptime | grep \"one's\"", "'/system/bin/uptime' | '/system/bin/grep' '-F' '--' 'one'\"'\"'s'", false);
        plan("uptime | grep 'a*b?[x]'", "'/system/bin/uptime' | '/system/bin/grep' '-F' '--' 'a*b?[x]'", false);
        plan("uptime | grep ''", "'/system/bin/uptime' | '/system/bin/grep' '-F' '--' ''", false);
        plan("\t uptime \t |\t head -n 200 ", "'/system/bin/uptime' | '/system/bin/head' '-n' '200'", false);
        plan("df -k /data | tail -n 1 | wc -l", "'/system/bin/df' '-k' '/data' | '/system/bin/tail' '-n' '1' | '/system/bin/wc' '-l'", false);
        DiagnosticPipeline four = DiagnosticPipeline.parse("cat /proc/meminfo | grep 'Mem' | head -n 100 | tail -n 10 | wc -l");
        check(!four.root && four.command.endsWith("'/system/bin/wc' '-l'"), "four user filters allowed");
        check(DiagnosticPipeline.parse("wm size | grep Physical | wc -l").root, "filter cannot change source privilege");
    }

    private static void rejected() {
        for (String input : new String[] {null, "", " ", "|uptime", "uptime|", "uptime||wc -l", "uptime | | wc -l",
                "sh", "sh -c uptime", "su", "su -c uptime", "sudo uptime", "env uptime", "/system/bin/uptime", "toybox uptime", "busybox uptime",
                "adb shell uptime", "ssh localhost uptime", "curl http://localhost", "getprop", "getprop ro.serialno", "getprop ro.boot.serialno",
                "getprop persist.sys.device_name", "getprop ro.product.model fallback", "getprop ro.*", "getprop 'ro.product.model;id'",
                "cat", "cat /proc/meminfo /proc/uptime", "cat /proc/self/environ", "cat /proc/1/cmdline", "cat /proc/net/tcp",
                "cat /data/data/com.example/files/token", "cat /sdcard/DCIM/a.jpg", "cat /proc/../proc/meminfo", "cat //proc/meminfo", "cat /proc/meminfo/",
                "cat /sys/class/power_supply/battery/serial_number", "cat /sys/class/thermal/thermal_zone0/temp", "cat https://example.com/a",
                "df", "df -h /data", "df -k /", "df -k /data /sdcard", "uptime --help", "wm", "wm size reset", "wm size 100x100", "wm density 200",
                "settings list system", "settings put system screen_brightness 0", "settings delete global low_power", "settings get secure android_id",
                "settings get global device_name", "settings --user 0 get system screen_brightness", "settings get system screen_brightness extra",
                "dumpsys", "dumpsys account", "dumpsys activity", "dumpsys wifi", "dumpsys battery set level 100", "dumpsys battery reset", "dumpsys thermalservice --help",
                "uptime ; id", "uptime && id", "uptime &", "uptime > /data/x", "uptime 2>/dev/null", "uptime < /proc/meminfo",
                "uptime\ngetprop ro.serialno", "uptime\r", "uptime\0", "uptime # hi", "uptime $(id)", "uptime `id`", "uptime ${PATH}", "(uptime)", "{ uptime; }",
                "uptime | cat /proc/meminfo", "uptime | getprop ro.product.model", "uptime | su -c id", "uptime | awk '{print}'", "uptime | sed -n p",
                "uptime | xargs", "uptime | tee /data/x", "uptime | grep -E '.*'", "uptime | grep -v test", "uptime | grep -r test", "uptime | grep -f /data/patterns",
                "uptime | grep test /data/file", "uptime | grep -e test", "uptime | grep -i -i test", "uptime | grep -F -F test", "uptime | grep -Fi test",
                "uptime | grep -i", "uptime | grep --", "uptime | grep", "uptime | grep $(id)", "uptime | grep '$PATH'", "uptime | grep 'a;b'",
                "uptime | grep 'a\\b'", "uptime | grep 'a\nb'", "uptime | grep 'unterminated", "uptime | grep \"unterminated", "uptime | grep 'a\u202eb'",
                "uptime | head", "uptime | head -c 1", "uptime | head -n 0", "uptime | head -n -1", "uptime | head -n 201", "uptime | head -n 999999999999999999",
                "uptime | tail -n +1", "uptime | head -n 01", "uptime | tail -f", "uptime | head -n 1 /data/file", "uptime | wc", "uptime | wc -c", "uptime | wc -l /proc/meminfo",
                "uptime | head -n 1 | head -n 1 | head -n 1 | head -n 1 | head -n 1"}) reject(input);
        reject("uptime | grep '" + repeat('a', 161) + "'");
        reject(repeat('a', 1025));
    }

    private static void malformedInputs() {
        // Invalid syntax must consistently fail with IllegalArgumentException, not leak parser crashes.
        String alphabet = " abcdef0123'\"|\t-$<>;&\\\n";
        Random random = new Random(7349);
        for (int i = 0; i < 1000; i++) {
            StringBuilder input = new StringBuilder();
            for (int count = random.nextInt(48); count > 0; count--) input.append(alphabet.charAt(random.nextInt(alphabet.length())));
            reject(input.toString());
        }
    }

    private static void sanitizers(String bash) throws Exception {
        String battery = "Current Battery Service state:\n  USB powered: true\n  level: 52\n  temperature: 307\n"
                + "  serial: PRIVATE-SERIAL\n  technology: PRIVATE-TEXT\n  voltage: PHONE-NUMBER\n"
                + "  temperature: 300 private_suffix\n  level: 50; private_suffix\n";
        sanitized(bash, "dumpsys battery", battery, "  USB powered: true\n  level: 52\n  temperature: 307\n", 0);
        sanitized(bash, "dumpsys battery | grep -i 'TEMPERATURE'", battery, "  temperature: 307\n", 0);
        sanitized(bash, "dumpsys battery | wc -l", battery, "3\n", 0);
        sanitized(bash, "dumpsys battery | grep 'level|temperature'", battery, "", 1);
        sanitized(bash, "dumpsys battery", "Permission denied: unrelated error data\n", "", 1);
        String thermal = "Private service callback: DEVICE-ID\nThermal Status: 2\n"
                + "  Temperature{mValue=40.5, mType=0, mName=PRIVATE-SENSOR, mStatus=2}\n"
                + "Temperature{mValue=-2.0, mType=2, mName=battery, mStatus=0}\n"
                + "Temperature{mValue=NaN, mType=3, mName=unknown, mStatus=0}\n"
                + "Temperature{mValue=42.0, mType=0, mName=cpu, mStatus=1} PRIVATE-SUFFIX\n"
                + "CoolingDevice{mValue=1, mType=0, mName=PRIVATE-COOLER}\n";
        sanitized(bash, "dumpsys thermalservice", thermal, "thermal_status=2\ntemperature_c=40.5 type=0 severity=2\ntemperature_c=-2.0 type=2 severity=0\n", 0);
        sanitized(bash, "dumpsys thermalservice | grep 'type=0' | head -n 1", thermal, "temperature_c=40.5 type=0 severity=2\n", 0);
        sanitized(bash, "dumpsys thermalservice", "service unavailable\n", "", 0);
    }

    private static void sanitized(String bash, String query, String input, String expected, int exit) throws Exception {
        String command = DiagnosticPipeline.parse(query).command;
        // Replace only the source with stdin, and map the same generated filters to host POSIX tools.
        command = command.substring(command.indexOf(" | ") + 3).replace("'/system/bin/", "'/usr/bin/");
        Process child = new ProcessBuilder(bash, "-c", command).redirectErrorStream(true).start();
        child.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
        child.getOutputStream().close();
        if (!child.waitFor(5, TimeUnit.SECONDS)) { child.destroyForcibly(); throw new AssertionError("sanitizer timeout"); }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] bytes = new byte[1024];
        for (int count; (count = child.getInputStream().read(bytes)) != -1;) output.write(bytes, 0, count);
        String actual = new String(output.toByteArray(), StandardCharsets.UTF_8);
        check(child.exitValue() == exit && actual.equals(expected), "actual POSIX sanitizer output for " + query + ": " + actual);
    }

    private static String repeat(char value, int count) {
        StringBuilder text = new StringBuilder();
        while (count-- > 0) text.append(value);
        return text.toString();
    }

    private static void plan(String input, String command, boolean root) {
        DiagnosticPipeline parsed = DiagnosticPipeline.parse(input);
        check(parsed.command.equals(command), "rebuilt command for " + input);
        check(parsed.root == root, "root classification for " + input);
    }

    private static void reject(String input) {
        try { DiagnosticPipeline.parse(input); }
        catch (IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError("Accepted disallowed query: " + input);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
