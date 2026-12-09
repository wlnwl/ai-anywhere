package local.ai.anywhere;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

final class ImageComposer {
    static final int PICK = 114;
    final MainActivity activity;
    final LinearLayout chip;
    final ImageView thumb;
    final TextView label;
    final Button remove, append;
    String pickerScope;
    private String scope = "", progress = "", caption = "", sourceDraft = "";
    private String rejectedRequest = "", uploadedDocumentText = "";
    private boolean desktopBusy;
    private int revision;
    private boolean loading;
    private volatile String upload = "";
    private volatile ChatImage image;
    private Bitmap thumbnail;
    private final Map<String,String> turns = new HashMap<>();

    ImageComposer(MainActivity activity) {
        this.activity = activity;
        chip = new LinearLayout(activity);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        thumb = new ImageView(activity);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        chip.addView(thumb, activity.dp(36), activity.dp(36));
        label = new TextView(activity);
        label.setPadding(activity.dp(8), 0, 0, 0);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        chip.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        append = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        append.setText("追加到电脑会话");
        append.setOnClickListener(v -> appendToDesktop());
        append.setVisibility(View.GONE);
        chip.addView(append);
        remove = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        remove.setText("×"); remove.setContentDescription("移除附件"); remove.setOnClickListener(v -> remove());
        chip.addView(remove, activity.dp(44), activity.dp(44));
        chip.setOnClickListener(v -> pick());
        chip.setVisibility(View.GONE);
    }

    boolean selected() { return image != null; }
    boolean busy() { return loading || !upload.isEmpty() || (image != null && !image.turnRequest.isEmpty()); }

    private String scopeKey() {
        String owner = activity.composerScope();
        return owner.isEmpty() ? "" : "image-draft:" + owner;
    }

    void bind() {
        String next = scopeKey();
        if (next.equals(scope)) return;
        scope = next;
        desktopBusy = false; rejectedRequest = ""; uploadedDocumentText = "";
        ++revision;
        upload = ""; loading = false; progress = ""; thumbnail = null;
        image = ChatImage.read(activity.getFilesDir(), activity.prefs.getString(scope, null));
        if (image != null) {
            final ChatImage stored = image;
            final int version = revision;
            new Thread(() -> {
                Bitmap bitmap = stored.thumbnail();
                activity.runOnUiThread(() -> {
                    if (revision == version && image == stored && !activity.isDestroyed()) { thumbnail = bitmap; render(); }
                });
            }, "image-draft-preview").start();
        }
        render();
    }

    void pick() {
        bind();
        if (scope.isEmpty()) { activity.notice("请先连接并选择会话，再添加附件"); return; }
        if (image != null && !image.turnRequest.isEmpty()) { activity.notice("上一条附件消息送达待核实"); return; }
        pickerScope = scope;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try { activity.startActivityForResult(pick, PICK); }
        catch (ActivityNotFoundException missing) { activity.notice("未找到系统文件选择器"); }
    }

    void result(int result, Intent data) {
        bind();
        boolean same = scope.equals(pickerScope);
        pickerScope = null;
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || uri == null || !same) return;
        upload = ""; loading = true; progress = "正在读取附件…"; render();
        final int version = ++revision;
        new Thread(() -> {
            try {
                ChatImage imported = ChatImage.importFrom(activity.getContentResolver(), activity.getFilesDir(), uri);
                Bitmap bitmap = imported.thumbnail();
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed() || version != revision) { imported.file.delete(); return; }
                    ChatImage old = image;
                    desktopBusy = false; rejectedRequest = ""; uploadedDocumentText = "";
                    image = imported; thumbnail = bitmap; loading = false; progress = "";
                    persist(); render();
                    if (old != null) old.file.delete();
                });
            } catch (IOException | RuntimeException error) {
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed() || version != revision) return;
                    loading = false; progress = ""; render(); activity.notice("附件未添加：" +
                            (error instanceof IOException ? error.getMessage() : "无法读取所选文件"));
                });
            }
        }, "image-draft-import").start();
    }

    private void persist() {
        if (image == null) activity.prefs.edit().remove(scope).apply();
        else activity.prefs.edit().putString(scope, image.json()).apply();
    }

    void render() {
        append.setVisibility(desktopBusy && !busy() && activity.canAppendToDesktop() ? View.VISIBLE : View.GONE);
        chip.setVisibility(image == null && !loading ? View.GONE : View.VISIBLE);
        thumb.setImageBitmap(thumbnail);
        thumb.setVisibility(image != null && image.document ? View.GONE : View.VISIBLE);
        label.setText((image == null ? "" : image.name) + (progress.isEmpty() ?
                (image != null && !image.turnRequest.isEmpty() ? "\n送达待核实" : "") : "\n" + progress));
        remove.setEnabled(image == null || image.turnRequest.isEmpty() || !activity.pending.containsKey(image.turnRequest));
        activity.updateSendEnabled();
    }

    private void remove() {
        if (image != null && !image.turnRequest.isEmpty()) {
            new AlertDialog.Builder(activity).setMessage("这条消息可能已送达。移除本机附件草稿？")
                    .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> clear()).show();
        } else clear();
    }

    private void clear() {
        desktopBusy = false; rejectedRequest = ""; uploadedDocumentText = "";
        ++revision; upload = ""; loading = false; progress = ""; thumbnail = null;
        ChatImage old = image;
        image = null; persist(); render();
        if (old != null) old.file.delete();
    }

    void send(String text) throws JSONException {
        if (busy() || image == null) return;
        desktopBusy = false;
        sourceDraft = activity.draft.getText().toString().trim();
        caption = text.isEmpty() ? (image.document ? "请查看这个文件。" : "请查看这张图片。") : text;
        JSONObject meta = new JSONObject().put("name", image.name).put("size", image.file.length()).put("mimeType", image.mime);
        if (image.document) meta.put("caption", caption);
        if (thumbnail != null) meta.put("preview", ChatImage.previewMetadata(thumbnail));
        progress = image.document ? "正在上传文件…" : "正在上传图片…";
        upload = java.util.UUID.randomUUID().toString();
        if (activity.call(image.document ? "attachment.file.upload" : "attachment.upload", meta, upload) == null) upload = "";
        render();
    }

    // Called from WebView's bridge thread. It can read only this in-flight upload.
    String chunk(String requestId, int offset) {
        ChatImage current = image;
        if (current == null || requestId.isEmpty() || !requestId.equals(upload)) return "";
        try { return current.chunk(offset); } catch (IOException error) { return ""; }
    }

    void progress(String id, int percent) {
        if (!id.equals(upload) || image == null) return;
        progress = percent >= 100 ? "已传输，等待电脑确认…" : "正在上传 " + percent + "%";
        render();
    }

    void uploadFailed(String id, String error) {
        if (!id.equals(upload)) return;
        upload = ""; progress = "上传失败，重新发送可重试 · " + ("file_upload_unsupported".equals(error) ? "请更新电脑连接器以支持文件上传" : error); render();
    }

    void interrupted() {
        if (upload.isEmpty()) return;
        upload = ""; progress = "上传中断，重新发送可重试"; render();
    }

    void uploaded(String id, boolean ok, JSONObject data, String error) throws JSONException {
        if (!id.equals(upload) || image == null) return;
        upload = "";
        if (!ok || data == null || data.optString("path").isEmpty() || data.optLong("size", -1) != image.file.length()
                || (image.document && data.optString("turnText").isEmpty())) {
            progress = "上传失败，重新发送可重试" + (error.isEmpty() ? "" : " · " + error);
            render(); return;
        }
        String currentText = activity.draft.getText().toString().trim();
        if (!currentText.equals(sourceDraft)) {
            progress = "文字已更新，请重新确认发送"; render(); return;
        }
        image.path = data.getString("path");
        image.documentReceipt = image.document ? data.getString("visibleText") : "";
        uploadedDocumentText = image.document ? data.getString("turnText") : "";
        JSONObject input = new JSONObject();
        if (!image.document) {
            JSONObject reference = new JSONObject().put("path", image.path);
            if (activity.supportsChatImage()) input.put("image", reference);
            else input.put("imageReference", reference.put("name", data.optString("name", image.name)));
        }
        submitUpload(image.document ? uploadedDocumentText : caption,
                image.document ? image.documentReceipt : caption, input);
    }

    private void appendToDesktop() {
        if (!desktopBusy || image == null || busy() || !scope.equals(scopeKey()) || !activity.canAppendToDesktop()) return;
        if (!sourceDraft.equals(activity.draft.getText().toString().trim())) {
            activity.notice("文字已修改，请点发送以使用新草稿"); return;
        }
        if (activity.hasPendingSend() || activity.models.isUpdating()) {
            activity.notice("正在确认上一项操作，请稍候"); return;
        }
        // Desktop owns the writer. Its text tool can pass the already uploaded path to that chat.
        String visible = image.document ? image.documentReceipt : caption + "\n\n请用看图工具打开图片：\n" + image.path;
        try {
            submitUpload(image.document ? uploadedDocumentText : visible, visible, new JSONObject().put("delivery", "desktop_tool"));
            if (!image.document && !image.turnRequest.isEmpty()) { image.documentReceipt = visible; persist(); }
        } catch (JSONException error) { activity.notice("追加请求未发出，附件已保留"); }
    }

    private void submitUpload(String wire, String visible, JSONObject input) throws JSONException {
        String turn = activity.sendAttachmentTurn(wire, visible, input);
        if (turn == null) { progress = "电脑已断开，草稿已保留"; render(); return; }
        activity.sends.discardRejected(rejectedRequest);
        desktopBusy = false; rejectedRequest = "";
        image.turnRequest = turn; turns.put(turn, scope);
        persist(); progress = "正在发送附件消息…"; render();
    }

    boolean ownsTurn(String id) { return turns.containsKey(id); }

    void turnResult(String id, boolean ok, boolean uncertain, String reason, boolean rejectedAsBusy) {
        String key = turns.remove(id);
        if (key == null) return;
        ChatImage stored = scope.equals(key) ? image : ChatImage.read(activity.getFilesDir(), activity.prefs.getString(key, null));
        if (stored == null || !id.equals(stored.turnRequest)) return;
        if (ok) {
            if (scope.equals(key)) clear();
            else { activity.prefs.edit().remove(key).apply(); stored.file.delete(); }
        } else {
            if (!uncertain) stored.turnRequest = "";
            activity.prefs.edit().putString(key, stored.json()).apply();
            if (scope.equals(key)) {
                desktopBusy = rejectedAsBusy;
                rejectedRequest = uncertain ? "" : id;
                progress = uncertain ? "送达待核实，请先同步会话记录" : reason;
                render();
            }
        }
    }

    void reconcile(java.util.List<ConversationHistory.Message> rows) {
        if (image == null || image.turnRequest.isEmpty()) return;
        if (activity.sends.isConfirmed(image.turnRequest, activity.selectedDeviceId, activity.thread)) {
            turns.remove(image.turnRequest); clear(); return;
        }
        // After an app restart only the original upload path/receipt remains.
        for (ConversationHistory.Message row : rows) {
            if ("user".equals(row.kind) && !image.path.isEmpty()
                    && ((!image.documentReceipt.isEmpty() && row.text.equals(image.documentReceipt))
                        || (!image.document && image.path.equals(row.imagePath)))) {
                turns.remove(image.turnRequest); clear(); return;
            }
        }
    }
}
