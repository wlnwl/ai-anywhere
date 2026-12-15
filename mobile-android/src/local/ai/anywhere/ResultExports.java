package local.ai.anywhere;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.provider.Settings;
import android.net.Uri;
import android.widget.Toast;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/** Single export in flight. The grant stays in memory and never enters an intent or report. */
final class ResultExports {
    private static final int CREATE_FILE = 6417, INSTALL = 6418, INSTALL_PERMISSION = 6419;
    private static final long CACHE_TTL_MS = 24L * 60 * 60 * 1000;
    private final MainActivity app;
    private String pending = "", project = "";
    private JSONObject file;
    private String patchHash;
    private File staged;
    private int version;
    private Thread worker;
    private boolean choosing, install;
    private DialogUi.Sheet offer;
    private String account = "";

    ResultExports(MainActivity app) { this.app = app; }

    private void tell(String message) { Toast.makeText(app, message, Toast.LENGTH_SHORT).show(); }

    private boolean available() {
        if (worker == null && pending.isEmpty() && !choosing && staged == null) return true;
        tell("正在处理上一份文件，请稍候");
        return false;
    }

    void cancel() {
        version++;
        if (offer != null) { DialogUi.Sheet current = offer; offer = null; current.dismiss(); }
        if (worker != null) worker.interrupt();
        worker = null;
        pending = "";
        file = null;
        if (staged != null) staged.delete();
        staged = null;
    }

    void request(String origin, String account, String projectId, JSONObject task, JSONObject attachment) {
        request(origin, account, projectId, task, attachment, false);
    }

    void request(String origin, String account, String projectId, JSONObject task, JSONObject attachment, boolean installApk) {
        if (!available()) return;
        this.account = account;
        install = installApk;
        project = projectId;
        file = attachment;
        patchHash = task.optString("worktreePatchHash");
        String action = file == null ? "collab.taskPatch" : "collab.roomAttachmentGrant";
        pending = UUID.randomUUID().toString();
        app.js("researchRequest(" + JSONObject.quote(action) + ",{projectId:" + JSONObject.quote(project)
                + ",taskId:" + JSONObject.quote(task.optString("id")) + "}," + JSONObject.quote(pending) + ","
                + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
        tell(file == null ? "正在读取补丁…" : "正在下载并验证文件…");
    }

    void report(CommandLedger.Run run, boolean deliveryOnly) {
        if (available()) stage("任务报告-" + run.at + ".md", "text/markdown", null, false, output -> {
            try (OutputStream out = new FileOutputStream(output)) { out.write(run.report(deliveryOnly).getBytes(StandardCharsets.UTF_8)); }
        });
    }

    boolean event(JSONObject event, String origin) {
        if (pending.isEmpty() || !pending.equals(event.optString("requestId"))) return false;
        pending = "";
        final JSONObject data = event.optJSONObject("data");
        if (!event.optBoolean("ok") || data == null) { tell("无法读取成果，请刷新后重试"); return true; }
        final JSONObject attachment = file;
        final String id = project, hash = patchHash;
        if (attachment == null) {
            stage("改动-" + hash.substring(0, Math.min(10, hash.length())) + ".patch", "text/plain", null, false, output -> {
                byte[] patch = data.getString("content").getBytes(StandardCharsets.UTF_8);
                if (!DeliveryTransfer.hex(MessageDigest.getInstance("SHA-256").digest(patch)).equals(hash))
                    throw new java.io.IOException("patch mismatch");
                try (OutputStream out = new FileOutputStream(output)) { out.write(patch); }
            });
        } else {
            String name = attachment.optString("name", "成果").replaceAll("[/\\\\\\p{Cntrl}]", "_");
            try {
                File partial = DeliveryTransfer.partial(app.getCacheDir(), origin, account, id, attachment);
                String mime = isApk(name) ? UpdateApkProvider.TYPE : "application/octet-stream";
                stage(name, mime, partial, install && isApk(name),
                        output -> DeliveryTransfer.download(origin, id, attachment, data, output));
            } catch (Exception invalid) { tell("文件记录无效，请刷新后重试"); }
        }
        return true;
    }

    private interface Prepare { void write(File output) throws Exception; }

    static boolean isApk(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk");
    }

    private void stage(String name, String mime, File partial, boolean installApk, Prepare action) {
        final int token = version;
        worker = new Thread(() -> {
            File temp = null;
            try {
                File[] cached = app.getCacheDir().listFiles();
                if (cached != null) for (File f : cached) {
                    if (f.getName().startsWith("delivery-") && f.lastModified() < System.currentTimeMillis() - CACHE_TTL_MS) f.delete();
                }
                temp = partial != null ? partial : File.createTempFile("delivery-", ".tmp", app.getCacheDir());
                action.write(temp);
                // Private, unguessable, verified file. The installer never sees the resumable sidecar.
                if (partial != null) {
                    String nonce = DeliveryTransfer.hex(MessageDigest.getInstance("SHA-256")
                            .digest(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
                    File complete = installApk ? UpdateApkProvider.delivery(app, nonce)
                            : new File(app.getCacheDir(), "delivery-" + nonce + ".tmp");
                    if (!temp.renameTo(complete)) throw new java.io.IOException("stage failed");
                    temp = complete;
                }
                final File verified = temp;
                final PackageInfo info = installApk ? app.getPackageManager().getPackageArchiveInfo(verified.getPath(), 0) : null;
                app.runOnUiThread(() -> {
                    if (version != token) { verified.delete(); return; }
                    worker = null;
                    staged = verified;
                    if (installApk) { offerInstall(name, info); return; }
                    try {
                        choosing = true;
                        app.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), CREATE_FILE);
                    } catch (RuntimeException e) {
                        choosing = false;
                        cancel();
                        tell("无法打开文件保存器");
                    }
                });
            } catch (Exception failure) {
                boolean interrupted = partial != null && partial.equals(temp) && partial.length() > 0;
                if (temp != null && !interrupted) temp.delete();
                app.runOnUiThread(() -> {
                    if (token == version) { worker = null; tell(interrupted ? "已保存下载进度，点同一文件即可续传" : "文件获取或完整性校验失败，请重试"); }
                });
            }
        }, "delivery-verify");
        worker.start();
    }

    private void offerInstall(String name, PackageInfo info) {
        if (!app.foreground || info == null || info.packageName == null || info.packageName.equals(app.getPackageName())) {
            cancel();
            tell(!app.foreground ? "返回成果中心后请重新点安装" : "无效安装包，或请通过应用内更新安装 AI Anywhere");
            return;
        }
        DialogUi.Sheet sheet = app.popupUi.create("已校验文件完整性", "安装项目成果",
                name + "\n" + info.packageName + (info.versionName == null ? "" : " · " + info.versionName) + "\n仅安装来自可信项目的应用。");
        offer = sheet;
        sheet.setPrimary("打开系统安装", () -> {
            offer = null;
            sheet.dismiss();
            installVerified();
        });
        sheet.setSecondary("取消", sheet::dismiss);
        sheet.dialog.setOnDismissListener(d -> { if (offer == sheet) { offer = null; cancel(); } });
        sheet.show();
    }

    private void installVerified() {
        try {
            choosing = true;
            if (!app.getPackageManager().canRequestPackageInstalls()) {
                app.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + app.getPackageName())), INSTALL_PERMISSION);
                return;
            }
            String id = staged.getName().substring("delivery-".length(), "delivery-".length() + 64);
            Uri uri = new Uri.Builder().scheme("content").authority(app.getPackageName() + ".updates")
                    .appendPath("delivery").appendPath(id).build();
            app.startActivityForResult(new Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT, true), INSTALL);
        } catch (RuntimeException e) {
            choosing = false;
            cancel();
            tell("无法打开系统安装程序，请下载后安装");
        }
    }

    boolean result(int request, int result, Intent data) {
        if (request == INSTALL_PERMISSION || request == INSTALL) {
            choosing = false;
            if (staged == null) return true;
            if (request == INSTALL_PERMISSION && app.getPackageManager().canRequestPackageInstalls()) installVerified();
            else {
                cancel();
                tell(request == INSTALL && result == Activity.RESULT_OK ? "已安装" : "未完成安装");
            }
            return true;
        }
        if (request != CREATE_FILE) return false;
        choosing = false;
        Uri destination = data == null ? null : data.getData();
        if (staged == null) return true;
        if (result != Activity.RESULT_OK || destination == null || !"content".equals(destination.getScheme())) {
            cancel();
            return true;
        }
        final File source = staged;
        staged = null;
        final int token = version;
        worker = new Thread(() -> {
            boolean saved = false;
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = app.getContentResolver().openOutputStream(destination, "wt")) {
                if (out != null) {
                    DeliveryTransfer.copy(in, out, source.length(), null);
                    saved = true;
                }
            } catch (Exception e) { saved = false; }
            finally { source.delete(); }
            final boolean ok = saved;
            app.runOnUiThread(() -> {
                if (version == token) { worker = null; tell(ok ? "已保存到选定位置" : "未能保存文件，请重试"); }
            });
        }, "delivery-save");
        worker.start();
        return true;
    }
}
