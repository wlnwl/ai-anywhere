package local.ai.anywhere;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Renders selected pages locally and adds the confirmed selection to the chat draft. */
final class LocalAgentPdfUi {
    private static final int PICK_PDF = 0x2732;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "local-agent-pdf-render"); thread.setDaemon(true); return thread;
    });
    private final MainActivity activity;
    private final Consumer<LocalAgentAttachment> picked;
    private final TreeMap<Integer, LocalAgentImage.Image> selection = new TreeMap<>();
    private boolean picking;
    private DialogUi.Sheet sheet;
    private LocalAgentPdf.Document document;
    private LocalAgentImage.Image rendered;
    private Bitmap preview;
    private ImageView image;
    private EditText pageNumber;
    private TextView label, selectionLabel;
    private Button previous, next, jump, selectPage;
    private int currentPage;
    private Read task;
    LocalAgentPdfUi(MainActivity activity, Consumer<LocalAgentAttachment> picked) { this.activity = activity; this.picked = picked; }
    void open() {
        close(); picking = true;
        try { activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"), PICK_PDF); }
        catch (ActivityNotFoundException | SecurityException unavailable) { picking = false; activity.notice("系统 PDF 选择器不可用。"); }
    }
    boolean onActivityResult(int request, int result, Intent data) {
        if (request != PICK_PDF) return false;
        if (!picking) return true;
        picking = false;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) { activity.notice("已取消选择 PDF，草稿未改变。"); return true; }
        openSelected(data.getData()); return true;
    }
    void openSelected(Uri uri) {
        close();
        show(); load(uri);
    }
    void close() {
        picking = false;
        if (task != null) { task.cancel(); task = null; }
        if (document != null) { document.close(); document = null; }
        rendered = null; selection.clear();
        if (image != null) image.setImageDrawable(null);
        if (preview != null) { preview.recycle(); preview = null; }
        DialogUi.Sheet old = sheet; sheet = null;
        if (old != null) old.dismiss();
    }
    private void show() {
        DialogUi ui = activity.popupUi;
        DialogUi.Sheet value = ui.create("本机阅读", "选择 PDF 页面", "可将当前页加入草稿，也可以先选中最多 4 页。发送时，模型会按原页码顺序收到页面图片。");
        sheet = value;
        label = ui.label("正在打开 PDF…"); value.content.addView(label);
        image = new ImageView(activity); image.setAdjustViewBounds(true); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("当前 PDF 页面预览"); value.content.addView(image, new LinearLayout.LayoutParams(-1, -2));
        pageNumber = ui.field("页码", "1", false); pageNumber.setInputType(InputType.TYPE_CLASS_NUMBER); value.content.addView(pageNumber);
        LinearLayout buttons = new LinearLayout(activity);
        previous = button("上一页", () -> render(currentPage - 1)); next = button("下一页", () -> render(currentPage + 1));
        jump = button("跳转", () -> {
            if (document == null) return;
            try { render(LocalAgentPdfPolicy.page(pageNumber.getText().toString(), document.pageCount)); }
            catch (IOException error) { if (sheet != null) sheet.setError(error.getMessage()); }
        });
        for (Button button : new Button[]{previous, next, jump}) buttons.addView(button, new LinearLayout.LayoutParams(0, -2, 1f));
        value.content.addView(buttons);
        selectionLabel = ui.label(""); value.content.addView(selectionLabel);
        selectPage = button("选中当前页", this::togglePage); value.content.addView(selectPage);
        updateSelection();
        value.setSecondary("取消", this::close);
        value.dialog.setOnDismissListener(dialog -> { if (sheet == value) close(); });
        busy(true); value.show();
    }
    private void togglePage() {
        if (rendered == null || task != null) return;
        if (selection.containsKey(currentPage)) selection.remove(currentPage);
        else {
            TreeMap<Integer, LocalAgentImage.Image> proposed = new TreeMap<>(selection);
            proposed.put(currentPage, rendered);
            try { new LocalAgentAttachment(proposed); }
            catch (IllegalArgumentException limit) { sheet.setError(limit.getMessage()); return; }
            selection.put(currentPage, rendered);
        }
        sheet.setError(null); updateSelection();
    }
    private void updateSelection() {
        String pages = selection.isEmpty() ? "" : new LocalAgentAttachment(selection).pageNumbers;
        selectionLabel.setText(pages.isEmpty() ? "" : "已选第 " + pages + " 页");
        selectionLabel.setVisibility(pages.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
        selectPage.setText(selection.containsKey(currentPage) ? "取消选中当前页" : "选中当前页");
        sheet.setPrimary(selection.isEmpty() ? "将此页加入草稿" : "将选中页加入草稿", () -> {
            if (task != null || (selection.isEmpty() && rendered == null)) return;
            if (selection.isEmpty()) selection.put(currentPage, rendered);
            LocalAgentAttachment attachment = new LocalAgentAttachment(selection);
            close(); if (picked != null) picked.accept(attachment);
        });
    }
    private Button button(String title, Runnable action) {
        Button button = new Button(activity); button.setAllCaps(false); button.setText(title);
        button.setOnClickListener(view -> action.run()); return button;
    }
    private void load(Uri uri) {
        Read read = new Read(); task = read;
        read.future = WORKER.submit(() -> {
            LocalAgentPdf.Document opened = null;
            try {
                opened = LocalAgentPdf.open(activity.getApplicationContext(), uri, read);
                LocalAgentImage.Image result = LocalAgentPdf.render(opened, 0, read);
                LocalAgentPdf.Document ready = opened;
                activity.syncHandler.post(() -> {
                    if (task != read || read.isCancelled() || sheet == null) { ready.close(); return; }
                    document = ready; showPage(read, result, 0);
                });
            } catch (IOException | SecurityException | OutOfMemoryError error) {
                if (opened != null) opened.close(); failed(read, error);
            }
        });
    }
    private void render(int index) {
        if (task != null || document == null || index < 0 || index >= document.pageCount) return;
        Read read = new Read(); task = read; rendered = null; busy(true);
        LocalAgentPdf.Document source = document;
        read.future = WORKER.submit(() -> {
            try {
                LocalAgentImage.Image result = LocalAgentPdf.render(source, index, read);
                activity.syncHandler.post(() -> showPage(read, result, index));
            } catch (IOException | SecurityException | OutOfMemoryError error) { failed(read, error); }
        });
    }
    private void showPage(Read read, LocalAgentImage.Image result, int index) {
        if (task != read || read.isCancelled() || sheet == null) return;
        task = null; currentPage = index; rendered = result;
        image.setImageDrawable(null); if (preview != null) preview.recycle();
        try { preview = BitmapFactory.decodeByteArray(result.jpeg, 0, result.jpeg.length); }
        catch (OutOfMemoryError memory) { preview = null; }
        if (preview == null) { rendered = null; busy(false); sheet.setError("当前内存不足以显示这一页，可以使用此前选中的页面。"); return; }
        image.setImageBitmap(preview); pageNumber.setText(Integer.toString(index + 1));
        label.setText("第 " + (index + 1) + " / " + document.pageCount + " 页 · " + result.width + " × " + result.height);
        sheet.setError(null); updateSelection(); busy(false);
    }
    private void failed(Read read, Throwable error) {
        activity.syncHandler.post(() -> {
            if (task != read || read.isCancelled() || sheet == null) return;
            task = null; rendered = null; busy(false);
            String message = error instanceof IOException ? error.getMessage() : null;
            sheet.setError(message == null || message.isEmpty() ? "PDF 无法读取或渲染，请确认权限、文件格式和可用内存后重试。" : message);
        });
    }
    private void busy(boolean loading) {
        if (sheet == null) return;
        sheet.setBusy(loading, "正在渲染…"); sheet.setPrimaryEnabled(!loading && (rendered != null || !selection.isEmpty()));
        selectPage.setEnabled(!loading && rendered != null);
        previous.setEnabled(!loading && document != null && currentPage > 0);
        next.setEnabled(!loading && document != null && currentPage + 1 < document.pageCount);
        jump.setEnabled(!loading && document != null); pageNumber.setEnabled(!loading && document != null);
    }
    private static final class Read implements LocalAgentRunner.Cancellation {
        private volatile boolean cancelled;
        private Runnable hook;
        Future<?> future;
        public boolean isCancelled() { return cancelled; }
        public void throwIfCancelled() throws InterruptedIOException { if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("PDF operation cancelled"); }
        public synchronized void onCancel(Runnable action) { hook = action; if (cancelled && action != null) action.run(); }
        synchronized void cancel() { cancelled = true; if (hook != null) hook.run(); if (future != null) future.cancel(true); }
    }
}
