package local.ai.anywhere;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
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
    private static final String[] STAGES = {"拟案", "复核", "派工", "执行", "验收", "汇总"};
    private final MainActivity app;
    final ResultExports exports;
    private final ProjectControls controls;
    private String account = "", origin = "", request = "", status = "全部", query = "";
    private Dialog dialog;
    private DialogUi.Sheet detail;
    private Run detailRun;
    private AppPalette palette;
    private LinearLayout list, tabs, filters;
    private ScrollView scroll;
    private TextView sync;
    private JSONObject directory;
    private List<Run> runs = Collections.emptyList();
    private boolean deliveries, dirty, health;
    private String checkId = "";
    private int limit;
    private final Runnable reload = this::refresh;

    TaskCenterUi(MainActivity app) {
        this.app = app;
        exports = new ResultExports(app);
        controls = new ProjectControls(app, this::refresh);
    }

    void authenticated(String id, String url) {
        if (!id.equals(account) || !url.equals(origin)) close();
        account = id;
        origin = url;
    }

    void close() {
        if (detail != null) detail.dismiss();
        detail = null;
        detailRun = null;
        if (dialog != null) dialog.dismiss();
        exports.cancel();
        clear();
        account = origin = "";
    }

    private void clear() {
        controls.close();
        request = query = checkId = "";
        health = false;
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
        LinearLayout meta = box(true);
        meta.addView(sync, new LinearLayout.LayoutParams(0, -2, 1));
        tab(meta, "通道健康", false, () -> {
            health = true;
            drawTabs();
            resetList();
        }, false);
        tab(meta, "项目设置", false, () -> {
            if (directory != null) controls.open(directory, account, origin, null);
        }, false);
        screen.root.addView(meta);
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
        tab(tabs, "任务指挥", !health && !deliveries, () -> switchTo(false), true);
        tab(tabs, "成果交付", !health && deliveries, () -> switchTo(true), true);
    }

    private void switchTo(boolean results) {
        health = false;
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
        if (exports.event(event, origin) || dialog == null || controls.event(event)) return;
        if ("researchChanged".equals(event.optString("type"))) {
            if (!dirty) { dirty = true; schedule(500); }
            return;
        }
        if (!checkId.isEmpty() && checkId.equals(event.optString("requestId"))) {
            checkId = "";
            JSONObject result = event.optJSONObject("data");
            toast(event.optBoolean("ok") && result != null ? "检查结果 · " + agentState(result.optString("state"))
                    : ChatSurfaceUi.friendlyError(event.optString("error", "检查失败")));
            dirty = true;
            refresh();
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
            sync.setText("最近同步 " + ChatSurfaceUi.formatTime(System.currentTimeMillis()));
            draw();
            refreshManagedDetail();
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
        if (health) { drawHealth(); return; }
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
            String text = run.project.optString("name") + (run.publication != null ? " · 作业" : run.post == null ? "" :
                    " · 第 " + run.round + " 轮" + (deliveries && run.latestAccepted ? " · 最新验收通过" : !run.latest ? " · 历史" : ""));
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
            if (run.managed) addProgress(card, palette, run);
            else if (!run.detail.isEmpty()) card.addView(label(run.detail, 13, palette.text, false));
            if (!run.reason.isEmpty() && !run.state.equals(DONE)) {
                TextView reason = label(run.reason, 13, palette.muted, false);
                reason.setMaxLines(2);
                reason.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(reason);
            }
            String evidence = (run.files > 0 ? "文件 " + run.files + " · " : "") +
                    (run.patches > 0 ? "补丁 " + run.patches + " · " : "") +
                    (run.tests > 0 ? "测试命令 " + (run.tests - run.failedTests) + "/" + run.tests + " · " : "");
            if (!run.managed || !evidence.isEmpty())
                card.addView(label(evidence + (run.managed ? "详情" : time) + "   ›", 12, palette.muted, false));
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
        if (!deliveries) return run.latest && (run.publication == null || !run.publication.has("archivedAt")) &&
                (option.equals("全部") || option.equals(run.state)) && run.matches(query);
        if (run.outputs.isEmpty() || !run.matches(query)) return false;
        switch (option) {
            case "文件": return run.files > 0;
            case "补丁": return run.patches > 0;
            case "测试": return run.tests > 0;
            case "报告": return !run.state.equals(RUNNING);
            default: return true;
        }
    }

    static String agentState(String state) {
        switch (state) {
            case "connected": return "节点在线";
            case "offline": return "离线";
            case "healthy": return "可用";
            case "expiring": return "登录即将到期";
            case "login": return "需要重新登录";
            case "limited": return "请求限流中";
            case "quota": return "额度不足";
            case "uncertain": return "送达待核对";
            case "binding": return "绑定已变更";
            case "unavailable": return "服务暂不可用";
            case "busy": return "使用中";
            case "disabled": return "已停用";
            default: return "尚未验证";
        }
    }

    private void drawHealth() {
        list.addView(label("Agent 健康中心", 18, palette.text, true));
        list.addView(label("只读检查不发消息。节点在线仅代表连接正常。", 12, palette.muted, false));
        java.util.Map<String,JSONObject> checks = new java.util.HashMap<>();
        for (JSONObject item : rows(directory, "agentHealth")) checks.put(item.optString("id"), item);
        int count = 0;
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        for (JSONObject route : rows(directory, "agentCatalog")) {
            String id = route.optString("id");
            String name = route.optString("roomName", route.optString("name", id));
            if (!(name + " " + route.optString("runtime")).toLowerCase(Locale.ROOT).contains(query)) continue;
            count++;
            JSONObject entry = checks.get(id);
            String state = entry != null ? entry.optString("state") : !route.optBoolean("online") ? "offline"
                    : id.startsWith("api:") ? "unknown" : "connected";
            LinearLayout card = box(false);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(ChatSurfaceUi.rounded(app, palette.panelSurface, palette.rim, DesignTokens.RADIUS_PANEL));
            card.addView(label(name, 15, palette.text, true));
            card.addView(label(agentState(state), 13, palette.accent, true));
            if ("offline".equals(state) && !id.startsWith("api:")) {
                long seen = route.optLong("lastSeenAt");
                if (seen > 0) card.addView(label("最后在线 " + format.format(new java.util.Date(seen)), 12, palette.muted, false));
                card.addView(label("托管任务可由项目已授权的候补接管，直聊仍等待原设备。", 13, palette.muted, false));
            }
            if (entry != null) {
                StringBuilder info = new StringBuilder();
                String[] keys = {"checkedAt","lastSuccess","expiresAt","blockedUntil"};
                String[] titles = {"检查于","最近成功","登录到期","暂停派发至"};
                for (int i = 0; i < keys.length; i++) if (entry.optLong(keys[i]) > 0)
                    info.append(titles[i]).append(" ").append(format.format(new java.util.Date(entry.optLong(keys[i])))).append("   ");
                long due = entry.optLong("nextProbeAt");
                if (entry.optInt("failures") > 0 && due > System.currentTimeMillis() && due != entry.optLong("blockedUntil"))
                    info.append("最早复查 ").append(format.format(new java.util.Date(due))).append("   ");
                if (entry.has("latencyMs")) info.append(entry.optLong("latencyMs")).append(" ms   ");
                if (entry.optInt("failures") > 0) info.append("连续失败 ").append(entry.optInt("failures")).append(" 次");
                if (info.length() > 0) card.addView(label(info.toString().trim(), 12, palette.muted, false));
                if ("login".equals(state)) card.addView(label(route.optString("runtime").startsWith("botark-")
                        ? "请在对应设备的 BotArk 中重新登录，再点检查" : "请检查通道密钥和账号权限", 13, palette.muted, false));
                if (directory.optBoolean("canManageChannels") && id.startsWith("api:") &&
                        ("login".equals(state) || "binding".equals(state) || "quota".equals(state))) {
                    boolean nativeHost = route.optString("runtime").startsWith("botark-");
                    card.addView(ChatSurfaceUi.pillButton(app, palette, nativeHost ? "管理 BotArk" : "通道设置", false, false, () -> {
                        Uri dest = Uri.parse(origin).buildUpon().path("/workspace").clearQuery()
                                .appendQueryParameter("view", nativeHost ? "botark" : "api").build();
                        try { app.startActivity(new Intent(Intent.ACTION_VIEW, dest)); }
                        catch (android.content.ActivityNotFoundException e) { toast("请安装浏览器以管理通道"); }
                    }));
                }
                if (directory.optBoolean("canManageChannels") && entry.optBoolean("probe") && !"busy".equals(state)) {
                    card.addView(ChatSurfaceUi.pillButton(app, palette, "立即检查", false, false, () -> {
                        if (!checkId.isEmpty()) { toast("正在检查，请稍后"); return; }
                        checkId = UUID.randomUUID().toString();
                        sync.setText("正在检查…");
                        app.js("researchRequest('agent.probe',{id:" + JSONObject.quote(id) + "}," + JSONObject.quote(checkId)
                                + "," + JSONObject.quote(account) + "," + JSONObject.quote(origin) + ")");
                    }));
                }
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            list.addView(card, lp);
        }
        if (count == 0) list.addView(label("没有匹配的 Agent", 14, palette.muted, false));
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

    void addProgress(LinearLayout target, AppPalette colors, Run run) {
        target.addView(label(run.progress(), 13, colors.accent, true));
        boolean live = run.state.equals(RUNNING) || run.state.equals(ACTION);
        if (live && run.stage > 0) {
            SpannableStringBuilder flow = new SpannableStringBuilder();
            for (int i = 0; i < STAGES.length; i++) {
                if (i > 0) flow.append(" › ");
                int start = flow.length();
                flow.append(STAGES[i]);
                if (i + 1 == run.stage) {
                    flow.setSpan(new ForegroundColorSpan(colors.accent), start, flow.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    flow.setSpan(new StyleSpan(Typeface.BOLD), start, flow.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            TextView path = label("", 12, colors.muted, false);
            path.setText(flow);
            target.addView(path);
        }
        if (!run.detail.isEmpty()) target.addView(label(run.detail, 13, colors.text, false));
        String time = run.progressAt > 0 ? "最近进展 " + ChatSurfaceUi.formatTime(run.progressAt) : live ? "等待首次进展" : "";
        String elapsed = run.elapsed(System.currentTimeMillis());
        if (!elapsed.isEmpty()) time += (time.isEmpty() ? "" : " · ") + "已用 " + elapsed;
        if (!time.isEmpty()) target.addView(label(time, 12, colors.muted, false));
        String note = !run.retained.isEmpty() ? "沿用 " + run.retained.size() + " 份回执" : "";
        if (live && run.deadline > 0) note += (note.isEmpty() ? "" : " · ") + "本轮截止 " + ChatSurfaceUi.formatTime(run.deadline);
        if (!note.isEmpty()) target.addView(label(note, 12, colors.muted, false));
    }

    private void refreshManagedDetail() {
        if (detail == null || detailRun == null) return;
        for (Run next : runs) {
            if (!next.managed || next.post == null || next.round != detailRun.round ||
                    !next.project.optString("id").equals(detailRun.project.optString("id")) ||
                    !next.post.optString("id").equals(detailRun.post.optString("id"))) continue;
            if (detailRun.latest == next.latest && detailRun.latestAccepted == next.latestAccepted &&
                    detailRun.at == next.at && (detailRun.state.equals(DONE) || detailRun.state.equals(BLOCKED))) return;
            detail.content.removeAllViews();
            fillDetails(detail, next);
            return;
        }
        detail.dismiss();
    }

    private void showDetails(Run run) {
        DialogUi.Sheet sheet = app.popupUi.create(run.project.optString("name"), run.managed ? "总指挥托管 · 第 " + run.round + " 轮" : run.state +
                (run.publication != null ? " · 作业" : run.post == null ? "" : " · 第 " + run.round + " 轮" + (run.latestAccepted ? " · 最新验收通过" : !run.latest ? " · 历史" : "")), null);
        detail = sheet;
        sheet.dialog.setOnDismissListener(v -> { if (detail == sheet) { detail = null; detailRun = null; } });
        fillDetails(sheet, run);
        sheet.show();
    }

    private void fillDetails(DialogUi.Sheet sheet, Run run) {
        detailRun = run.managed && run.post != null ? run : null;
        TextView goal = label(run.title, 14, palette.text, true);
        goal.setMaxLines(3);
        goal.setEllipsize(TextUtils.TruncateAt.END);
        goal.setOnClickListener(v -> goal.setMaxLines(goal.getMaxLines() == 3 ? Integer.MAX_VALUE : 3));
        sheet.content.addView(goal);
        if (run.managed) {
            sheet.content.addView(label(run.state + (run.latest ? "" : " · 历史"), 13, run.state.equals(BLOCKED) ? palette.error : palette.accent, true));
            addProgress(sheet.content, palette, run);
        }
        if (!run.reason.isEmpty()) sheet.content.addView(app.popupUi.label(run.reason));
        if (run.publication != null) {
            if (run.state.equals(ACTION)) sheet.content.addView(app.popupUi.label("请由发布者进入工作台查看并确认方案。"));
            String acceptance = run.publication.optString("acceptance");
            if (!acceptance.isEmpty()) sheet.content.addView(app.popupUi.label("验收要求 · " + acceptance));
        }
        if (!run.checklist.isEmpty()) {
            sheet.content.addView(label("验收清单", 15, palette.accent, true));
            for (JSONObject item : run.checklist) {
                String state = item.optString("status"), evidence = item.optString("evidence");
                boolean missing = "missing".equals(state);
                String mark = missing ? "缺失" : "passed".equals(state) ? "通过" : "待验";
                sheet.content.addView(label(mark + " · " + item.optString("label"), 14, missing ? palette.error : palette.text, true));
                if (!evidence.isEmpty()) sheet.content.addView(label(evidence, 13, palette.muted, false));
            }
        }
        for (JSONObject task : run.steps) if (!run.replaced.contains(task)) addStep(sheet.content, run, task, false);
        if (!run.replaced.isEmpty()) {
            LinearLayout history = box(false);
            history.setVisibility(View.GONE);
            sheet.content.addView(app.popupUi.actionLink("已替换的结果 · " + run.replaced.size(),
                    "点按展开或收起，旧版不计入当前交付", () -> {
                        if (history.getChildCount() == 0) for (JSONObject task : run.steps)
                            if (run.replaced.contains(task)) addStep(history, run, task, true);
                        history.setVisibility(history.getVisibility() == View.GONE ? View.VISIBLE : View.GONE);
                    }));
            sheet.content.addView(history);
        }
        sheet.content.addView(app.popupUi.actionLink("项目记忆与故障接管", "查看项目共享信息和候补节点",
                () -> controls.open(directory, account, origin, run.project)));
        sheet.setSecondary("导出报告", () -> exports.report(run, false));
        sheet.setPrimary(run.publication != null ? ("proposed".equals(run.publication.optString("status")) ? "查看方案" : "打开作业")
                : run.post == null ? "查看项目" : "查看原帖", () -> {
            sheet.dismiss();
            openSource(run);
            if (dialog != null) dialog.dismiss();
        });
    }

    private String routeName(String id) {
        for (JSONObject agent : rows(directory, "agentCatalog"))
            if (id.equals(agent.optString("id"))) return agent.optString("name", id);
        return id;
    }

    private void addStep(LinearLayout target, Run run, JSONObject task, boolean historical) {
        String id = run.project.optString("id");
        String role = phase(task);
        String state = task.optString("status");
        String statusName = "completed".equals(state) ? "完成" : "failed".equals(state) ? "失败" :
                "queued".equals(state) ? "排队" : "running".equals(state) ? "执行中" : "已取消";
        String name = task.optString("roomAgentName", task.optString("title"));
        String line = (systemSummary(task) ? role : (role.isEmpty() ? "" : role + " · ") + name) + " · " + statusName;
        String verdict = verdict(task);
        String prefix = historical ? "已替换 · " : run.retained.contains(task.optString("id")) ? "沿用 · " : "";
        target.addView(label(prefix + line + (verdict.isEmpty() ? "" : " · " + verdict), 14, palette.accent, true));
        JSONObject handover = task.optJSONObject("handover");
        if (handover != null) target.addView(app.popupUi.label("故障接管 · " + routeName(handover.optString("from")) +
                " → " + routeName(handover.optString("to")) + " · " + ChatSurfaceUi.formatTime(handover.optLong("at")) +
                "\n" + handover.optString("reason")));
        String note = resultText(task);
        if (!note.isEmpty()) {
            TextView body = label(note, 14, palette.text, false);
            body.setMaxLines(5);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setOnClickListener(v -> body.setMaxLines(body.getMaxLines() == 5 ? Integer.MAX_VALUE : 5));
            target.addView(body);
            if (!historical && "completed".equals(state) && directory.optBoolean("canContinueCourt"))
                target.addView(ChatSurfaceUi.pillButton(app, palette, "摘录到项目记忆", false, false,
                        () -> controls.capture(directory, account, origin, run.project, note)));
        }
        if (!historical && !run.outputs.contains(task)) return;
        JSONObject tree = task.optJSONObject("worktree");
        if (tree != null) target.addView(app.popupUi.label("工作树 " + tree.optString("path") + "\n基线 " + tree.optString("base")));
        for (JSONObject test : rows(task, "publicationTests")) {
            int code = test.optInt("exitCode", -1);
            target.addView(label(test.optString("command") + " · 退出码 " + code, 13, code == 0 ? palette.text : palette.error, false));
        }
        if (!task.optString("worktreePatchHash").isEmpty())
            target.addView(app.popupUi.actionLink(historical ? "历史 Git 补丁" : "下载 Git 补丁", task.optString("worktreePatchHash"),
                    () -> exports.request(origin, account, id, task, null)));
        for (JSONObject old : rows(task, "workerHistory"))
            for (JSONObject previous : rows(old, "artifacts"))
                target.addView(app.popupUi.actionLink("历史文件 · " + previous.optString("name"), previous.optString("sha256"),
                        () -> exports.request(origin, account, id, task, previous)));
        if (task.has("artifactIssue")) target.addView(label("成果未上传 · " + task.optString("artifactIssue"), 13, palette.error, false));
        for (JSONObject file : rows(task, "publicationArtifacts")) {
            long size = file.optLong("size");
            String sizeText = size < 1024 ? size + " B" : size < 1048576 ? String.format(Locale.ROOT, "%.1f KiB", size / 1024.0)
                    : String.format(Locale.ROOT, "%.1f MiB", size / 1048576.0);
            target.addView(app.popupUi.actionLink((historical ? "下载旧版 · " : "下载 · ") + file.optString("name"),
                    sizeText + " · SHA-256 " + file.optString("sha256"),
                    () -> exports.request(origin, account, id, task, file)));
            if (!historical && (run.latest || run.latestAccepted) && DONE.equals(run.state) && ResultExports.isApk(file.optString("name")))
                target.addView(ChatSurfaceUi.pillButton(app, palette, "下载并安装 APK", false, true,
                        () -> exports.request(origin, account, id, task, file, true)));
        }
        JSONObject receipt = task.optJSONObject("deliveryReceipt");
        if (receipt != null) target.addView(app.popupUi.label(receipt.optString("branch") + " · " + receipt.optString("commit") + "\n" + receipt.optString("pr")));
    }

    private void openSource(Run run) {
        String project = run.project.optString("id");
        JSONObject room = run.project.optJSONObject("coordinatorRoom");
        boolean court = room != null && "three-provinces".equals(room.optString("template"));
        String workspace = run.publication != null ? run.publication.optString("workspaceId") : run.post == null ? "" : run.post.optString("workspaceId");
        JSONObject research = ResearchProjectProvisioner.find(directory, project);
        if (run.publication == null && run.post != null && workspace.isEmpty() && (court || (research != null && project.equals(research.optString("id"))))) {
            app.researchRoom.openThread(court, project, run.post.optString("id"), run.round);
            return;
        }
        Uri.Builder link = Uri.parse(origin).buildUpon().path("/workspace").appendQueryParameter("project", project);
        if (!workspace.isEmpty()) link.appendQueryParameter("workspace", workspace);
        if (run.publication != null) link.appendQueryParameter("run", run.publication.optString("id"));
        else if (run.post != null) link.appendQueryParameter("section", "room").fragment("room-message-" + run.post.optString("id"));
        try { app.startActivity(new Intent(Intent.ACTION_VIEW, link.build())); }
        catch (android.content.ActivityNotFoundException e) { toast("请安装浏览器以查看项目。"); }
    }
}
