package local.ai.anywhere;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Renders web links and reply typography without changing the saved message. */
final class MessageLinks {
    private static final Pattern CANDIDATE = Pattern.compile("`+|!?\\[|https?://", Pattern.CASE_INSENSITIVE);
    private static final Pattern REPLY_CANDIDATE = Pattern.compile(
            "(?m)^ {0,3}#{1,6}[ \\t]+(?=\\S)|`+|!?\\[|https?://|\\*+|_+", Pattern.CASE_INSENSITIVE);

    enum Format { HEADING, STRONG, EMPHASIS, STRONG_EMPHASIS, CODE }

    static final class Link {
        final int start, end;
        final String url;

        Link(int start, int end, String url) {
            this.start = start;
            this.end = end;
            this.url = url;
        }
    }

    static final class Rendered {
        final String text;
        final List<Link> links;
        final List<StyledRange> styles;

        Rendered(StringBuilder text, List<Link> links, List<StyledRange> styles) {
            this.text = text.toString();
            this.links = links;
            this.styles = styles;
        }
    }

    static final class StyledRange {
        final int start, end;
        final Format format;

        StyledRange(int start, int end, Format format) {
            this.start = start;
            this.end = end;
            this.format = format;
        }
    }

    static Rendered render(String source) {
        return render(source, false);
    }

    static Rendered renderReply(String source) {
        return render(source, true);
    }

    private static Rendered render(String source, boolean typography) {
        StringBuilder text = new StringBuilder(source.length());
        List<Link> links = new ArrayList<>();
        List<StyledRange> styles = new ArrayList<>();
        append(source, typography, typography, typography, text, links, styles);
        return new Rendered(text, links, styles);
    }

    private static void append(String source, boolean typography, boolean decorate, boolean heading,
                               StringBuilder text, List<Link> links, List<StyledRange> styles) {
        Matcher candidate = (decorate ? REPLY_CANDIDATE : CANDIDATE).matcher(source);
        int copied = 0;
        while (candidate.find(copied)) {
            int start = candidate.start();
            int end = candidate.end();
            char marker = source.charAt(start);
            String label = null;
            String url = null;
            Format format = null;
            if (marker == '`') {
                String opening = candidate.group();
                int closing = source.indexOf(opening, end);
                if (closing >= 0) {
                    if (typography && !escaped(source, start)) {
                        int codeStart = end, codeEnd = closing;
                        if (opening.length() >= 3 && lineIndent(source, start) == start
                                && lineIndent(source, closing) == closing) {
                            int infoEnd = source.indexOf('\n', end);
                            if (infoEnd >= 0 && infoEnd < closing) {
                                codeStart = infoEnd + 1;
                                while (codeEnd > codeStart && source.charAt(codeEnd - 1) == ' ') codeEnd--;
                                if (codeEnd > codeStart && source.charAt(codeEnd - 1) == '\n') codeEnd--;
                                if (codeEnd > codeStart && source.charAt(codeEnd - 1) == '\r') codeEnd--;
                            }
                        }
                        label = source.substring(codeStart, codeEnd);
                        format = Format.CODE;
                    }
                    end = closing + opening.length();
                } else if (opening.length() >= 3) end = source.length();
            } else if (marker == '[' || marker == '!') {
                int labelEnd = labelEnd(source, end);
                if (labelEnd >= 0) {
                    int addressStart = labelEnd + 2;
                    int addressEnd = markdownAddressEnd(source, addressStart);
                    if (addressEnd >= 0) {
                        String address = source.substring(addressStart, addressEnd);
                        if (address.length() > 2 && address.startsWith("<") && address.endsWith(">")) {
                            address = address.substring(1, address.length() - 1);
                        }
                        if (marker == '[' && !escaped(source, start)) {
                            label = source.substring(end, labelEnd);
                            if (!label.trim().isEmpty()) url = webUrl(address);
                        }
                        end = addressEnd + 1;
                    }
                }
            } else if (heading && (marker == '#' || marker == ' ')) {
                end = lineEnd(source, end);
                label = source.substring(candidate.end(), end);
                format = Format.HEADING;
            } else if (marker == '*' || marker == '_') {
                int length = end - start;
                int closing = length <= 3 && !escaped(source, start)
                        && (marker != '_' || start == 0 || !Character.isLetterOrDigit(source.charAt(start - 1)))
                        ? emphasisEnd(source, marker, length, end) : -1;
                if (closing >= 0) {
                    label = source.substring(end, closing);
                    format = length == 1 ? Format.EMPHASIS : length == 2 ? Format.STRONG : Format.STRONG_EMPHASIS;
                    end = closing + length;
                }
            } else if (rawBoundary(source, start)) {
                end = Math.max(end, rawAddressEnd(source, end));
                label = source.substring(start, end);
                url = webUrl(label);
            }
            text.append(source, copied, start);
            if (format != null) {
                int offset = text.length(), styleIndex = styles.size();
                if (format == Format.CODE) text.append(label);
                else append(label, true, format == Format.HEADING, false, text, links, styles);
                if (offset < text.length()) styles.add(styleIndex, new StyledRange(offset, text.length(), format));
            } else if (url != null) {
                int offset = text.length();
                text.append(label);
                links.add(new Link(offset, text.length(), url));
            } else text.append(source, start, end);
            copied = end;
        }
        text.append(source, copied, source.length());
    }

    private static int lineEnd(String source, int at) {
        while (at < source.length() && source.charAt(at) != '\n' && source.charAt(at) != '\r') at++;
        return at;
    }

    private static int lineIndent(String source, int at) {
        int start = source.lastIndexOf('\n', at - 1) + 1;
        while (start < source.length() && source.charAt(start) == ' ') start++;
        return start;
    }

    private static int emphasisEnd(String source, char marker, int length, int at) {
        if (at == source.length() || Character.isWhitespace(source.charAt(at))) return -1;
        for (int next = at; next < source.length(); next++) {
            char value = source.charAt(next);
            if (value == '\n' || value == '\r') return -1;
            if (value != marker) continue;
            int end = next + 1;
            while (end < source.length() && source.charAt(end) == marker) end++;
            if (end - next == length && !escaped(source, next)) {
                return next > at && !Character.isWhitespace(source.charAt(next - 1))
                        && (marker != '_' || end == source.length() || !Character.isLetterOrDigit(source.charAt(end)))
                        ? next : -1;
            }
            next = end - 1;
        }
        return -1;
    }

    static String webUrl(String address) {
        try {
            URI uri = new URI(address);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getPort() == 0 || uri.getPort() > 65_535) return null;
            return scheme.toLowerCase(Locale.ROOT) + uri.toASCIIString().substring(scheme.length());
        } catch (URISyntaxException error) {
            return null;
        }
    }

    private static boolean escaped(String source, int at) {
        int start = at;
        while (start > 0 && source.charAt(start - 1) == '\\') start--;
        return (at - start) % 2 != 0;
    }

    private static int labelEnd(String source, int at) {
        for (int i = at; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '[' || c == '\n' || c == '\r') return -1;
            if (c == ']') return i + 1 < source.length() && source.charAt(i + 1) == '(' ? i : -1;
        }
        return -1;
    }

    private static int markdownAddressEnd(String source, int at) {
        int parens = 0;
        for (int i = at; i < source.length(); i++) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return -1;
            if (c == '(') parens++;
            if (c == ')') {
                if (parens == 0) return i;
                parens--;
            }
        }
        return -1;
    }

    private static boolean rawBoundary(String source, int at) {
        if (at == 0) return true;
        char before = source.charAt(at - 1);
        return Character.isWhitespace(before) || "(<[{\"'：，。；！？、【《".indexOf(before) >= 0;
    }

    private static int rawAddressEnd(String source, int at) {
        int end = at;
        int parens = 0, brackets = 0;
        while (end < source.length()) {
            char c = source.charAt(end);
            if (Character.isWhitespace(c) || Character.isISOControl(c)
                    || "<>\"'`{}\\，。；：！？、）】》".indexOf(c) >= 0) break;
            if (c == '(') parens++;
            if (c == ')') {
                if (parens == 0) break;
                parens--;
            }
            if (c == '[') brackets++;
            if (c == ']') {
                if (brackets == 0) break;
                brackets--;
            }
            end++;
        }
        while (end > at && ".,!?:;".indexOf(source.charAt(end - 1)) >= 0) end--;
        return end;
    }
}
