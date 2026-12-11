package local.ai.anywhere;

import android.app.Activity;
import android.content.Intent;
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
    private static final int CREATE_FILE = 6417;
    private final MainActivity app;
    private String pending = "", project = "";
    private JSONObject file;
    private String patchHash;
    private File staged;
    private int version;
    private Thread worker;
    private boolean choosing;

    ResultExports(MainActivity app) { this.app = app; }

    private void tell(String message) { Toast.makeText(app, message, Toast.LENGTH_SHORT).show(); }

    private boolean available() {
        if (worker == null && pending.isEmpty() && !choosing) return true;
        tell("正在处理上一份文件，请稍候");
        return false;
    }

    void cancel() {
        version++;
        if (worker != null) worker.interrupt();
        worker = null;
        pending = "";
        file = null;
        if (staged != null) staged.delete();
        staged = null;
    }

    void request(String origin, String account, String projectId, JSONObject task, JSONObject attachment) {
        if (!available()) return;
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

    void report(CommandLedger.Run run) {
        if (available()) stage("任务报告-" + run.at + ".md", "text/markdown", output -> {
            try (OutputStream out = new FileOutputStream(output)) { out.write(run.report().getBytes(StandardCharsets.UTF_8)); }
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
            stage("改动-" + hash.substring(0, Math.min(10, hash.length())) + ".patch", "text/plain", output -> {
                byte[] patch = data.getString("content").getBytes(StandardCharsets.UTF_8);
                if (!DeliveryTransfer.hex(MessageDigest.getInstance("SHA-256").digest(patch)).equals(hash))
                    throw new java.io.IOException("patch mismatch");
                try (OutputStream out = new FileOutputStream(output)) { out.write(patch); }
            });
        } else {
            String name = attachment.optString("name", "成果").replaceAll("[/\\\\\\p{Cntrl}]", "_");
            stage(name, "application/octet-stream", output -> DeliveryTransfer.download(origin, id, attachment, data, output));
        }
        return true;
    }

    private interface Prepare { void write(File output) throws Exception; }

    private void stage(String name, String mime, Prepare action) {
        final int token = version;
        worker = new Thread(() -> {
            File temp = null;
            try {
                temp = File.createTempFile("delivery-", ".tmp", app.getCacheDir());
                action.write(temp);
                final File verified = temp;
                app.runOnUiThread(() -> {
                    if (version != token) { verified.delete(); return; }
                    worker = null;
                    staged = verified;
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
                if (temp != null) temp.delete();
                app.runOnUiThread(() -> {
                    if (token == version) { worker = null; tell("文件获取或完整性校验失败，请重试"); }
                });
            }
        }, "delivery-verify");
        worker.start();
    }

    boolean result(int request, int result, Intent data) {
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
