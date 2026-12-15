package local.ai.anywhere;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.ProgressBar;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

final class AppUpdates {
    static final int SOURCE_PERMISSION = 2791, INSTALL = 2792;
    private static final long CHECK_INTERVAL = 12L * 60 * 60 * 1000;
    private final Activity activity;
    private final SharedPreferences prefs;
    private final Supplier<String> relayOrigin, account;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> task;
    private Download activeDownload;
    private AlertDialog dialog;
    private int generation;
    private boolean foreground, manual;
    private UpdateRelease pendingPrompt;
    private String pendingInstall = "";
    private String checkedOrigin, checkedAccount;

    AppUpdates(Activity activity, Supplier<String> relayOrigin, Supplier<String> account) {
        this.activity = activity;
        this.relayOrigin = relayOrigin;
        this.account = account;
        prefs = activity.getSharedPreferences("app-updates", Context.MODE_PRIVATE);
    }

    void resume() {
        foreground = true;
        if (task != null || dialog != null) return;
        if (!pendingInstall.isEmpty()) {
            String version = pendingInstall;
            pendingInstall = "";
            install(version);
        } else if (prefs.contains("permissionVersion")) {
            // The OS may recreate the activity while the user changes source permissions.
            result(SOURCE_PERMISSION, Activity.RESULT_CANCELED);
        } else if (pendingPrompt != null) {
            UpdateRelease release = pendingPrompt;
            pendingPrompt = null;
            offer(release);
        } else {
            long elapsed = System.currentTimeMillis() - prefs.getLong("lastCheck", 0);
            if (elapsed < 0 || elapsed >= CHECK_INTERVAL) check(false);
        }
    }

    void pause() { foreground = false; }

    static boolean matchesScope(String origin, String owner, String configuredOrigin, String activeAccount) {
        // An automatic foreground check can start before the initial login finishes.
        return origin.equals(configuredOrigin) && (owner.isEmpty() || owner.equals(activeAccount));
    }

    private boolean currentCheck() {
        if (checkedOrigin == null || matchesScope(checkedOrigin, checkedAccount, relayOrigin.get(), account.get())) return true;
        if (manual && foreground) message("更新已取消", "服务器或账号已切换，请重新检查应用更新。");
        return false;
    }

    void check(boolean requested) {
        String origin = relayOrigin.get();
        String owner = account.get();
        if (task != null && checkedOrigin != null && !matchesScope(checkedOrigin, checkedAccount, origin, owner)) cancel();
        if (task != null) {
            if (requested && !manual) {
                manual = true;
                progress("正在检查应用更新…");
            }
            return;
        }
        manual = requested;
        pendingPrompt = null;
        if (requested) progress("正在检查应用更新…");
        checkedOrigin = origin;
        checkedAccount = owner;
        prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
        run(() -> latest(origin), release -> {
            if (!currentCheck()) return;
            String installed = installedVersion();
            if (!release.newerThan(installed)) {
                if (manual && foreground) message("已是最新版本", "当前安装版本 " + installed);
            } else if (manual || !release.version.equals(prefs.getString("skipped", ""))) {
                if (foreground) offer(release);
                else pendingPrompt = release;
            }
        });
    }

    static UpdateRelease latest(String origin) throws Exception {
        // The app supplies only the configured HTTPS origin, never a session or pairing URL.
        if (origin.isEmpty() || CookieHandler.getDefault() != null) return githubLatest();
        ExecutorService readers = Executors.newFixedThreadPool(2);
        ExecutorCompletionService<UpdateRelease> results = new ExecutorCompletionService<>(readers);
        try {
            Future<UpdateRelease> official = results.submit(AppUpdates::githubLatest);
            results.submit(() -> UpdateRelease.fromRelay(
                    new JSONObject(metadata(origin + UpdateRelease.RELAY_PATH + "latest.json")), origin));
            UpdateRelease github = null, relay = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
            for (int i = 0; i < 2; i++) {
                // Give a reachable peer a chance to corroborate the release without waiting
                // for an unreachable host's full connection timeout.
                long remaining = deadline - System.nanoTime();
                if (github != null || relay != null) remaining = Math.min(remaining, TimeUnit.SECONDS.toNanos(1));
                Future<UpdateRelease> ready = results.poll(remaining, TimeUnit.NANOSECONDS);
                if (ready == null) break;
                try {
                    if (ready == official) github = ready.get();
                    else relay = ready.get();
                } catch (ExecutionException unavailable) {
                    // An unconfigured mirror must not prevent an official update, or vice versa.
                    if (!(unavailable.getCause() instanceof IOException)
                            && !(unavailable.getCause() instanceof org.json.JSONException)) throw unavailable;
                }
            }
            return UpdateRelease.select(github, relay);
        } finally { readers.shutdownNow(); }
    }

    private static UpdateRelease githubLatest() throws Exception {
        JSONObject latest = new JSONObject(metadata(UpdateRelease.LATEST));
        UpdateRelease best = UpdateRelease.parse(latest);
        if (best != null) return best;
        for (int page = 1; ; page++) {
            JSONArray releases = new JSONArray(metadata(UpdateRelease.LIST + "?per_page=30&page=" + page));
            best = UpdateRelease.newest(releases, best);
            if (releases.length() < 30) break;
        }
        if (best == null) throw new IOException("GitHub 尚未发布可用的 Android 正式版。");
        return best;
    }

    private static String metadata(String url) throws IOException {
        HttpsURLConnection connection = open(url, false, null, 0);
        try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int count;
            while ((count = stream.read(chunk)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("检查已取消。");
                if (bytes.size() + count > 4 * 1024 * 1024) throw new IOException("版本资料过大。");
                bytes.write(chunk, 0, count);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } finally { connection.disconnect(); }
    }

    private String installedVersion() {
        try { return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException impossible) { throw new IllegalStateException(impossible); }
    }

    private void offer(UpdateRelease release) {
        if (!currentCheck()) return;
        checkedAccount = account.get();
        show(new AlertDialog.Builder(activity).setTitle("更新 AI Anywhere")
                .setMessage("当前版本 " + installedVersion() + " → " + release.version
                        + String.format(Locale.ROOT, "\n安装包 %.1f MB · ", release.size / 1048576.0)
                        + (release.relayUrl == null ? "GitHub 正式版" : "本站加速 · GitHub 备用"))
                .setPositiveButton("下载更新", (d, w) -> download(release))
                .setNegativeButton("稍后", null)
                .setNeutralButton("忽略此版本", (d, w) -> {
                    if (currentCheck()) prefs.edit().putString("skipped", release.version).apply();
                }));
    }

    private void download(UpdateRelease release) {
        manual = true;
        if (!currentCheck()) return;
        checkedAccount = account.get();
        Download download = new Download(release, downloadProgress(release));
        activeDownload = download;
        run(() -> {
            File output = UpdateApkProvider.file(activity, release.version);
            File part = File.createTempFile("ai-update-", ".apk", activity.getCacheDir());
            try {
                download.transfer(part);
                download.check();
                verify(part, release.version);
                download.check();
                Files.move(part.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { part.delete(); }
            return release;
        }, result -> {
            if (foreground) install(result.version);
            else pendingInstall = result.version;
        });
    }

    interface DownloadProgress {
        void report(boolean github, long received);
        default void resuming(long received) {}
    }

    private DownloadProgress downloadProgress(UpdateRelease release) {
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        int side = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        bar.setPadding(side, 0, side, 0);
        bar.setMax(100);
        show(new AlertDialog.Builder(activity).setTitle("下载 AI Anywhere " + release.version)
                .setMessage("正在连接下载源…").setView(bar)
                .setNegativeButton("取消", (d, w) -> cancel()).setOnCancelListener(d -> cancel()));
        AlertDialog active = dialog;
        return new DownloadProgress() {
            public void report(boolean github, long received) {
                update(received, downloadStatus(github, received, release.size));
            }
            public void resuming(long received) {
                update(received, "连接中断，正在从本站续传 · " + (100 * received / release.size) + "%");
            }
            private void update(long received, String text) {
                activity.runOnUiThread(() -> {
                    if (dialog != active || !active.isShowing()) return;
                    bar.setProgress((int) (100 * received / release.size));
                    active.setMessage(text);
                });
            }
        };
    }

    static String downloadStatus(boolean github, long received, long total) {
        if (received == 0) return github ? "正在连接 GitHub…" : "正在连接本站…";
        if (received == total) return "下载完成，正在校验安装包签名…";
        return String.format(Locale.ROOT, "%s · %d%%\n%.1f / %.1f MB",
                github ? "GitHub" : "本站", 100 * received / total, received / 1048576.0, total / 1048576.0);
    }

    static void transfer(UpdateRelease release, File part, DownloadProgress progress) throws Exception {
        new Download(release, progress).transfer(part);
    }

    static final class Download {
        private final UpdateRelease release;
        private final DownloadProgress progress;
        private volatile boolean cancelled;
        private volatile HttpsURLConnection connection;

        Download(UpdateRelease release, DownloadProgress progress) {
            this.release = release;
            this.progress = progress;
        }

        void cancel() {
            cancelled = true;
            HttpsURLConnection current = connection;
            if (current != null) new Thread(current::disconnect, "update-close").start();
        }

        void check() throws IOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("下载已取消。");
        }

        void transfer(File part) throws Exception {
            if (release.relayUrl != null && CookieHandler.getDefault() == null) {
                try {
                    long received = fetchApk(part, false, 0);
                    if (received < release.size) fetchApk(part, false, received);
                    return;
                } catch (IOException unavailable) {
                    check();
                    // Never splice a failed mirror response into a GitHub download.
                }
            }
            fetchApk(part, true, 0);
        }

        // Only the first mirror response can yield a partial count for a single retry.
        private long fetchApk(File part, boolean github, long offset) throws Exception {
            check();
            if (offset == 0) progress.report(github, 0);
            else progress.resuming(offset);
            boolean canResume = !github && offset == 0;
            byte[] buffer = new byte[32768];
            HttpsURLConnection source = open(github ? release.url : release.relayUrl, github, this, offset);
            try {
                boolean append = offset > 0 && source.getResponseCode() == 206;
                MessageDigest hash = MessageDigest.getInstance("SHA-256");
                int count;
                if (append) {
                    String expected = "bytes " + offset + "-" + (release.size - 1) + "/" + release.size;
                    if (part.length() != offset || !expected.equals(source.getHeaderField("Content-Range")))
                        throw new IOException("安装包续传位置不匹配。");
                    try (InputStream prefix = new FileInputStream(part)) {
                        while ((count = prefix.read(buffer)) != -1) {
                            check();
                            hash.update(buffer, 0, count);
                        }
                    }
                } else if (offset > 0) {
                    // A 200 response ignores Range or has a different ETag. Start over.
                    progress.report(github, 0);
                }
                long bytes = append ? offset : 0;
                long lastPercent = append ? 100 * offset / release.size : -1;
                try (InputStream stream = source.getInputStream(); FileOutputStream dest = new FileOutputStream(part, append)) {
                    while (true) {
                        check();
                        try { count = stream.read(buffer); }
                        catch (IOException dropped) {
                            if (!canResume || bytes == 0 || bytes >= release.size) throw dropped;
                            break;
                        }
                        if (count == -1) break;
                        bytes += count;
                        if (bytes > release.size) throw new IOException("安装包大小与发布记录不符。");
                        dest.write(buffer, 0, count);
                        hash.update(buffer, 0, count);
                        long percent = 100 * bytes / release.size;
                        if (percent != lastPercent && bytes < release.size) {
                            progress.report(github, bytes);
                            lastPercent = percent;
                        }
                    }
                }
                check();
                if (bytes != release.size) {
                    if (canResume && bytes > 0) return bytes;
                    throw new IOException("安装包下载不完整，请重试。");
                }
                StringBuilder digest = new StringBuilder("sha256:");
                for (byte b : hash.digest()) digest.append(String.format(Locale.ROOT, "%02x", b & 255));
                if (!release.digest.isEmpty() && !digest.toString().equalsIgnoreCase(release.digest))
                    throw new IOException("安装包 SHA-256 摘要与发布记录不一致。");
                progress.report(github, bytes);
                return bytes;
            } finally {
                connection = null;
                source.disconnect();
            }
        }
    }

    private void install(String version) {
        if (!currentCheck()) return;
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                prefs.edit().putString("permissionVersion", version).apply();
                activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())), SOURCE_PERMISSION);
                return;
            }
            Uri uri = new Uri.Builder().scheme("content").authority(activity.getPackageName() + ".updates")
                    .appendPath("apk").appendPath(version).build();
            Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true);
            activity.startActivityForResult(intent, INSTALL);
        } catch (RuntimeException e) {
            prefs.edit().remove("permissionVersion").apply();
            message("未能打开系统安装程序", "请检查系统是否允许安装应用后重试。");
        }
    }

    boolean result(int request, int result) {
        if (request == INSTALL) {
            if (result != Activity.RESULT_OK) Toast.makeText(activity, "更新未安装，当前版本可继续使用", Toast.LENGTH_LONG).show();
            return true;
        }
        if (request != SOURCE_PERMISSION) return false;
        String version = prefs.getString("permissionVersion", "");
        prefs.edit().remove("permissionVersion").apply();
        if (version.isEmpty()) return true;
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            message("尚未允许安装", "需要更新时，可从「更多操作 → 检查应用更新」重试。");
            return true;
        }
        manual = true;
        run(() -> {
            verify(UpdateApkProvider.file(activity, version), version);
            return version;
        }, verified -> { if (foreground) install(verified); else pendingInstall = verified; });
        return true;
    }

    private void verify(File file, String version) throws Exception {
        PackageManager pm = activity.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo local = pm.getPackageInfo(activity.getPackageName(), flags);
        PackageInfo apk = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        if (apk == null) throw new IOException("无法读取更新安装包，请重新下载。");
        UpdateRelease.verifyArchive(version, local.packageName, apk.packageName, apk.versionName,
                Build.VERSION.SDK_INT >= 28 ? local.getLongVersionCode() : local.versionCode,
                Build.VERSION.SDK_INT >= 28 ? apk.getLongVersionCode() : apk.versionCode, signers(local), signers(apk));
    }

    private static Set<Signature> signers(PackageInfo info) {
        Signature[] values = Build.VERSION.SDK_INT >= 28
                ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
        return values == null ? Collections.emptySet() : new HashSet<>(Arrays.asList(values));
    }

    private static HttpsURLConnection open(String address, boolean githubDownload, Download download, long offset) throws IOException {
        URL url = new URL(address);
        if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null || url.getRef() != null
                || (url.getQuery() != null && !address.startsWith(UpdateRelease.LIST + "?")))
            throw new IOException("更新地址无效。");
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("更新已取消。");
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "AI-Anywhere-Android");
            try {
                if (download != null) {
                    download.connection = conn;
                    download.check();
                    conn.setRequestProperty("Accept-Encoding", "identity");
                    if (offset > 0) {
                        conn.setRequestProperty("Range", "bytes=" + offset + "-");
                        conn.setRequestProperty("If-Range", "\"" + download.release.digest.substring(7).toLowerCase(Locale.ROOT) + "\"");
                    }
                }
                int code = conn.getResponseCode();
                if (code == 200 || (code == 206 && offset > 0)) return conn;
                String location = conn.getHeaderField("Location");
                if (code < 300 || code >= 400 || !githubDownload || location == null)
                    throw new IOException("更新请求失败（HTTP " + code + "），请稍后重试。");
                url = new URL(url, location);
                if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null
                        || (url.getPort() != -1 && url.getPort() != 443) || !(url.getHost().equals("github.com")
                        || url.getHost().endsWith(".githubusercontent.com")))
                    throw new IOException("GitHub 返回了不支持的下载地址。");
            } catch (IOException e) { conn.disconnect(); throw e; }
            conn.disconnect();
        }
        throw new IOException("安装包下载重定向次数过多。");
    }

    private <T> void run(Callable<T> job, Consumer<T> done) {
        int token = ++generation;
        task = worker.submit(() -> {
            try {
                T value = job.call();
                activity.runOnUiThread(() -> { if (finish(token)) done.accept(value); });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (finish(token) && manual && foreground) message("无法完成更新",
                            e.getMessage() == null ? "请检查网络后重试。" : e.getMessage());
                });
            }
        });
    }

    private boolean finish(int token) {
        if (token != generation || activity.isDestroyed() || activity.isFinishing()) return false;
        activeDownload = null;
        task = null;
        if (dialog != null) dialog.dismiss();
        return true;
    }

    private void cancel() {
        generation++;
        if (activeDownload != null) activeDownload.cancel();
        activeDownload = null;
        if (task != null) task.cancel(true);
        task = null;
    }

    private void show(AlertDialog.Builder builder) {
        if (dialog != null) dialog.dismiss();
        AlertDialog next = builder.create();
        dialog = next;
        next.setOnDismissListener(d -> { if (dialog == next) dialog = null; });
        next.show();
    }

    private void progress(String text) {
        show(new AlertDialog.Builder(activity).setTitle("应用更新").setMessage(text)
                .setNegativeButton("取消", (d, w) -> cancel()).setOnCancelListener(d -> cancel()));
    }

    private void message(String title, String text) {
        show(new AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("知道了", null));
    }

    void close() {
        cancel();
        worker.shutdownNow();
        if (dialog != null) dialog.dismiss();
    }
}
