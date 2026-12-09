package local.ai.anywhere;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One human-authored message to one explicitly named current-profile app and contact. */
final class PhoneMessageRequest {
    private static final Pattern COMMAND = Pattern.compile(
            "^(?:请|帮我|请帮我)?(?:给(.+?)发(微信|QQ)|用(.+?)给(.+?)发(?:消息|信息))[ \\t　]*(?:(?:说|内容是)[：:]?|[：:])([\\s\\S]*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMPTY = Pattern.compile("^(?:请|帮我|请帮我)?(?:给[^\\r\\n]+发(?:微信|QQ)|用[^\\r\\n]+给[^\\r\\n]+发(?:消息|信息))[ \\t　]*$", Pattern.CASE_INSENSITIVE);
    final String appName, recipient, body;
    private PhoneMessageRequest(String appName, String recipient, String body) { this.appName = appName; this.recipient = recipient; this.body = body; }
    static PhoneMessageRequest parse(String input) {
        if (input == null) return null;
        int start = 0;
        while (start < input.length() && space(input.charAt(start))) start++;
        String text = input.substring(start);
        for (String prefix : new String[]{"/手机任务", "/Mika"}) {
            int end = prefix.length();
            if (text.length() > end && text.regionMatches(true, 0, prefix, 0, end) && space(text.charAt(end))) {
                while (end < text.length() && space(text.charAt(end))) end++;
                text = text.substring(end); break;
            }
        }
        Matcher match = COMMAND.matcher(text);
        if (!match.matches()) {
            if (EMPTY.matcher(text).matches()) throw new IllegalArgumentException("还没有要发送的文字。请补充“说”或冒号后的消息内容，尚未发送。");
            return null;
        }
        String app = trim(match.group(2) == null ? match.group(3) : match.group(2));
        String recipient = trim(match.group(1) == null ? match.group(4) : match.group(1));
        String body = match.group(5);
        if (app.isEmpty() || app.length() > 120 || app.matches("(?s).*[\\p{Cntrl}\\p{Cf}].*"))
            throw new IllegalArgumentException("请提供完整、明确的一个通信应用名称或包名，尚未打开任何应用。");
        WechatMessageAccessibilityService.validate(recipient, body);
        if (trim(body).isEmpty() || controls(body)) throw new IllegalArgumentException("消息正文为空或含不可见控制字符，尚未发送。");
        return new PhoneMessageRequest(app, recipient, body);
    }
    static boolean recognizes(String text) {
        try { return parse(text) != null; } catch (IllegalArgumentException invalid) { return true; }
    }
    private static boolean controls(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')
                    || c == '\u2028' || c == '\u2029' || (c >= '\u202a' && c <= '\u202e') || (c >= '\u2066' && c <= '\u2069')) return true;
        }
        return false;
    }
    private static boolean space(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    private static String trim(String text) {
        int start = 0, end = text.length();
        while (start < end && space(text.charAt(start))) start++;
        while (end > start && space(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }
}
