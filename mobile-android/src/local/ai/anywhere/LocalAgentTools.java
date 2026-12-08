package local.ai.anywhere;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.Settings;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import org.json.JSONArray;
import org.json.JSONObject;

/** All actions originate in the local chat. Document grants are chosen by the Android picker. */
final class LocalAgentTools implements LocalAgentRunner.ToolDispatcher {
    private final MainActivity activity;
    private Pending pending;
    private volatile DiagnosticTurn diagnostic;
    // Give successive pickers distinct IDs so delayed responses cannot settle another request.
    private static int nextPickerId = 0x4000;

    LocalAgentTools(MainActivity activity) { this.activity = activity; }
    void beginTurn(String userMessage) {
        diagnostic = ChatDiagnosticSession.matches(userMessage) ? new DiagnosticTurn() : null;
    }
    public JSONArray definitions() {
        JSONArray tools = LocalAgentToolCatalog.definitions();
        if (diagnostic != null) tools.put(LocalAgentToolCatalog.diagnostic(DiagnosticPipeline.help()));
        return tools;
    }

    public String execute(String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
        cancellation.throwIfCancelled();
        if ("read_clock".equals(name)) return java.time.ZonedDateTime.now().toString();
        if ("read_device_status".equals(name)) {
            String topic = LocalAgentToolCatalog.string(args, "topic", 16);
            if (!Arrays.asList(LocalAgentToolCatalog.STATUS).contains(topic)) throw new IllegalArgumentException("未知手机读数");
            PhoneChatDiagnostics.Result sample = PhoneChatDiagnostics.collect(activity,
                    PhoneChatDiagnostics.Kind.valueOf(topic.toUpperCase(Locale.ROOT)));
            return sample.text;
        }
        Pending request = new Pending(name, cancellation);
        switch (name) {
            case "read_diagnostic_query":
                request.turn = diagnostic;
                if (request.turn == null || request.turn.stopped) return "这轮手机诊断已结束。";
                try { request.query = DiagnosticPipeline.parse(LocalAgentToolCatalog.string(args, "query", 1024)); }
                catch (IllegalArgumentException invalid) { return "查询未执行：" + invalid.getMessage(); }
                request.detail = "允许手机 Agent 使用 Root 读取以下诊断数据并发送给本轮模型？\n\n" + request.query.command;
                break;
            case "schedule_reminder":
                request.remindAt = LocalAgentToolCatalog.time(LocalAgentToolCatalog.string(args, "time", 64));
                request.remindTitle = LocalAgentToolCatalog.string(args, "title", 200);
                request.detail = "设置本机提醒「" + request.remindTitle + "」\n" + args.getString("time") + "。省电模式可能延迟通知。";
                break;
            case "list_reminders":
                request.detail = "将待办提醒的时间、内容和编号发送到当前对话使用的模型。";
                break;
            case "cancel_reminder":
                String id = LocalAgentToolCatalog.string(args, "id", 40);
                for (LocalAgentReminders.Entry entry : LocalAgentReminders.list(activity))
                    if (entry.id.equals(id)) { request.remindId = id; request.detail = "取消「" + entry.title + "」\n" + entry.when(); break; }
                if (request.remindId == null) return "未找到指定的待办提醒。";
                break;
            case "open_phone_screen":
                String screen = LocalAgentToolCatalog.string(args, "screen", 20);
                request.intent = systemScreen(screen);
                request.detail = "打开系统页面：" + screen;
                break;
            case "select_installed_app":
                request.intent = new Intent(Intent.ACTION_PICK_ACTIVITY)
                        .putExtra(Intent.EXTRA_INTENT, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER));
                request.detail = "从系统列表选择一个应用并打开";
                break;
            case "open_named_app":
                String appName = LocalAgentToolCatalog.string(args, "name", 120).trim();
                if (appName.isEmpty()) return "请提供应用显示名称。";
                android.content.pm.PackageManager packages = activity.getPackageManager();
                Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                java.util.List<Intent> matches = new java.util.ArrayList<>();
                for (android.content.pm.ResolveInfo info : packages.queryIntentActivities(launcher, 0)) {
                    if (!info.activityInfo.exported || !appName.equalsIgnoreCase(info.loadLabel(packages).toString().trim())) continue;
                    matches.add(new Intent(launcher).setClassName(info.activityInfo.packageName, info.activityInfo.name));
                }
                if (matches.isEmpty()) return "没有找到名称完全匹配的应用。可向用户核实桌面名称，或使用系统应用选择器。";
                request.intent = matches.remove(0);
                if (!matches.isEmpty()) {
                    request.intent = Intent.createChooser(request.intent, "选择要打开的「" + appName + "」")
                            .putExtra(Intent.EXTRA_INITIAL_INTENTS, matches.toArray(new android.os.Parcelable[0]));
                }
                request.detail = "打开应用「" + appName + "」";
                break;
            case "compose_calendar_event":
                String title = LocalAgentToolCatalog.string(args, "title", 200);
                long start = LocalAgentToolCatalog.time(LocalAgentToolCatalog.string(args,"start",64));
                long end = LocalAgentToolCatalog.time(LocalAgentToolCatalog.string(args,"end",64));
                if (end <= start) throw new IllegalArgumentException("结束时间必须晚于开始时间");
                request.intent = new Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                        .putExtra(CalendarContract.Events.TITLE, title)
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end);
                request.detail = "打开日历草稿「" + title + "」。时间为 " + args.getString("start") + " 至 " + args.getString("end") + "。请在日历中核对并保存。";
                break;
            case "pick_text_document":
                request.intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain");
                request.detail = "选择一个纯文本文件（最多 16 KiB）。所选文件的正文将随当前对话发送给你配置的模型。";
                break;
            case "set_alarm":
                String time = LocalAgentToolCatalog.string(args, "time", 5);
                int minutes = LocalAgentToolCatalog.alarmMinutes(time);
                String alarmLabel = LocalAgentToolCatalog.string(args, "label", 120);
                request.intent = new Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, minutes / 60).putExtra(AlarmClock.EXTRA_MINUTES, minutes % 60)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, alarmLabel).putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                request.detail = "在系统时钟中设置 " + time + " 的闹钟「" + alarmLabel + "」";
                break;
            case "set_timer":
                int seconds = LocalAgentToolCatalog.timerSeconds(LocalAgentToolCatalog.string(args, "seconds", 5));
                String timerLabel = LocalAgentToolCatalog.string(args, "label", 120);
                request.intent = new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, timerLabel).putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                request.detail = "在系统时钟中设置 " + seconds + " 秒倒计时「" + timerLabel + "」";
                break;
            case "open_map":
                String place = LocalAgentToolCatalog.string(args, "place", 300);
                request.intent = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)));
                request.detail = "在地图中搜索「" + place + "」";
                break;
            case "compose_dial":
                String number = LocalAgentToolCatalog.string(args, "number", 32);
                if (!number.matches("\\+?[0-9][0-9() -]{1,30}")) throw new IllegalArgumentException("请输入普通电话号码");
                request.intent = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null));
                request.detail = "在拨号界面填入 " + number + "，由你拨出。";
                break;
            case "compose_email":
                String subject = LocalAgentToolCatalog.string(args, "subject", 200);
                String body = LocalAgentToolCatalog.string(args, "body", 8000);
                request.intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:?subject=" + Uri.encode(subject) + "&body=" + Uri.encode(body)))
                        .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body);
                request.detail = "打开邮件草稿「" + subject + "」\n\n" + body;
                break;
            case "open_web_page":
                Uri url = Uri.parse(LocalAgentToolCatalog.string(args, "url", 2048));
                if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null)
                    throw new IllegalArgumentException("请提供完整的 HTTPS 网页地址");
                request.intent = new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE);
                request.detail = "在浏览器打开\n" + url;
                break;
            case "save_text_document":
                String filename = LocalAgentToolCatalog.filename(LocalAgentToolCatalog.string(args, "filename", 120));
                String content = LocalAgentToolCatalog.string(args, "content", LocalAgentToolCatalog.TEXT_BYTES);
                request.write = content.getBytes(StandardCharsets.UTF_8);
                if (request.write.length > LocalAgentToolCatalog.TEXT_BYTES) throw new IllegalArgumentException("正文超过 16 KiB");
                request.intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/plain").putExtra(Intent.EXTRA_TITLE, filename);
                request.detail = "选位置保存「" + filename + "」\n\n" + content;
                break;
            default: throw new IllegalArgumentException("不支持此工具");
        }
        cancellation.onCancel(() -> activity.runOnUiThread(() -> finish(request, false)));
        activity.runOnUiThread(() -> present(request));
        request.done.await();
        cancellation.throwIfCancelled();
        if (request.query != null && request.authorized) {
            if (request.turn != diagnostic || request.turn.stopped) return "诊断已结束。";
            LocalShell.Execution execution = LocalShell.command(request.query.command, request.query.root, LocalShell.COMMAND_TIMEOUT_MS);
            cancellation.onCancel(execution::cancel);
            cancellation.throwIfCancelled();
            LocalShell.Result result = execution.run();
            if (request.query.root && (result.status != LocalShell.Status.EXITED || result.exitCode != 0)) request.turn.stopped = true;
            return "规范命令：" + request.query.command + "\n身份：" + (request.query.root ? "Root" : "普通应用")
                    + "\n退出码：" + result.exitCode + "，状态：" + result.status + "\n"
                    + ChatDiagnosticSession.safeOutput(result.output) + (result.truncated ? "\n[输出已截断]" : "");
        }
        if (request.message != null) return request.message;
        if (request.uri == null) return "已取消，操作未完成。";
        if (request.write == null) return LocalAgentToolCatalog.readText(activity.getContentResolver().openInputStream(request.uri));
        try (OutputStream out = activity.getContentResolver().openOutputStream(request.uri, "wt")) {
            if (out == null) throw new IOException("无法打开所选保存位置");
            out.write(request.write);
        }
        return "已保存用户选择的纯文本文档。";
    }

    private void present(Pending request) {
        if (request.cancel.isCancelled() || !activity.foreground || activity.isFinishing() || activity.isDestroyed() || pending != null) {
            finish(request, false);
            return;
        }
        pending = request;
        if (request.query != null && (!request.query.root || activity.remembersDiagnosticRoot())) {
            launch(request);
            return;
        }
        request.dialog = new AlertDialog.Builder(activity).setTitle("手机 Agent").setMessage(request.detail)
                .setNegativeButton("取消", (d, which) -> finish(request, false))
                .setPositiveButton("继续", (d, which) -> launch(request)).create();
        request.dialog.setOnCancelListener(d -> finish(request, false));
        request.dialog.show();
    }

    private void launch(Pending request) {
        if (request.cancel.isCancelled() || pending != request || !activity.foreground) { finish(request, false); return; }
        try {
            switch (request.name) {
                case "read_diagnostic_query":
                    request.authorized = request.turn == diagnostic && !request.turn.stopped;
                    finish(request, request.authorized);
                    break;
                case "schedule_reminder":
                    try {
                        LocalAgentReminders.Entry entry = LocalAgentReminders.add(activity, request.remindTitle, request.remindAt);
                        request.message = "本机已保存提醒，编号 " + entry.id + "，时间 " + entry.when();
                    } catch (IllegalArgumentException | IllegalStateException failure) { request.message = failure.getMessage(); }
                    finish(request, true);
                    break;
                case "cancel_reminder":
                    request.message = LocalAgentReminders.remove(activity, request.remindId) ? "已取消所选本机提醒。" : "指定提醒已结束或移除。";
                    finish(request, true);
                    break;
                case "list_reminders":
                    StringBuilder list = new StringBuilder();
                    for (LocalAgentReminders.Entry entry : LocalAgentReminders.list(activity)) {
                        list.append(entry.id).append(" | ").append(entry.when()).append(" | ").append(entry.title).append('\n');
                    }
                    request.message = list.length() == 0 ? "当前没有待办提醒。" : list.toString();
                    finish(request, true);
                    break;
                case "select_installed_app":
                case "pick_text_document":
                case "save_text_document":
                    request.id = nextPickerId++;
                    if (nextPickerId > 0x7fff) nextPickerId = 0x4000;
                    activity.startActivityForResult(request.intent, request.id);
                    break;
                default:
                    activity.startActivity(request.intent);
                    request.message = request.name.equals("compose_calendar_event")
                            ? "系统已打开日历事件草稿，保存状态由用户在日历中决定。" : "系统已接受打开页面请求。";
                    finish(request, true);
            }
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            request.message = "系统无法打开这个页面或选择器。";
            finish(request, true);
        }
    }

    boolean onActivityResult(int requestCode, int result, Intent data) {
        Pending request = pending;
        if (request == null || request.id < 0 || requestCode != request.id) return false;
        if (result != Activity.RESULT_OK || data == null || request.cancel.isCancelled()) {
            finish(request, false);
            return true;
        }
        if ("select_installed_app".equals(request.name)) {
            ComponentName selected = data.getComponent();
            Intent target = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            boolean launcher = false;
            if (selected != null) for (android.content.pm.ResolveInfo item : activity.getPackageManager().queryIntentActivities(target.setPackage(selected.getPackageName()),0)) {
                if (item.activityInfo.exported && item.activityInfo.name.equals(selected.getClassName())) { launcher = true; break; }
            }
            if (launcher) try {
                activity.startActivity(target.setComponent(selected));
                request.message = "已请求打开用户选中的应用：" + selected.getPackageName();
            } catch (android.content.ActivityNotFoundException | SecurityException failure) {
                request.message = "无法打开所选应用。";
            } else request.message = "选择器未返回可打开的桌面应用。";
        } else if (data.getData() != null && "content".equals(data.getData().getScheme())) request.uri = data.getData();
        finish(request, true);
        return true;
    }

    private void finish(Pending request, boolean keepResult) {
        if (request.done.getCount() == 0) return;
        if (pending == request) pending = null;
        if (!keepResult) { request.message = "已取消，操作未完成。"; request.uri = null; }
        if (!keepResult && request.turn != null) request.turn.stopped = true;
        if (request.dialog != null) request.dialog.dismiss();
        request.done.countDown();
    }

    private static Intent systemScreen(String screen) {
        switch (screen) {
            case "settings": return new Intent(Settings.ACTION_SETTINGS);
            case "wifi": return new Intent(Settings.ACTION_WIFI_SETTINGS);
            case "bluetooth": return new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            case "display": return new Intent(Settings.ACTION_DISPLAY_SETTINGS);
            case "storage": return new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
            case "battery": return new Intent(Intent.ACTION_POWER_USAGE_SUMMARY);
            case "alarms": return new Intent(AlarmClock.ACTION_SHOW_ALARMS);
            case "calendar": return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR);
            default: throw new IllegalArgumentException("未知的系统页面");
        }
    }

    private static final class DiagnosticTurn { volatile boolean stopped; }

    private static final class Pending {
        final String name;
        final LocalAgentRunner.Cancellation cancel;
        final CountDownLatch done = new CountDownLatch(1);
        int id = -1;
        Intent intent;
        DiagnosticTurn turn;
        DiagnosticPipeline query;
        boolean authorized;
        String detail, message;
        String remindTitle, remindId;
        long remindAt;
        Uri uri;
        byte[] write;
        AlertDialog dialog;
        Pending(String name, LocalAgentRunner.Cancellation cancel) { this.name = name; this.cancel = cancel; }
    }
}
