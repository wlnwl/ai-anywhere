package local.ai.anywhere;

import android.annotation.TargetApi;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.content.PdfPageTextContent;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.IOException;

/** A text alternative for the whole attachment, when every page has a usable text layer. */
final class LocalAgentPdfText {
    static String read(LocalAgentPdf.Document document, LocalAgentRunner.Cancellation cancellation) throws IOException {
        cancellation.throwIfCancelled();
        if (Build.VERSION.SDK_INT < 35) return null;
        return Api35.read(document, cancellation);
    }

    @TargetApi(35)
    private static final class Api35 {
        static String read(LocalAgentPdf.Document document, LocalAgentRunner.Cancellation cancellation) throws IOException {
            StringBuilder text = new StringBuilder();
            try (ParcelFileDescriptor descriptor = document.openDescriptor(); PdfRenderer renderer = new PdfRenderer(descriptor)) {
                for (int index = 0; index < renderer.getPageCount(); index++) {
                    cancellation.throwIfCancelled();
                    int start = text.length();
                    try (PdfRenderer.Page page = renderer.openPage(index)) {
                        for (PdfPageTextContent block : page.getTextContents()) {
                            cancellation.throwIfCancelled();
                            String part = block.getText().trim();
                            if (part.isEmpty()) continue;
                            if (text.length() != 0) text.append(text.length() == start ? "\n\n" : "\n");
                            if (part.length() > LocalAgentDocument.MAX_CHARS - text.length()) return null;
                            text.append(part);
                        }
                    }
                    if (text.length() == start) return null;
                }
            }
            cancellation.throwIfCancelled();
            return text.length() == 0 ? null : text.toString();
        }
    }
}
