package local.ai.anywhere;

import android.content.Context;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicReference;

/** Collect and preview a local sample before sending it through the current conversation. */
final class PhoneChatQuery {
    static final String SAMPLE = "\n\n【本机诊断采样】\n";

    static void prepare(MainActivity activity, String text, BooleanSupplier stillCurrent, Consumer<String> send) {
        if (LocalAgentPhoneTask.goal(text) != null) {
            if (stillCurrent.getAsBoolean()) activity.localAgentUi.submitPhoneTask(text);
            return;
        }
        PhoneChatDiagnostics.Kind kind = text.contains(SAMPLE) ? null : PhoneChatDiagnostics.match(text);
        if (kind == null) {
            if (stillCurrent.getAsBoolean()) send.accept(text);
            return;
        }
        if (activity.phoneQuerySheet != null && activity.phoneQuerySheet.dialog.isShowing()) return;
        DialogUi.Sheet sheet = activity.popupUi.create("手机诊断", "当前手机的诊断数据",
                "下面是这部手机当前的读数，发送后由当前对话里的助手分析。");
        activity.phoneQuerySheet = sheet;
        AtomicReference<Thread> worker = new AtomicReference<>();
        sheet.dialog.setOnDismissListener(dialog -> {
            Thread reading = worker.getAndSet(null);
            if (reading != null) reading.interrupt();
            if (activity.phoneQuerySheet == sheet) activity.phoneQuerySheet = null;
        });
        sheet.setSecondary("取消", sheet::dismiss);
        TextView sample = activity.popupUi.label("");
        sample.setTextIsSelectable(true);
        sheet.content.addView(sample);
        Context app = activity.getApplicationContext();
        Runnable collect = () -> {
            if (!stillCurrent.getAsBoolean()) { sheet.dismiss(); return; }
            sheet.setBusy(true, "正在读取…");
            Thread readingThread = new Thread(() -> {
                String result;
                try { result = PhoneChatDiagnostics.collect(app, kind).text; }
                catch (RuntimeException failure) { result = "本次未能读取手机诊断数据。"; }
                final String reading = result;
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed() || activity.isFinishing() || !sheet.dialog.isShowing()) return;
                    if (!stillCurrent.getAsBoolean()) { sheet.dismiss(); return; }
                    sample.setText(reading);
                    sheet.setBusy(false, null);
                    sheet.setPrimary("发送到当前对话", () -> {
                        sheet.dismiss();
                        if (stillCurrent.getAsBoolean()) send.accept(text + SAMPLE + reading);
                    });
                });
            }, "phone-chat-diagnostics");
            worker.set(readingThread);
            readingThread.start();
        };
        sheet.setPrimary("正在读取…", collect);
        sheet.show();
        collect.run();
    }

    private PhoneChatQuery() {}
}
