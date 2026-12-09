package local.ai.anywhere;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** User-written single-file requests, never instructions extracted from model output. */
final class LocalAgentFileQuery {
    static final class Request {
        final String query;
        final LocalAgentFileShare.Mode mode;
        final boolean explicit, workProfile;
        Request(String query, LocalAgentFileShare.Mode mode, boolean explicit) {
            this.query = query; this.mode = mode; this.explicit = explicit;
            workProfile = query.contains("工作资料") || query.contains("工作版") || query.contains("工作副本");
        }
    }
    static Request parse(String text) {
        if (text == null || text.length() > 180 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) return null;
        String value = text.trim().replace('\u3000', ' ');
        Matcher shortcut = Pattern.compile("^/(分享文件|打开文件)(?:[ \\t]+(.*))?$").matcher(value);
        if (shortcut.matches()) return new Request(shortcut.group(2) == null ? "" : shortcut.group(2).trim(),
                shortcut.group(1).equals("打开文件") ? LocalAgentFileShare.Mode.OPEN : LocalAgentFileShare.Mode.SHARE, true);
        Matcher share = Pattern.compile("^(?:请|帮我|请帮我)?把文件分享到[ \\t]*(.+?)[。！!]?$").matcher(value);
        if (share.matches()) return new Request(share.group(1).trim(), LocalAgentFileShare.Mode.SHARE, false);
        Matcher named = Pattern.compile("^(?:请|帮我|请帮我)?用[ \\t]*(.+?)[ \\t]*(分享|打开)文件[。！!]?$" ).matcher(value);
        return named.matches() ? new Request(named.group(1).trim(), named.group(2).equals("打开") ? LocalAgentFileShare.Mode.OPEN : LocalAgentFileShare.Mode.SHARE, false) : null;
    }
    static boolean local(Request request, boolean hasModel) { return request != null && (request.explicit || !hasModel); }
}
