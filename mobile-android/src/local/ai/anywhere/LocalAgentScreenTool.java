package local.ai.anywhere;

import java.util.concurrent.CountDownLatch;
import org.json.JSONObject;

/** One preview and one image handoff, owned by the foreground chat turn that requested it. */
final class LocalAgentScreenTool {
    static final String NAME = "view_phone_screen";
    private final MainActivity activity;
    private final String model;
    private final CountDownLatch done = new CountDownLatch(1);
    private boolean requested;
    private volatile boolean closed;
    private DiagnosticScreenshot dialog;
    private String receipt = "本次没有发送截图。";
    private volatile LocalAgentImage.Image approved;

    LocalAgentScreenTool(MainActivity activity, String model) {
        this.activity = activity;
        this.model = model;
    }

    String execute(JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
        if (args.length() != 0) throw new IllegalArgumentException("查看手机页面不接受参数。");
        if (requested || closed) return "本轮查看页面的请求已结束。";
        requested = true;
        cancellation.onCancel(() -> activity.runOnUiThread(this::close));
        activity.runOnUiThread(() -> {
            if (closed || cancellation.isCancelled() || !activity.foreground || activity.isFinishing() || activity.isDestroyed()) {
                done.countDown();
                return;
            }
            dialog = new DiagnosticScreenshot(activity, "", () -> !closed && !cancellation.isCancelled(),
                    message -> { receipt = message; done.countDown(); }, model, image -> approved = image);
            dialog.request();
        });
        done.await();
        cancellation.throwIfCancelled();
        return receipt;
    }

    LocalAgentImage.Image takeImage() {
        LocalAgentImage.Image image = approved;
        approved = null;
        return closed ? null : image;
    }

    void resume() { if (dialog != null) dialog.showPreview(); }

    void close() {
        closed = true;
        if (dialog != null) dialog.cancel();
        approved = null;
        done.countDown();
    }
}
