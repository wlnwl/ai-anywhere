package local.ai.anywhere;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static local.ai.anywhere.CommandLedger.*;

/** Account-level view over the existing, authorized project and connector directory. */
final class TaskCenterUi {
    private final MainActivity app;
    final ResultExports exports;
    private String account = "", origin = "", request = "", status = "全部", query = "";
    private Dialog dialog;
    private DialogUi.Sheet detail;
    private AppPalette palette;
    private LinearLayout list, tabs, filters;
    private ScrollView scroll;
    private TextView sync;
    private JSONObject directory;
    private List<Run> runs = Collections.emptyList();
    private boolean deliveries, dirty;
    private int limit;
    private final Runnable reload = this::refresh;

    TaskCenterUi(MainActivity app) { this.app = app; exports = new ResultExports(app); }

    void authenticated(String id, String url) {
        if (!id.equals(account) || !url.equals(origin)) close();
        account = id;
        origin = url;
    }

    void close() {
        if (detail != null) detail.dismiss();
        detail = null;
        if (dialog != null) dialog.dismiss();
        exports.cancel();
        clear();
        account = origin = "";
    }

    private void clear() {
        request = query = "";
        dirty = false;
        directory = null;
        runs = Collections.emptyList();
        app.syncHandler.removeCallbacks(reload);
        list = tabs = filters = null;
        sync = null;
        scroll = null;
        dialog = null;
    }

    private int dp(int n) { return app.dp(n); }
    private LinearLayout box(boolean horizontal) {
        LinearLayout view = new LinearLayout(app);
        view.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (horizontal) view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView label(String text, int size, int ink, boolean bold) {
        TextView view = new TextView(app);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(ink);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(dp(3), dp(3), dp(3), dp(3));
        return view;
    }

    private void tab(LinearLayout row, String name, boolean selected, Runnable click, boolean fill) {
        Button button = ChatSurfaceUi.pillButton(app, palette, name, false, selected, click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(fill ? 0 : -2, -2, fill ? 1f : 0f);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(6));
        button.setSelected(selected);
        row.addView(button, lp);
    }

    void open(boolean results) {
        if (dialog != null) return;
        if (account.isEmpty() || origin.isEmpty() || !app.relayAuthenticated) {
            app.notice("请先登录团队账号");
            return;
        }
        app.endComputerDiagnostic();
        palette = AppPalette.read(app);
        deliveries = results;
        status = "全部";
        limit = 24;
        ChatSurfaceUi.Screen screen = ChatSurfaceUi.createFullscreen(app, palette);
        dialog = screen.dialog;
        LinearLayout top = box(true);
        top.addView(ChatSurfaceUi.headerIconButton(app, palette, UiIcon.Shape.BACK, "返回", false, dialog::dismiss));
        tabs = box(true);
        top.addView(tabs, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(ChatSurfaceUi.headerIconButton(app, palette, UiIcon.Shape.REFRESH, "刷新", false, this::refresh));
        screen.root.addView(top);
        EditText search = app.popupUi.field("搜索项目、任务、Agent 或文件", "", false);
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable value) {
                query = value.toString().trim().toLowerCase(Locale.ROOT);
                resetList();
            }
        });
        screen.root.addView(search);
        HorizontalScrollView strip = new HorizontalScrollView(app);
        strip.setHorizontalScrollBarEnabled(false);
        filters = box(true);
        strip.addView(filters);
        screen.root.addView(strip);
        sync = label("正在读取项目…", 12, palette.muted, false);
        screen.root.addView(sync);
        scroll = new ScrollView(app);
        list = box(false);
        scroll.addView(list);
        screen.root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setOnDismissListener(v -> { if (dialog == v) clear(); });
        dialog.show();
        screen.root.requestFocus();
        drawTabs();
        refresh();
    }

    private void drawTabs() {
        tabs.removeAllViews();
        tab(tabs, "任务指挥", !deliveries, () -> switchTo(false), true);
        tab(tabs, "成果交付", deliveries, () -> switchTo(true), true);
    }

    private void switchTo(boolean results) {
        deliveries = results;
        status = "全部";
        drawTabs();
        resetList();
    }

    void resume() { if (dialog != null) refresh(); }

    private void refresh() {
        if (dialog == null || !request.isEmpty() || !app.foreground) return;
        dirty = false;
        request = UUID.randomUUID().toString();
        sync.setText("正在同步…");
        app.js("researchRequest('collab.list',{includeDirectDevices:true}," + JSONObject.quote(request) + "," + JSONObject.quote(account)
                + "," + JSONObject.quote(origin) + ")");
    }

    void event(JSONObject event) {
        if (account.isEmpty() || !account.equals(event.optString("teamAccountId")) || !origin.equals(event.optString("relayOrigin"))) return;
        if (exports.event(event, origin) || dialog == null) return;
        if ("researchChanged".equals(event.optString("type"))) {
            if (!dirty) { dirty = true; schedule(500); }
            return;
        }
        if (request.isEmpty() || !request.equals(event.optString("requestId"))) return;
        request = "";
        JSONObject data = event.optJSONObject("data");
        if (!event.optBoolean("ok") || data == null || !account.equals(data.optString("viewerId"))) {
            sync.setText(directory == null ? "无法读取项目，点击右上角重试" : "刷新失败 · 当前显示上次结果");
        } else {
            directory = data;
            runs = collect(data);
            sync.setText("最近同步 " + ChatSurfaceUi.formatTime(System.currentTimeMillis()) + " · 任务按原帖去重，成果保留历史轮次");
            draw();
        }
        schedule(dirty ? 250 : 30000);
    }

    private void schedule(int delay) {
        app.syncHandler.removeCallbacks(reload);
        app.syncHandler.postDelayed(reload, delay);
    }

    private void resetList() {
        if (dialog == null) return;
        limit = 24;
        scroll.scrollTo(0, 0);
        draw();
    }

    private void draw() {
        if (directory == null) return;
        filters.removeAllViews();
        list.removeAllViews();
        String[] options = deliveries ? new String[]{"全部", "文件", "补丁", "测试", "报告"}
                                      : new String[]{"全部", ACTION, RUNNING, BLOCKED, DONE, "直聊"};
        for (String option : options) {
            int count = 0;
            for (Run run : runs) if (accept(run, option)) count++;
            String title = option.equals("直聊") ? "直聊设备" : option + " " + count;
            tab(filters, title, option.equals(status), () -> { status = option; resetList(); }, false);
        }
        if (!deliveries && (status.equals("直聊") || status.equals("全部") || status.equals(RUNNING) || status.equals(ACTION)))
            drawDevices();
        int count = 0;
        for (Run run : runs) {
            if (!accept(run, status)) continue;
            if (++count > limit) continue;
            String text = run.project.optString("name") + (run.post == null ? "" : " · 第 " + run.round + " 轮");
            String time = ChatSurfaceUi.formatTime(run.at);
            LinearLayout card = box(false);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(ChatSurfaceUi.rounded(app, palette.panelSurface, palette.rim, DesignTokens.RADIUS_PANEL));
            LinearLayout head = box(true);
            TextView project = label(text, 12, palette.muted, false);
            project.setSingleLine(true);
            project.setEllipsize(TextUtils.TruncateAt.END);
            head.addView(project, new LinearLayout.LayoutParams(0, -2, 1));
            head.addView(label(run.state, 12, run.state.equals(BLOCKED) ? palette.error : palette.accent, true));
            card.addView(head);
            TextView title = label(run.title, 15, palette.text, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(title);
            if (!run.detail.isEmpty()) card.addView(label(run.detail, 13, palette.text, false));
            if (!run.reason.isEmpty() && !run.state.equals(DONE)) {
                TextView reason = label(run.reason, 13, palette.muted, false);
                reason.setMaxLines(2);
                reason.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(reason);
            }
            String evidence = (run.files > 0 ? "文件 " + run.files + " · " : "") +
                    (run.patches > 0 ? "补丁 " + run.patches + " · " : "") +
                    (run.tests > 0 ? "测试命令 " + (run.tests - run.failedTests) + "/" + run.tests + " · " : "");
            card.addView(label(evidence + time + "   ›", 12, palette.muted, false));
            card.setFocusable(true);
            card.setOnClickListener(v -> showDetails(run));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            list.addView(card, lp);
        }
        if (count > limit) list.addView(ChatSurfaceUi.pillButton(app, palette, "查看更多", false, false, () -> { limit += 24; draw(); }));
        if (list.getChildCount() == 0) list.addView(label(deliveries ? "没有符合条件的交付记录" : "没有符合条件的任务", 15, palette.muted, false));
    }

    private boolean accept(Run run, String option) {
        if (!deliveries) return run.latest && (option.equals("全部") || option.equals(run.state)) && run.matches(query);
        if (run.outputs.isEmpty() || !run.matches(query)) return false;
        switch (option) {
            case "文件": return run.files > 0;
            case "补丁": return run.patches > 0;
            case "测试": return run.tests > 0;
            case "报告": return !run.state.equals(RUNNING);
            default: return true;
        }
    }

    private void drawDevices() {
        for (JSONObject device : rows(directory, "directDevices")) {
            String name = device.optString("name"), id = device.optString("deviceId");
            int approval = device.optInt("approval", -1), running = device.optInt("running", -1);
            boolean online = device.optBoolean("online");
            if (id.isEmpty() || !name.toLowerCase(Locale.ROOT).contains(query) ||
                    (status.equals(ACTION) && (!online || approval < 1)) ||
                    (status.equals(RUNNING) && (!online || running < 1)) ||
                    (status.equals("全部") && (!online || (running < 1 && approval < 1)))) continue;
            String extra = device.optBoolean("partial") ? "+" : "";
            String caption = online ? "直聊 · 待审批 " + (approval >= 0 ? approval + extra : "—") + " · 运行中 " +
                    (running >= 0 ? running + extra : "—") : "直聊 · 设备离线";
            list.addView(app.popupUi.actionLink(name, caption, () -> {
                if (!online || !app.deviceIsOnline(id)) { toast("设备不在线，请刷新"); return; }
                dialog.dismiss();
                app.notificationTarget = null;
                if (!app.ready || !id.equals(app.selectedDeviceId)) app.selectComputer(id, name);
                app.taskInbox.open(!status.equals(RUNNING) && approval > 0 ? "approval" : "running");
            }));
        }
        if (status.equals("直聊") && !directory.has("directDevices"))
            list.addView(label("当前中继暂不提供设备汇总，请在直聊页选择电脑。", 14, palette.muted, false));
    }

    private void toast(String value) { Toast.makeText(app, value, Toast.LENGTH_SHORT).show(); }

    private void showDetails(Run run) {
        String id = run.project.optString("id");
        DialogUi.Sheet sheet = app.popupUi.create(run.project.optString("name"), run.state +
                (run.post == null ? "" : " · 第 " + run.round + " 轮"), null);
        TextView goal = label(run.title, 14, palette.text, true);
        goal.setMaxLines(3);
        goal.setEllipsize(TextUtils.TruncateAt.END);
        goal.setOnClickListener(v -> goal.setMaxLines(goal.getMaxLines() == 3 ? Integer.MAX_VALUE : 3));
        sheet.content.addView(goal);
        detail = sheet;
        sheet.dialog.setOnDismissListener(v -> { if (detail == sheet) detail = null; });
        if (!run.reason.isEmpty()) sheet.content.addView(app.popupUi.label(run.reason));
        for (JSONObject task : run.steps) {
            String role = phase(task);
            String state = task.optString("status");
            String statusName = "completed".equals(state) ? "完成" : "failed".equals(state) ? "失败" :
                    "queued".equals(state) ? "排队" : "running".equals(state) ? "执行中" : "已取消";
            String name = task.optString("roomAgentName", task.optString("title"));
            String line = (role.isEmpty() ? "" : role + " · ") + name + " · " + statusName;
            String verdict = verdict(task);
            sheet.content.addView(label(line + (verdict.isEmpty() ? "" : " · " + verdict), 14, palette.accent, true));
            JSONObject managed = task.optJSONObject("roomManaged");
            if (managed != null && managed.optJSONArray("retainedWorkIds") != null)
                sheet.content.addView(app.popupUi.label("沿用前次交付 " + managed.optJSONArray("retainedWorkIds").length() + " 项"));
            String note = task.optString("result");
            if (!note.isEmpty()) {
                TextView body = label(note, 14, palette.text, false);
                body.setMaxLines(5);
                body.setEllipsize(TextUtils.TruncateAt.END);
                body.setOnClickListener(v -> body.setMaxLines(body.getMaxLines() == 5 ? Integer.MAX_VALUE : 5));
                sheet.content.addView(body);
            }
            if (!run.outputs.contains(task)) continue;
            JSONObject tree = task.optJSONObject("worktree");
            if (tree != null) sheet.content.addView(app.popupUi.label("工作树 " + tree.optString("path") + "\n基线 " + tree.optString("base")));
            for (JSONObject test : rows(task, "publicationTests")) {
                int code = test.optInt("exitCode", -1);
                sheet.content.addView(label(test.optString("command") + " · 退出码 " + code, 13, code == 0 ? palette.text : palette.error, false));
            }
            if (!task.optString("worktreePatchHash").isEmpty())
                sheet.content.addView(app.popupUi.actionLink("下载 Git 补丁", task.optString("worktreePatchHash"),
                        () -> exports.request(origin, account, id, task, null)));
            if (task.has("artifactIssue")) sheet.content.addView(label("成果未上传 · " + task.optString("artifactIssue"), 13, palette.error, false));
            for (JSONObject file : rows(task, "publicationArtifacts")) {
                long size = file.optLong("size");
                String sizeText = size < 1024 ? size + " B" : String.format(Locale.ROOT, "%.1f KB", size / 1024.0);
                sheet.content.addView(app.popupUi.actionLink("下载 · " + file.optString("name"), sizeText + " · SHA-256 " + file.optString("sha256"),
                        () -> exports.request(origin, account, id, task, file)));
            }
            JSONObject receipt = task.optJSONObject("deliveryReceipt");
            if (receipt != null) sheet.content.addView(app.popupUi.label(receipt.optString("branch") + " · " + receipt.optString("commit") + "\n" + receipt.optString("pr")));
        }
        sheet.setSecondary("导出报告", () -> exports.report(run));
        sheet.setPrimary(run.post == null ? "查看项目" : "查看原帖", () -> {
            sheet.dismiss();
            openSource(run);
            if (dialog != null) dialog.dismiss();
        });
        sheet.show();
    }

    private void openSource(Run run) {
        String project = run.project.optString("id");
        JSONObject room = run.project.optJSONObject("coordinatorRoom");
        boolean court = room != null && "three-provinces".equals(room.optString("template"));
        String workspace = run.post == null ? "" : run.post.optString("workspaceId");
        JSONObject research = ResearchProjectProvisioner.find(directory, project);
        if (run.post != null && workspace.isEmpty() && (court || (research != null && project.equals(research.optString("id"))))) {
            app.researchRoom.openThread(court, project, run.post.optString("id"), run.round);
            return;
        }
        Uri.Builder link = Uri.parse(origin).buildUpon().path("/workspace").appendQueryParameter("project", project);
        if (!workspace.isEmpty()) link.appendQueryParameter("workspace", workspace);
        if (run.post != null) link.appendQueryParameter("section", "room").fragment("room-message-" + run.post.optString("id"));
        try { app.startActivity(new Intent(Intent.ACTION_VIEW, link.build())); }
        catch (android.content.ActivityNotFoundException e) { toast("请安装浏览器以查看项目。"); }
    }
}
