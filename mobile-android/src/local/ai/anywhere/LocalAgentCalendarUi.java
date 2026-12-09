package local.ai.anywhere;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.CheckBox;
import android.view.View;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.json.JSONObject;

/** Runtime permission and per-turn calendar consent. Calendar data stays off the UI thread. */
final class LocalAgentCalendarUi {
    private static int nextPermission = 0x6500;
    private final MainActivity activity;
    private volatile Turn turn;
    private Request pending;
    private CalendarFollowup followup;
    private final Map<Integer, Request> permissions = new HashMap<>();

    private static final class Turn {
        final LocalAgentCalendar calendar;
        volatile boolean closed;
        LocalAgentCalendar.CalendarChoice choice;
        final boolean followupRequested;
        Turn(MainActivity activity, String userText) { calendar = new LocalAgentCalendar(activity); followupRequested = CalendarFollowup.requested(userText); }
        void close() { closed = true; calendar.close(); }
    }
    private static final class Request {
        final Turn turn;
        final LocalAgentRunner.Cancellation cancel;
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean finished, accepted;
        String selected;
        AlertDialog dialog;
        String permission;
        boolean permissionReturned;
        boolean notifyAttendees;
        Request(Turn turn, LocalAgentRunner.Cancellation cancel) { this.turn = turn; this.cancel = cancel; }
    }
    LocalAgentCalendarUi(MainActivity activity) { this.activity = activity; }
    void beginTurn() { beginTurn(""); }
    void beginTurn(String userText) {
        Turn previous = turn; if (previous != null) previous.close(); turn = new Turn(activity, userText);
        activity.runOnUiThread(() -> { if (pending != null && pending.turn == previous) finish(pending, false); if (followup != null) { followup.close(); followup = null; } });
    }
    void close() {
        if (turn != null) turn.close();
        activity.runOnUiThread(() -> { if (pending != null) finish(pending, false); permissions.clear(); if (followup != null) { followup.close(); followup = null; } });
    }
    void resume() {
        if (followup != null) followup.resume();
        if (pending != null && pending.permissionReturned) settlePermission(pending);
    }
    boolean onRequestPermissionsResult(int requestCode, String[] requested, int[] grants) {
        if (followup != null && followup.onRequestPermissionsResult(requestCode)) return true;
        Request request = permissions.remove(requestCode);
        if (request == null) return false;
        request.permissionReturned = true;
        settlePermission(request); return true;
    }
    private void settlePermission(Request request) {
        if (request.finished) return;
        if (!valid(request)) { finish(request, false); return; }
        // Android can deliver permission results before onResume has restored foreground state.
        if (!activity.foreground) return;
        finish(request, granted(request.permission));
    }
    String execute(String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
        Turn owner = turn; cancellation.throwIfCancelled();
        if (owner == null || owner.closed || !activity.foreground) return "当前对话不在前台或本轮已结束，未访问系统日历。请回到对话后重新发起。";
        if (name.equals("select_system_calendar")) return choose(owner, cancellation);
        if (owner.choice == null) return "本轮尚未选择系统日历。请先调用 select_system_calendar，由用户选择。";
        if (!granted(Manifest.permission.READ_CALENDAR)) return "读取日历权限已不可用。请重新选择日历并取得授权。";
        if (name.equals("read_calendar_events")) {
            String result = owner.calendar.query(text(args, "start_date", 10, false), text(args, "end_date", 10, false), text(args, "cursor", 128, true), cancellation);
            requireCurrent(owner, cancellation); return result;
        }
        if (!owner.choice.writable) return "本轮选择的日历是只读的，未进行写入。可由用户重新选择可写日历，或使用原来的日历草稿入口。";
        final LocalAgentCalendar.Prepared prepared;
        final boolean creating = name.equals("create_calendar_event");
        if (creating) prepared = owner.calendar.prepareCreate(text(args, "title", 200, false), text(args, "start", 64, false),
                text(args, "end", 64, false), text(args, "time_zone", 100, false), allDay(args), cancellation);
        else if (name.equals("reschedule_calendar_event")) prepared = owner.calendar.prepareReschedule(text(args, "event", 128, false),
                text(args, "start", 64, false), text(args, "end", 64, false), text(args, "time_zone", 100, false), cancellation);
        else throw new IllegalArgumentException("未知系统日历工具。");
        requireCurrent(owner, cancellation);
        Request confirm = new Request(owner, cancellation);
        boolean approved = await(confirm, () -> {
            AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(creating ? "确认创建日程？" : "确认日程改期？")
                    .setMessage(prepared.detail + "\n\n确认后将直接写入所选系统日历；回执及事件内容会发给本轮模型。")
                    .setNegativeButton("取消", (d, which) -> finish(confirm, false))
                    .setPositiveButton(creating ? "创建日程" : "确认改期", (d, which) -> permit(confirm, Manifest.permission.WRITE_CALENDAR));
            if (!creating) {
                CheckBox notify = new CheckBox(activity); notify.setText("改期成功后，逐一预览参会人的短信草稿"); notify.setChecked(owner.followupRequested);
                confirm.notifyAttendees = owner.followupRequested;
                notify.setOnCheckedChangeListener((button, checked) -> confirm.notifyAttendees = checked);
                builder.setView(notify);
            }
            AlertDialog dialog = builder.create();
            show(confirm, dialog);
        });
        if (!approved) return "已取消或未取得写入日历权限，未执行本次日程写入。";
        requireCurrent(owner, cancellation);
        if (!activity.foreground || !granted(Manifest.permission.WRITE_CALENDAR)) return "当前未处于已授权的前台对话，未执行日程写入。";
        // Prepared checks the original event immediately before writing and reads back the result.
        // Do not discard a completed provider receipt merely because cancellation raced the write.
        String receipt = prepared.execute(cancellation);
        LocalAgentCalendar.Followup invitation = prepared.followup();
        if (!confirm.notifyAttendees || invitation == null || owner != turn || owner.closed || cancellation.isCancelled()) return receipt;
        // Calendar already committed. A cancelled SMS follow-up must not erase its true receipt.
        CountDownLatch done = new CountDownLatch(1); String[] note = {"日程改期已完成；短信跟进已关闭，未确认任何实际发送。"};
        CalendarFollowup[] active = new CalendarFollowup[1];
        cancellation.onCancel(() -> {
            done.countDown(); activity.runOnUiThread(() -> { if (active[0] != null) active[0].close(); });
        });
        activity.runOnUiThread(() -> {
            if (owner != turn || owner.closed || cancellation.isCancelled() || !activity.foreground) { done.countDown(); return; }
            active[0] = new CalendarFollowup(activity, invitation, () -> owner == turn && !owner.closed && !cancellation.isCancelled(), status -> {
                note[0] = status; if (followup == active[0]) followup = null; done.countDown();
            }); followup = active[0]; followup.open();
        });
        try { done.await(); }
        catch (InterruptedException cancelled) { activity.runOnUiThread(() -> { if (active[0] != null) active[0].close(); }); Thread.currentThread().interrupt(); }
        finally { cancellation.onCancel(null); }
        return new JSONObject(receipt).put("local_sms_followup", note[0]).toString();
    }
    private String choose(Turn owner, LocalAgentRunner.Cancellation cancellation) throws Exception {
        if (!granted(Manifest.permission.READ_CALENDAR)) {
            Request permission = new Request(owner, cancellation);
            boolean allowed = await(permission, () -> show(permission, new AlertDialog.Builder(activity)
                    .setTitle("读取系统日历列表？")
                    .setMessage("授权后只在手机上显示可用日历的名称和来源。由你选定一个日历后，本轮 Agent 才能查询其中的事件并发给当前模型；写入仍需逐次确认。")
                    .setNegativeButton("取消", (d, which) -> finish(permission, false))
                    .setPositiveButton("选择日历", (d, which) -> permit(permission, Manifest.permission.READ_CALENDAR)).create()));
            if (!allowed) return "未取得读取系统日历的授权，未查询事件。";
        }
        requireCurrent(owner, cancellation);
        List<LocalAgentCalendar.CalendarChoice> calendars = owner.calendar.calendars(cancellation);
        requireCurrent(owner, cancellation);
        Request selecting = new Request(owner, cancellation);
        boolean accepted = await(selecting, () -> {
            if (calendars.isEmpty()) {
                show(selecting, new AlertDialog.Builder(activity).setTitle("选择本轮日历")
                        .setMessage("这部手机没有可用的系统日历。请先在系统日历应用配置一个日历；本次未读取或写入事件。")
                        .setNegativeButton("关闭", (d, which) -> finish(selecting, false)).create()); return;
            }
            RadioGroup options = new RadioGroup(activity); options.setOrientation(LinearLayout.VERTICAL);
            for (LocalAgentCalendar.CalendarChoice calendar : calendars) {
                RadioButton row = new RadioButton(activity); row.setId(View.generateViewId());
                row.setText(calendar.name + " · 来源：" + calendar.account + " · " + (calendar.writable ? "可写" : "只读"));
                row.setContentDescription("选用日历：" + calendar.name); row.setTextColor(AppPalette.read(activity).text);
                row.setTag(calendar.handle); options.addView(row);
            }
            ScrollView scroll = new ScrollView(activity); scroll.addView(options);
            AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("选择本轮日历")
                    .setMessage("只允许本轮查询所选日历，事件内容会发给当前模型。不会发送其他日历的列表；创建和改期仍需逐次确认。")
                    .setView(scroll).setNegativeButton("取消", (d, which) -> finish(selecting, false))
                    .setPositiveButton("用于本轮查询", (d, which) -> finish(selecting, selecting.selected != null)).create();
            show(selecting, dialog); dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            options.setOnCheckedChangeListener((group, id) -> {
                RadioButton checked = group.findViewById(id); selecting.selected = checked == null ? null : (String) checked.getTag();
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(selecting.selected != null);
            });
        });
        if (!accepted) return "已取消本次日历选择，未读取事件。";
        requireCurrent(owner, cancellation);
        LocalAgentCalendar.CalendarChoice chosen = null;
        for (LocalAgentCalendar.CalendarChoice candidate : calendars) if (candidate.handle.equals(selecting.selected)) chosen = candidate;
        if (chosen == null) return "所选日历已变化，请重新选择。";
        String result = owner.calendar.select(chosen.handle, cancellation);
        requireCurrent(owner, cancellation); owner.choice = chosen; return result;
    }
    private boolean await(Request request, Runnable display) throws Exception {
        request.cancel.onCancel(() -> {
            // Release the worker immediately. Late permission callbacks still fail the scope check.
            request.accepted = false; request.finished = true; request.done.countDown();
            activity.runOnUiThread(() -> dismiss(request));
        });
        activity.runOnUiThread(() -> {
            if (!valid(request) || !activity.foreground || pending != null) { finish(request, false); return; }
            pending = request;
            try { display.run(); } catch (RuntimeException unavailable) { finish(request, false); }
        });
        try { request.done.await(); request.cancel.throwIfCancelled(); return request.accepted; }
        finally { request.cancel.onCancel(null); if (!request.finished) activity.runOnUiThread(() -> finish(request, false)); }
    }
    private void permit(Request request, String permission) {
        if (!valid(request) || !activity.foreground) { finish(request, false); return; }
        if (granted(permission)) { finish(request, true); return; }
        request.permission = permission; request.permissionReturned = false;
        int code = nextPermission++; if (nextPermission >= 0x7000) nextPermission = 0x6500;
        permissions.put(code, request);
        try { activity.requestPermissions(new String[]{permission}, code); }
        catch (RuntimeException unavailable) { permissions.remove(code); finish(request, false); }
    }
    private void show(Request request, AlertDialog dialog) {
        request.dialog = dialog; dialog.setOnCancelListener(d -> finish(request, false)); dialog.show();
    }
    private boolean valid(Request request) {
        return !request.finished && request.turn == turn && !request.turn.closed && !request.cancel.isCancelled()
                && !activity.isFinishing() && !activity.isDestroyed();
    }
    private void finish(Request request, boolean accepted) {
        if (!request.finished) { request.accepted = accepted && valid(request); request.finished = true; request.done.countDown(); }
        dismiss(request);
    }
    private void dismiss(Request request) {
        if (request.dialog != null) { request.dialog.setOnCancelListener(null); request.dialog.dismiss(); request.dialog = null; }
        if (pending == request) pending = null;
    }
    private boolean granted(String permission) { return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }
    private void requireCurrent(Turn owner, LocalAgentRunner.Cancellation cancellation) throws Exception {
        cancellation.throwIfCancelled();
        if (owner != turn || owner.closed || activity.isDestroyed()) throw new IllegalStateException("原提问已结束，日历选择已失效。");
    }
    private static String text(JSONObject args, String field, int maximum, boolean blank) {
        Object value = args.opt(field);
        if (!(value instanceof String) || ((String)value).length() > maximum || (!blank && ((String)value).trim().isEmpty()))
            throw new IllegalArgumentException("日历参数无效：" + field);
        return (String)value;
    }
    static boolean allDay(JSONObject args) {
        Object value = args.opt("all_day");
        if (value instanceof Boolean) return (Boolean)value;
        if ("true".equals(value)) return true;
        if ("false".equals(value)) return false;
        throw new IllegalArgumentException("all_day 须为 true 或 false。");
    }
}
