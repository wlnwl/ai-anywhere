package local.ai.anywhere;

import android.app.Activity;
import android.content.Intent;
import android.widget.EditText;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** One foreground SAF selection shared by native chat and model tools. Never reads file bytes. */
final class LocalAgentFileShareUi {
    private static int nextPicker = 0x2800;
    private final MainActivity activity;
    private DialogUi.Sheet sheet;
    private LocalAgentFileShare document;
    private LocalAgentFileShare.Mode mode;
    private BooleanSupplier current;
    private Consumer<String> completion;
    private String query;
    private boolean exactPackage, waitingPicker, busy, opening;
    private int pickerId = -1;
    private Intent pickedResult;
    private Thread worker;
    private long generation, operation;

    LocalAgentFileShareUi(MainActivity activity) { this.activity = activity; }

    void open(String query, boolean exactPackage, LocalAgentFileShare.Mode mode,
              BooleanSupplier current, Consumer<String> completion) {
        close(); this.query = query; this.exactPackage = exactPackage; this.mode = mode;
        this.current = current; this.completion = completion;
        if (!live() || !activity.foreground) { close(); return; }
        choosePage();
    }

    private String verb() { return mode == LocalAgentFileShare.Mode.OPEN ? "打开" : "分享"; }
    private boolean live() { return completion != null && current != null && current.getAsBoolean() && !activity.isFinishing() && !activity.isDestroyed(); }
    private void choosePage() {
        page("选择要" + verb() + "的文件", "由系统选择器选一个文件，再核对文件名、实际类型与当前资料中的目标应用。不会读取文件内容或把文件 URI、文件名和正文发送给模型。"
                + (query.isEmpty() ? "" : "\n目标：" + query));
        sheet.setPrimary("选择单个文件", this::chooseFile);
        sheet.setSecondary("取消", this::close); sheet.show();
    }
    private void chooseFile() {
        if (!live() || !activity.foreground || busy || waitingPicker) return;
        if (document != null) { document.close(); document = null; }
        if (nextPicker > 0x2fff) { sheet.setError("文件选择次数已达本次应用运行上限，请重新打开应用。"); return; }
        waitingPicker = true; pickerId = nextPicker++; sheet.setBusy(true, "等待选择单个文件…");
        try { activity.startActivityForResult(LocalAgentFileShare.pickerIntent(), pickerId); }
        catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            waitingPicker = false; sheet.setBusy(false, null); sheet.setError("系统未提供可用的文件选择器，没有交接文件。");
        }
    }
    boolean onActivityResult(int request, int result, Intent data) {
        if (request != pickerId) return false;
        if (!waitingPicker || !live()) return true;
        waitingPicker = false;
        if (result != Activity.RESULT_OK || data == null) { close(); return true; }
        pickedResult = data; resume(); return true;
    }
    void resume() {
        if (pickedResult == null) return;
        if (!live()) { close(); return; }
        if (!activity.foreground) return;
        Intent data = pickedResult; pickedResult = null;
        work(() -> LocalAgentFileShare.selected(activity, data), selected -> {
            document = selected;
            if (exactPackage) prepare(query); else search(1);
        }, "无法读取所选文件的名称或真实类型。请重新选择单个可打开的文件。");
    }
    private String metadata() {
        return "文件：" + document.name + "\n实际类型：" + document.mimeType + "\n大小："
                + (document.size == null ? "系统未提供" : document.size + " 字节") + "\n范围：当前资料";
    }
    private void search(int pageNumber) {
        if (!live() || document == null) return;
        page("选择文件" + verb() + "应用", metadata() + "\n只列出实际接收这个文件类型的应用。不会改用其他资料。");
        EditText field = activity.popupUi.field("按应用名称或包名查找", query, false);
        field.setContentDescription("文件接收应用搜索"); sheet.content.addView(field);
        sheet.content.addView(activity.popupUi.actionLink("查找应用", null, () -> { if (!busy) { query = field.getText().toString(); search(1); } }));
        sheet.setSecondary("取消", this::close); sheet.show();
        LocalAgentFileShare source = document; String text = query; LocalAgentFileShare.Mode requestedMode = mode;
        work(() -> new JSONObject(source.search(text, requestedMode, pageNumber)), found -> {
            JSONArray apps = found.optJSONArray("apps");
            sheet.content.addView(activity.popupUi.label("共 " + found.optInt("total") + " 个匹配应用 · 第 " + found.optInt("page", pageNumber) + " 页"));
            if (apps == null || apps.length() == 0) sheet.content.addView(activity.popupUi.label("没有名称匹配且支持此文件类型的当前资料应用。可修改搜索词；没有交接给其他应用。"));
            for (int i = 0; apps != null && i < apps.length(); i++) {
                JSONObject app = apps.optJSONObject(i); if (app == null) continue;
                String label = app.optString("label"), pkg = app.optString("package");
                android.view.View row = activity.popupUi.actionLink(label, pkg, () -> { if (!busy) prepare(pkg); });
                row.setContentDescription("选择文件接收应用：" + label + "，" + pkg); sheet.content.addView(row);
            }
            int next = found.isNull("next_page") ? 0 : found.optInt("next_page");
            if (pageNumber > 1) sheet.content.addView(activity.popupUi.actionLink("上一页应用", null, () -> { if (!busy) search(pageNumber - 1); }));
            if (next > 0) sheet.content.addView(activity.popupUi.actionLink("下一页应用", null, () -> { if (!busy) search(next); }));
        }, "无法查询接收所选文件类型的应用，请重新选择或取消。");
    }
    private void prepare(String pkg) {
        if (!live() || document == null || busy) return;
        LocalAgentFileShare source = document; LocalAgentFileShare.Mode requestedMode = mode;
        work(() -> source.prepare(pkg, requestedMode), this::preview, "所选当前资料应用没有可用的此文件类型入口，或应用与授权已变化。没有交接文件，也没有改用其他应用。");
    }
    private void preview(LocalAgentFileShare.Prepared prepared) {
        if (!live() || !activity.foreground) { close(); return; }
        if (prepared.requiresSelection()) {
            page("选择文件处理入口", metadata() + "\n该应用有多个入口，选定后还需确认文件和目标。");
            for (LocalAgentFileShare.Entry entry : prepared.entries) {
                android.view.View row = activity.popupUi.actionLink(entry.label, entry.component, () -> {
                    if (!busy) work(() -> prepared.select(entry.component), this::preview, "所选入口已变化，没有交接文件。");
                });
                row.setContentDescription("选择文件处理入口：" + entry.label + "，" + entry.component); sheet.content.addView(row);
            }
            sheet.setSecondary("取消", this::close); sheet.show(); return;
        }
        page("确认" + verb() + "文件", "请核对完整文件信息和目标应用。只授予所选接收入口临时只读权限；接收应用中的后续操作仍由你决定。");
        TextView body = activity.popupUi.label(prepared.detail); body.setTextIsSelectable(true);
        body.setContentDescription("文件交接预览：" + prepared.detail); sheet.content.addView(body);
        sheet.setPrimary("交给此应用" + verb(), () -> {
            if (!live() || !activity.foreground || busy || opening) { close(); return; }
            opening = true; sheet.setBusy(true, "正在交给所选应用…");
            try { prepared.open(activity); finish(prepared.acceptedMessage); }
            catch (IllegalArgumentException | IllegalStateException | SecurityException | android.content.ActivityNotFoundException unavailable) {
                opening = false;
                String error = "系统未能向所选应用交接文件。目标或授权可能已变化；没有改用其他应用。";
                if (exactPackage) finish(error); else { sheet.setBusy(false, null); sheet.setError(error); }
            }
        });
        sheet.setSecondary("取消", this::close); sheet.show();
    }
    private interface Work<T> { T read() throws Exception; }
    private <T> void work(Work<T> action, Consumer<T> done, String error) {
        if (!live() || !activity.foreground || busy) return;
        busy = true; sheet.setBusy(true, "正在检查所选文件与应用…");
        long owner = generation, request = ++operation;
        worker = new Thread(() -> {
            T value = null;
            try { value = action.read(); } catch (Exception unavailable) { /* Fixed receipt never includes provider URI or metadata errors. */ }
            T result = value;
            activity.syncHandler.post(() -> {
                if (owner != generation || request != operation || !live()) {
                    if (result instanceof LocalAgentFileShare) ((LocalAgentFileShare)result).close();
                    return;
                }
                worker = null; busy = false;
                if (!activity.foreground) { if (result instanceof LocalAgentFileShare) ((LocalAgentFileShare)result).close(); close(); return; }
                sheet.setBusy(false, null);
                if (result == null) {
                    // A model supplied an exact package. Return an actual failure so it can choose
                    // another step; native name search remains editable without fabricating cancellation.
                    if (exactPackage && document != null) finish(error); else sheet.setError(error);
                } else done.accept(result);
            });
        }, "local-agent-file-handoff"); worker.start();
    }
    private void page(String title, String description) {
        if (sheet != null) { sheet.dialog.setOnDismissListener(null); sheet.dismiss(); }
        sheet = activity.popupUi.create("设备工具", title, description);
        DialogUi.Sheet owner = sheet;
        owner.dialog.setOnDismissListener(ignored -> { if (sheet == owner) close(); });
    }
    void pause() { if (!waitingPicker && pickedResult == null && !opening) close(); }
    void close() { finish("已取消文件交接，没有打开或分享文件。"); }
    private void finish(String message) {
        Consumer<String> done = completion; completion = null; current = null; generation++; operation++;
        if (worker != null) worker.interrupt(); worker = null;
        if (document != null) document.close(); document = null; pickedResult = null;
        waitingPicker = false; busy = false; opening = false;
        if (sheet != null) { sheet.dialog.setOnDismissListener(null); sheet.dismiss(); sheet = null; }
        if (done != null) done.accept(message);
    }
}
