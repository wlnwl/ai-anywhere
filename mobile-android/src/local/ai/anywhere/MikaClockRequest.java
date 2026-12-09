package local.ai.anywhere;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts an explicit phone-chat clock command into a complete, user-previewed Mika goal. */
final class MikaClockRequest {
    private static final String PREFIX = "(?:请)?(?:帮我)?(?:设(?:置)?(?:一个|个)?)?";
    private static final Pattern TIMER = Pattern.compile(PREFIX
            + "(?:倒计时 *([1-9][0-9]{0,4}) *(秒钟?|分钟?|小时)|([1-9][0-9]{0,4}) *(秒钟?|分钟?|小时)(?:的)?倒计时)");
    private static final Pattern ALARM = Pattern.compile(PREFIX
            + "(?:闹钟 *([0-9]{1,2})[:：]([0-9]{2})|([0-9]{1,2})[:：]([0-9]{2}) *(?:的)?闹钟)");
    static final String SHOW = "打开系统时钟并查看闹钟列表。";

    static String goal(String command) {
        if (!MikaTaskApi.isUserCommand(command) || command.length() > 100) return null;
        String text = command.trim().substring(5).trim().replace('　', ' ');
        if (text.endsWith("。")) text = text.substring(0, text.length() - 1);
        if (text.equals("查看闹钟") || text.equals("查看闹钟列表") || text.equals("打开时钟并查看闹钟")) return SHOW;
        Matcher timer = TIMER.matcher(text);
        if (timer.matches()) {
            int offset = timer.group(1) == null ? 3 : 1;
            int amount = Integer.parseInt(timer.group(offset));
            String unit = timer.group(offset + 1);
            int multiplier = unit.startsWith("秒") ? 1 : unit.startsWith("分") ? 60 : 3600;
            int seconds = amount * multiplier;
            if (seconds > 86400) return null;
            return "在系统时钟中设置 " + seconds + " 秒倒计时。";
        }
        Matcher alarm = ALARM.matcher(text);
        if (!alarm.matches()) return null;
        int offset = alarm.group(1) == null ? 3 : 1;
        int hour = Integer.parseInt(alarm.group(offset));
        int minute = Integer.parseInt(alarm.group(offset + 1));
        if (hour > 23 || minute > 59) return null;
        return String.format(Locale.ROOT, "在系统时钟中设置一个本地时间 %02d:%02d 的一次性闹钟。", hour, minute);
    }
}
