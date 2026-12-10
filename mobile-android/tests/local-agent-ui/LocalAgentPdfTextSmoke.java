package local.ai.anywhere.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Exercise the installed app's whole-document reader with real, locally generated PDFs. */
public final class LocalAgentPdfTextSmoke extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            String[] pages = {"First page", "第二页中文正文", "Final page"};
            String text = readReference(pages.length);
            if (Build.VERSION.SDK_INT >= 35) {
                int previous = -1;
                for (String page : pages) {
                    int index = text == null ? -1 : text.indexOf(page);
                    if (index <= previous) throw new AssertionError("Missing or unordered text: " + page + " in " + text);
                    previous = index;
                }
                if (readFixture(new String[]{"Page one", "", "Page three"}, 1) != null)
                    throw new AssertionError("An image-only middle page must not be silently skipped");
                String[] longPages = new String[32];
                java.util.Arrays.fill(longPages, "This page contains enough data to exceed the document limit.");
                if (readFixture(longPages, 25) != null) throw new AssertionError("Long PDF must not be truncated");
            } else if (text != null) throw new AssertionError("Unsupported platform should select the original PDF");
            result.putInt("api", Build.VERSION.SDK_INT);
            result.putString("wholeText", text);
            result.putBoolean("ok", true);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("failure", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private String readReference(int pages) throws Exception {
        File source = File.createTempFile("pdf-reference-", ".pdf", getTargetContext().getCacheDir());
        try {
            try (InputStream input = getContext().getAssets().open("pdf-whole-text-zh.pdf");
                    FileOutputStream output = new FileOutputStream(source)) {
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
            }
            return readFile(source, pages);
        } finally { source.delete(); }
    }

    private String readFixture(String[] contents, int lines) throws Exception {
        File source = File.createTempFile("pdf-text-test-", ".pdf", getTargetContext().getCacheDir());
        try {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(14);
            PdfDocument pdf = new PdfDocument();
            try (FileOutputStream output = new FileOutputStream(source)) {
                for (int i = 0; i < contents.length; i++) {
                    PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(600, 800, i + 1).create());
                    if (contents[i].isEmpty()) page.getCanvas().drawColor(Color.BLUE);
                    else for (int line = 0; line < lines; line++)
                        page.getCanvas().drawText(contents[i], 16, 30 + line * 20, paint);
                    pdf.finishPage(page);
                }
                pdf.writeTo(output);
            } finally { pdf.close(); }
            return readFile(source, contents.length);
        } finally { source.delete(); }
    }

    private String readFile(File source, int pages) throws Exception {
        ClassLoader loader = getTargetContext().getClassLoader();
        Class<?> document = loader.loadClass("local.ai.anywhere.LocalAgentPdf$Document");
        Class<?> cancel = loader.loadClass("local.ai.anywhere.LocalAgentRunner$Cancellation");
        Constructor<?> create = document.getDeclaredConstructor(File.class, int.class);
        create.setAccessible(true);
        Method read = loader.loadClass("local.ai.anywhere.LocalAgentPdfText").getDeclaredMethod("read", document, cancel);
        read.setAccessible(true);
        Object cancellation = Proxy.newProxyInstance(loader, new Class<?>[]{cancel},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null);
        return (String) read.invoke(null, create.newInstance(source, pages), cancellation);
    }
}
