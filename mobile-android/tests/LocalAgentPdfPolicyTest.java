package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.DeflaterOutputStream;

/** JVM policy checks plus reproducible two-page PDF fixture: text, then an image-only page. */
public final class LocalAgentPdfPolicyTest {
    private static int checks;
    private interface Checked { void run() throws Exception; }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private static void rejects(Checked action) throws Exception {
        checks++; try { action.run(); throw new AssertionError("Expected IOException"); } catch (IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        LocalAgentPdfPolicy.pages(1); LocalAgentPdfPolicy.pages(200);
        rejects(() -> LocalAgentPdfPolicy.pages(0)); rejects(() -> LocalAgentPdfPolicy.pages(-1)); rejects(() -> LocalAgentPdfPolicy.pages(201));
        check(LocalAgentPdfPolicy.page("1", 2) == 0, "First page uses zero-based index");
        check(LocalAgentPdfPolicy.page(" 200 ", 200) == 199, "Trimmed last page");
        for (String invalid : new String[]{null, "", "0", "201", "-1", "1.0", "1/2", "+1", "一", "１", "9999"}) rejects(() -> LocalAgentPdfPolicy.page(invalid, 200));
        for (int[] dimensions : new int[][]{{595,842},{842,595},{1,1},{100_000,100_000},{100_000,1},{1,100_000},{1600,1600},{800,1000}}) {
            LocalAgentPdfPolicy.Size size = LocalAgentPdfPolicy.size(dimensions[0], dimensions[1]);
            check(size.width > 0 && size.height > 0, "Nonempty render");
            check(size.width <= 1600 && size.height <= 1600, "Edge bound");
            check((long) size.width * size.height <= 2_000_000, "Pixel bound");
        }
        for (int[] dimensions : new int[][]{{0,1},{1,0},{-1,2},{100_001,1},{1,Integer.MAX_VALUE}}) rejects(() -> LocalAgentPdfPolicy.size(dimensions[0], dimensions[1]));
        byte[] example = bytes("%PDF-1.4\nexample\n");
        ByteArrayOutputStream copied = new ByteArrayOutputStream();
        LocalAgentPdfPolicy.copy(new ByteArrayInputStream(example) {
            @Override public synchronized int read(byte[] b, int off, int len) { return super.read(b, off, Math.min(len, 1)); }
        }, copied, () -> false);
        check(java.util.Arrays.equals(example, copied.toByteArray()), "Header crossing stream chunks preserves bytes");
        for (String invalid : new String[]{"", "%PDF", "not a pdf", "<html>", " %PDF-1.4"}) rejects(() -> LocalAgentPdfPolicy.copy(new ByteArrayInputStream(bytes(invalid)), new ByteArrayOutputStream(), () -> false));
        CountingOutput bounded = new CountingOutput();
        LocalAgentPdfPolicy.copy(new SizedPdf(LocalAgentPdfPolicy.MAX_FILE_BYTES), bounded, () -> false);
        check(bounded.count == LocalAgentPdfPolicy.MAX_FILE_BYTES, "Exact 20 MiB allowed");
        CountingOutput oversized = new CountingOutput();
        rejects(() -> LocalAgentPdfPolicy.copy(new SizedPdf(LocalAgentPdfPolicy.MAX_FILE_BYTES + 1), oversized, () -> false));
        check(oversized.count <= LocalAgentPdfPolicy.MAX_FILE_BYTES, "Overflow chunk never written");
        rejects(() -> LocalAgentPdfPolicy.copy(new ByteArrayInputStream(example), new ByteArrayOutputStream(), () -> true));
        CountingOutput cancelled = new CountingOutput();
        rejects(() -> LocalAgentPdfPolicy.copy(new SizedPdf(40_000), cancelled, () -> cancelled.count > 0));
        check(cancelled.count == 8192, "Mid-copy cancellation stops at first checked chunk");
        Thread.currentThread().interrupt();
        try { LocalAgentPdfPolicy.check(() -> false); throw new AssertionError("Interrupted thread must stop"); }
        catch (InterruptedIOException expected) { checks++; }
        finally { Thread.interrupted(); }
        Path fixtures = Paths.get(args.length == 0 ? "local-agent-pdf-fixtures" : args[0]); Files.createDirectories(fixtures);
        byte[] fixture = fixture(); Files.write(fixtures.resolve("text-and-scan.pdf"), fixture);
        Files.write(fixtures.resolve("broken.pdf"), bytes("%PDF-1.7\nNot a valid PDF document.\n"));
        ByteArrayOutputStream fixtureCopy = new ByteArrayOutputStream();
        LocalAgentPdfPolicy.copy(new ByteArrayInputStream(fixture), fixtureCopy, () -> false);
        check(java.util.Arrays.equals(fixture, fixtureCopy.toByteArray()), "Real fixture survives bounded import");
        System.out.println("LocalAgentPdfPolicyTest: " + checks + " checks passed; fixtures: " + fixtures.toAbsolutePath());
    }
    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.US_ASCII); }
    private static final class CountingOutput extends OutputStream {
        int count;
        @Override public void write(int value) { count++; }
        @Override public void write(byte[] b, int off, int len) { count += len; }
    }
    private static final class SizedPdf extends InputStream {
        private final int length; private int index;
        SizedPdf(int length) { this.length = length; }
        @Override public int read() { if (index >= length) return -1; int at = index++; return at < 5 ? "%PDF-".charAt(at) : ' '; }
        @Override public int read(byte[] b, int off, int len) {
            if (index >= length) return -1;
            int size = Math.min(len, length - index);
            java.util.Arrays.fill(b, off, off + size, (byte) ' ');
            for (int i = 0; i < size && index + i < 5; i++) b[off + i] = (byte) "%PDF-".charAt(index + i);
            index += size; return size;
        }
    }
    private static byte[] stream(String attributes, byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(bytes("<< " + attributes + " /Length " + data.length + " >>\nstream\n")); out.write(data); out.write(bytes("\nendstream")); return out.toByteArray();
    }
    private static byte[] fixture() throws IOException {
        List<byte[]> objects = new ArrayList<>();
        objects.add(bytes("<< /Type /Catalog /Pages 2 0 R >>"));
        objects.add(bytes("<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>"));
        objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] /Resources << /Font << /F1 5 0 R >> >> /Contents 6 0 R >>"));
        objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 300] /Resources << /XObject << /Scan 8 0 R >> >> /Contents 7 0 R >>"));
        objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"));
        objects.add(stream("", bytes("BT /F1 18 Tf 24 350 Td (Local PDF fixture - page 1) Tj 0 -30 Td (Explicitly selected text page) Tj ET\n")));
        objects.add(stream("", bytes("q 340 0 0 240 30 30 cm /Scan Do Q\n")));
        ByteArrayOutputStream image = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(image)) {
            for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
                boolean dark = (x / 4 + y / 4) % 2 == 0;
                z.write(dark ? 24 : 240); z.write(dark ? 70 : 160); z.write(dark ? 120 : 35);
            }
        }
        objects.add(stream("/Type /XObject /Subtype /Image /Width 32 /Height 32 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode", image.toByteArray()));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream(); pdf.write(bytes("%PDF-1.4\n"));
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objects.size(); i++) { offsets.add(pdf.size()); pdf.write(bytes((i + 1) + " 0 obj\n")); pdf.write(objects.get(i)); pdf.write(bytes("\nendobj\n")); }
        int xref = pdf.size(); pdf.write(bytes("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n"));
        for (int offset : offsets) pdf.write(bytes(String.format(Locale.ROOT, "%010d 00000 n \n", offset)));
        pdf.write(bytes("trailer\n<< /Size " + (objects.size() + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n")); return pdf.toByteArray();
    }
}
