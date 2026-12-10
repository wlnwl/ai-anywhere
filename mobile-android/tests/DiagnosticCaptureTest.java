package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Base64;
import java.util.Timer;
import java.util.TimerTask;

/** Pure Java coverage for screenshot binary limits, dimensions and lifecycle; no Android stubs invoked. */
public final class DiagnosticCaptureTest {
    private static int checks;
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aWQAAAABJRU5ErkJggg==");

    public static void main(String[] args) throws Exception {
        binary();
        dimensions();
        lifecycle();
        Field command = DiagnosticCapture.class.getDeclaredField("CAPTURE_COMMAND");
        command.setAccessible(true);
        check(command.get(null).equals("[ \"$(/system/bin/id -u)\" = 0 ] || exit 126; /system/bin/sleep 5 && exec /system/bin/screencap -p"), "only fixed Root guard, 5-second delay and screencap");
        check(DiagnosticCapture.MAX_JPEG_BYTES == 3_000_000 && DiagnosticCapture.MAX_PNG_BYTES == 32 * 1024 * 1024, "binary ceilings");
        check(DiagnosticCapture.TIMEOUT_MS == 30_000, "30-second deadline");
        System.out.println("DiagnosticCaptureTest passed (" + checks + " checks)");
    }

    private static void binary() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new DiagnosticCapture().copyPng(new ByteArrayInputStream(PNG), output, PNG.length);
        check(Arrays.equals(PNG, output.toByteArray()), "binary output unchanged before Android decoding");
        output.reset();
        InputStream tinyChunks = new ByteArrayInputStream(PNG) {
            @Override public synchronized int read(byte[] target, int offset, int count) {
                return super.read(target, offset, Math.min(1, count));
            }
        };
        new DiagnosticCapture().copyPng(tinyChunks, output, PNG.length);
        check(Arrays.equals(PNG, output.toByteArray()), "PNG header and trailer validated across tiny reads");
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(PNG), new ByteArrayOutputStream(), PNG.length - 1), "大小");
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream(), 100), "PNG");
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream("Root denied".getBytes("UTF-8")), new ByteArrayOutputStream(), 100), "PNG");
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(Arrays.copyOf(PNG, PNG.length - 1)), new ByteArrayOutputStream(), 100), "PNG");
        byte[] wrongHeader = PNG.clone(); wrongHeader[0] = 0;
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(wrongHeader), new ByteArrayOutputStream(), 100), "PNG");
        byte[] wrongIhdr = PNG.clone(); wrongIhdr[15] = 0;
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(wrongIhdr), new ByteArrayOutputStream(), 100), "PNG");
        byte[] appended = Arrays.copyOf(PNG, PNG.length + 1);
        fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(appended), new ByteArrayOutputStream(), 100), "PNG");
        InputStream broken = new InputStream() {
            @Override public int read() throws IOException { throw new IOException("stream failed"); }
        };
        fails(() -> new DiagnosticCapture().copyPng(broken, new ByteArrayOutputStream(), 100), "stream failed");

        DiagnosticCapture.BoundedBytes bounded = new DiagnosticCapture.BoundedBytes(3);
        bounded.write(new byte[] {1, 2, 3}, 0, 3);
        check(bounded.size() == 3 && !bounded.overflow, "exact JPEG limit succeeds");
        bounded.write(4);
        check(bounded.size() == 3 && bounded.overflow, "single byte overflow does not grow memory");
        bounded = new DiagnosticCapture.BoundedBytes(3);
        bounded.write(new byte[] {0, 1, 2, 3, 4}, 1, 4);
        check(Arrays.equals(bounded.toByteArray(), new byte[] {1, 2, 3}) && bounded.overflow, "bulk encoder overflow bounded");
        bounded.write(new byte[1024], 0, 1024);
        check(bounded.size() == 3, "further encoder writes remain bounded");
    }

    private static void dimensions() throws Exception {
        check(DiagnosticCapture.sampleSize(1440, 3200) == 1, "keep phone text readable before final scaling");
        check(DiagnosticCapture.sampleSize(3840, 2160) == 1, "4K decode stays under 8 Mi pixels");
        check(DiagnosticCapture.sampleSize(7680, 4320) == 2, "large capture decoded with subsampling");
        check(DiagnosticCapture.sampleSize(32768, 32768) == 16, "large dimensions cannot cause a full-size allocation");
        fails(() -> DiagnosticCapture.sampleSize(-1, 100), "尺寸");
        fails(() -> DiagnosticCapture.sampleSize(100, 0), "尺寸");
        fails(() -> DiagnosticCapture.sampleSize(32769, 100), "尺寸");
        check(Arrays.equals(DiagnosticCapture.outputSize(1440, 3200, 2048), new int[] {922, 2048}), "diagnostic portrait output keeps aspect ratio");
        check(Arrays.equals(DiagnosticCapture.outputSize(3840, 2160, 2048), new int[] {2048, 1152}), "diagnostic landscape output maximum");
        check(Arrays.equals(DiagnosticCapture.outputSize(800, 600, LocalAgentImage.MAX_EDGE), new int[] {800, 600}), "small capture not enlarged");
        check(Arrays.equals(DiagnosticCapture.outputSize(1, 8000, 2048), new int[] {1, 2048}), "thin output does not become zero pixels");
        check(Arrays.equals(DiagnosticCapture.outputSize(1440, 3200, LocalAgentImage.MAX_EDGE), new int[] {720, 1600}), "phone agent image fits model edge limit");
    }

    private static void lifecycle() throws Exception {
        DiagnosticCapture cancelled = new DiagnosticCapture();
        FakeProcess child = new FakeProcess();
        Field process = DiagnosticCapture.class.getDeclaredField("process");
        process.setAccessible(true);
        process.set(cancelled, child);
        Timer timer = new Timer("capture-test", true);
        Field watchdog = DiagnosticCapture.class.getDeclaredField("watchdog");
        watchdog.setAccessible(true);
        watchdog.set(cancelled, timer);
        cancelled.cancel();
        check(child.destroyed, "cancel destroys su process");
        try { timer.schedule(new TimerTask() { public void run() {} }, 30_000); throw new AssertionError("timer was not cancelled"); }
        catch (IllegalStateException expected) { checks++; }
        fails(() -> cancelled.copyPng(new ByteArrayInputStream(PNG), new ByteArrayOutputStream(), 100), "取消");
        fails(() -> cancelled.take(null), "取消");
        fails(() -> cancelled.take(null), "已使用");
        fails(() -> cancelled.takeAgentImage(null), "已使用");
        cancelled.cancel();
        check(child.destroyed, "repeat cancel is safe");

        DiagnosticCapture timedOut = new DiagnosticCapture();
        FakeProcess expiredChild = new FakeProcess();
        process.set(timedOut, expiredChild);
        Method timeout = DiagnosticCapture.class.getDeclaredMethod("timeout");
        timeout.setAccessible(true);
        timeout.invoke(timedOut);
        check(expiredChild.destroyed, "deadline destroys su process");
        fails(() -> timedOut.copyPng(new ByteArrayInputStream(PNG), new ByteArrayOutputStream(), 100), "30 秒");

        Thread.currentThread().interrupt();
        try { fails(() -> new DiagnosticCapture().copyPng(new ByteArrayInputStream(PNG), new ByteArrayOutputStream(), 100), "取消"); }
        finally { Thread.interrupted(); }
    }

    private static final class FakeProcess extends Process {
        boolean destroyed;
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() { return 0; }
        @Override public int exitValue() { if (!destroyed) throw new IllegalThreadStateException(); return 0; }
        @Override public void destroy() { destroyed = true; }
    }

    private interface IoAction { void run() throws IOException; }
    private static void fails(IoAction action, String message) throws IOException {
        try { action.run(); }
        catch (IOException expected) { check(expected.getMessage().contains(message), "failure says " + message); return; }
        throw new AssertionError("Expected IOException: " + message);
    }
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
