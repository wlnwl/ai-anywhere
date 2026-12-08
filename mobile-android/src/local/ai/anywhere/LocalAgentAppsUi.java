package local.ai.anywhere;

import android.content.ActivityNotFoundException;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline user-operated app lookup and text handoff. Does not use chat/model state. */
final class LocalAgentAppsUi {
    private final MainActivity activity;
    private final DialogUi ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<DialogUi.Sheet> sheets = new ArrayList<>();
    private LocalAgentApps apps;
    private DialogUi.Sheet browser;
    private EditText search;
    private TextView count;
    private LinearLayout results;
    private Button previous, next;
    private String query = "";
    private int page = 1, nextPage;
    private long searchId;
    private Runnable delayedSearch;

    LocalAgentAppsUi(MainActivity activity) { this.activity = activity; ui = activity.popupUi; }

    void open() {
        close(); apps = new LocalAgentApps(activity); query = "";
        DialogUi.Sheet sheet = sheet("手机应用", "无需模型或网络。只查找本用户可见、能从启动器打开的应用；文字仅在你确认后交给接收应用。");
        browser = sheet;
        search = ui.field("按应用名称或包名查找", "", false);
        search.setContentDescription("按应用名称或包名查找");
        sheet.content.addView(search);
        LinearLayout actions = new LinearLayout(activity);
        actions.addView(button("清空搜索", () -> search.setText("")), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(button("刷新应用列表", () -> { apps = new LocalAgentApps(activity); loadPage(1); }), new LinearLayout.LayoutParams(0, -2, 1));
        sheet.content.addView(actions);
        count = ui.label("正在查找应用…"); count.setContentDescription("应用搜索结果"); sheet.content.addView(count);
        results = new LinearLayout(activity); results.setOrientation(LinearLayout.VERTICAL); sheet.content.addView(results);
        LinearLayout pages = new LinearLayout(activity);
        previous = button("上一页", () -> loadPage(page - 1));
        next = button("下一页", () -> loadPage(nextPage));
        pages.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        pages.addView(next, new LinearLayout.LayoutParams(0, -2, 1)); sheet.content.addView(pages);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int length, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int length) {
                query = s.toString(); searchId++;
                if (delayedSearch != null) handler.removeCallbacks(delayedSearch);
                results.removeAllViews(); previous.setEnabled(false); next.setEnabled(false); count.setText("正在查找应用…");
                delayedSearch = () -> { delayedSearch = null; loadPage(1); };
                handler.postDelayed(delayedSearch, 200);
            }
            public void afterTextChanged(Editable value) {}
        });
        sheet.setSecondary("关闭", this::close); sheet.show(); loadPage(1);
    }

    private void loadPage(int requestedPage) {
        DialogUi.Sheet owner = browser;
        if (!live(owner)) return;
        if (delayedSearch != null) { handler.removeCallbacks(delayedSearch); delayedSearch = null; }
        long request = ++searchId; LocalAgentApps source = apps; String requestedQuery = query;
        previous.setEnabled(false); next.setEnabled(false); owner.setError(null); count.setText("正在查找应用…");
        new Thread(() -> {
            JSONObject found = null; String error = null;
            try { found = new JSONObject(source.search(requestedQuery, requestedPage)); }
            catch (Exception failure) { error = failure instanceof IllegalArgumentException ? failure.getMessage() : "无法读取可启动应用，请刷新重试。"; }
            JSONObject value = found; String failure = error;
            handler.post(() -> {
                if (request != searchId || browser != owner || !live(owner)) return;
                results.removeAllViews();
                if (value == null) { count.setText("尚未取得应用列表"); owner.setError(failure); return; }
                page = value.optInt("page", requestedPage); nextPage = value.isNull("next_page") ? 0 : value.optInt("next_page", 0);
                JSONArray entries = value.optJSONArray("apps"); int shown = entries == null ? 0 : entries.length();
                count.setText("共 " + value.optInt("total", shown) + " 个匹配应用 · 第 " + page + " 页");
                if (shown == 0) results.addView(ui.label("没有匹配的可启动应用。可以清空搜索，或检查应用名称和包名。"));
                for (int i = 0; i < shown; i++) {
                    JSONObject entry = entries.optJSONObject(i); if (entry == null) continue;
                    String label = entry.optString("label"), packageName = entry.optString("package");
                    View row = ui.actionLink(label, packageName, () -> app(label, packageName));
                    row.setContentDescription("选择应用：" + label + "，" + packageName); results.addView(row);
                }
                previous.setEnabled(page > 1); next.setEnabled(nextPage > 0);
            });
        }, "local-app-search").start();
    }

    private void app(String label, String packageName) {
        DialogUi.Sheet sheet = sheet("应用操作", label + "\n" + packageName);
        boolean[] preparing = {false};
        sheet.content.addView(ui.actionLink("打开应用", "确认目标后交给系统打开", () -> {
            if (preparing[0]) return;
            preparing[0] = true; sheet.setError(null);
            prepare(sheet, packageName, null, prepared -> { preparing[0] = false; confirm(sheet, prepared, null); }, () -> preparing[0] = false);
        }));
        sheet.content.addView(ui.actionLink("分享文字到此应用", "输入文字，预览接收应用后再确认", () -> {
            if (!preparing[0]) shareEditor(label, packageName);
        }));
        sheet.setSecondary("返回应用列表", sheet::dismiss); sheet.show();
    }

    private void shareEditor(String label, String packageName) {
        DialogUi.Sheet editor = sheet("分享文字", "接收应用：" + label + "\n" + packageName + "\n不会发送给模型，也不会代你选择联系人或点击接收应用中的发送按钮。");
        EditText text = ui.field("要分享的文字", "", true); text.setContentDescription("要分享的文字");
        editor.content.addView(text);
        editor.content.addView(ui.label("最多 " + LocalAgentApps.MAX_SHARE_CHARS + " 字。超长内容会提示修改，不会截断后分享。你可以在下一步完整预览。"));
        editor.setPrimary("预览分享", () -> {
            String value = text.getText().toString();
            if (value.trim().isEmpty()) { editor.setError("请输入要分享的文字。"); return; }
            editor.setError(null); editor.setBusy(true, "正在检查接收应用…");
            prepare(editor, packageName, value, prepared -> {
                editor.setBusy(false, null); confirm(editor, prepared, value);
            }, () -> editor.setBusy(false, null));
        });
        editor.setSecondary("取消", editor::dismiss); editor.show();
    }

    private interface PreparedResult { void accept(LocalAgentApps.Prepared prepared); }
    private void prepare(DialogUi.Sheet owner, String packageName, String text, PreparedResult result, Runnable failed) {
        LocalAgentApps source = apps;
        new Thread(() -> {
            LocalAgentApps.Prepared prepared = null; String error = null;
            try { prepared = text == null ? source.launch(packageName) : source.share(packageName, text); }
            catch (Exception failure) { error = failure instanceof IllegalArgumentException ? failure.getMessage() : "无法准备此应用操作；应用可能已停用、移除或不支持接收文字。"; }
            LocalAgentApps.Prepared value = prepared; String message = error;
            handler.post(() -> {
                if (!live(owner)) return;
                if (!activity.foreground) { failed.run(); owner.setError("操作已暂停，请回到此页面后重试。"); return; }
                if (value == null) { failed.run(); owner.setError(message); }
                else result.accept(value);
            });
        }, "local-app-prepare").start();
    }

    private void confirm(DialogUi.Sheet owner, LocalAgentApps.Prepared prepared, String text) {
        if (!live(owner)) return;
        boolean sharing = text != null;
        DialogUi.Sheet preview = sheet(sharing ? "确认分享文字" : "打开应用", "请核对目标应用和下方内容，再决定是否交给系统。");
        TextView body = ui.label(prepared.detail); body.setTextIsSelectable(true);
        body.setContentDescription((sharing ? "分享文字预览：" : "打开应用预览：") + prepared.detail); preview.content.addView(body);
        if (sharing) {
            preview.content.addView(ui.label("仅交给接收应用处理；如果出现接收入口选择器，请继续自行选择。这里不能确认文字已发送。"));
        }
        preview.setPrimary(sharing ? "交给接收应用" : "打开此应用", () -> {
            if (!activity.foreground || !live(owner)) { preview.setError("请回到原对话后重新确认。"); return; }
            preview.setBusy(true, "正在交给系统…");
            try {
                activity.startActivity(prepared.intent); close(); activity.notice(prepared.acceptedMessage);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                preview.setBusy(false, null); preview.setError("应用已变化或系统拒绝此操作。请返回后刷新应用列表。");
            }
        });
        preview.setSecondary(sharing ? "返回编辑" : "取消", preview::dismiss); preview.show();
    }

    private DialogUi.Sheet sheet(String title, String description) {
        DialogUi.Sheet sheet = ui.create("设备工具", title, description); sheets.add(sheet);
        sheet.dialog.setOnDismissListener(ignored -> {
            sheets.remove(sheet);
            if (browser == sheet) { browser = null; searchId++; if (delayedSearch != null) handler.removeCallbacks(delayedSearch); delayedSearch = null; }
        });
        return sheet;
    }
    private Button button(String title, Runnable action) { return ChatSurfaceUi.pillButton(activity, AppPalette.read(activity), title, false, false, action); }
    private boolean live(DialogUi.Sheet sheet) { return sheet != null && sheets.contains(sheet) && sheet.dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed(); }
    void close() {
        searchId++; if (delayedSearch != null) handler.removeCallbacks(delayedSearch); delayedSearch = null;
        for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss(); sheets.clear(); browser = null;
    }
}
