package local.ai.anywhere;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.CancellationSignal;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

/** Local text reader. Only the excerpt chosen in the preview enters the editable chat draft. */
final class LocalAgentTextPreviewUi {
    private static int nextCode = 0x3000;
    private final MainActivity activity;
    private final Consumer<String> append;
    private int picker = -1;
    private DialogUi.Sheet sheet;
    private CancellationSignal reading;

    LocalAgentTextPreviewUi(MainActivity activity, Consumer<String> append) {
        this.activity = activity;
        this.append = append;
    }

    void open() {
        close();
        picker = nextCode++;
        if (nextCode > 0x33ff) nextCode = 0x3000;
        // Many providers label .log/.md as application/octet-stream. Validate the actual bytes.
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { activity.startActivityForResult(intent, picker); }
        catch (ActivityNotFoundException | SecurityException error) {
            picker = -1;
            activity.notice("系统文件选择器不可用。");
        }
    }

    boolean onActivityResult(int code, int result, Intent data) {
        if (code < 0x3000 || code > 0x33ff) return false;
        if (code != picker) return true;
        picker = -1;
        if (result != Activity.RESULT_OK) return true;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null) {
            activity.notice("请从系统文件选择器选择一份文档。");
            return true;
        }
        DialogUi.Sheet owner = activity.popupUi.create("", "查看文本或日志", "");
        sheet = owner;
        TextView status = activity.popupUi.label("正在读取文档…");
        owner.content.addView(status);
        owner.setSecondary("关闭", this::close);
        owner.dialog.setOnDismissListener(ignored -> { if (sheet == owner) close(); });
        owner.show();
        CancellationSignal task = new CancellationSignal();
        reading = task;
        new Thread(() -> {
            try (AssetFileDescriptor fd = activity.getContentResolver().openAssetFileDescriptor(uri, "r", task)) {
                if (fd == null) throw new IOException("文档提供方未能打开所选文件。");
                try (InputStream input = fd.createInputStream()) {
                    task.setOnCancelListener(() -> LocalAgentTools.DocumentIo.closeLater(input));
                    task.throwIfCanceled();
                    LocalAgentTextPreview doc = LocalAgentTextPreview.read(input);
                    activity.syncHandler.post(() -> {
                        if (sheet == owner && reading == task) show(owner, status, doc);
                    });
                } finally { task.setOnCancelListener(null); }
            } catch (IOException | RuntimeException error) {
                String detail = error instanceof LocalAgentTextPreview.FormatException ? error.getMessage() : "文档读取失败，请检查文件是否仍可访问。";
                activity.syncHandler.post(() -> { if (sheet == owner && reading == task) status.setText(detail); });
            }
        }, "phone-text-preview").start();
        return true;
    }

    private void show(DialogUi.Sheet owner, TextView status, LocalAgentTextPreview doc) {
        if (doc.text.isEmpty()) { status.setText("这份文件没有文字。"); return; }
        EditText query = activity.popupUi.field("查找文件中的文字", "", false);
        owner.content.addView(query);
        LinearLayout bar = new LinearLayout(activity);
        Button prev = button(bar, "上一页"), next = button(bar, "下一页"), search = button(bar, "查找下一个");
        owner.content.addView(bar);
        TextView content = new TextView(activity);
        content.setTextSize(15);
        content.setTypeface(Typeface.MONOSPACE);
        content.setTextColor(AppPalette.read(activity).text);
        content.setTextIsSelectable(true);
        owner.content.addView(content);
        class Reader {
            int page, hit = -1;
            String term = "";
            void render() {
                String pageText = doc.page(page);
                SpannableString formatted = new SpannableString(pageText);
                int from = hit - doc.start(page);
                if (from >= 0 && from < pageText.length() && !term.isEmpty())
                    formatted.setSpan(new StyleSpan(Typeface.BOLD), from, Math.min(pageText.length(), from + term.length()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                status.setText("第 " + (page + 1) + " / " + doc.pages() + " 页" + (doc.truncated ? " · 仅显示文件开头 1 MiB" : ""));
                content.setText(formatted);
                prev.setEnabled(page > 0);
                next.setEnabled(page + 1 < doc.pages());
                owner.setError(null);
            }
            void move(int delta) { page += delta; hit = -1; render(); }
            void find() {
                String word = query.getText().toString();
                if (word.isEmpty()) { owner.setError("请输入要查找的文字。"); return; }
                int start = word.equals(term) && hit >= 0 ? hit + 1 : doc.start(page);
                term = word;
                hit = doc.find(word, start);
                if (hit < 0) { render(); owner.setError("当前预览范围内没有匹配文字。"); return; }
                page = doc.pageAt(hit); render();
                int matchStart = hit - doc.start(page);
                content.post(() -> {
                    Layout layout = content.getLayout();
                    if (sheet != owner || layout == null || matchStart >= content.length()) return;
                    int line = layout.getLineForOffset(matchStart);
                    content.requestRectangleOnScreen(new Rect(0, layout.getLineTop(line),
                            content.getWidth(), layout.getLineBottom(line)), true);
                });
            }
        }
        Reader reader = new Reader();
        prev.setOnClickListener(v -> reader.move(-1)); next.setOnClickListener(v -> reader.move(1));
        search.setOnClickListener(v -> reader.find());
        reader.render();
        owner.setPrimary("将本页或所选文字加入草稿", () -> {
            String page = doc.page(reader.page);
            int start = content.getSelectionStart(), end = content.getSelectionEnd();
            String excerpt = start >= 0 && end >= 0 && start != end ? page.substring(Math.min(start, end), Math.max(start, end)) : page;
            close(); append.accept(excerpt);
        });
    }

    private Button button(LinearLayout bar, String label) {
        Button button = new Button(activity);
        button.setText(label); button.setAllCaps(false);
        bar.addView(button, new LinearLayout.LayoutParams(0, -2, 1f));
        return button;
    }

    void close() {
        picker = -1;
        CancellationSignal task = reading; reading = null;
        if (task != null) task.cancel();
        DialogUi.Sheet owner = sheet; sheet = null;
        if (owner != null) owner.dismiss();
    }

}
