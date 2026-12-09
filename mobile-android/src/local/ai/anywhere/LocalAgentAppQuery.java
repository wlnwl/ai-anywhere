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
        String work = tail(value, "/工作应用");
        if (work != null) return "--含工作" + (work.isEmpty() ? "" : " " + work);
        return tail(value, COMMAND);
    }

    private static String tail(String value, String command) {
        if (!value.startsWith(command)) return null;
        int end = command.length();
        if (value.length() == end) return "";
        if (!Character.isWhitespace(value.charAt(end))) return null;
        while (end < value.length() && Character.isWhitespace(value.charAt(end))) end++;
        return value.substring(end);
    }

    static boolean includeWork(String keyword) { return tail(keyword, "--含工作") != null; }
    static String searchText(String keyword) {
        String included = tail(keyword, "--含工作"); return included == null ? keyword : included;
    }

    static String answer(Context context, String keyword) throws Exception {
        String query = searchText(keyword);
        if (query.length() > LocalAgentApps.MAX_QUERY_CHARS) return "应用搜索词最多可输入 " + LocalAgentApps.MAX_QUERY_CHARS + " 个字符。";
        return format(new JSONObject(new LocalAgentApps(context).search(query, 1, includeWork(keyword))));
    }

    static String format(JSONObject page) throws JSONException {
        int total = page.getInt("total");
        StringBuilder text = total == 0 ? new StringBuilder("所查资料中没有匹配项。")
                : new StringBuilder("匹配到 ").append(total).append(" 个可打开的应用（按资料区分）");
        JSONArray apps = page.optJSONArray("apps"); if (apps == null) apps = new JSONArray();
        if (apps.length() < total) text.append("，这里显示前 ").append(apps.length()).append(" 个");
        if (total != 0) text.append("。");
        String scope = page.optString("scope");
        if (!scope.isEmpty()) text.append("\n").append(scope);
        String notice = page.optString("profile_notice");
        if (!notice.isEmpty()) text.append("\n").append(notice);
        for (int i = 0; i < apps.length(); i++) {
            JSONObject app = apps.getJSONObject(i);
            text.append("\n\n").append(app.getString("label")).append(" · ").append(app.optString("profile_label", "当前资料"))
                    .append("\n").append(app.getString("package"));
        }
        JSONArray profiles = page.optJSONArray("profiles");
        if (profiles != null) for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null && !profile.optBoolean("available", true))
                text.append("\n\n").append(profile.optString("label")).append("：")
                        .append(profile.optString("reason", "当前无法访问，请在系统中检查该资料。"));
        }
        if (apps.length() < total) text.append("\n\n在「设备工具 → 手机应用」可继续翻页，也可输入 /应用 加关键词缩小范围。");
        text.append("\n\n默认只查当前资料。输入 /工作应用 加关键词可明确包含工作资料；查看或打开副本请到「设备工具 → 手机应用」。");
        return text.toString();
    }
}
