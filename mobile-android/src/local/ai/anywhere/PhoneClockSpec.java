package local.ai.anywhere;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The subset of clock requests with unambiguous time, duration and recurrence. */
final class PhoneClockSpec {
    enum Action { SHOW, ALARM, TIMER }
    final Action action;
    final int amount; // Seconds for a timer, minutes after midnight for an alarm.

    private PhoneClockSpec(Action action, int amount) { this.action = action; this.amount = amount; }

    private static final String PREFIX = "(?:请)?(?:帮我)?(?:设(?:置)?(?:一个|个)?)?";
    private static final Pattern TIMER = Pattern.compile(PREFIX
            + "(?:倒计时 *([1-9][0-9]{0,4}) *(秒钟?|分钟?|小时)|([1-9][0-9]{0,4}) *(秒钟?|分钟?|小时)(?:的)?倒计时)");
    private static final Pattern ALARM = Pattern.compile(PREFIX
            + "(?:闹钟 *([0-9]{1,2})[:：]([0-9]{2})|([0-9]{1,2})[:：]([0-9]{2}) *(?:的)?闹钟)");

    static PhoneClockSpec parse(String goal) {
        if (goal == null || goal.length() > 100 || goal.indexOf('\n') >= 0 || goal.indexOf('\r') >= 0) return null;
        String text = goal.trim().replace('　', ' ');
        if (text.endsWith("。")) text = text.substring(0, text.length() - 1);
        if (text.equals("查看闹钟") || text.equals("查看闹钟列表") || text.equals("打开时钟并查看闹钟")
                || text.equals("打开系统闹钟")) return new PhoneClockSpec(Action.SHOW, 0);
        Matcher timer = TIMER.matcher(text);
        if (timer.matches()) {
            int i = timer.group(1) == null ? 3 : 1;
            String unit = timer.group(i + 1);
            int seconds = Integer.parseInt(timer.group(i)) * (unit.startsWith("秒") ? 1 : unit.startsWith("分") ? 60 : 3600);
            return seconds <= 86400 ? new PhoneClockSpec(Action.TIMER, seconds) : null;
        }
        Matcher alarm = ALARM.matcher(text);
        if (!alarm.matches()) return null;
        int i = alarm.group(1) == null ? 3 : 1;
        int hour = Integer.parseInt(alarm.group(i)), minute = Integer.parseInt(alarm.group(i + 1));
        return hour < 24 && minute < 60 ? new PhoneClockSpec(Action.ALARM, hour * 60 + minute) : null;
    }

    String time() { return String.format(Locale.ROOT, "%02d:%02d", amount / 60, amount % 60); }
}
