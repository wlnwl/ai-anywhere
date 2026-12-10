package local.ai.anywhere;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.TreeMap;

/** Opens only the URI chosen for this message. All provider I/O runs on the attachment worker. */
final class LocalAgentPickedFile {
    static LocalAgentAttachment read(Context context, Uri uri, LocalAgentRunner.Cancellation task, boolean computer) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("请从系统文件选择器选择附件。");
        ContentResolver resolver = context.getContentResolver();
        String name = "";
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0))
                name = cursor.getString(0).replaceAll("\\p{Cntrl}", "_").replace('/', '_').replace('\\', '_').trim();
        }
        if (name.length() > 240) name = name.substring(0, 116) + "…" + name.substring(name.length() - 116);
        String mime = resolver.getType(uri);
        if (mime == null) mime = "";
        mime = mime.toLowerCase(Locale.ROOT);
        String lower = name.toLowerCase(Locale.ROOT);
        task.throwIfCancelled();
        if ("application/pdf".equals(mime) || lower.endsWith(".pdf")) {
            try (LocalAgentPdf.Document pdf = LocalAgentPdf.open(context, uri, task)) {
                String filename = name.isEmpty() ? "附件.pdf" : name;
                String text = computer ? null : LocalAgentPdfText.read(pdf, task);
                if (text != null) return new LocalAgentAttachment(filename, text);
                int maxPages = computer ? LocalAgentImage.MAX_COMPUTER_PAGES : LocalAgentImage.MAX_ATTACHMENT_PAGES;
                if (pdf.pageCount <= maxPages) {
                    TreeMap<Integer, LocalAgentImage.Image> pages = new TreeMap<>();
                    int bytes = 0;
                    for (int i = 0; i < pdf.pageCount; i++) {
                        LocalAgentImage.Image page = LocalAgentPdf.render(pdf, i, task);
                        bytes += page.jpeg.length;
                        if (bytes > LocalAgentImage.MAX_IMAGE_BYTES) break;
                        pages.put(i, page);
                    }
                    if (pages.size() == pdf.pageCount) return new LocalAgentAttachment(filename, pages, maxPages);
                }
                if (computer) return null;
                byte[] original = pdf.originalForModel(task);
                // The page picker is the fallback when neither the complete rendering nor original fits.
                return original == null ? null : new LocalAgentAttachment(filename, original, uri);
            }
        }
        if (mime.startsWith("image/") || lower.matches(".*\\.(png|jpe?g|webp|gif|bmp|heic|heif|avif)"))
            return new LocalAgentAttachment(name, LocalAgentImage.read(context, uri, task));
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException("无法打开所选文件。");
            task.onCancel(() -> {
                Thread closer = new Thread(() -> { try { input.close(); } catch (IOException ignored) {} }, "attachment-close");
                closer.setDaemon(true);
                closer.start();
            });
            try {
                String text = LocalAgentDocument.read(input, name, mime);
                task.throwIfCancelled();
                return new LocalAgentAttachment(name.isEmpty() ? "所选文档" : name, text);
            } finally { task.onCancel(null); }
        }
    }
}
