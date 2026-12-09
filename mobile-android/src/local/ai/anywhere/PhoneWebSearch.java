package local.ai.anywhere;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Exact human search requests and the single search URL shared with the visible browser. */
final class PhoneWebSearch {
    static final int MAX_QUERY = 500;
    private static final Pattern COMMAND = Pattern.compile("^(?:请|帮我|请帮我)?(?:打开网页搜索|网页搜索|用浏览器搜索|打开浏览器搜索|浏览器搜索)([\\s\\S]*)$");
    final String query, url;
    private PhoneWebSearch(String query) { validateCommandQuery(query); this.query = query; this.url = url(query); }

    static PhoneWebSearch parse(String text) {
        if (text == null) return null;
        String command = trim(text);
        String goal = LocalAgentPhoneTask.goal(command);
        if (goal != null) command = goal;
        Matcher match = COMMAND.matcher(command);
        if (!match.matches()) return null;
        if (match.group(1).matches("(?:是什么意思|是什么|原理|怎么用)[。？?]?$")) return null;
        return new PhoneWebSearch(trim(match.group(1)));
    }
    static boolean recognizes(String text) {
        try { return parse(text) != null; } catch (IllegalArgumentException invalid) { return true; }
    }
    private static void validateCommandQuery(String query) {
        if (query == null || trim(query).isEmpty() || query.length() > MAX_QUERY)
            throw new IllegalArgumentException("请输入 1 至 " + MAX_QUERY + " 字符的网页搜索词，原草稿已保留。");
        for (int i = 0; i < query.length(); i++) {
            char c = query.charAt(i);
            if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)
                throw new IllegalArgumentException("网页搜索只接受一行可见文字，尚未打开任何应用。");
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= query.length() || !Character.isLowSurrogate(query.charAt(++i))) throw new IllegalArgumentException("搜索词包含无效字符，尚未打开任何应用。");
            } else if (Character.isLowSurrogate(c)) throw new IllegalArgumentException("搜索词包含无效字符，尚未打开任何应用。");
        }
    }
    /** No command length/shape limits here: the existing in-app browser also uses this encoder. */
    static String url(String query) {
        try { return "https://www.bing.com/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String trim(String text) {
        int start = 0, end = text.length();
        while (start < end && space(text.charAt(start))) start++;
        while (end > start && space(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }
    private static boolean space(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
}
