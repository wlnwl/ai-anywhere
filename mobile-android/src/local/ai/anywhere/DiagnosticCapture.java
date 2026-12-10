package local.ai.anywhere;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Timer;
import java.util.TimerTask;

/** One cancellable, read-only system screenshot; no arbitrary commands or secure-window overrides. */
final class DiagnosticCapture {
    static final int MAX_JPEG_BYTES = 3_000_000;
    static final int MAX_PNG_BYTES = 32 * 1024 * 1024;
    static final long TIMEOUT_MS = 30_000;
    private static final String CAPTURE_COMMAND = "[ \"$(/system/bin/id -u)\" = 0 ] || exit 126; "
            + "/system/bin/sleep 5 && exec /system/bin/screencap -p";
    private static final byte[] PNG_PREFIX = {(byte) 137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82};
    private static final byte[] PNG_END = {0, 0, 0, 0, 73, 69, 78, 68, (byte) 174, 66, 96, (byte) 130};
    private volatile boolean cancelled;
    private volatile boolean timedOut;
    private boolean started;
    private Process process;
    private Timer watchdog;

    /** Returns JPEG bytes, at most 3,000,000 bytes with a longest side of at most 2048 pixels. */
    byte[] take(Context app) throws IOException {
        return take(app, 2048, MAX_JPEG_BYTES).jpeg;
    }

    /** Capture directly into the phone Agent's existing image envelope, using the model attachment limits. */
    LocalAgentImage.Image takeAgentImage(Context app) throws IOException {
        return take(app, LocalAgentImage.MAX_EDGE, LocalAgentImage.MAX_IMAGE_BYTES);
    }

    private LocalAgentImage.Image take(Context app, int maxEdge, int maxBytes) throws IOException {
        synchronized (this) {
            if (started) throw new IOException("此截图请求已使用，请重新发起截图。");
            started = true;
            checkActive();
        }
        requireUnlocked(app);
        File png = null;
        Process child = null;
        Bitmap bitmap = null;
        try {
            png = File.createTempFile("diagnostic-screen-", ".png", app.getCacheDir());
            synchronized (this) {
                checkActive();
                watchdog = new Timer("phone-screenshot-timeout", true);
                watchdog.schedule(new TimerTask() {
                    @Override public void run() { timeout(); }
                }, TIMEOUT_MS);
            }
            // Keep stderr out of the binary stream. The command and delay are constant, not user input.
            try {
                child = new ProcessBuilder("su", "-c", CAPTURE_COMMAND)
                        .redirectError(ProcessBuilder.Redirect.to(new File("/dev/null"))).start();
            } catch (IOException unavailable) { throw new IOException("无法启动 Root 截图，请检查本机 su。", unavailable); }
            synchronized (this) {
                process = child;
                checkActive();
            }
            child.getOutputStream().close();
            try (InputStream input = child.getInputStream(); OutputStream file = new FileOutputStream(png)) {
                copyPng(input, file, MAX_PNG_BYTES);
            }
            int exit = child.waitFor();
            checkActive();
            if (exit != 0) throw new IOException(exit == 126 ? "截图未获得 Root 授权。" : "系统截图失败，请检查 Root 授权。");
            requireUnlocked(app);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(png.getPath(), options);
            if (!"image/png".equals(options.outMimeType)) throw new IOException("系统未返回有效 PNG 截图。");
            options.inSampleSize = sampleSize(options.outWidth, options.outHeight);
            options.inJustDecodeBounds = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bitmap = BitmapFactory.decodeFile(png.getPath(), options);
            if (bitmap == null) throw new IOException("无法解码系统截图。");
            checkActive();
            int[] size = outputSize(bitmap.getWidth(), bitmap.getHeight(), maxEdge);
            if (size[0] != bitmap.getWidth() || size[1] != bitmap.getHeight()) {
                Bitmap scaled = Bitmap.createScaledBitmap(bitmap, size[0], size[1], true);
                if (scaled != bitmap) bitmap.recycle();
                bitmap = scaled;
            }
            for (int quality : new int[] {90, 80, 70, 60}) {
                checkActive();
                BoundedBytes output = new BoundedBytes(maxBytes);
                boolean encoded = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output);
                if (encoded && !output.overflow && output.size() > 0) {
                    checkActive();
                    requireUnlocked(app);
                    return new LocalAgentImage.Image(output.toByteArray(), bitmap.getWidth(), bitmap.getHeight());
                }
                if (!encoded && !output.overflow) throw new IOException("截图 JPEG 编码失败。");
            }
            throw new IOException("截图超过当前聊天的图片大小上限。");
        } catch (IOException failure) {
            checkActive();
            throw failure;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("截图已取消。", interrupted);
        } catch (RuntimeException failure) {
            checkActive();
            throw new IOException("截图读取失败。", failure);
        } finally {
            synchronized (this) {
                stopWatchdog();
                process = null;
            }
            if (child != null && child.isAlive()) child.destroyForcibly();
            if (bitmap != null) bitmap.recycle();
            if (png != null) Files.deleteIfExists(png.toPath());
        }
    }

    synchronized void cancel() {
        cancelled = true;
        stopWatchdog();
        if (process != null) process.destroyForcibly();
    }

    private synchronized void timeout() {
        timedOut = true;
        if (process != null) process.destroyForcibly();
    }

    private void stopWatchdog() {
        if (watchdog != null) { watchdog.cancel(); watchdog = null; }
    }

    private void checkActive() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("截图已取消。");
        if (timedOut) throw new IOException("截图超时（30 秒，包含 Root 授权与 5 秒等待）。");
    }

    private static void requireUnlocked(Context context) throws IOException {
        try {
            KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            if (keyguard == null) throw new IOException("无法确认手机已解锁，未采集截图。");
            if (keyguard.isDeviceLocked() || keyguard.isKeyguardLocked()) throw new IOException("手机处于锁屏状态，未采集截图。");
        } catch (RuntimeException failure) { throw new IOException("无法确认手机已解锁，未采集截图。", failure); }
    }

    /** Store only bounded binary PNG output; Android's decoder validates the image before use. */
    void copyPng(InputStream input, OutputStream output, int limit) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        byte[] prefix = new byte[PNG_PREFIX.length];
        byte[] end = new byte[PNG_END.length];
        int total = 0;
        for (int count; (count = input.read(buffer)) != -1;) {
            checkActive();
            if (count > limit - total) throw new IOException("系统截图超过允许的 PNG 大小。");
            int prefixCount = Math.min(count, prefix.length - Math.min(total, prefix.length));
            if (prefixCount > 0) System.arraycopy(buffer, 0, prefix, total, prefixCount);
            if (count >= end.length) System.arraycopy(buffer, count - end.length, end, 0, end.length);
            else {
                System.arraycopy(end, count, end, 0, end.length - count);
                System.arraycopy(buffer, 0, end, end.length - count, count);
            }
            output.write(buffer, 0, count);
            total += count;
        }
        checkActive();
        if (total < 45 || !Arrays.equals(prefix, PNG_PREFIX) || !Arrays.equals(end, PNG_END)) {
            throw new IOException("系统未返回完整 PNG 截图，可能未获得 Root 授权。");
        }
    }

    static int sampleSize(int width, int height) throws IOException {
        if (width <= 0 || height <= 0 || width > 32768 || height > 32768) throw new IOException("截图尺寸无效。");
        int sample = 1;
        while ((long) ((width + sample - 1) / sample) * ((height + sample - 1) / sample) > 8 * 1024 * 1024
                || Math.max((width + sample - 1) / sample, (height + sample - 1) / sample) > 4096) sample *= 2;
        return sample;
    }

    static int[] outputSize(int width, int height, int maxEdge) {
        double scale = Math.min(1.0, (double) maxEdge / Math.max(width, height));
        return new int[] {Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale))};
    }

    /** Discard excess encoder output instead of allowing a large in-memory JPEG allocation. */
    static final class BoundedBytes extends OutputStream {
        private final int limit;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean overflow;
        BoundedBytes(int limit) { this.limit = limit; }
        @Override public void write(int value) {
            if (bytes.size() < limit) bytes.write(value);
            else overflow = true;
        }
        @Override public void write(byte[] buffer, int offset, int length) {
            int keep = Math.min(length, limit - bytes.size());
            bytes.write(buffer, offset, keep);
            if (keep < length) overflow = true;
        }
        int size() { return bytes.size(); }
        byte[] toByteArray() { return bytes.toByteArray(); }
    }
}
