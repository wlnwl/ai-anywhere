package local.ai.anywhere;

import android.content.Context;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Definitions and prepared reminder changes; the caller must present detail and obtain confirmation. */
final class LocalAgentReminderActions {
    static final class Action {
        final String detail;
        private final LocalAgentReminderPlan plan, expected;
        private Action(LocalAgentReminderPlan plan, LocalAgentReminderPlan expected) {
            this.plan = plan; this.expected = expected;
            detail = (expected == null ? "保存本机周期提醒" : "调整本机提醒\n原设置：「" + expected.title + "」\n" + expected.when())
                    + "\n新设置：「" + plan.title + "」\n" + plan.when()
                    + "\n时区固定为保存的时区，系统省电可能延迟通知。重复提醒跨夏令时保持当地钟点，错过多轮只补一条。";
        }
        String execute(Context context) {
            LocalAgentReminders.Entry saved = LocalAgentReminders.save(context, plan, expected);
            return "本机已" + (expected == null ? "保存" : "调整") + "提醒，编号 " + saved.id + "，下一次 " + saved.when();
        }
    }
    static JSONArray definitions() {
        try { return new JSONArray().put(definition(false)).put(definition(true)); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    private static JSONObject definition(boolean update) throws JSONException {
        JSONObject props = new JSONObject(); JSONArray required = new JSONArray();
        String[] fields = update ? new String[]{"id","title","repeat","time","zone","weekday"} : new String[]{"title","repeat","time","zone","weekday"};
        for (String key : fields) { props.put(key, new JSONObject().put("type", "string")); required.put(key); }
        props.getJSONObject("repeat").put("enum", new JSONArray(Arrays.asList(update ? new String[]{"once","daily","weekdays","weekly"} : new String[]{"daily","weekdays","weekly"})));
        props.getJSONObject("weekday").put("enum", new JSONArray(Arrays.asList("","1","2","3","4","5","6","7")));
        return new JSONObject().put("type", "function").put("function", new JSONObject()
                .put("name", update ? "update_reminder" : "schedule_recurring_reminder")
                .put("description", (update ? "经用户确认调整已列出的本机提醒，id 来自提醒列表，可改内容、时间和重复方式。" : "经用户确认保存本机周期通知。")
                        + "repeat=daily每天、weekdays周一至周五、weekly每周；周期time为HH:mm，zone为明确的时区如Asia/Shanghai，weekly的weekday为1周一至7周日，其他方式weekday为空字符串。"
                        + (update ? "once为一次性：time为含时区的ISO日期时间，zone和weekday为空字符串。" : "")
                        + "保存后不依赖模型运行；没有授权执行后台Agent任务。")
                .put("parameters", new JSONObject().put("type", "object").put("properties", props).put("required", required).put("additionalProperties", false)));
    }
    static Action prepare(Context context, String name, JSONObject args) {
        boolean update = "update_reminder".equals(name);
        if (!update && !"schedule_recurring_reminder".equals(name)) throw new IllegalArgumentException("未知提醒操作。");
        Set<String> allowed = new HashSet<>(Arrays.asList(update ? new String[]{"id","title","repeat","time","zone","weekday"} : new String[]{"title","repeat","time","zone","weekday"}));
        for (Iterator<String> keys = args.keys(); keys.hasNext();) if (!allowed.contains(keys.next())) throw new IllegalArgumentException("提醒参数包含未知字段。");
        String title = string(args,"title",200,false), repeat = string(args,"repeat",16,false), time = string(args,"time",64,false);
        String zone = string(args,"zone",64,true), day = string(args,"weekday",1,true);
        if (!day.isEmpty() && !day.matches("[1-7]")) throw new IllegalArgumentException("星期参数须为 1 至 7，或空字符串。");
        LocalAgentReminderPlan expected = null;
        String id = update ? string(args,"id",40,false) : UUID.randomUUID().toString();
        if (update) {
            for (LocalAgentReminders.Entry entry : LocalAgentReminders.list(context)) if (entry.id.equals(id)) expected = entry.plan;
            if (expected == null) throw new IllegalArgumentException("未找到指定的待办提醒。");
        }
        LocalAgentReminderPlan plan;
        if ("once".equals(repeat) && update) {
            if (!zone.isEmpty() || !day.isEmpty()) throw new IllegalArgumentException("一次性提醒的 zone 和 weekday 须为空字符串。");
            long at;
            try { at = OffsetDateTime.parse(time).toInstant().toEpochMilli(); }
            catch (DateTimeException | ArithmeticException invalid) { throw new IllegalArgumentException("一次性提醒时间须包含日期、时间和时区。"); }
            plan = LocalAgentReminderPlan.once(id, title, at);
            if (at <= System.currentTimeMillis()) throw new IllegalArgumentException("请选择未来的时间。");
        } else plan = LocalAgentReminderPlan.recurring(id, title, repeat, time, zone, day.isEmpty() ? 0 : Integer.parseInt(day), System.currentTimeMillis());
        return new Action(plan, expected);
    }
    private static String string(JSONObject args, String key, int limit, boolean blank) {
        Object raw = args.opt(key);
        if (!(raw instanceof String) || ((String) raw).length() > limit || !blank && ((String) raw).isEmpty()) throw new IllegalArgumentException("提醒参数无效：" + key);
        return (String) raw;
    }
}
