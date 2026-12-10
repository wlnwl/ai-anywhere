package local.ai.anywhere;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reads an explicitly selected PDF for text extraction, page rendering or model file input. */
final class LocalAgentPdf {
    static final class Document implements AutoCloseable {
        private final File source;
        final int pageCount;
        Document(File source, int pageCount) { this.source = source; this.pageCount = pageCount; }
        ParcelFileDescriptor openDescriptor() throws IOException {
            return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        byte[] originalForModel(LocalAgentRunner.Cancellation task) throws IOException {
            if (source.length() > LocalAgentAttachment.MAX_PDF_BYTES) return null;
            task.throwIfCancelled();
            byte[] bytes = java.nio.file.Files.readAllBytes(source.toPath());
            task.throwIfCancelled();
            return bytes;
        }
        @Override public void close() { source.delete(); }
    }
    static Document open(Context context, Uri uri, LocalAgentRunner.Cancellation cancellation) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("请通过系统文件选择器选择 PDF。");
        cancellation.throwIfCancelled();
        File local = File.createTempFile("local-agent-pdf-", ".pdf", context.getCacheDir());
        boolean retained = false;
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri); FileOutputStream output = new FileOutputStream(local)) {
                if (input == null) throw new IOException("无法读取所选 PDF。");
                cancellation.onCancel(() -> {
                    Thread closer = new Thread(() -> { try { input.close(); } catch (IOException ignored) {} }, "local-agent-pdf-close");
                    closer.setDaemon(true); closer.start();
                });
                LocalAgentPdfPolicy.copy(input, output, cancellation::isCancelled);
            } finally { cancellation.onCancel(null); }
            cancellation.throwIfCancelled();
            int count;
            try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer renderer = new PdfRenderer(descriptor)) { count = renderer.getPageCount(); }
            LocalAgentPdfPolicy.pages(count); cancellation.throwIfCancelled();
            retained = true; return new Document(local, count);
        } catch (SecurityException denied) { throw new IOException("无法打开 PDF：读取权限已失效，或文件需要密码。请重新选择可直接打开的 PDF。"); }
        catch (IllegalArgumentException | IllegalStateException invalid) { throw new IOException("PDF 无法打开，可能已损坏或格式不支持。"); }
        finally { if (!retained) local.delete(); }
    }
    static LocalAgentImage.Image render(Document document, int index, LocalAgentRunner.Cancellation cancellation) throws IOException {
        if (document == null || index < 0 || index >= document.pageCount) throw new IOException("PDF 页码无效。");
        cancellation.throwIfCancelled();
        Bitmap bitmap = null;
        try (ParcelFileDescriptor descriptor = document.openDescriptor();
                PdfRenderer renderer = new PdfRenderer(descriptor); PdfRenderer.Page page = renderer.openPage(index)) {
            LocalAgentPdfPolicy.Size size = LocalAgentPdfPolicy.size(page.getWidth(), page.getHeight());
            cancellation.throwIfCancelled();
            bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            Matrix transform = new Matrix(); transform.setScale((float) size.width / page.getWidth(), (float) size.height / page.getHeight());
            page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            cancellation.throwIfCancelled();
            for (int quality : new int[]{85, 72, 58, 42}) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw new IOException("PDF 页面转换失败。");
                cancellation.throwIfCancelled();
                if (output.size() <= LocalAgentImage.MAX_IMAGE_BYTES) return new LocalAgentImage.Image(output.toByteArray(), size.width, size.height);
            }
            throw new IOException("PDF 页面压缩后仍超过 2 MiB，请选另一页。");
        } catch (OutOfMemoryError memory) { throw new IOException("当前内存不足以渲染这一页，请关闭其他任务后重试。"); }
        catch (IllegalArgumentException | IllegalStateException invalid) { throw new IOException("PDF 页面无法渲染，文件可能损坏。"); }
        finally { if (bitmap != null) bitmap.recycle(); }
    }
}
