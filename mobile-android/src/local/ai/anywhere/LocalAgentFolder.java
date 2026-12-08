package local.ai.anywhere;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** A single picker selection for a single chat turn. Only enumerated children receive handles. */
final class LocalAgentFolder {
    private static final int DIRECTORY_PAGE = 16, TEXT_PAGE = 2048, MAX_BYTES = 4 * 1024 * 1024;
    private static final int SEARCH_ENTRIES = 64, SEARCH_FILES = 8, SEARCH_BYTES = 64 * 1024, SEARCH_MATCHES = 20, SEARCH_SNIPPET = 160;
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
    private static final class Entry {
        final String id, name, mime;
        Entry(String id, String name, String mime) { this.id = id; this.name = name; this.mime = mime; }
        boolean directory() { return Document.MIME_TYPE_DIR.equals(mime); }
        boolean text() {
            String lower = name.toLowerCase(Locale.ROOT);
            return !directory() && (mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("xml")
                    || lower.endsWith(".log") || lower.endsWith(".txt") || lower.endsWith(".md")
                    || lower.endsWith(".jsonl") || lower.endsWith(".csv"));
        }
    }
    private final ContentResolver resolver;
    private final Uri tree;
    private final String prefix = UUID.randomUUID().toString().substring(0, 12) + "-";
    private final Map<String, Entry> entries = new HashMap<>();
    private final Map<String, String> handles = new HashMap<>();
    private Search search;
    final String root;

    LocalAgentFolder(ContentResolver resolver, Uri selected) {
        if (!"content".equals(selected.getScheme()) || !DocumentsContract.isTreeUri(selected))
            throw new IllegalArgumentException("请通过系统选择一个文件夹。");
        this.resolver = resolver;
        this.tree = selected;
        root = register(new Entry(DocumentsContract.getTreeDocumentId(tree), "", Document.MIME_TYPE_DIR));
    }
    private String register(Entry entry) {
        String handle = handles.get(entry.id);
        if (handle == null) {
            if (entries.size() >= 2048) throw new IllegalArgumentException("本次选择已列出 2048 项。请选择更具体的文件夹。");
            handle = prefix + entries.size();
            handles.put(entry.id, handle);
        }
        entries.put(handle, entry);
        return handle;
    }
    static int offset(String input) {
        if (!input.matches("0|[1-9][0-9]{0,6}")) throw new IllegalArgumentException("offset 必须使用返回的非负整数。");
        return Integer.parseInt(input);
    }
    String list(String handle, int offset, CancellationSignal signal) throws Exception {
        Entry dir = entries.get(handle);
        if (dir == null || !dir.directory()) return "目录编号无效。请使用本轮选择或列出的目录编号。";
        if (offset > 2048) return "目录偏移超出本轮可列出的范围。";
        Uri childList = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id);
        JSONArray rows = new JSONArray();
        try (Cursor c = resolver.query(childList, COLUMNS, null, null, null, signal)) {
            if (c == null) throw new IOException("无法列出此目录。");
            boolean more = c.moveToPosition(offset);
            while (more && rows.length() < DIRECTORY_PAGE) {
                signal.throwIfCanceled();
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (id == null || name == null || mime == null) throw new IOException("文档提供方返回了不完整的条目。");
                Entry child = new Entry(id, name, mime);
                String label = name.length() > 180 ? name.substring(0, 180) + "…" : name;
                rows.put(new JSONObject().put("name", label).put("id", register(child))
                        .put("kind", child.directory() ? "folder" : child.text() ? "text" : "other"));
                more = c.moveToNext();
            }
            return new JSONObject().put("folder", handle).put("entries", rows)
                    .put("next_offset", more ? Integer.toString(offset + rows.length()) : JSONObject.NULL).toString();
        }
    }
    String read(String handle, int offset, CancellationSignal signal, LocalAgentRunner.Cancellation cancellation) throws Exception {
        Entry doc = entries.get(handle);
        if (doc == null || !doc.text()) return "文件编号无效或文件类型不是文本。请从本轮列表选择 kind=text 的条目。";
        if (offset >= MAX_BYTES) return "单文件本次最多读取前 4 MiB。";
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, doc.id);
        try (AssetFileDescriptor file = resolver.openAssetFileDescriptor(uri, "r", signal)) {
            if (file == null) throw new IOException("无法打开此文档。");
            try (InputStream stream = file.createInputStream()) {
                cancellation.onCancel(() -> LocalAgentTools.DocumentIo.closeLater(stream));
                cancellation.throwIfCancelled();
                int left = offset;
                byte[] data = new byte[Math.min(TEXT_PAGE, MAX_BYTES - offset) + 1];
                while (left > 0) {
                    cancellation.throwIfCancelled();
                    long skipped = stream.skip(left);
                    if (skipped > 0) left -= (int)skipped;
                    else if (stream.read() < 0) return "偏移已超出当前文件。";
                    else left--;
                }
                int used = 0;
                while (used < data.length) {
                    cancellation.throwIfCancelled();
                    int n = stream.read(data, used, data.length - used);
                    if (n < 0) break;
                    used += n;
                }
                boolean more = used == data.length;
                int end = more ? used - 1 : used;
                // The first unreturned byte must be the beginning of a UTF-8 code point.
                if (more) while (end > 0 && (data[end] & 0xc0) == 0x80) end--;
                if (more && end == 0) return "编码无效，或当前偏移没有对齐 UTF-8 文本。";
                String value;
                try { value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, 0, end)).toString(); }
                catch (CharacterCodingException invalid) { return "文件不是有效的 UTF-8 文本，或偏移未对齐。"; }
                if (value.indexOf(0) >= 0) return "检测到二进制内容，未作为文本读取。";
                boolean limited = more && offset + data.length - 1 >= MAX_BYTES;
                return new JSONObject().put("name", doc.name).put("offset", offset).put("text", value)
                        .put("next_offset", more && !limited ? Integer.toString(offset + end) : JSONObject.NULL)
                        .put("limited", limited).toString();
            }
        }
    }
    private static final class Directory {
        final String handle;
        int offset;
        Directory(String handle) { this.handle = handle; }
    }
    private static final class Search {
        final String root, keyword;
        final ArrayDeque<Directory> directories = new ArrayDeque<>();
        final Set<String> visited = new HashSet<>();
        String cursor;
        boolean incomplete;
        int files;
        Search(String root, String keyword) { this.root = root; this.keyword = keyword; directories.add(new Directory(root)); }
    }
    /** Recursive, bounded reads within the same ephemeral tree grant; the cursor stores no text. */
    String search(String handle, String keyword, String cursor, CancellationSignal signal, LocalAgentRunner.Cancellation cancellation) throws Exception {
        validateKeyword(keyword);
        Entry rootDir = entries.get(handle);
        if (rootDir == null || !rootDir.directory()) return "目录编号无效。请使用本轮选择或列出的目录编号。";
        if ("0".equals(cursor)) { search = new Search(handle, keyword); search.visited.add(rootDir.id); }
        else if (search == null || !handle.equals(search.root) || !keyword.equals(search.keyword) || !cursor.equals(search.cursor))
            return "搜索游标无效或已用过。请保持相同目录和关键词，使用上页 next_cursor；重新搜索时使用字符串 0。";
        Search task = search; task.cursor = null;
        JSONArray matches = new JSONArray(), issues = new JSONArray();
        int examined = 0, files = 0, omitted = 0, skipped = 0;
        int[] bytes = {0};
        while (!task.directories.isEmpty() && examined < SEARCH_ENTRIES && files < SEARCH_FILES) {
            cancellation.throwIfCancelled(); signal.throwIfCanceled();
            Directory position = task.directories.peek(); Entry directory = entries.get(position.handle);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.id);
            try (Cursor rows = resolver.query(children, COLUMNS, null, null, null, signal)) {
                if (rows == null) throw new IOException("无法列出此目录。");
                boolean more = rows.moveToPosition(position.offset);
                while (more && examined < SEARCH_ENTRIES && files < SEARCH_FILES) {
                    cancellation.throwIfCancelled(); signal.throwIfCanceled();
                    String id = rows.getString(0), name = rows.getString(1), mime = rows.getString(2);
                    if (id == null || name == null || mime == null) throw new IOException("文档提供方返回了不完整的条目。");
                    if (entries.size() >= 2048 && !handles.containsKey(id)) {
                        issues.put(new JSONObject().put("folder", position.handle).put("reason", "entry_limit"));
                        task.incomplete = true; task.directories.clear(); break;
                    }
                    Entry doc = new Entry(id, name, mime); String fileHandle = register(doc);
                    examined++; position.offset++;
                    if (task.visited.add(id)) {
                        if (doc.directory()) task.directories.add(new Directory(fileHandle));
                        else if (doc.text()) {
                            files++; task.files++;
                            try {
                                TextPrefix prefix = searchPrefix(doc, signal, cancellation, bytes);
                                MatchPage found = matchLines(prefix.text, keyword, SEARCH_MATCHES - matches.length());
                                for (int i = 0; i < found.matches.length(); i++) matches.put(found.matches.getJSONObject(i)
                                        .put("file", fileHandle).put("name", label(doc.name)));
                                omitted += found.total - found.matches.length();
                                if (prefix.limited) issues.put(new JSONObject().put("file", fileHandle).put("name", label(doc.name)).put("reason", "file_prefix_only").put("searched_bytes", prefix.end));
                            } catch (CharacterCodingException invalid) {
                                issues.put(new JSONObject().put("file", fileHandle).put("name", label(doc.name)).put("reason", "not_utf8"));
                            } catch (SecurityException | IOException unavailable) {
                                cancellation.throwIfCancelled(); signal.throwIfCanceled();
                                issues.put(new JSONObject().put("file", fileHandle).put("name", label(doc.name)).put("reason", "unreadable_or_binary"));
                            } finally { cancellation.onCancel(signal::cancel); }
                        } else skipped++;
                    }
                    more = rows.moveToNext();
                }
                if (!more && !task.directories.isEmpty() && task.directories.peek() == position) task.directories.remove();
            } catch (SecurityException | IOException unavailable) {
                cancellation.throwIfCancelled(); signal.throwIfCanceled();
                issues.put(new JSONObject().put("folder", position.handle).put("reason", "directory_unavailable"));
                if (!task.directories.isEmpty() && task.directories.peek() == position) task.directories.remove();
            }
        }
        if (issues.length() > 0 || omitted > 0) task.incomplete = true;
        boolean more = !task.directories.isEmpty();
        if (more) task.cursor = UUID.randomUUID().toString();
        JSONObject result = new JSONObject().put("folder", handle).put("keyword", keyword).put("matches", matches)
                .put("next_cursor", more ? task.cursor : JSONObject.NULL).put("scope", "recursive_text_files")
                .put("files_this_page", files).put("files_examined_total", task.files).put("bytes_read_this_page", bytes[0])
                .put("entries_this_page", examined).put("skipped_non_text", skipped).put("matches_omitted", omitted).put("issues", issues).put("issues_omitted", 0)
                .put("partial", more || task.incomplete).put("complete", !more && !task.incomplete)
                .put("coverage", "仅搜索本轮已选目录及其子目录的文本类型文件；区分大小写的字面匹配，每行最多返回一条。每页最多检查64条目录记录、读取8个文件，每文件前64 KiB（另读1字节判断截断），返回20条最多160字符片段。partial=true不能断言全目录没有其他匹配；next_cursor可继续枚举，受限文件可用read_folder_text分段核对。目录顺序由文档提供方决定，文件变化时请重新搜索。");
        String output = boundedResult(result);
        if (result.optBoolean("output_limited")) task.incomplete = true;
        return output;
    }
    /** Keep valid JSON below the Runner's 16000-character output cap, including JSON escaping. */
    static String boundedResult(JSONObject result) throws Exception {
        String json = result.toString();
        while (json.length() > 15000) {
            JSONArray matches = result.getJSONArray("matches"), issues = result.getJSONArray("issues");
            String field;
            JSONArray rows;
            if (matches.length() > 0) { field = "matches"; rows = matches; result.put("matches_omitted", result.optInt("matches_omitted") + 1); }
            else if (issues.length() > 0) { field = "issues"; rows = issues; result.put("issues_omitted", result.optInt("issues_omitted") + 1); }
            else throw new IOException("搜索摘要超过返回上限，请缩小范围。");
            JSONArray shorter = new JSONArray();
            for (int i = 0; i + 1 < rows.length(); i++) shorter.put(rows.get(i));
            result.put(field, shorter).put("output_limited", true).put("partial", true).put("complete", false);
            json = result.toString();
        }
        return json;
    }
    private static String label(String name) { return name.length() > 180 ? name.substring(0, 180) + "…" : name; }
    static void validateKeyword(String keyword) {
        if (keyword == null || keyword.trim().isEmpty() || keyword.length() > 128 || keyword.indexOf('\n') >= 0 || keyword.indexOf('\r') >= 0 || keyword.indexOf(0) >= 0)
            throw new IllegalArgumentException("关键词须为1至128字符的单行字面文字，不能只含空白。");
    }
    static final class MatchPage {
        final JSONArray matches = new JSONArray();
        int total;
    }
    static MatchPage matchLines(String text, String keyword, int limit) throws Exception {
        validateKeyword(keyword);
        MatchPage result = new MatchPage(); int start = 0, line = 1;
        while (start < text.length()) {
            int end = start;
            while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') end++;
            int within = text.substring(start, end).indexOf(keyword);
            if (within >= 0) {
                int match = start + within;
                result.total++;
                if (result.matches.length() < limit) {
                    int context = Math.min(32, (SEARCH_SNIPPET - 2 - keyword.length()) / 2);
                    int from = Math.max(start, match - context), to = Math.min(end, from + SEARCH_SNIPPET - 2);
                    if (from > start && Character.isLowSurrogate(text.charAt(from))) from++;
                    if (to < end && to > from && Character.isHighSurrogate(text.charAt(to - 1))) to--;
                    String snippet = (from > start ? "…" : "") + text.substring(from, to) + (to < end ? "…" : "");
                    result.matches.put(new JSONObject().put("line", line).put("text", snippet));
                }
            }
            start = end;
            if (start < text.length() && text.charAt(start++) == '\r' && start < text.length() && text.charAt(start) == '\n') start++;
            line++;
        }
        return result;
    }
    private static final class TextPrefix {
        final String text; final int end; final boolean limited;
        TextPrefix(String text, int end, boolean limited) { this.text = text; this.end = end; this.limited = limited; }
    }
    private TextPrefix searchPrefix(Entry doc, CancellationSignal signal, LocalAgentRunner.Cancellation cancellation, int[] bytes) throws Exception {
        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, doc.id);
        try (AssetFileDescriptor file = resolver.openAssetFileDescriptor(uri, "r", signal)) {
            if (file == null) throw new IOException("无法打开此文档。");
            try (InputStream stream = file.createInputStream()) {
                cancellation.onCancel(() -> { LocalAgentTools.DocumentIo.closeLater(stream); signal.cancel(); });
                byte[] data = new byte[SEARCH_BYTES + 1]; int used = 0;
                while (used < data.length) {
                    cancellation.throwIfCancelled(); signal.throwIfCanceled();
                    int n = stream.read(data, used, data.length - used); if (n < 0) break; used += n; bytes[0] += n;
                }
                cancellation.throwIfCancelled(); signal.throwIfCanceled();
                boolean limited = used == data.length; int end = limited ? used - 1 : used;
                if (limited) while (end > 0 && (data[end] & 0xc0) == 0x80) end--;
                String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, 0, end)).toString();
                if (text.indexOf(0) >= 0) throw new IOException("二进制内容。");
                return new TextPrefix(text, end, limited);
            }
        }
    }
}
