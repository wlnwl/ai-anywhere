package local.ai.anywhere;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.provider.AlarmClock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Routes a user-entered task to the phone's own Agent and standard Android clock intents. */
final class LocalAgentPhoneTask {
    private final PhoneClockSpec spec;
    private static final Pattern OPEN_APP = Pattern.compile("^(?:请|帮我|请帮我)?打开(?:应用)?[ \\t　]*([\\p{L}\\p{N}._ -]{1,120})[。！!]?$");
    private LocalAgentPhoneTask(PhoneClockSpec spec) { this.spec = spec; }

    static String goal(String userText) {
        if (userText == null) return null;
        String text = userText.trim();
        for (String prefix : new String[]{"/手机任务", "/Mika"}) {
            int end = prefix.length();
            if (!text.regionMatches(true, 0, prefix, 0, end)) continue;
            if (text.length() == end) return "";
            if (Character.isWhitespace(text.charAt(end))) {
                while (end < text.length() && Character.isWhitespace(text.charAt(end))) end++;
                return text.substring(end);
            }
        }
        return null;
    }

    static LocalAgentPhoneTask clock(String goal) {
        PhoneClockSpec spec = PhoneClockSpec.parse(goal);
        return spec == null ? null : new LocalAgentPhoneTask(spec);
    }

    static String appName(String goal) {
        if (goal == null || goal.length() > 160) return null;
        Matcher match = OPEN_APP.matcher(goal.trim());
        if (!match.matches()) return null;
        String name = match.group(1).trim();
        if (name.isEmpty() || name.matches(".*(?:然后|同时|之后|以后|再帮我|再查|再看|再点|并).*")) return null;
        return name;
    }

    boolean preview(MainActivity activity, BooleanSupplier current, Consumer<String> receipt, LocalAgentModelProfilesUi.SheetFactory sheets) {
        if (!current.getAsBoolean() || !activity.foreground || activity.isFinishing() || activity.isDestroyed()) return false;
        String title;
        Intent intent;
        switch (spec.action) {
            case ALARM:
                title = "设置 " + spec.time() + " 的一次性闹钟";
                intent = new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, spec.amount / 60)
                        .putExtra(AlarmClock.EXTRA_MINUTES, spec.amount % 60).putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                break;
            case TIMER:
                title = "设置 " + spec.amount + " 秒倒计时";
                intent = new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, spec.amount)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                break;
            default:
                title = "打开系统闹钟";
                intent = new Intent(AlarmClock.ACTION_SHOW_ALARMS);
        }
        DialogUi.Sheet sheet = sheets.create("手机任务", title, "AI Anywhere 将这个请求交给本机时钟应用。");
        sheet.setPrimary("打开系统时钟", () -> {
            if (!current.getAsBoolean() || !activity.foreground || activity.isFinishing() || activity.isDestroyed()) {
                sheet.dismiss(); return;
            }
            sheet.dismiss();
            try { activity.startActivity(intent); }
            catch (ActivityNotFoundException | SecurityException unavailable) {
                receipt.accept("系统未接受「" + title + "」。请检查本机是否有可处理此操作的时钟应用。"); return;
            }
            receipt.accept("系统已接受「" + title + "」请求。结果请在时钟应用中查看。");
        });
        sheet.setSecondary("取消", () -> { sheet.dismiss(); if (current.getAsBoolean()) receipt.accept("已取消「" + title + "」。"); });
        sheet.show(); return true;
    }
}
