package local.ai.anywhere;

import android.content.Intent;
import android.provider.AlarmClock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Explicit weekday and vibration settings using the Android clock's standard alarm Intent. */
final class LocalAgentAlarmOptions {
    private static final List<String> DAYS = Arrays.asList("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
    private static final int[] ANDROID_DAYS = { Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY };
    private static final String[] LABELS = { "周一", "周二", "周三", "周四", "周五", "周六", "周日" };

    static JSONObject definition() throws JSONException {
        JSONObject day = new JSONObject().put("type", "string").put("enum", new JSONArray(DAYS));
        JSONObject properties = new JSONObject()
                .put("time", new JSONObject().put("type", "string").put("description", "HH:mm，手机本地 24 小时时间"))
                .put("label", new JSONObject().put("type", "string").put("description", "闹钟名称"))
                .put("days", new JSONObject().put("type", "array").put("items", day).put("description", "重复的星期，至少一天"))
                .put("vibrate", new JSONObject().put("type", "boolean").put("description", "是否振动"));
        JSONObject schema = new JSONObject().put("type", "object").put("properties", properties)
                .put("required", new JSONArray(Arrays.asList("time","label","days","vibrate"))).put("additionalProperties", false);
        JSONObject function = new JSONObject().put("name", "set_recurring_alarm")
                .put("description", "按指定星期和振动选项设置重复闹钟，在当前对话核对后交给系统时钟。").put("parameters", schema);
        return new JSONObject().put("type", "function").put("function", function);
    }

    static Intent intent(JSONObject args) {
        String time = LocalAgentToolCatalog.string(args, "time", 5);
        String label = LocalAgentToolCatalog.string(args, "label", 120);
        int minutes = LocalAgentToolCatalog.alarmMinutes(time);
        ArrayList<Integer> weekdays = weekdays(args.optJSONArray("days"));
        Object vibration = args.opt("vibrate");
        if (!(vibration instanceof Boolean)) throw new IllegalArgumentException("vibrate 需要 true 或 false。");
        return LocalAgentOrganizer.alarm(minutes, label, weekdays).putExtra(AlarmClock.EXTRA_VIBRATE, (boolean) vibration);
    }

    static ArrayList<Integer> weekdays(JSONArray days) {
        if (days == null || days.length() < 1 || days.length() > 7) throw new IllegalArgumentException("请选择 1 至 7 个星期。");
        boolean[] selected = new boolean[7];
        for (int i = 0; i < days.length(); i++) {
            Object value = days.opt(i);
            int offset = DAYS.indexOf(value);
            if (offset < 0 || selected[offset]) throw new IllegalArgumentException("请使用有效且不重复的星期。");
            selected[offset] = true;
        }
        ArrayList<Integer> result = new ArrayList<>();
        for (int i = 0; i < selected.length; i++) if (selected[i]) result.add(ANDROID_DAYS[i]);
        return result;
    }

    static String describe(Intent intent) {
        List<Integer> days = intent.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < ANDROID_DAYS.length; i++) if (days.contains(ANDROID_DAYS[i])) names.add(LABELS[i]);
        String time = String.format(Locale.ROOT, "%02d:%02d",
                intent.getIntExtra(AlarmClock.EXTRA_HOUR, 0), intent.getIntExtra(AlarmClock.EXTRA_MINUTES, 0));
        return "在系统时钟设置「" + intent.getStringExtra(AlarmClock.EXTRA_MESSAGE) + "」\n"
                + String.join("、", names) + " " + time + " · 振动" + (intent.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, false) ? "开启" : "关闭");
    }
}
