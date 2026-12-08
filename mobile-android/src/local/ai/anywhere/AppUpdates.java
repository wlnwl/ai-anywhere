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
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

final class AppUpdates {
    static final int SOURCE_PERMISSION = 2791, INSTALL = 2792;
    private static final long CHECK_INTERVAL = 12L * 60 * 60 * 1000;
    private final Activity activity;
    private final SharedPreferences prefs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> task;
    private AlertDialog dialog;
    private int generation;
    private boolean foreground, manual;
    private UpdateRelease pendingPrompt;
    private String pendingInstall = "";

    AppUpdates(Activity activity) {
        this.activity = activity;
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

    void check(boolean requested) {
        if (task != null) {
            if (requested && !manual) {
                manual = true;
                progress("正在检查 GitHub 正式版…");
            }
            return;
        }
        manual = requested;
        pendingPrompt = null;
        if (requested) progress("正在检查 GitHub 正式版…");
        prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
        run(AppUpdates::latest, release -> {
            String installed = installedVersion();
            if (!release.newerThan(installed)) {
                if (manual && foreground) message("已是最新版本", "当前安装版本 " + installed);
            } else if (manual || !release.version.equals(prefs.getString("skipped", ""))) {
                if (foreground) offer(release);
                else pendingPrompt = release;
            }
        });
    }

    private static UpdateRelease latest() throws Exception {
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
        HttpsURLConnection connection = open(url, false);
        try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int count;
            while ((count = stream.read(chunk)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("检查已取消。");
                if (bytes.size() + count > 4 * 1024 * 1024) throw new IOException("GitHub 返回的版本资料过大。");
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
        show(new AlertDialog.Builder(activity).setTitle("更新 AI Anywhere")
                .setMessage("当前版本 " + installedVersion() + " → " + release.version
                        + String.format(Locale.ROOT, "\n安装包 %.1f MB · GitHub 正式版", release.size / 1048576.0))
                .setPositiveButton("下载更新", (d, w) -> download(release))
                .setNegativeButton("稍后", null)
                .setNeutralButton("忽略此版本", (d, w) -> prefs.edit().putString("skipped", release.version).apply()));
    }

    private void download(UpdateRelease release) {
        manual = true;
        progress("正在下载安装包并校验签名…");
        run(() -> {
            File output = UpdateApkProvider.file(activity, release.version);
            File part = File.createTempFile("ai-update-", ".apk", activity.getCacheDir());
            try {
                HttpsURLConnection connection = open(release.url, true);
                try (InputStream stream = connection.getInputStream(); FileOutputStream dest = new FileOutputStream(part)) {
                    MessageDigest hash = MessageDigest.getInstance("SHA-256");
                    byte[] buffer = new byte[32768];
                    long bytes = 0;
                    int count;
                    while ((count = stream.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("下载已取消。");
                        bytes += count;
                        if (bytes > release.size) throw new IOException("安装包大小与 GitHub 发布记录不符。");
                        dest.write(buffer, 0, count);
                        hash.update(buffer, 0, count);
                    }
                    if (bytes != release.size) throw new IOException("安装包下载不完整，请重试。");
                    StringBuilder digest = new StringBuilder("sha256:");
                    for (byte b : hash.digest()) digest.append(String.format(Locale.ROOT, "%02x", b & 255));
                    if (!release.digest.isEmpty() && !digest.toString().equalsIgnoreCase(release.digest))
                        throw new IOException("安装包 SHA-256 摘要与 GitHub 发布记录不一致。");
                } finally { connection.disconnect(); }
                verify(part, release.version);
                Files.move(part.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { part.delete(); }
            return release;
        }, result -> {
            if (foreground) install(result.version);
            else pendingInstall = result.version;
        });
    }

    private void install(String version) {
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

    private static HttpsURLConnection open(String address, boolean download) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects <= 5; redirects++) {
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "AI-Anywhere-Android");
            try {
                int code = conn.getResponseCode();
                if (code == 200) return conn;
                String location = conn.getHeaderField("Location");
                if (code < 300 || code >= 400 || !download || location == null)
                    throw new IOException("GitHub 请求失败（HTTP " + code + "），请稍后重试。");
                url = new URL(url, location);
                if (!"https".equals(url.getProtocol()) || !(url.getHost().equals("github.com")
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
        task = null;
        if (dialog != null) dialog.dismiss();
        return true;
    }

    private void cancel() {
        generation++;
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
