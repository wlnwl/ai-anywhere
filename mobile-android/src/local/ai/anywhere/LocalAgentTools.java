package local.ai.anywhere;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import java.io.IOException;
import java.io.Closeable;
import java.io.InputStream;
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
    private volatile FolderTurn folderTurn = new FolderTurn();
    private volatile AppTurn appTurn;
    private TurnTools turnTools;
    private final LocalAgentCalendarUi calendarUi;
    private final LocalAgentFileShareUi fileShareUi;
    // Give successive pickers distinct IDs so delayed responses cannot settle another request.
    private static int nextPickerId = 0x4000;

    LocalAgentTools(MainActivity activity) { this.activity = activity; calendarUi = new LocalAgentCalendarUi(activity); fileShareUi = new LocalAgentFileShareUi(activity); }
    void beginTurn(String userMessage) {
        if (turnTools != null) { turnTools.close(); turnTools = null; }
        fileShareUi.close();
        calendarUi.beginTurn();
        appTurn = new AppTurn(activity);
        folderTurn = new FolderTurn();
        diagnostic = ChatDiagnosticSession.matches(userMessage) ? new DiagnosticTurn() : null;
    }
    /** The caller supplies only prior history authorized for this chat and selected model profile. */
    LocalAgentRunner.ToolDispatcher beginTurn(String userMessage, LocalAgentHistoryRead history) {
        return beginTurn(userMessage, history, null, "当前模型");
    }
    LocalAgentRunner.ToolDispatcher beginTurn(String userMessage, LocalAgentHistoryRead history,
                                             LocalAgentRunner.Config config, String modelLabel) {
        beginTurn(userMessage);
        MikaTaskQuery.Kind kind = MikaTaskQuery.match(userMessage);
        MikaAccess mika = kind == MikaTaskQuery.Kind.NONE ? null : new MikaAccess(kind, config, modelLabel);
        turnTools = new TurnTools(this, history, mika);
        return turnTools;
    }
    public JSONArray definitions() {
        JSONArray tools = LocalAgentToolCatalog.definitions();
        JSONArray reminderTools = LocalAgentReminderActions.definitions();
        for (int i=0;i<reminderTools.length();i++) tools.put(reminderTools.optJSONObject(i));
        if (diagnostic != null) tools.put(LocalAgentToolCatalog.diagnostic(DiagnosticPipeline.help()));
        return tools;
    }

    public String execute(String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
        cancellation.throwIfCancelled();
        if ("share_file_to_app".equals(name) || "open_file_in_app".equals(name)) {
            String target = fileTarget(args);
            return handoffFile(target, "open_file_in_app".equals(name) ? LocalAgentFileShare.Mode.OPEN : LocalAgentFileShare.Mode.SHARE, cancellation);
        }
        if (name.equals("select_system_calendar") || name.equals("read_calendar_events") || name.equals("create_calendar_event") || name.equals("reschedule_calendar_event"))
            return calendarUi.execute(name, args, cancellation);
        FolderTurn selectedTurn = folderTurn;
        if ("search_folder_text".equals(name)) {
            if (selectedTurn.folder == null) return "本轮还没有文件夹。请先用 choose_document_folder 让用户选取。";
            String folder = LocalAgentToolCatalog.string(args, "folder", 64);
            String keyword = LocalAgentToolCatalog.string(args, "keyword", 128);
            String cursor = LocalAgentToolCatalog.string(args, "cursor", 64);
            CancellationSignal query = new CancellationSignal(); cancellation.onCancel(query::cancel);
            try { cancellation.throwIfCancelled(); return selectedTurn.folder.search(folder, keyword, cursor, query, cancellation); }
            finally { cancellation.onCancel(null); }
        }
        if ("list_folder_entries".equals(name) || "read_folder_text".equals(name)) {
            if (selectedTurn.folder == null) return "本轮还没有文件夹。请先用 choose_document_folder 让用户选取。";
            boolean list = "list_folder_entries".equals(name);
            String handle = LocalAgentToolCatalog.string(args, list ? "folder" : "file", 64);
            int offset = LocalAgentFolder.offset(LocalAgentToolCatalog.string(args, "offset", 8));
            return folderResult(selectedTurn.folder, handle, offset, list, cancellation);
        }
        if ("read_clock".equals(name)) return java.time.ZonedDateTime.now().toString();
        if ("list_app_entries".equals(name) || "read_app_status".equals(name)) {
            AppTurn owner = appTurn;
            if (owner == null || !activity.foreground) return "请回到手机 Agent 对话后重新发起。";
            String profile = LocalAgentToolCatalog.string(args, "profile", 64);
            boolean status = name.equals("read_app_status");
            if (!Boolean.TRUE.equals(owner.allowProfileSearch) && !(status && profile.equals("current") && Boolean.TRUE.equals(owner.allowSearch)))
                return profile.equals("current") && status ? "请先用 search_installed_apps 取得本轮应用查询授权。"
                        : "请先通过 search_profile_apps 取得本轮资料和入口查询授权。";
            String target = LocalAgentToolCatalog.string(args, "package", 255);
            String result;
            try { result = status ? LocalAgentAppStatus.read(activity, target, profile) : owner.apps.activities(target, profile, appPage(args)); }
            catch (IllegalArgumentException unavailable) { return unavailable.getMessage(); }
            cancellation.throwIfCancelled();
            return owner == appTurn && activity.foreground ? result : "原提问已结束或已离开手机 Agent。";
        }
        if ("read_media_status".equals(name)) return LocalAgentMedia.status(activity);
        if ("read_performance_trend".equals(name)) {
            String focus = performanceFocus(args);
            return performanceTrend(cancellation, () -> PhonePerformanceTrend.collect(activity, focus));
        }
        if ("read_device_status".equals(name)) {
            String topic = LocalAgentToolCatalog.string(args, "topic", 16);
            if (!Arrays.asList(LocalAgentToolCatalog.STATUS).contains(topic)) throw new IllegalArgumentException("未知手机读数");
            PhoneChatDiagnostics.Result sample = PhoneChatDiagnostics.collect(activity,
                    PhoneChatDiagnostics.Kind.valueOf(topic.toUpperCase(Locale.ROOT)));
            return sample.text;
        }
        Pending request = new Pending(name, cancellation);
        switch (name) {
            case "search_installed_apps":
            case "search_profile_apps":
            case "open_app_package":
            case "open_profile_app":
            case "open_app_details":
            case "share_text_to_app":
            case "open_app_link":
                request.appTurn = appTurn;
                if (request.appTurn == null || !activity.foreground) return "请回到手机 Agent 对话后重新发起。";
                if (name.equals("search_installed_apps") || name.equals("search_profile_apps")) {
                    request.profileSearch = name.equals("search_profile_apps");
                    request.appQuery = optionalText(args, "query", LocalAgentApps.MAX_QUERY_CHARS).trim();
                    request.appPage = appPage(args);
                    Boolean consent = request.profileSearch ? request.appTurn.allowProfileSearch : request.appTurn.allowSearch;
                    if (Boolean.FALSE.equals(consent)) return "本轮已取消应用查询。";
                    if (Boolean.TRUE.equals(consent)) return searchApps(request);
                    String scope = request.profileSearch ? "允许本轮 Agent 查询工作资料里的应用？" : "允许本轮 Agent 查询手机应用？";
                    request.detail = scope + "\n\n查询条件：" + (request.appQuery.isEmpty() ? "全部可启动的应用" : request.appQuery)
                            + (request.profileSearch ? "\n范围包括当前资料和系统允许访问的关联资料。匹配的名称、包名、启动入口和资料标识会发给当前模型。"
                                    : "\n匹配到的名称和包名会发给当前模型。") + "本轮还可读取指定应用的启用状态、暂停标志、目标 Android SDK 和系统提供的版本信息。";
                } else {
                    try {
                        String target = LocalAgentToolCatalog.string(args, "package", 255);
                        LocalAgentApps apps = request.appTurn.apps;
                        if (name.equals("open_app_link") && (args.length() != 2 || !args.has("package") || !args.has("url")))
                            throw new IllegalArgumentException("打开应用链接只接受 package 和 url，不接受组件、Intent 或其他参数。");
                        if ((name.equals("open_app_package") || name.equals("share_text_to_app")) && args.has("profile")
                                && !"current".equals(args.opt("profile"))) {
                            return "这个工具仅用于当前资料。没有打开应用或交接文字；打开其他资料请用 open_profile_app。";
                        }
                        switch (name) {
                            case "open_app_package":
                                request.appAction = apps.launch(target);
                                break;
                            case "share_text_to_app":
                                request.appAction = apps.share(target, LocalAgentToolCatalog.string(args, "text", LocalAgentApps.MAX_SHARE_CHARS));
                                break;
                            case "open_app_link":
                                request.appAction = apps.openLink(target, LocalAgentToolCatalog.string(args, "url", LocalAgentApps.MAX_URL_CHARS));
                                break;
                            default:
                                String profile = LocalAgentToolCatalog.string(args, "profile", 64);
                                if (!"current".equals(profile) && !Boolean.TRUE.equals(request.appTurn.allowProfileSearch))
                                    return "请先使用 search_profile_apps 取得本轮授权，并从结果中选取目标资料。";
                                String component = optionalText(args, "component", 512);
                                request.appAction = name.equals("open_profile_app") ? apps.launch(target, profile, component)
                                        : apps.details(target, profile, component);
                        }
                    } catch (IllegalArgumentException unavailable) {
                        return "未执行应用操作。" + unavailable.getMessage();
                    }
                    request.detail = request.appAction.detail;
                }
                break;
            case "control_media_playback":
                request.media = LocalAgentMedia.Command.valueOf(LocalAgentToolCatalog.string(args,"action",12).toUpperCase(Locale.ROOT));
                request.detail = "向系统当前的媒体播放器发送「" + request.media.label + "」。";
                break;
            case "schedule_recurring_reminder":
            case "update_reminder":
                request.reminderAction=LocalAgentReminderActions.prepare(activity,name,args);
                request.detail=request.reminderAction.detail;
                break;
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
                if ("network".equals(screen)) {
                    request.appTurn = appTurn;
                    if (request.appTurn == null || !activity.foreground) return "请先回到当前手机 Agent 对话。";
                    request.networkBefore = PhoneNetworkStatus.read(activity);
                    request.intent = LocalAgentNetworkUi.settingsIntent(activity);
                    request.detail = "打开系统网络设置？\n\n" + request.networkBefore.format()
                            + "\n\n返回本对话后，将重新采样，把前后读数发给本轮模型。";
                } else {
                    LocalAgentSystemScreen destination = LocalAgentSystemScreen.from(screen);
                    request.intent = destination.intent();
                    request.detail = "打开「" + destination.label + "」？";
                }
                break;
            case "select_installed_app":
            case "open_named_app":
                request.appTurn = appTurn;
                if (request.appTurn == null || !activity.foreground) return "请回到手机 Agent 对话后重新发起。";
                String exactName = name.equals("open_named_app") ? LocalAgentToolCatalog.string(args, "name", 120).trim() : null;
                request.appChoices = request.appTurn.apps.currentEntries(exactName);
                if (request.appChoices.isEmpty()) return "当前资料里没有匹配的桌面应用。";
                if (request.appChoices.size() == 1) {
                    LocalAgentApps.Target only = request.appChoices.get(0);
                    request.appAction = request.appTurn.apps.launch(only.packageName, "current", only.component());
                    request.detail = request.appAction.detail;
                } else {
                    request.detail = exactName == null ? "从当前资料选择要打开的应用。" : "在当前资料中选择要打开的「" + exactName + "」。";
                }
                break;
            case "compose_calendar_event":
                String title = LocalAgentToolCatalog.string(args, "title", 200);
                long start = LocalAgentToolCatalog.time(LocalAgentToolCatalog.string(args,"start",64));
                long end = LocalAgentToolCatalog.time(LocalAgentToolCatalog.string(args,"end",64));
                if (end <= start) throw new IllegalArgumentException("结束时间必须晚于开始时间");
                request.intent = LocalAgentOrganizer.eventDraft()
                        .putExtra(CalendarContract.Events.TITLE, title)
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end);
                request.detail = "打开日历草稿「" + title + "」。时间为 " + args.getString("start") + " 至 " + args.getString("end") + "。请在日历中核对并保存。";
                break;
            case "choose_document_folder":
                request.intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                request.detail = "请选择本次提问可用的资料文件夹。Agent 可在这一轮列出里面的文件和子目录、搜索字面关键词，并把选读的 UTF-8 文本或匹配片段发给当前模型。";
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
            case "set_weekday_alarm":
                String weekdayTime=LocalAgentToolCatalog.string(args,"time",5);
                String weekdayLabel=LocalAgentToolCatalog.string(args,"label",120);
                request.intent=LocalAgentOrganizer.weekdayAlarm(weekdayTime,weekdayLabel);
                request.detail="在系统时钟设置周一至周五 "+weekdayTime+" 的闹钟「"+weekdayLabel+"」";
                break;
            case "set_recurring_alarm":
                request.intent = LocalAgentAlarmOptions.intent(args);
                request.detail = LocalAgentAlarmOptions.describe(request.intent);
                break;
            case "compose_all_day_event":
                String eventTitle=LocalAgentToolCatalog.string(args,"title",200);
                String first=LocalAgentToolCatalog.string(args,"first_day",10), last=LocalAgentToolCatalog.string(args,"last_day",10);
                String location=optionalText(args,"location",300), description=optionalText(args,"description",4000);
                request.intent=LocalAgentOrganizer.allDay(eventTitle,java.time.LocalDate.parse(first),java.time.LocalDate.parse(last),location,description);
                request.detail="打开全天日程草稿「"+eventTitle+"」\n"+first+" 至 "+last
                        +(location.isEmpty() ? "" : "\n地点："+location)+(description.isEmpty() ? "" : "\n"+description);
                break;
            case "view_calendar_date":
                java.time.LocalDate day=java.time.LocalDate.parse(LocalAgentToolCatalog.string(args,"date",10));
                request.intent=LocalAgentOrganizer.viewDate(day);
                request.detail="在日历中查看 "+day;
                break;
            case "use_clock_tab":
                request.clockAction=OrganizerAccessibility.Action.valueOf(LocalAgentToolCatalog.string(args,"action",16).toUpperCase(Locale.ROOT));
                request.detail=request.clockAction==OrganizerAccessibility.Action.LIST
                        ? "打开系统时钟，将当前可见的闹钟时间和开关状态发回本轮模型。"
                        : "在系统时钟内切换并确认「"+request.clockAction.title+"」标签。";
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
        if (request.networkReturned && request.message == null) {
            if (request.appTurn != appTurn || !activity.foreground) return "本轮网络复查已结束。";
            PhoneNetworkStatus.Snapshot after = PhoneNetworkStatus.read(activity);
            cancellation.throwIfCancelled();
            if (request.appTurn != appTurn || !activity.foreground) return "本轮网络复查已结束。";
            String receipt = "打开设置前\n" + request.networkBefore.format() + "\n\n回到对话后\n" + after.format()
                    + "\n\n前后变化\n" + after.changesSince(request.networkBefore);
            activity.syncHandler.post(() -> {
                if (request.appTurn == appTurn && activity.foreground && !request.cancel.isCancelled()
                        && activity.localAgentUi != null) activity.localAgentUi.networkReceipt(receipt);
            });
            return receipt;
        }
        if (request.appQuery != null) {
            if (!request.authorized) {
                if (request.profileSearch) request.appTurn.allowProfileSearch = false;
                else request.appTurn.allowSearch = false;
                return "本轮已取消应用查询。";
            }
            return searchApps(request);
        }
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
        if ("choose_document_folder".equals(name)) {
            if (folderTurn != selectedTurn) return "原提问已结束。";
            LocalAgentFolder folder = new LocalAgentFolder(activity.getContentResolver(), request.uri);
            selectedTurn.folder = folder;
            return folderResult(folder, folder.root, 0, true, cancellation);
        }
        CancellationSignal opening = new CancellationSignal();
        cancellation.onCancel(() -> {
            Thread stop = new Thread(opening::cancel, "local-agent-document-open-cancel"); stop.setDaemon(true); stop.start();
        });
        try {
            cancellation.throwIfCancelled();
            try (AssetFileDescriptor document = activity.getContentResolver().openAssetFileDescriptor(request.uri, request.write == null ? "r" : "wt", opening)) {
                cancellation.throwIfCancelled();
                if (document == null) throw new IOException("无法打开所选文档");
                if (request.write == null) return DocumentIo.read(document.createInputStream(), cancellation);
                DocumentIo.write(document.createOutputStream(), request.write, cancellation);
                return "已保存用户选择的纯文本文档。";
            }
        } finally { cancellation.onCancel(null); }
    }
    boolean onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) { return calendarUi.onRequestPermissionsResult(requestCode, permissions, grants); }
    void onResume() {
        fileShareUi.resume();
        calendarUi.resume();
        if (pending != null && pending.networkReturned) finish(pending, true);
    }
    void onPause() {
        fileShareUi.pause();
        if (pending != null && (pending.choosingAppEntry || pending.mika != null)) finish(pending, false);
    }
    void endTurn() {
        fileShareUi.close();
        if (turnTools != null) { turnTools.close(); turnTools = null; }
        calendarUi.close(); appTurn = null;
        if (pending != null && (pending.networkBefore != null || pending.mika != null)) finish(pending, false);
    }

    /** A runner keeps this object, never a replaceable history field on the Activity's tools. */
    static final class TurnTools implements LocalAgentRunner.ToolDispatcher {
        private final LocalAgentRunner.ToolDispatcher delegate;
        private final LocalAgentHistoryRead history;
        private final String definitions;
        private final MikaAccess mika;
        private volatile boolean closed;

        TurnTools(LocalAgentRunner.ToolDispatcher delegate, LocalAgentHistoryRead history) {
            this(delegate, history, null);
        }
        TurnTools(LocalAgentRunner.ToolDispatcher delegate, LocalAgentHistoryRead history, MikaAccess mika) {
            this.delegate = delegate;
            this.history = history;
            this.mika = mika;
            try {
                JSONArray tools = mika != null ? LocalAgentToolCatalog.mikaTasks() : new JSONArray(delegate.definitions().toString());
                if (mika == null && history != null && history.available()) tools.put(LocalAgentToolCatalog.historyRead());
                definitions = tools.toString();
            } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        }

        void close() { closed = true; if (mika != null) mika.turn.close(); }

        public JSONArray definitions() {
            if (closed) return new JSONArray();
            try { return new JSONArray(definitions); }
            catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        }

        public String execute(String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
            checkCurrent(cancellation);
            if (mika != null) {
                if (!MikaTaskScope.tool(name)) throw new IllegalArgumentException("本轮 Mika 查询仅允许两个只读任务工具。");
                String result = ((LocalAgentTools) delegate).readMika(mika, name, args, cancellation);
                checkCurrent(cancellation);
                return result;
            }
            if (MikaTaskScope.tool(name)) throw new IllegalArgumentException("用户尚未在本轮请求读取 Mika 任务。");
            // Existing tools own their cancellation and may return a known side-effect receipt after
            // cancellation. Preserve that receipt for the runner's checkpoint; do not erase it here.
            if (!"history_read".equals(name)) return delegate.execute(name, args, cancellation);
            if (history == null || !history.available()) throw new IllegalArgumentException("本轮没有可回读的已完成历史。");
            if (args == null || args.length() != 2 || !(args.opt("turn") instanceof String) || !(args.opt("offset") instanceof String))
                throw new IllegalArgumentException("历史回读只接受 turn 和 offset 两个字符串参数。");
            String result = history.read((String) args.opt("turn"), (String) args.opt("offset"));
            checkCurrent(cancellation);
            return result;
        }

        private void checkCurrent(LocalAgentRunner.Cancellation cancellation) throws java.io.InterruptedIOException {
            cancellation.throwIfCancelled();
            if (closed) throw new java.io.InterruptedIOException("原提问已结束，请在当前对话重新发起。");
        }
    }

    static String fileTarget(JSONObject args) {
        if (args.length() != 1 || !args.has("package")) throw new IllegalArgumentException("文件交接只接受目标 package；文件必须由用户在系统选择器中选择。");
        return LocalAgentToolCatalog.string(args, "package", 255);
    }
    private String handoffFile(String target, LocalAgentFileShare.Mode mode, LocalAgentRunner.Cancellation cancellation) throws Exception {
        AppTurn owner = appTurn;
        if (owner == null || !activity.foreground) return "请回到手机 Agent 当前对话后重新发起文件交接。";
        CountDownLatch done = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> receipt = new java.util.concurrent.atomic.AtomicReference<>("已取消文件交接，没有打开或分享文件。");
        Runnable cancel = () -> activity.runOnUiThread(() -> { if (owner == appTurn) fileShareUi.close(); });
        cancellation.onCancel(cancel);
        activity.runOnUiThread(() -> {
            if (owner != appTurn || cancellation.isCancelled()) { done.countDown(); return; }
            fileShareUi.open(target, true, mode, () -> owner == appTurn && !cancellation.isCancelled(), value -> { receipt.set(value); done.countDown(); });
        });
        try { done.await(); cancellation.throwIfCancelled(); return receipt.get(); }
        finally { cancellation.onCancel(null); if (done.getCount() != 0) cancel.run(); }
    }

    static String performanceFocus(JSONObject args) {
        if (args.length() != 1 || !args.has("focus")) throw new IllegalArgumentException("性能复查只接受 focus 参数。");
        String focus = LocalAgentToolCatalog.string(args, "focus", 16);
        if (!Arrays.asList(LocalAgentToolCatalog.PERFORMANCE_FOCUS).contains(focus)) throw new IllegalArgumentException("未知性能复查范围。");
        return focus;
    }
    interface PerformanceSample { PhoneChatDiagnostics.Result read() throws InterruptedException; }
    static String performanceTrend(LocalAgentRunner.Cancellation cancellation, PerformanceSample sample) throws Exception {
        cancellation.throwIfCancelled();
        Thread worker = Thread.currentThread();
        cancellation.onCancel(worker::interrupt);
        try {
            cancellation.throwIfCancelled();
            PhoneChatDiagnostics.Result result = sample.read();
            cancellation.throwIfCancelled();
            return result.text;
        } finally { cancellation.onCancel(null); }
    }

    private static int appPage(JSONObject args) {
        String value = LocalAgentToolCatalog.string(args, "page", 8);
        if (!value.matches("[1-9][0-9]{0,7}")) throw new IllegalArgumentException("应用列表页码从 1 开始。");
        return Integer.parseInt(value);
    }

    private String searchApps(Pending request) throws Exception {
        if (request.appTurn != appTurn || !activity.foreground) return "原提问已结束或已离开手机 Agent。";
        request.cancel.throwIfCancelled();
        String result;
        try { result = request.appTurn.apps.search(request.appQuery, request.appPage, request.profileSearch); }
        catch (IllegalArgumentException invalidQuery) { return invalidQuery.getMessage(); }
        request.cancel.throwIfCancelled();
        if (request.appTurn != appTurn || !activity.foreground) return "原提问已结束或已离开手机 Agent。";
        return result;
    }

    private String folderResult(LocalAgentFolder folder, String handle, int offset, boolean list,
                                LocalAgentRunner.Cancellation cancellation) throws Exception {
        CancellationSignal query = new CancellationSignal();
        cancellation.onCancel(query::cancel);
        try {
            cancellation.throwIfCancelled();
            return list ? folder.list(handle, offset, query) : folder.read(handle, offset, query, cancellation);
        } catch (SecurityException | java.io.FileNotFoundException denied) {
            return "无法访问所选文件，可能已移动或授权已失效。请重新选取文件夹。";
        } finally { cancellation.onCancel(null); }
    }

    private void present(Pending request) {
        if (request.cancel.isCancelled() || !activity.foreground || activity.isFinishing() || activity.isDestroyed() || pending != null) {
            finish(request, false);
            return;
        }
        pending = request;
        if (request.mika != null) {
            AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("手机 Agent").setMessage(request.detail)
                    .setNegativeButton("取消", (d, which) -> finish(request, false))
                    .setPositiveButton("仅这一次", (d, which) -> allowMika(request, false));
            if (request.mika.config != null && !request.mika.config.profileId.isEmpty())
                builder.setNeutralButton("始终允许此模型", (d, which) -> allowMika(request, true));
            request.dialog = builder.create();
            request.dialog.setOnCancelListener(d -> finish(request, false));
            request.dialog.show();
            return;
        }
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
        if (request.cancel.isCancelled() || pending != request || !activity.foreground
                || (request.appTurn != null && request.appTurn != appTurn)) { finish(request, false); return; }
        try {
            if (request.networkBefore != null) {
                launchForResult(request);
                return;
            }
            switch (request.name) {
                case "search_installed_apps":
                case "search_profile_apps":
                    if (request.profileSearch) request.appTurn.allowProfileSearch = true;
                    else request.appTurn.allowSearch = true;
                    request.authorized = true;
                    finish(request, true);
                    break;
                case "open_app_package":
                case "share_text_to_app":
                case "open_app_link":
                case "open_profile_app":
                case "open_app_details":
                case "select_installed_app":
                case "open_named_app":
                    try {
                        if (request.appAction == null || request.appAction.requiresSelection()) {
                            showAppEntries(request);
                            return;
                        }
                        request.appAction.open(activity);
                        request.message = request.appAction.acceptedMessage;
                    } catch (IllegalArgumentException | IllegalStateException | SecurityException
                            | android.content.ActivityNotFoundException unavailable) {
                        request.message = "未能打开选定的应用或设置。目标可能已移动、暂停或锁定，请核对所选资料后重试。";
                    }
                    finish(request, true);
                    break;
                case "control_media_playback":
                    request.message = LocalAgentMedia.dispatch(activity, request.media);
                    finish(request, true);
                    break;
                case "schedule_recurring_reminder":
                case "update_reminder":
                    try { request.message=request.reminderAction.execute(activity); }
                    catch (IllegalArgumentException | IllegalStateException failure) { request.message=failure.getMessage(); }
                    finish(request,true);
                    break;
                case "use_clock_tab":
                    request.clockResult=message -> { request.message=message; finish(request,true); };
                    OrganizerAccessibility.start(activity,request.clockAction,request.clockResult);
                    break;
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
                case "choose_document_folder":
                case "pick_text_document":
                case "save_text_document":
                    launchForResult(request);
                    break;
                default:
                    activity.startActivity(request.intent);
                    request.message = (request.name.equals("compose_calendar_event") || request.name.equals("compose_all_day_event"))
                            ? "系统已打开日历事件草稿，保存状态由用户在日历中决定。" : "系统已接受打开页面请求。";
                    finish(request, true);
            }
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            request.message = "系统无法打开这个页面或选择器。";
            finish(request, true);
        }
    }

    private void launchForResult(Pending request) {
        request.id = nextPickerId++;
        if (nextPickerId > 0x7fff) nextPickerId = 0x4000;
        activity.startActivityForResult(request.intent, request.id);
    }

    private void showAppEntries(Pending request) {
        LocalAgentApps.Prepared prepared = request.appAction;
        String[] labels = new String[prepared == null ? request.appChoices.size() : prepared.entries.size()];
        for (int i = 0; i < labels.length; i++) {
            if (prepared == null) {
                LocalAgentApps.Target target = request.appChoices.get(i);
                labels[i] = target.label + "\n" + target.component();
            } else {
                LocalAgentApps.Entry entry = prepared.entries.get(i);
                labels[i] = entry.label + "\n" + entry.component;
            }
        }
        request.choosingAppEntry = true;
        request.dialog = new AlertDialog.Builder(activity).setTitle("选择当前资料的入口")
                .setItems(labels, (dialog, which) -> {
                    if (pending != request || request.cancel.isCancelled() || !activity.foreground || request.appTurn != appTurn) {
                        finish(request, false);
                        return;
                    }
                    try {
                        if (prepared == null) {
                            LocalAgentApps.Target target = request.appChoices.get(which);
                            request.appAction = request.appTurn.apps.launch(target.packageName, "current", target.component());
                        } else {
                            request.appAction = prepared.select(prepared.entries.get(which).component);
                        }
                    } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
                        request.message = "选定的应用入口已不可用。请重新查询。";
                        finish(request, true);
                        return;
                    }
                    request.choosingAppEntry = false;
                    launch(request);
                })
                .setNegativeButton("取消", (dialog, which) -> finish(request, false))
                .setOnCancelListener(dialog -> finish(request, false)).create();
        request.dialog.show();
    }

    boolean onActivityResult(int requestCode, int result, Intent data) {
        if (fileShareUi.onActivityResult(requestCode, result, data)) return true;
        Pending request = pending;
        if (request == null || request.id < 0 || requestCode != request.id) return false;
        if (request.networkBefore != null) {
            // Android's Internet panel and Wi-Fi settings have no success payload. Wait for the
            // requesting chat to be resumed and let its worker collect a new, independent sample.
            if (request.cancel.isCancelled() || request.appTurn != appTurn) finish(request, false);
            else {
                request.networkReturned = true;
                if (activity.foreground) finish(request, true);
            }
            return true;
        }
        if (result != Activity.RESULT_OK || data == null || request.cancel.isCancelled()) {
            finish(request, false);
            return true;
        }
        if (data.getData() != null && "content".equals(data.getData().getScheme())) request.uri = data.getData();
        finish(request, true);
        return true;
    }

    private void finish(Pending request, boolean keepResult) {
        if (request.finished) return;
        request.finished=true;
        if (!keepResult && request.clockResult!=null) {
            java.util.function.Consumer<String> callback=request.clockResult;
            request.clockResult=null;
            OrganizerAccessibility.cancel(callback);
        }
        if (pending == request) pending = null;
        if (!keepResult) { request.message = "已取消，操作未完成。"; request.uri = null; }
        if (!keepResult && request.turn != null) request.turn.stopped = true;
        if (!keepResult && request.mika != null) request.mika.turn.decline();
        if (request.dialog != null) request.dialog.dismiss();
        request.done.countDown();
    }

    private static String optionalText(JSONObject args,String key,int limit) throws Exception {
        Object value=args.get(key);
        if (!(value instanceof String) || ((String)value).length()>limit) throw new IllegalArgumentException("参数无效："+key);
        return (String)value;
    }

    static final class DocumentIo {
        static String read(InputStream source, LocalAgentRunner.Cancellation cancellation) throws IOException {
            if (source == null) throw new IOException("无法打开所选文档");
            try (InputStream input = source) {
                cancellation.onCancel(() -> closeLater(input));
                java.io.ByteArrayOutputStream result = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[2048];
                for (;;) {
                    cancellation.throwIfCancelled();
                    int count = input.read(buffer);
                    cancellation.throwIfCancelled();
                    if (count < 0) break;
                    if (result.size() + count > LocalAgentToolCatalog.TEXT_BYTES) throw new IOException("所选文本超过 16 KiB");
                    result.write(buffer, 0, count);
                }
                return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(result.toByteArray())).toString();
            } finally { cancellation.onCancel(null); }
        }
        static void write(OutputStream target, byte[] bytes, LocalAgentRunner.Cancellation cancellation) throws IOException {
            if (target == null) throw new IOException("无法打开所选保存位置");
            try (OutputStream output = target) {
                cancellation.onCancel(() -> closeLater(output));
                cancellation.throwIfCancelled();
                output.write(bytes);
                cancellation.throwIfCancelled();
            } finally { cancellation.onCancel(null); }
        }
        static void closeLater(Closeable stream) {
            Thread closer = new Thread(() -> { try { stream.close(); } catch (IOException ignored) {} }, "local-agent-document-close");
            closer.setDaemon(true); closer.start();
        }
    }

    private static final class DiagnosticTurn { volatile boolean stopped; }
    private static final class FolderTurn { volatile LocalAgentFolder folder; }

    private static final class AppTurn {
        final LocalAgentApps apps;
        volatile Boolean allowSearch;
        volatile Boolean allowProfileSearch;
        AppTurn(MainActivity activity) { apps = new LocalAgentApps(activity); }
    }

    private final class MikaAccess {
        final MikaTaskTurn turn;
        final LocalAgentRunner.Config config;
        final String label;
        final MikaTaskConsent consent = new MikaTaskConsent(activity);
        boolean once, remembered;
        MikaAccess(MikaTaskQuery.Kind kind, LocalAgentRunner.Config config, String label) {
            this.config = config; this.label = label == null ? "当前模型" : label;
            turn = new MikaTaskTurn(kind, new MikaTaskTurn.Source() {
                private MikaTaskHistory history;
                private MikaTaskHistory history() throws Exception {
                    if (history == null) history = activity.mikaControl.readConnection().history;
                    return history;
                }
                public MikaTaskHistory.Listing list(int limit) throws Exception { return history().list(limit); }
                public MikaTaskHistory.Task get(String id) throws Exception { return history().get(id); }
            });
        }
    }

    private void allowMika(Pending request, boolean remember) {
        if (request.finished || request.cancel.isCancelled() || pending != request || !activity.foreground
                || turnTools == null || turnTools.mika != request.mika || request.mika.turn.closed()) { finish(request, false); return; }
        try {
            if (remember) request.mika.consent.remember(request.mika.config, request.mika.label);
            request.mika.once = !remember; request.mika.remembered = remember;
            request.mika.turn.allow(); request.authorized = true;
            finish(request, true);
        } catch (IOException error) {
            request.message = MikaTaskTurn.error("consent_save_failed", "模型授权未能保存，没有读取 Mika 任务。请重新发起查询。");
            request.mika.turn.decline(); finish(request, true);
        }
    }

    private String readMika(MikaAccess owner, String name, JSONObject args, LocalAgentRunner.Cancellation cancellation) throws Exception {
        MikaTaskTurn.parameter(name, args);
        cancellation.throwIfCancelled();
        if (!activity.foreground || turnTools == null || turnTools.mika != owner || owner.turn.closed())
            throw new java.io.InterruptedIOException("原 Mika 查询已结束。");
        if (!owner.turn.declined() && !owner.once) {
            if (owner.consent.allows(owner.config)) { owner.remembered = true; owner.turn.allow(); }
            else if (owner.remembered) owner.turn.decline();
        }
        if (!owner.turn.allowed() && !owner.turn.declined()) {
            Pending request = new Pending("mika_read_consent", cancellation); request.mika = owner;
            request.detail = "允许本轮 Agent 读取 Mika 公开任务并发送给「" + owner.label + "」？\n\n"
                    + (owner.config == null ? "" : owner.config.provider.name() + " · " + owner.config.model + "\n" + owner.config.endpoint + "\n\n")
                    + (owner.turn.kind == MikaTaskQuery.Kind.LATEST ? "只向模型提供最新任务的目标、状态与选读答复。" : "最多50项任务的目标、状态与选读答复会发给本轮模型。")
                    + "只读取当前已选择的 Mika 连接，不提交、回答、取消或修改任务；本轮结束后不会自动携带这些资料到后续模型请求。\n\n"
                    + "始终允许只适用于这个命名模型配置，仍须由你主动查询 Mika 任务；可在连接设置中管理发送给模型的授权。";
            cancellation.onCancel(() -> activity.runOnUiThread(() -> finish(request, false)));
            activity.runOnUiThread(() -> present(request));
            try { request.done.await(); cancellation.throwIfCancelled(); }
            finally { cancellation.onCancel(null); }
            if (request.message != null && request.message.startsWith("{")) return request.message;
        }
        if (!activity.foreground || turnTools == null || turnTools.mika != owner) throw new java.io.InterruptedIOException("原 Mika 查询已结束。");
        try {
            String result = owner.turn.execute(name, args, cancellation);
            cancellation.throwIfCancelled();
            if (!activity.foreground || turnTools == null || turnTools.mika != owner) throw new java.io.InterruptedIOException("原 Mika 查询已结束。");
            if (owner.remembered && !owner.consent.allows(owner.config)) { owner.turn.decline(); return MikaTaskTurn.error("revoked", "此模型的 Mika 读取授权已撤销，未发送读取结果。"); }
            return result;
        } catch (java.io.InterruptedIOException cancelled) { throw cancelled; }
        catch (Exception unavailable) {
            cancellation.throwIfCancelled();
            return MikaTaskTurn.error("unavailable", "当前 Mika 连接读取失败或授权已撤销；请在连接设置核验。没有切换连接、重试或修改任务。");
        }
    }

    private static final class Pending {
        final String name;
        final LocalAgentRunner.Cancellation cancel;
        final CountDownLatch done = new CountDownLatch(1);
        int id = -1;
        LocalAgentMedia.Command media;
        AppTurn appTurn;
        MikaAccess mika;
        LocalAgentApps.Prepared appAction;
        java.util.List<LocalAgentApps.Target> appChoices;
        boolean choosingAppEntry;
        PhoneNetworkStatus.Snapshot networkBefore;
        boolean networkReturned;
        String appQuery;
        boolean profileSearch;
        int appPage;
        Intent intent;
        DiagnosticTurn turn;
        DiagnosticPipeline query;
        boolean authorized;
        boolean finished;
        OrganizerAccessibility.Action clockAction;
        LocalAgentReminderActions.Action reminderAction;
        java.util.function.Consumer<String> clockResult;
        String detail, message;
        String remindTitle, remindId;
        long remindAt;
        Uri uri;
        byte[] write;
        AlertDialog dialog;
        Pending(String name, LocalAgentRunner.Cancellation cancel) { this.name = name; this.cancel = cancel; }
    }
}
