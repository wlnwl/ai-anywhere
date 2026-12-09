package local.ai.anywhere;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Read-only task previews, plus explicit clock confirmations through the existing task controller. */
final class LocalAgentMikaUi {
    private final MainActivity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private DialogUi.Sheet sheet, settings;
    private BooleanSupplier current;
    private Predicate<String> save;
    private MikaAppControl.ReadConnection connection;
    private MikaTaskHistory.Listing listing;
    private MikaTaskHistory.Task previewed;
    private TextView body;
    private LinearLayout taskRows;
    private Thread reader;
    private long generation;
    private String savedPreview;
    private BooleanSupplier taskOwner;

    LocalAgentMikaUi(MainActivity activity) { this.activity = activity; }

    static boolean matches(String text) { return command(text) != null; }
    static boolean listsTasks(String text) {
        String command = command(text);
        return command != null && (command.isEmpty() || command.equals("任务"));
    }
    private static String command(String text) {
        if (text == null) return null;
        int start = 0, end = text.length();
        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        if (end - start < 5 || !text.regionMatches(true, start, "/Mika", 0, 5)) return null;
        start += 5;
        if (start < end && !Character.isWhitespace(text.charAt(start))) return null;
        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        return text.substring(start, end);
    }

    void open(String command, BooleanSupplier current, Predicate<String> save) {
        close(); this.current = current; this.save = save;
        if (!current.getAsBoolean() || !activity.foreground) return;
        if (listsTasks(command)) showList(true);
        else {
            String goal = MikaClockRequest.goal(command);
            if (goal == null) showCreationInfo(); else showClockPreview(goal);
        }
    }

    void openQuery(String text, BooleanSupplier current, Predicate<String> save) {
        close(); this.current = current; this.save = save;
        if (!current.getAsBoolean() || !activity.foreground) return;
        MikaTaskQuery.Kind query = MikaTaskQuery.match(text);
        if (query == MikaTaskQuery.Kind.RECENT) showList(true);
        else close();
    }

    static MikaTaskHistory.Task newest(MikaTaskHistory.Listing listing) {
        MikaTaskHistory.Task latest = null;
        for (MikaTaskHistory.Task task : listing.tasks) if (latest == null || task.startedAtMillis > latest.startedAtMillis) latest = task;
        return latest;
    }
    static String readLatestAnswer(MikaTaskHistory history) throws java.io.IOException {
        MikaTaskHistory.Listing listing = history.list(MikaTaskHistory.MAX_LIMIT);
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("本机任务查询已取消");
        MikaTaskHistory.Task latest = newest(listing);
        if (latest == null) return "Mika 本机查询\n" + listing.notice() + "\n"
                + (listing.skipped > 0 ? "没有可安全显示的有效记录，请到 Mika 核对。" : "目前没有公开任务；没有创建或修改任务。");
        String scope = listing.skipped > 0 ? "这是已返回的有效记录中创建时间最新的一项；部分记录无效，不能确认它是全部任务中的最新一项。\n" : "";
        String detail = history.get(latest.id).format();
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("本机任务查询已取消");
        return "Mika 最近任务 · 仅本机查询\n" + scope + detail;
    }

    private void showClockPreview(String goal) {
        if (activity.mikaControl.localReadOnly()) { activity.mikaControl.showReadOnlyTaskInfo(); return; }
        DialogUi.Sheet owner = page("交给 Mika 前确认", "这是将交给 Mika 的完整目标。只有点“交给 Mika”才提交一次任务；后续确认或接管仍在 Mika 内处理。AI Anywhere 的模型和待办队列不会收到它，当前草稿会保留。");
        TextView goalView = activity.popupUi.label(goal); goalView.setTextIsSelectable(true);
        goalView.setContentDescription("Mika 固定任务目标"); owner.content.addView(goalView);
        owner.content.addView(activity.popupUi.actionLink("查看已有任务", "只读查看公开任务及答复", () -> showList(true)));
        owner.setPrimary("交给 Mika", () -> {
            if (!live(owner) || taskOwner != null) return;
            owner.setPrimaryEnabled(false); dismissPage();
            BooleanSupplier original = current;
            taskOwner = () -> current == original && original.getAsBoolean();
            activity.mikaControl.prepare("/Mika " + goal, taskOwner, text -> {
                if (current != original || !original.getAsBoolean() || !activity.foreground || save == null) return;
                taskOwner = null;
                if (!save.test(text)) { activity.notice("任务状态未能保存；可从 Mika 任务列表重新查看。"); return; }
                showList(true);
            }, "保存状态到当前对话", id -> {
                if (current != original || !original.getAsBoolean() || !activity.foreground) return;
                taskOwner = null; showTask(id);
            });
        });
        owner.setSecondary("取消", this::close); owner.show();
    }

    private void showCreationInfo() {
        DialogUi.Sheet owner = page("请到 Mika 创建任务",
                "这个目标不属于手机 Agent 当前支持的明确时钟请求，没有提交给 Mika，也没有发送给模型。请打开 Mika，亲自输入目标并处理它要求的确认；当前草稿会保留。\n\n可在这里输入：\n/Mika 查看闹钟\n/Mika 倒计时 5 分钟\n/Mika 闹钟 07:30\n\n这些请求会先预览，点“交给 Mika”才提交。输入 /Mika 或 /Mika 任务可查看已公开任务。");
        owner.setPrimary("打开 Mika", () -> { if (live(owner)) { close(); activity.mikaControl.openSavedMika(); } });
        owner.setSecondary("返回对话", this::close); owner.show();
    }

    private void showList(boolean refresh) {
        DialogUi.Sheet owner = page("Mika 任务",
                "只读取这部手机上 Mika 任务接口公开的最近任务，不是全部原生聊天或运行日志。点开后可预览状态和答复；只有你点保存，结果才会进入当前本地对话，且不会加入模型上下文或待办队列。");
        body = activity.popupUi.label(""); body.setContentDescription("Mika 任务列表状态");
        owner.content.addView(body);
        taskRows = new LinearLayout(activity); taskRows.setOrientation(LinearLayout.VERTICAL); owner.content.addView(taskRows);
        owner.content.addView(activity.popupUi.actionLink("连接设置", "配置或验证本机 Mika 连接", this::openSettings));
        owner.content.addView(activity.popupUi.actionLink("打开 Mika", "亲自创建任务或处理 Mika 的确认", () -> { if (live(owner)) { close(); activity.mikaControl.openSavedMika(); } }));
        owner.setPrimary("刷新任务列表", this::readList); owner.setSecondary("关闭", this::close);
        owner.show();
        if (refresh || listing == null) readList(); else renderList();
    }

    private void renderList() {
        taskRows.removeAllViews(); body.setText(listing.notice());
        if (listing.tasks.isEmpty()) taskRows.addView(activity.popupUi.label(listing.skipped > 0
                ? "返回的任务记录未能显示，请检查上方提示或到 Mika 查看。"
                : "没有可显示的公开任务。可以到 Mika 中创建任务后再刷新。"));
        for (MikaTaskHistory.Task task : listing.tasks) {
            String title = listTitle(task.goal.isEmpty() ? task.id : task.goal);
            String created = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(task.startedAtMillis));
            View row = activity.popupUi.actionLink(title, MikaTaskApi.statusLabel(task.status) + " · 创建于 " + created, () -> showTask(task.id));
            row.setContentDescription("查看 Mika 任务：" + task.id); taskRows.addView(row);
        }
    }
    static String listTitle(String goal) {
        String oneLine = goal.replace('\r', ' ').replace('\n', ' ');
        return oneLine.length() <= 160 ? oneLine : oneLine.substring(0, 159) + "…";
    }

    private void readList() {
        DialogUi.Sheet owner = sheet;
        if (!live(owner) || reader != null) return;
        body.setText("正在读取 Mika 公开任务…"); taskRows.removeAllViews();
        long request = ++generation; owner.setError(null); owner.setBusy(true, "正在读取…");
        reader = new Thread(() -> {
            MikaAppControl.ReadConnection source = null; MikaTaskHistory.Listing result = null; Exception failure = null;
            try { source = activity.mikaControl.readConnection(); result = source.history.list(20); }
            catch (Exception error) { failure = error; }
            MikaAppControl.ReadConnection observed = source; MikaTaskHistory.Listing found = result; Exception error = failure;
            handler.post(() -> {
                if (request != generation || !live(owner)) return;
                reader = null; owner.setBusy(false, null);
                if (error != null) { listing = null; connection = null; body.setText("尚未取得任务列表"); owner.setError(readError(error)); return; }
                connection = observed; listing = found; renderList();
            });
        }, "local-mika-task-list"); reader.start();
    }

    private void showTask(String id) {
        DialogUi.Sheet owner = page("Mika 任务详情",
                "以下是从 Mika 读取的这项任务。需要回答、确认或接管时，请到 Mika 处理。保存只保留本次预览的文字，不会执行任务，也不会自动发送给模型。");
        body = activity.popupUi.label("正在读取任务详情…"); body.setTextIsSelectable(true);
        body.setContentDescription("Mika 任务详情正文"); owner.content.addView(body);
        owner.content.addView(activity.popupUi.actionLink("刷新任务", "重新读取所选任务，不提交任何操作", () -> readTask(id)));
        View open = activity.popupUi.actionLink("在 Mika 中打开", "到原对话查看或处理任务", () -> {
            if (!live(owner) || previewed == null || !previewed.canOpenConversation() || connection == null) return;
            String conversation = previewed.conversation; boolean development = connection.development;
            close(); activity.mikaControl.openReadConversation(development, conversation);
        });
        open.setEnabled(false); owner.content.addView(open);
        owner.setPrimary("保存到当前对话", () -> savePreview(owner)); owner.setPrimaryEnabled(false);
        owner.setSecondary("返回任务列表", () -> showList(false));
        owner.dialog.setOnCancelListener(ignored -> { if (sheet == owner && current != null && current.getAsBoolean()) showList(false); });
        owner.show(); readTask(id, open);
    }

    private View openTask;
    private void readTask(String id, View open) { openTask = open; readTask(id); }
    private void readTask(String id) {
        DialogUi.Sheet owner = sheet;
        if (!live(owner) || reader != null) return;
        previewed = null; owner.setPrimaryEnabled(false); openTask.setEnabled(false);
        body.setText("正在读取任务详情…");
        long request = ++generation; MikaAppControl.ReadConnection previous = connection;
        owner.setError(null); owner.setBusy(true, "正在读取…");
        reader = new Thread(() -> {
            MikaTaskHistory.Task found = null; MikaAppControl.ReadConnection source = previous; Exception failure = null;
            try { if (source == null) source = activity.mikaControl.readConnection(); found = source.history.get(id); }
            catch (Exception error) { failure = error; }
            MikaTaskHistory.Task result = found; MikaAppControl.ReadConnection observed = source; Exception error = failure;
            handler.post(() -> {
                if (request != generation || !live(owner)) return;
                reader = null; owner.setBusy(false, null);
                if (error != null) { body.setText("本次详情未能读取，不能保存未确认的内容。请刷新或返回任务列表。"); owner.setError(readError(error)); return; }
                connection = observed; previewed = result; body.setText(result.format());
                boolean alreadySaved = result.format().equals(savedPreview);
                owner.setPrimary(alreadySaved ? "已保存到当前对话" : "保存到当前对话", () -> savePreview(owner));
                owner.setPrimaryEnabled(!alreadySaved); openTask.setEnabled(result.canOpenConversation());
            });
        }, "local-mika-task-detail"); reader.start();
    }

    private void savePreview(DialogUi.Sheet owner) {
        if (!live(owner) || reader != null || previewed == null || save == null) return;
        String text = previewed.format();
        if (text.equals(savedPreview)) return;
        if (!save.test(text)) { owner.setError("未能保存到原对话，请保留当前预览后重试。"); return; }
        savedPreview = text; owner.setError(null);
        owner.setPrimary("已保存到当前对话", () -> {}); owner.setPrimaryEnabled(false);
    }

    private void openSettings() {
        if (!live(sheet)) return;
        dismissPage(); listing = null; connection = null;
        settings = activity.mikaControl.openHistorySettings();
        DialogUi.Sheet owner = settings;
        owner.dialog.setOnDismissListener(ignored -> {
            if (settings != owner) return;
            settings = null;
            if (current != null && current.getAsBoolean() && activity.foreground) showList(true); else close();
        });
    }

    private DialogUi.Sheet page(String title, String description) {
        dismissPage();
        DialogUi.Sheet owner = activity.popupUi.create("手机 Agent · Mika", title, description);
        sheet = owner;
        owner.dialog.setOnDismissListener(ignored -> { if (sheet == owner) close(); });
        return owner;
    }
    private boolean live(DialogUi.Sheet owner) {
        return owner != null && sheet == owner && owner.dialog.isShowing() && current != null && current.getAsBoolean()
                && activity.foreground && !activity.isFinishing() && !activity.isDestroyed();
    }
    private void dismissPage() {
        generation++;
        if (reader != null) { reader.interrupt(); reader = null; }
        previewed = null;
        DialogUi.Sheet old = sheet; sheet = null;
        if (old != null) { old.dialog.setOnDismissListener(null); old.dialog.setOnCancelListener(null); old.dismiss(); }
    }
    void close() {
        BooleanSupplier owned = taskOwner; taskOwner = null;
        dismissPage(); current = null; save = null; listing = null; connection = null; savedPreview = null;
        DialogUi.Sheet old = settings; settings = null;
        if (old != null) { old.dialog.setOnDismissListener(null); old.dismiss(); }
        if (owned != null) activity.mikaControl.closeOwned(owned);
    }
    void pause() { if (taskOwner == null && !activity.mikaControl.localAuthorizationPending()) close(); }

    static String readError(Exception error) {
        if (error instanceof MikaTaskApi.ApiException) return error.getMessage();
        if (error instanceof MikaLocalRead.ReadException) return error.getMessage();
        if (error instanceof java.net.SocketTimeoutException) return "Mika 本机读取超时，请检查连接后重试。没有提交或修改任务。";
        if (error instanceof java.net.ConnectException) return "Mika 本机服务尚未接受连接。请打开 Mika 检查连接设置。";
        if (error instanceof MikaAppControl.NoReadConnection) return error.getMessage();
        return "无法读取 Mika 任务，请核对连接或刷新重试。没有提交或修改任务。";
    }

    /** Keep the imported preview out of model history, drafts, queue receipts and run state. */
    static JSONObject withReceipt(JSONObject chat, String text) throws JSONException {
        JSONObject copy = new JSONObject(chat.toString());
        JSONArray rows = copy.optJSONArray("transcript"); if (rows == null) rows = new JSONArray();
        rows.put(new JSONObject().put("role", "mika").put("text", text).put("at", System.currentTimeMillis()));
        copy.put("transcript", rows); return copy;
    }
}
