package local.ai.anywhere;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.InterruptedIOException;
import java.util.function.BooleanSupplier;

/** Pure limits for explicitly selected PDFs; no document text extraction or upload. */
final class LocalAgentPdfPolicy {
    static final int MAX_FILE_BYTES = 20 * 1024 * 1024, MAX_PAGES = 200, MAX_EDGE = 1600;
    static final long MAX_PIXELS = 2_000_000;
    static final class Size {
        final int width, height;
        Size(int width, int height) { this.width = width; this.height = height; }
    }
    static Size size(int width, int height) throws IOException {
        if (width <= 0 || height <= 0 || width > 100_000 || height > 100_000) throw new IOException("PDF 页面尺寸无效或过大。");
        double scale = Math.min((double) MAX_EDGE / Math.max(width, height), Math.sqrt((double) MAX_PIXELS / ((long) width * height)));
        return new Size(Math.max(1, (int) Math.floor(width * scale)), Math.max(1, (int) Math.floor(height * scale)));
    }
    static void pages(int count) throws IOException {
        if (count < 1 || count > MAX_PAGES) throw new IOException("PDF 页数须为 1 至 " + MAX_PAGES + " 页，请选择较小的文件。");
    }
    static int page(String input, int count) throws IOException {
        pages(count);
        if (input == null || !input.trim().matches("[0-9]{1,3}")) throw new IOException("请输入 1 至 " + count + " 的页码。");
        int number = Integer.parseInt(input.trim());
        if (number < 1 || number > count) throw new IOException("请输入 1 至 " + count + " 的页码。");
        return number - 1;
    }
    static void check(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("PDF operation cancelled");
    }
    static void copy(InputStream source, OutputStream target, BooleanSupplier cancelled) throws IOException {
        byte[] buffer = new byte[8192], prefix = new byte[5];
        int total = 0, head = 0;
        for (int count; (count = source.read(buffer)) != -1;) {
            check(cancelled);
            total += count;
            if (total > MAX_FILE_BYTES) throw new IOException("PDF 超过 20 MiB，请选择较小的文件。");
            for (int i = 0; i < count && head < prefix.length; i++) prefix[head++] = buffer[i];
            target.write(buffer, 0, count);
        }
        check(cancelled);
        if (head != 5 || prefix[0] != '%' || prefix[1] != 'P' || prefix[2] != 'D' || prefix[3] != 'F' || prefix[4] != '-') {
            throw new IOException("所选文件没有有效 PDF 文件头，请重新选择 PDF。");
        }
    }
}
