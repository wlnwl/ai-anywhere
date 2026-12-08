package local.ai.anywhere;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.json.JSONException;
import org.json.JSONObject;

/** A local-calendar notification plan. No model, task runner or executable trigger. */
final class LocalAgentReminderPlan {
    final String id, title, repeat, clock, zone;
    final int weekday;
    final long at;
    private LocalAgentReminderPlan(String id, String title, long at, String repeat, String clock, String zone, int weekday) {
        this.id = id; this.title = title; this.at = at; this.repeat = repeat; this.clock = clock; this.zone = zone; this.weekday = weekday;
    }
    static String title(String text) {
        if (text == null || text.trim().isEmpty() || text.length() > 200) throw new IllegalArgumentException("提醒内容须为 1–200 字。");
        return text.trim();
    }
    static LocalAgentReminderPlan once(String id, String title, long at) {
        if (at <= 0) throw new IllegalArgumentException("提醒时间无效。");
        return new LocalAgentReminderPlan(id, title(title), at, "once", "", "", 0);
    }
    static LocalAgentReminderPlan recurring(String id, String title, String repeat, String clock, String zone, int weekday, long after) {
        validate(repeat, clock, zone, weekday);
        return new LocalAgentReminderPlan(id, title(title), next(repeat, clock, zone, weekday, after), repeat, clock, zone, weekday);
    }
    static void validate(String repeat, String clock, String zone, int weekday) {
        if (!"daily".equals(repeat) && !"weekdays".equals(repeat) && !"weekly".equals(repeat)) throw new IllegalArgumentException("重复方式须为 daily、weekdays 或 weekly。");
        if (clock == null || !clock.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]")) throw new IllegalArgumentException("重复时间须为 24 小时制 HH:mm。");
        if (("weekly".equals(repeat) && (weekday < 1 || weekday > 7)) || (!"weekly".equals(repeat) && weekday != 0)) throw new IllegalArgumentException("每周提醒须指定 1（周一）至 7（周日）；其他规则不指定星期。");
        try { if (zone == null || zone.length() > 64) throw new DateTimeException("zone"); ZoneId.of(zone); }
        catch (DateTimeException error) { throw new IllegalArgumentException("请选择有效时区，例如 Asia/Shanghai。"); }
    }
    static long next(String repeat, String clock, String zone, int weekday, long after) {
        validate(repeat, clock, zone, weekday);
        ZoneId z = ZoneId.of(zone); LocalTime t = LocalTime.parse(clock);
        LocalDate date = Instant.ofEpochMilli(after).atZone(z).toLocalDate();
        // atZone shifts nonexistent DST clock times forward and chooses the earlier offset in overlaps.
        for (int i = 0; i < 9; i++, date = date.plusDays(1)) {
            int day = date.getDayOfWeek().getValue();
            if ("weekdays".equals(repeat) && day > 5 || "weekly".equals(repeat) && day != weekday) continue;
            long candidate = date.atTime(t).atZone(z).toInstant().toEpochMilli();
            if (candidate > after) return candidate;
        }
        throw new IllegalArgumentException("未能计算下一次提醒。");
    }
    LocalAgentReminderPlan afterDelivery(long now) {
        if ("once".equals(repeat)) return null;
        return recurring(id, title, repeat, clock, zone, weekday, Math.max(now, at));
    }
    String rule() {
        if ("once".equals(repeat)) return "仅一次";
        String cadence = "daily".equals(repeat) ? "每天" : "weekdays".equals(repeat) ? "周一至周五" : "每周" + "一二三四五六日".charAt(weekday - 1);
        return cadence + " " + clock + " · " + zone;
    }
    String when() {
        ZoneId display = "once".equals(repeat) ? ZoneId.systemDefault() : ZoneId.of(zone);
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z").format(Instant.ofEpochMilli(at).atZone(display))
                + ("once".equals(repeat) ? "" : " · " + rule());
    }
    String encode() {
        try { return new JSONObject().put("version", 2).put("title", title).put("at", at).put("repeat", repeat)
                .put("clock", clock).put("zone", zone).put("weekday", weekday).toString(); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    static LocalAgentReminderPlan decode(String id, String raw) {
        try {
            if (raw == null) throw new IllegalArgumentException("empty");
            if (!raw.startsWith("{")) {
                int split = raw.indexOf('\n');
                if (split < 1) throw new IllegalArgumentException("legacy");
                return once(id, raw.substring(split + 1), Long.parseLong(raw.substring(0, split)));
            }
            JSONObject data = new JSONObject(raw);
            if (data.getInt("version") != 2) throw new IllegalArgumentException("version");
            String repeat = data.getString("repeat"), title = data.getString("title");
            long at = data.getLong("at");
            if ("once".equals(repeat)) return once(id, title, at);
            String clock = data.getString("clock"), zone = data.getString("zone"); int day = data.getInt("weekday");
            validate(repeat, clock, zone, day);
            if (at <= 0) throw new IllegalArgumentException("at");
            return new LocalAgentReminderPlan(id, title(title), at, repeat, clock, zone, day);
        } catch (JSONException | IllegalArgumentException invalid) {
            throw new IllegalStateException("已保存的提醒无法读取，原数据已保留。", invalid);
        }
    }
}
