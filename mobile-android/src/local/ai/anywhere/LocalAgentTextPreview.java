package local.ai.anywhere;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** In-memory reader for a user-selected UTF-8 document. Pages retain the source text. */
final class LocalAgentTextPreview {
    static final class FormatException extends IOException {
        FormatException(String reason) { super(reason); }
    }
    static final int MAX_BYTES = 1024 * 1024;
    static final int PAGE_CHARS = 4096;
    final String text;
    final boolean truncated;
    private final List<Integer> starts = new ArrayList<>();

    static LocalAgentTextPreview read(InputStream in) throws IOException {
        byte[] bytes = new byte[MAX_BYTES + 1];
        int used = 0;
        while (used < bytes.length) {
            int count = in.read(bytes, used, Math.min(8192, bytes.length - used));
            if (count < 0) break;
            if (count == 0) throw new IOException("文档提供方没有返回内容，请重新选择。");
            used += count;
        }
        boolean truncated = used > MAX_BYTES;
        int size = Math.min(used, MAX_BYTES);
        CharBuffer chars = CharBuffer.allocate(size);
        // A code point begun at the byte limit may finish beyond the preview.
        CoderResult decoded = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size), chars, !truncated);
        if (decoded.isError()) throw new FormatException("文件不是有效的 UTF-8 文本。");
        chars.flip();
        String text = chars.toString();
        if (text.indexOf('\0') >= 0) throw new FormatException("检测到二进制内容，请选 UTF-8 文本或日志。");
        return new LocalAgentTextPreview(text.startsWith("\uFEFF") ? text.substring(1) : text, truncated);
    }

    private LocalAgentTextPreview(String text, boolean truncated) {
        this.text = text;
        this.truncated = truncated;
        starts.add(0);
        int start = 0;
        while (text.length() - start > PAGE_CHARS) {
            int end = start + PAGE_CHARS;
            int newline = text.lastIndexOf('\n', end - 1);
            if (newline >= start + PAGE_CHARS / 2) end = newline + 1;
            else if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
            starts.add(end);
            start = end;
        }
    }

    int pages() { return starts.size(); }
    int start(int page) { return starts.get(page); }
    String page(int page) {
        return text.substring(start(page), page + 1 < pages() ? start(page + 1) : text.length());
    }
    int pageAt(int offset) {
        int found = java.util.Collections.binarySearch(starts, offset);
        return found >= 0 ? found : -found - 2;
    }
    int find(String keyword, int offset) {
        if (keyword.isEmpty()) return -1;
        int found = text.indexOf(keyword, offset);
        return found >= 0 ? found : text.indexOf(keyword);
    }
}
