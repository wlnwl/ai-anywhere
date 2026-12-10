package local.ai.anywhere;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.Toast;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One capture in an active user-initiated diagnostic. Keep the JPEG in memory until handled. */
final class DiagnosticScreenshot {
    private final MainActivity activity;
    final String scope;
    private final BooleanSupplier current;
    private final Consumer<String> status;
    private final String agentModel;
    private final Consumer<LocalAgentImage.Image> acceptAgentImage;
    private final DiagnosticCapture capture = new DiagnosticCapture();
    private DialogUi.Sheet sheet;
    private boolean closed;
    private boolean automaticCapture;
    private volatile boolean automaticUpload;
    private volatile String upload = "";
    private volatile byte[] jpeg;
    private final Runnable deadline = () -> finish("截图等待超时，本次没有发送图像。");

    DiagnosticScreenshot(MainActivity activity, String scope, BooleanSupplier current, Consumer<String> status) {
        this(activity, scope, current, status, null, null);
    }

    DiagnosticScreenshot(MainActivity activity, String scope, BooleanSupplier current, Consumer<String> status,
                         String agentModel, Consumer<LocalAgentImage.Image> acceptAgentImage) {
        this.activity = activity;
        this.scope = scope;
        this.current = current;
        this.status = status;
        this.agentModel = agentModel;
        this.acceptAgentImage = acceptAgentImage;
    }

    void request() {
        if (closed || !current.getAsBoolean() || !activity.foreground) { cancel(); return; }
        activity.syncHandler.postDelayed(deadline, 120000);
        boolean local = acceptAgentImage != null;
        if (!local && activity.remembersDiagnosticRoot()) { startCapture(); return; }
        sheet = activity.popupUi.create(local ? "手机 Agent" : "手机诊断", "允许本次 Root 截图？", local
                ? "Root 授权后有 5 秒切到要查看的页面。回到对话预览截图，再决定是否发给 " + agentModel + "。"
                : "Root 授权通过后有 5 秒切到要检查的页面。只截一张；返回此聊天可以先看图，再决定是否交给当前 Agent。未勾选下方选项时，只允许本次截图。");
        sheet.content.addView(activity.popupUi.label("/system/bin/screencap -p"));
        CheckBox remember = local ? null : activity.diagnosticRememberChoice();
        if (remember != null) sheet.content.addView(remember);
        sheet.setPrimary("允许本次截图", () -> {
            if (closed || !current.getAsBoolean() || !activity.foreground) { cancel(); return; }
            if (remember != null && remember.isChecked()) activity.setRememberDiagnosticRoot(true);
            dismiss();
            startCapture();
        });
        sheet.setSecondary("拒绝", () -> finish("用户拒绝了本次截图，请根据已有信息回答。"));
        onDismiss("用户取消了截图，没有发送图像。");
        sheet.show();
    }

    private void startCapture() {
        if (closed || !current.getAsBoolean() || !activity.foreground) { cancel(); return; }
        automaticCapture = acceptAgentImage == null && activity.autoSendsDiagnosticScreenshot();
        Toast.makeText(activity, automaticCapture
                ? "Root 授权后 5 秒截图并自动回传当前对话，请切到目标页面"
                : "Root 授权后 5 秒截图，请切到目标页面，随后返回预览", Toast.LENGTH_LONG).show();
        take();
    }

    private void take() {
        if (closed || !current.getAsBoolean()) { cancel(); return; }
        new Thread(() -> {
            final byte[] result;
            try { result = acceptAgentImage == null ? capture.take(activity.getApplicationContext())
                    : capture.takeAgentImage(activity.getApplicationContext()).jpeg; }
            catch (java.io.IOException | RuntimeException failure) {
                String reason = failure instanceof java.io.IOException && failure.getMessage() != null
                        ? failure.getMessage() : "未取得截图，请检查手机是否解锁以及 Root 是否允许。";
                activity.runOnUiThread(() -> finish(reason + " 本次没有发送图像。"));
                return;
            }
            activity.runOnUiThread(() -> {
                if (closed || !current.getAsBoolean()) { cancel(); return; }
                jpeg = result;
                showPreview();
            });
        }, "phone-single-screenshot").start();
    }

    void showPreview() {
        if (closed || jpeg == null || sheet != null || !upload.isEmpty()) return;
        if (!current.getAsBoolean()) { cancel(); return; }
        if (acceptAgentImage == null && !activity.canSendDiagnosticScreenshot(scope)) { finish("当前对话已不支持图片，截图未发送。"); return; }
        boolean automatic = automaticCapture && activity.autoSendsDiagnosticScreenshot();
        if (!automatic && !activity.foreground) return;
        Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (bitmap == null) { finish("截图无法预览，未发送。"); return; }
        if (automatic) { sendImage(bitmap, true); return; }
        sheet = activity.popupUi.create(acceptAgentImage == null ? "手机诊断" : "手机 Agent", "将这张截图发给当前 Agent？",
                acceptAgentImage == null ? "只会发送下面这一张截图。" : "接收模型：" + agentModel);
        ImageView preview = new ImageView(activity);
        preview.setImageBitmap(bitmap);
        preview.setContentDescription("待发送的手机截图");
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        sheet.content.addView(preview, -1, activity.dp(320));
        sheet.setPrimary("发送这张图", () -> {
            if (!current.getAsBoolean() || !activity.foreground) { cancel(); return; }
            dismiss();
            if (acceptAgentImage != null) {
                acceptAgentImage.accept(new LocalAgentImage.Image(jpeg, bitmap.getWidth(), bitmap.getHeight()));
                finish("用户已允许将这张截图用于本轮回答。请根据随本次请求附上的图片回答；如未收到图片，请说明。");
            } else sendImage(bitmap, false);
        });
        sheet.setSecondary("丢弃截图", () -> finish("用户丢弃了截图，请根据已有信息回答。"));
        onDismiss("预览已关闭，截图未发送。");
        sheet.show();
    }

    private void sendImage(Bitmap bitmap, boolean automatic) {
        if (closed || !current.getAsBoolean() || !activity.canSendDiagnosticScreenshot(scope)) { cancel(); return; }
        if (automatic && !activity.autoSendsDiagnosticScreenshot()) { showPreview(); return; }
        String id = UUID.randomUUID().toString();
        automaticUpload = automatic;
        upload = id;
        try {
            double scale = Math.min(1.0, 480.0 / Math.max(bitmap.getWidth(), bitmap.getHeight()));
            Bitmap thumbnail = Bitmap.createScaledBitmap(bitmap, Math.max(1, (int) (bitmap.getWidth() * scale)),
                    Math.max(1, (int) (bitmap.getHeight() * scale)), true);
            JSONObject meta = new JSONObject().put("name", "phone-diagnostic.jpg")
                    .put("size", jpeg.length).put("mimeType", "image/jpeg")
                    .put("preview", ChatImage.previewMetadata(thumbnail));
            if (thumbnail != bitmap) thumbnail.recycle();
            if (activity.call("attachment.upload", meta, id) != null) return;
        } catch (JSONException ignored) {}
        finish("未能发起图片上传，截图未发送给 Agent。");
    }

    boolean owns(String id) { return id != null && !id.isEmpty() && id.equals(upload); }

    String chunk(String id, int offset) {
        byte[] data = jpeg;
        if (!owns(id) || !current.getAsBoolean() || automaticUpload && !activity.autoSendsDiagnosticScreenshot()
                || data == null || offset < 0 || offset >= data.length || offset % ChatImage.CHUNK != 0) return "";
        return Base64.encodeToString(data, offset, Math.min(ChatImage.CHUNK, data.length - offset), Base64.NO_WRAP);
    }

    void uploaded(boolean ok, JSONObject data) {
        if (!current.getAsBoolean()) { cancel(); return; }
        if (automaticUpload && !activity.autoSendsDiagnosticScreenshot()) {
            finish("自动回传已关闭，未将截图发送到当前对话。"); return;
        }
        String path = data == null ? "" : data.optString("path");
        if (!ok || path.isEmpty() || jpeg == null || data.optLong("size") != jpeg.length) {
            finish("图片上传未确认；没有自动重传，请根据已有信息回答。"); return;
        }
        boolean sent = activity.sendDiagnosticScreenshot(scope, path);
        finish(sent ? null : "未能将截图发到当前对话。");
    }

    private void onDismiss(String result) {
        DialogUi.Sheet shown = sheet;
        shown.dialog.setOnDismissListener(d -> { if (sheet == shown) finish(result); });
    }

    private void dismiss() {
        DialogUi.Sheet old = sheet;
        sheet = null;
        if (old != null) old.dismiss();
    }

    private void finish(String result) {
        if (closed) return;
        cancel();
        if (current.getAsBoolean()) status.accept(result);
    }

    void cancel() {
        if (closed) return;
        closed = true;
        upload = "";
        jpeg = null;
        capture.cancel();
        dismiss();
        activity.syncHandler.removeCallbacks(deadline);
        if (activity.diagnosticScreenshot == this) activity.diagnosticScreenshot = null;
    }
}
