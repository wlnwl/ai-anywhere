package local.ai.anywhere;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognizes only an explicit one-action local handoff; validation belongs to LocalAgentApps. */
final class LocalAgentAppLinkQuery {
    private static final Pattern REQUEST = Pattern.compile("^(?:请|帮我|请帮我)?用[\\p{javaWhitespace}\\p{Zs}]*(.+?)[\\p{javaWhitespace}\\p{Zs}]*打开[\\p{javaWhitespace}\\p{Zs}]*(https?://[^\\s\\p{Zs}]+)$", Pattern.CASE_INSENSITIVE);

    static final class Request {
        final String query, url;
        final boolean workProfile;
        Request(String query, String url) {
            this.query = query; this.url = url;
            workProfile = query.contains("工作资料") || query.contains("工作配置") || query.contains("工作副本") || query.contains("工作版");
        }
    }

    static Request parse(String text) {
        if (text == null || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0
                || text.length() > LocalAgentApps.MAX_QUERY_CHARS + LocalAgentApps.MAX_URL_CHARS + 40) return null;
        Matcher match = REQUEST.matcher(text.trim());
        if (!match.matches()) return null;
        String query = match.group(1).trim();
        if (query.isEmpty() || query.length() > LocalAgentApps.MAX_QUERY_CHARS || query.contains("\n") || query.contains("\r")) return null;
        return new Request(query, match.group(2));
    }
}
