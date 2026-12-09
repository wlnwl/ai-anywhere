package local.ai.anywhere;

import android.content.Intent;
import android.provider.Settings;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Invoked only by a human pressing Send in a visible phone composer; never a model tool. */
final class WechatMessageUi {
    private final MainActivity activity;
    private Operation active;
    private DialogUi.Sheet setup;
    private Object setupOwner;

    WechatMessageUi(MainActivity activity) { this.activity = activity; }

    boolean fromComposer(String text, Object owner, BooleanSupplier current,
            Consumer<WechatMessageAccessibilityService.Result> receipt) {
        final PhoneMessageRequest request;
        try {
            request = PhoneMessageRequest.parse(text);
            if (request != null) WechatMessageAccessibilityService.validate(request.recipient, request.body);
        }
        catch (IllegalArgumentException invalid) { activity.notice(invalid.getMessage()); return true; }
        if (request == null) return false;
        if (!activity.foreground || !current.getAsBoolean() || activity.isDestroyed() || activity.isFinishing()) return true;
        if (active != null) { activity.notice("上一项消息操作尚未结束，请先查看结果或停止。没有再次发送。"); return true; }
        closeSetup();
        Operation operation = new Operation(owner, current, receipt);
        active = operation;
        operation.sheet = activity.popupUi.create("AI Anywhere", "正在发送" + request.appName + "消息",
                "只执行你刚才按下发送的这一条文字。联系人不唯一或页面无法核对时会停止，不会猜选联系人，也不会把内容发送给模型。");
        operation.body = activity.popupUi.label("应用：" + request.appName + "\n联系人：" + request.recipient + "\n消息：\n" + request.body + "\n\n正在核对当前资料中的应用…");
        operation.body.setTextIsSelectable(true); operation.body.setContentDescription(request.appName.equals("微信") ? "本次微信操作结果" : "本次通信应用操作结果");
        operation.sheet.content.addView(operation.body);
        operation.sheet.setSecondary("停止本次操作", () -> cancel(operation));
        operation.sheet.dialog.setOnDismissListener(ignored -> { if (active == operation) discard(operation); });
        operation.sheet.show();
        operation.resolving = new Thread(() -> {
            String found = null, error = null;
            try { found = CurrentChatAppResolver.resolve(activity.getApplicationContext(), request.appName); }
            catch (IllegalArgumentException invalid) { error = invalid.getMessage(); }
            catch (RuntimeException unavailable) { error = "当前无法核对目标应用。没有打开其他应用，也没有发送消息。"; }
            String targetPackage = found, failure = error;
            activity.syncHandler.post(() -> {
                if (active != operation || operation.finished) return;
                operation.resolving = null;
                if (!current.getAsBoolean()) { discard(operation); return; }
                if (targetPackage == null) { finish(operation, new WechatMessageAccessibilityService.Result(WechatMessageAccessibilityService.Status.NOT_SENT, failure, false)); return; }
                if (!activity.foreground) { finish(operation, new WechatMessageAccessibilityService.Result(WechatMessageAccessibilityService.Status.NOT_SENT, "已离开原前台页面，没有开始操作通信应用。请回到原对话后自行重试。", false)); return; }
                if (!WechatMessageAccessibilityService.availableForPackage(targetPackage)) {
                    discard(operation); showSetup(owner, current, targetPackage, request.appName); return;
                }
                operation.call = WechatMessageAccessibilityService.startForPackage(activity, targetPackage, request.recipient, request.body,
                        () -> active == operation && !operation.finished && current.getAsBoolean(), result -> finish(operation, result));
            });
        }, "phone-message-target");
        operation.resolving.start();
        return true;
    }

    private void finish(Operation operation, WechatMessageAccessibilityService.Result result) {
        if (active != operation || operation.finished) return;
        operation.finished = true; operation.result = result;
        if (!operation.current.getAsBoolean()) { discard(operation); return; }
        operation.receipt.accept(result); publish(operation);
    }

    void showSetup(Object owner, BooleanSupplier current) {
        showSetup(owner, current, "com.tencent.mm", "微信");
    }
    void showGeneralSetup(Object owner, BooleanSupplier current) { showSetup(owner, current, "", "通信应用"); }
    private void showSetup(Object owner, BooleanSupplier current, String targetPackage, String appName) {
        closeSetup(); setupOwner = owner;
        boolean dedicatedWechat = targetPackage.equals("com.tencent.mm") && WechatMessageAccessibilityService.enabled(activity);
        String serviceName = dedicatedWechat ? "AI Anywhere 微信发消息" : "AI Anywhere 通信应用发消息";
        boolean enabled = WechatMessageAccessibilityService.enabledForPackage(activity, targetPackage);
        DialogUi.Sheet page = activity.popupUi.create("本机通信应用操作", enabled ? appName + "发消息设置" : "开启" + appName + "发消息",
                (enabled ? "「" + serviceName + "」已在系统设置中启用。" + (WechatMessageAccessibilityService.availableForPackage(targetPackage)
                        ? "当前服务已连接。\n\n" : "当前服务尚未连接，尚未开始发送；请在系统设置中检查服务。\n\n")
                        : "需要你在 Android 无障碍设置中启用「" + serviceName + "」。\n\n")
                + "服务只为你当前明确提出的文字发送请求操作可见界面，不使用模型。联系人不唯一或页面无法核对时会停止，并不保证所有通信应用都支持。可输入“用应用名给张三发消息说我六点到”；微信和 QQ 也支持简写。\n\n这里不会发送消息。设置完成后请回到原对话，再按一次发送；当前草稿仍保留。");
        setup = page;
        page.setPrimary("打开无障碍设置", () -> {
            if (!current.getAsBoolean() || !activity.foreground) { closeSetup(); return; }
            try { activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                page.setError("系统未提供可打开的无障碍设置页。请在系统设置中查找「" + serviceName + "」。"); return;
            }
            closeSetup();
        });
        page.setSecondary("保留草稿", this::closeSetup);
        page.dialog.setOnDismissListener(ignored -> { if (setup == page) { setup = null; setupOwner = null; } });
        page.show();
    }

    void resume() {
        Operation operation = active;
        if (operation == null) return;
        if (!operation.current.getAsBoolean()) { discard(operation); return; }
        publish(operation);
    }

    private void publish(Operation operation) {
        if (active != operation || !activity.foreground || operation.result == null || operation.delivered) return;
        operation.delivered = true;
        operation.body.setText(operation.result.text);
        operation.sheet.setPrimary("知道了", () -> discard(operation));
        operation.sheet.setSecondary("关闭", () -> discard(operation));
    }

    private void cancel(Operation operation) {
        if (active != operation) return;
        if (operation.finished) { discard(operation); return; }
        if (operation.call != null) operation.call.cancel();
        else {
            if (operation.resolving != null) operation.resolving.interrupt();
            finish(operation, new WechatMessageAccessibilityService.Result(WechatMessageAccessibilityService.Status.CANCELLED, "已取消本次应用核对，没有发送消息。", false));
        }
    }

    private void discard(Operation operation) {
        if (active != operation) return;
        active = null;
        if (operation.resolving != null) operation.resolving.interrupt();
        if (!operation.finished && operation.call != null) operation.call.cancel();
        operation.sheet.dialog.setOnDismissListener(null); operation.sheet.dismiss();
    }

    void cancelOwner(Object owner) {
        if (active != null && active.owner == owner) discard(active);
        if (setupOwner == owner) closeSetup();
    }

    void close() { if (active != null) discard(active); closeSetup(); }
    private void closeSetup() {
        DialogUi.Sheet page = setup; setup = null; setupOwner = null;
        if (page != null) { page.dialog.setOnDismissListener(null); page.dismiss(); }
    }

    private static final class Operation {
        final Object owner;
        final BooleanSupplier current;
        final Consumer<WechatMessageAccessibilityService.Result> receipt;
        DialogUi.Sheet sheet;
        TextView body;
        WechatMessageAccessibilityService.Call call;
        WechatMessageAccessibilityService.Result result;
        Thread resolving;
        boolean finished, delivered;
        Operation(Object owner, BooleanSupplier current, Consumer<WechatMessageAccessibilityService.Result> receipt) {
            this.owner = owner; this.current = current; this.receipt = receipt;
        }
    }
}
