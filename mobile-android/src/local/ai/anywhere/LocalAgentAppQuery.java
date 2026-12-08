package local.ai.anywhere;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Formats explicit, offline application searches for the phone's chat transcript. */
final class LocalAgentAppQuery {
    private static final String COMMAND = "/应用";

    static String keyword(String text) {
        if (text == null) return null;
        String value = text.trim();
        if (value.matches("(?:我的?|这[台部])?手机(?:上)?(?:有|安装了|装了)哪些应用[？?。]?")) return "";
        if (!value.startsWith(COMMAND)) return null;
        int end = COMMAND.length();
        if (value.length() == end) return "";
        if (!Character.isWhitespace(value.charAt(end))) return null;
        while (end < value.length() && Character.isWhitespace(value.charAt(end))) end++;
        return value.substring(end);
    }

    static String answer(Context context, String keyword) throws Exception {
        if (keyword.length() > LocalAgentApps.MAX_QUERY_CHARS) return "应用搜索词最多可输入 " + LocalAgentApps.MAX_QUERY_CHARS + " 个字符。";
        return format(new JSONObject(new LocalAgentApps(context).search(keyword, 1)));
    }

    static String format(JSONObject page) throws JSONException {
        int total = page.getInt("total");
        if (total == 0) return "这部手机当前可打开的应用中没有匹配项。";
        StringBuilder text = new StringBuilder("匹配到 ").append(total).append(" 个可打开的应用");
        JSONArray apps = page.getJSONArray("apps");
        if (apps.length() < total) text.append("，这里显示前 ").append(apps.length()).append(" 个");
        text.append("。");
        for (int i = 0; i < apps.length(); i++) {
            JSONObject app = apps.getJSONObject(i);
            text.append("\n\n").append(app.getString("label")).append("\n").append(app.getString("package"));
        }
        if (apps.length() < total) text.append("\n\n在「设备工具 → 手机应用」可继续翻页，也可输入 /应用 加关键词缩小范围。");
        return text.toString();
    }
}
