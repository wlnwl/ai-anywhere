package local.ai.anywhere;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Instances;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** One explicitly selected system calendar for one foreground user turn. No IDs escape to the model. */
final class LocalAgentCalendar {
    static final int PAGE_SIZE = 25, MAX_RANGE_DAYS = 92, MAX_HANDLES = 512;
    private final Store store;
    private final ZoneId localZone;
    private final Map<String, CalendarRow> choices = new HashMap<>();
    private final Map<String, Event> events = new HashMap<>();
    private final Map<String, Page> pages = new HashMap<>();
    private CalendarRow selected;
    private String selection;
    private volatile boolean closed;

    LocalAgentCalendar(Context context) { this(new AndroidStore(context.getContentResolver()), ZoneId.systemDefault()); }
    LocalAgentCalendar(Store store, ZoneId localZone) { this.store = store; this.localZone = localZone; }
    void close() { closed = true; }

    static final class CalendarChoice {
        final String handle, name, account;
        final boolean writable;
        CalendarChoice(String handle, CalendarRow row) {
            this.handle = handle; name = label(row.name, "未命名日历"); account = label(row.account, "本机日历"); writable = row.writable();
        }
    }

    /** Account labels are for the local chooser only. select/query receipts omit them. */
    synchronized List<CalendarChoice> calendars(LocalAgentRunner.Cancellation cancel) throws Exception {
        check(cancel);
        List<CalendarRow> rows = store.calendars(cancel);
        check(cancel);
        if (rows.size() > 64) throw new IllegalArgumentException("系统日历超过 64 个，请先在系统日历中整理后重试。");
        choices.clear();
        List<CalendarChoice> result = new ArrayList<>();
        for (CalendarRow row : rows) if (row.access >= Calendars.CAL_ACCESS_READ) {
            String handle = token(); choices.put(handle, row); result.add(new CalendarChoice(handle, row));
        }
        return result;
    }

    synchronized String select(String handle, LocalAgentRunner.Cancellation cancel) throws Exception {
        check(cancel);
        CalendarRow offered = choices.get(handle);
        if (offered == null) throw new IllegalArgumentException("日历编号不属于本轮选择，请重新选择系统日历。");
        CalendarRow now = store.calendar(offered.id, cancel);
        check(cancel);
        if (!offered.same(now)) throw new IllegalArgumentException("该日历已变化或无法访问，请刷新后重新选择。");
        selected = now; selection = token(); events.clear(); pages.clear();
        return new JSONObject().put("calendar", label(now.name, "未命名日历")).put("selected", true)
                .put("writable", now.writable()).put("local_time_zone", localZone.getId()).toString();
    }

    /** Dates are inclusive start/exclusive end. The continuation token is opaque and bound to this range. */
    synchronized String query(String startDate, String endDate, String cursor, LocalAgentRunner.Cancellation cancel) throws Exception {
        check(cancel); CalendarRow calendar = current(false, cancel);
        Range range = Range.of(startDate, endDate, localZone);
        Key after = null;
        if (cursor != null && !cursor.isEmpty()) {
            Page page = pages.get(cursor);
            if (page == null || !page.selection.equals(selection) || !page.start.equals(startDate) || !page.end.equals(endDate))
                throw new IllegalArgumentException("分页编号已失效或不属于这个日期范围，请从第一页重新查询。");
            after = page.after;
        }
        List<Occurrence> found = store.instances(calendar.id, range.from, range.to, after, PAGE_SIZE + 1, cancel);
        check(cancel);
        JSONArray result = new JSONArray();
        String continuation = token();
        JSONObject response = new JSONObject().put("calendar", label(calendar.name, "未命名日历"))
                .put("start_date", startDate).put("end_date_exclusive", endDate).put("local_time_zone", localZone.getId())
                .put("events", result).put("next_cursor", continuation).put("partial", true)
                .put("note", "按开始时间分页；查询期间其他应用可能修改日程。全天日期不作时区平移。");
        int count = Math.min(PAGE_SIZE, found.size()), consumed = 0;
        for (int i = 0; i < count; i++) {
            Occurrence occurrence = found.get(i); Event event = occurrence.event;
            if (event.calendarId != calendar.id || event.deleted || Objects.equals(event.status, Events.STATUS_CANCELED) || !range.includes(occurrence)) { consumed++; continue; }
            if (events.size() >= MAX_HANDLES) throw new IllegalArgumentException("本轮已列出 512 个日程，请缩小日期范围或重新提问。");
            String handle = token();
            JSONArray candidate = new JSONArray(result.toString());
            candidate.put(eventJson(event, occurrence.begin, occurrence.end).put("event_handle", handle)
                    .put("can_reschedule", calendar.writable() && event.ordinary() && event.end != null));
            response.put("events", candidate);
            if (response.toString().length() > 15000) { response.put("events", result); break; }
            result = candidate; events.put(handle, event); consumed++;
        }
        String next = null;
        if (consumed < found.size()) {
            if (pages.size() >= 64) throw new IllegalArgumentException("本轮已查询 64 页，请缩小日期范围或重新提问。");
            if (consumed == 0) throw new IOException("单条日程超出返回上限，请在系统日历中查看。");
            next = continuation; pages.put(next, new Page(selection, startDate, endDate, found.get(consumed - 1).key()));
        }
        return response.put("events", result).put("next_cursor", next == null ? JSONObject.NULL : next).put("partial", next != null).toString();
    }

    synchronized Prepared prepareCreate(String title, String start, String end, String timeZone, boolean allDay,
                                        LocalAgentRunner.Cancellation cancel) throws Exception {
        check(cancel); CalendarRow calendar = current(true, cancel);
        if (title == null || title.trim().isEmpty() || title.length() > 200 || controls(title))
            throw new IllegalArgumentException("日程标题须为 1 至 200 个字符，不能包含控制字符。");
        Times times = Times.of(start, end, timeZone, allDay);
        return new Prepared(calendar, selection, null, null, title.trim(), times);
    }

    synchronized Prepared prepareReschedule(String handle, String start, String end, String timeZone,
                                            LocalAgentRunner.Cancellation cancel) throws Exception {
        check(cancel); CalendarRow calendar = current(true, cancel);
        Event before = events.get(handle);
        if (before == null || before.calendarId != calendar.id) throw new IllegalArgumentException("只能改期本轮已查询的日程，请重新查询目标。");
        if (!before.ordinary()) throw new IllegalArgumentException("周期日程或系列中的例外不能在这里改期，请在系统日历中处理这一条或整个系列。");
        if (before.end == null) throw new IllegalArgumentException("此日程没有明确结束时间，请在系统日历中修改。");
        Event now = store.event(before.id, cancel);
        check(cancel);
        if (!before.same(now)) throw new IllegalArgumentException("日程已被其他操作修改或移除，请重新查询后再确认改期。");
        return new Prepared(calendar, selection, handle, before, before.title, Times.of(start, end, timeZone, before.allDay));
    }

    final class Prepared {
        final String detail;
        private final CalendarRow calendar;
        private final String selectedAtPrepare, handle, title;
        private final Event before;
        private final Times times;
        private boolean used;
        private Followup followup;
        Prepared(CalendarRow calendar, String selection, String handle, Event before, String title, Times times) {
            this.calendar = calendar; selectedAtPrepare = selection; this.handle = handle;
            this.before = before; this.title = title; this.times = times;
            detail = (before == null ? "新建系统日程" : "改期系统日程") + "\n日历：" + label(calendar.name, "未命名日历")
                    + "\n标题：" + label(title, "无标题")
                    + (before == null ? "" : "\n原时间：" + display(before.start, before.end, before.allDay, localZone))
                    + "\n新时间：" + display(times.start, times.end, times.allDay, times.displayZone)
                    + (times.allDay ? "\n全天结束日期不含当天；系统以 UTC 日期保存。" : "\n时区：" + times.zone)
                    + "\n仅修改系统日历中的这项记录；不新增参会人或提醒。";
        }

        /** UI calls once only after showing detail and receiving explicit user confirmation. */
        String execute(LocalAgentRunner.Cancellation cancel) throws Exception {
            synchronized (LocalAgentCalendar.this) {
                check(cancel);
                if (used) throw new IllegalArgumentException("这次日历确认已使用，不能重复执行。请先查询实际结果。");
                if (!selectedAtPrepare.equals(selection)) throw new IllegalArgumentException("本轮选定日历已改变，请重新确认。");
                CalendarRow now = current(true, cancel);
                if (!calendar.same(now)) throw new IllegalArgumentException("所选日历已变化，请重新选择和确认。");
                if (before != null && (!before.same(events.get(handle)) || !before.same(store.event(before.id, cancel))))
                    throw new IllegalArgumentException("日程已变化或确认已过期，没有改期；请重新查询。");
                check(cancel);
                used = true;
                if (handle != null) events.remove(handle);
                Values values = new Values(calendar.id, title, times);
                long id;
                try {
                    if (before == null) id = store.insert(values);
                    else {
                        int changed = store.update(before, values);
                        if (changed == 0) return receipt("stale", false, "日程在写入前已变化，没有改期；请重新查询。", before, null, values);
                        if (changed != 1) return receipt("unknown", false, "系统没有返回唯一变更回执，请到日历核对，不要自动重试。", before, null, values);
                        id = before.id;
                    }
                } catch (Exception failure) {
                    throw new IOException("日历写入结果无法确认，请到系统日历核对，不要重复执行。", failure);
                }
                if (id < 0) return receipt("unknown", false, "系统未返回有效日程回执，请核对后再操作。", before, null, values);
                Event actual;
                try {
                    // This write may already have committed. Read its receipt even if the turn was just
                    // cancelled; reporting a known result lets Runner retain it instead of replaying it.
                    actual = store.event(id, RECEIPT_READ);
                } catch (Exception failure) {
                    return receipt("unknown", false, "写入已提交，但回读失败；请到系统日历核对，不要自动重试。", before, null, values);
                }
                boolean verified = values.matches(actual) && (before == null || Objects.equals(before.status, actual.status));
                if (verified && before != null) followup = new Followup(actual, detail,
                        "会议「" + label(actual.title, "无标题") + "」已改期至 " + display(actual.start, actual.end, actual.allDay, times.displayZone) + "。请留意新的时间。");
                return receipt(verified ? (before == null ? "created" : "rescheduled") : "unknown", verified,
                        verified ? "系统日历回读已核对。" : "系统回读与请求不一致，未能确认成功；请查看实际记录，不要自动重试。", before, actual, values);
            }
        }
        Followup followup() { return followup; }
    }

    /** Local only, created exclusively after a verified reschedule. Never serialized to model JSON. */
    static final class Followup {
        final Event event;
        final String detail, body;
        Followup(Event event, String detail, String body) { this.event = event; this.detail = detail; this.body = body; }
    }

    private String receipt(String status, boolean verified, String message, Event before, Event actual, Values wanted) throws Exception {
        JSONObject result = new JSONObject().put("status", status).put("verified", verified).put("message", message)
                .put("calendar", label(selected.name, "未命名日历"))
                .put("requested", eventJson(wanted.asEvent(-1), wanted.times.start, wanted.times.end));
        result.put("before", before == null ? JSONObject.NULL : eventJson(before, before.start, before.end));
        result.put("observed", actual == null ? JSONObject.NULL : eventJson(actual, actual.start, actual.end));
        return result.toString();
    }
    private CalendarRow current(boolean write, LocalAgentRunner.Cancellation cancel) throws Exception {
        if (selected == null) throw new IllegalArgumentException("本轮尚未选择系统日历，请先让用户选择。");
        CalendarRow now = store.calendar(selected.id, cancel);
        check(cancel);
        if (!selected.same(now) || now.access < Calendars.CAL_ACCESS_READ) throw new IllegalArgumentException("所选日历已变化或授权不可用，请重新选择。");
        if (write && !now.writable()) throw new IllegalArgumentException("所选日历只读，不能写入或改期。");
        return now;
    }
    private void check(LocalAgentRunner.Cancellation cancel) throws InterruptedIOException {
        cancel.throwIfCancelled();
        if (closed) throw new InterruptedIOException("原日历提问已结束，请在当前提问重新选择。");
    }
    private JSONObject eventJson(Event event, long start, Long end) throws Exception {
        return new JSONObject().put("title", label(event.title, "无标题")).put("all_day", event.allDay)
                .put("start", format(start, event.allDay, localZone)).put("end", end == null ? JSONObject.NULL : format(end, event.allDay, localZone))
                .put("end_exclusive", true).put("event_time_zone", event.zone == null ? JSONObject.NULL : label(event.zone, "未提供"))
                .put("recurring", !event.ordinary());
    }
    private static String format(long time, boolean allDay, ZoneId zone) {
        return allDay ? Instant.ofEpochMilli(time).atZone(ZoneOffset.UTC).toLocalDate().toString() : Instant.ofEpochMilli(time).atZone(zone).toOffsetDateTime().toString();
    }
    private static String display(long start, Long end, boolean allDay, ZoneId zone) {
        return (allDay ? "全天 " : "") + format(start, allDay, zone) + " 至 " + (end == null ? "未提供" : format(end, allDay, zone));
    }
    private static String token() { return UUID.randomUUID().toString(); }
    private static String label(String value, String empty) {
        if (value == null || value.isEmpty()) return empty;
        String clean = value.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
        return clean.length() > 200 ? clean.substring(0, 200) + "…" : clean;
    }
    private static boolean controls(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i)) || Character.getType(value.charAt(i)) == Character.FORMAT) return true;
        return false;
    }
    private static boolean empty(String value) { return value == null || value.isEmpty(); }
    private static final LocalAgentRunner.Cancellation RECEIPT_READ = new LocalAgentRunner.Cancellation() {
        public boolean isCancelled() { return false; }
        public void throwIfCancelled() { }
        public void onCancel(Runnable ignored) { }
    };

    static final class Times {
        final long start, end;
        final String zone;
        final boolean allDay;
        final ZoneId displayZone;
        Times(long start, long end, String zone, boolean allDay, ZoneId displayZone) {
            this.start = start; this.end = end; this.zone = zone; this.allDay = allDay; this.displayZone = displayZone;
        }
        static Times of(String start, String end, String timeZone, boolean allDay) {
            try {
                if (timeZone == null || !ZoneId.getAvailableZoneIds().contains(timeZone)) throw new DateTimeException("unknown zone");
                ZoneId zone = ZoneId.of(timeZone); long from, to;
                if (allDay) {
                    from = date(start).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
                    to = date(end).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
                } else {
                    OffsetDateTime a = OffsetDateTime.parse(start), b = OffsetDateTime.parse(end);
                    if (!zone.getRules().getOffset(a.toInstant()).equals(a.getOffset()) || !zone.getRules().getOffset(b.toInstant()).equals(b.getOffset()))
                        throw new DateTimeException("offset not valid in zone");
                    from = a.toInstant().toEpochMilli(); to = b.toInstant().toEpochMilli();
                }
                if (to <= from) throw new DateTimeException("empty interval");
                return new Times(from, to, allDay ? "UTC" : zone.getId(), allDay, zone);
            } catch (DateTimeException | ArithmeticException | NullPointerException invalid) {
                throw new IllegalArgumentException("时间无效：请明确有效的 IANA 时区；普通日程使用与该时区一致的带偏移 ISO 日期时间，全天使用 YYYY-MM-DD，结束须晚于开始（结束日期不含）。");
            }
        }
    }
    private static LocalDate date(String value) {
        if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new DateTimeException("ISO date required");
        return LocalDate.parse(value);
    }
    static final class Range {
        final LocalDate start, end;
        final long from, to, timedFrom, timedTo;
        private Range(LocalDate start, LocalDate end, ZoneId zone) {
            this.start = start; this.end = end;
            timedFrom = start.atStartOfDay(zone).toInstant().toEpochMilli(); timedTo = end.atStartOfDay(zone).toInstant().toEpochMilli();
            // Include both local timed boundaries and UTC-encoded all-day dates, then filter precisely.
            from = Math.min(timedFrom, start.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
            to = Math.max(timedTo, end.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        }
        static Range of(String from, String to, ZoneId zone) {
            try {
                LocalDate a = date(from), b = date(to); long days = ChronoUnit.DAYS.between(a, b);
                if (days < 1 || days > MAX_RANGE_DAYS) throw new DateTimeException("range");
                return new Range(a, b, zone);
            } catch (DateTimeException | ArithmeticException invalid) { throw new IllegalArgumentException("查询起止须为 YYYY-MM-DD，起日含、末日不含，一次 1 至 92 天。"); }
        }
        boolean includes(Occurrence row) {
            if (row.event.allDay) {
                LocalDate a = Instant.ofEpochMilli(row.begin).atZone(ZoneOffset.UTC).toLocalDate();
                LocalDate b = Instant.ofEpochMilli(row.end).atZone(ZoneOffset.UTC).toLocalDate();
                return a.isBefore(end) && b.isAfter(start);
            }
            return row.begin < timedTo && (row.end > timedFrom || row.begin == row.end && row.begin >= timedFrom);
        }
    }
    private static final class Page {
        final String selection, start, end; final Key after;
        Page(String selection, String start, String end, Key after) { this.selection = selection; this.start = start; this.end = end; this.after = after; }
    }
    static final class Key {
        final long begin, event, end;
        Key(long begin, long event, long end) { this.begin = begin; this.event = event; this.end = end; }
    }
    static final class CalendarRow {
        final long id; final String name, account, type, zone; final int access;
        CalendarRow(long id, String name, String account, String type, String zone, int access) {
            this.id = id; this.name = name; this.account = account; this.type = type; this.zone = zone; this.access = access;
        }
        boolean writable() { return access >= Calendars.CAL_ACCESS_CONTRIBUTOR; }
        boolean same(CalendarRow other) {
            return other != null && id == other.id && access == other.access && Objects.equals(name, other.name)
                    && Objects.equals(account, other.account) && Objects.equals(type, other.type) && Objects.equals(zone, other.zone);
        }
    }
    static final class Event {
        final long id, calendarId, start; final Long end, originalId, originalTime;
        final String title, zone, endZone, rrule, rdate, exrule, exdate, originalSyncId, duration;
        final boolean allDay, deleted; final Integer allDayValue, deletedValue, status;
        Event(long id, long calendarId, String title, long start, Long end, String zone, String endZone, boolean allDay,
              String rrule, String rdate, String exrule, String exdate, Long originalId, String originalSyncId,
              Long originalTime, String duration, boolean deleted, Integer status) {
            this(id, calendarId, title, start, end, zone, endZone, Integer.valueOf(allDay ? 1 : 0), rrule, rdate, exrule, exdate,
                    originalId, originalSyncId, originalTime, duration, Integer.valueOf(deleted ? 1 : 0), status);
        }
        Event(long id, long calendarId, String title, long start, Long end, String zone, String endZone, Integer allDay,
              String rrule, String rdate, String exrule, String exdate, Long originalId, String originalSyncId,
              Long originalTime, String duration, Integer deleted, Integer status) {
            this.id = id; this.calendarId = calendarId; this.title = title; this.start = start; this.end = end; this.zone = zone;
            this.endZone = endZone; allDayValue = allDay; this.allDay = allDay != null && allDay != 0; this.rrule = rrule; this.rdate = rdate; this.exrule = exrule; this.exdate = exdate;
            this.originalId = originalId; this.originalSyncId = originalSyncId; this.originalTime = originalTime; this.duration = duration;
            deletedValue = deleted; this.deleted = deleted != null && deleted != 0; this.status = status;
        }
        boolean ordinary() { return empty(rrule) && empty(rdate) && empty(exrule) && empty(exdate) && originalId == null && empty(originalSyncId) && originalTime == null; }
        boolean same(Event other) {
            return other != null && id == other.id && calendarId == other.calendarId && start == other.start && Objects.equals(end, other.end)
                    && Objects.equals(title, other.title) && Objects.equals(zone, other.zone) && Objects.equals(endZone, other.endZone)
                    && Objects.equals(allDayValue, other.allDayValue) && Objects.equals(deletedValue, other.deletedValue)
                    && Objects.equals(status, other.status) && Objects.equals(rrule, other.rrule)
                    && Objects.equals(rdate, other.rdate) && Objects.equals(exrule, other.exrule) && Objects.equals(exdate, other.exdate)
                    && Objects.equals(originalId, other.originalId) && Objects.equals(originalSyncId, other.originalSyncId)
                    && Objects.equals(originalTime, other.originalTime) && Objects.equals(duration, other.duration);
        }
    }
    static final class Occurrence {
        final Event event; final long begin, end;
        Occurrence(Event event, long begin, long end) { this.event = event; this.begin = begin; this.end = end; }
        Key key() { return new Key(begin, event.id, end); }
    }
    static final class Values {
        final long calendarId; final String title; final Times times;
        Values(long calendarId, String title, Times times) { this.calendarId = calendarId; this.title = title; this.times = times; }
        Event asEvent(long id) { return new Event(id, calendarId, title, times.start, times.end, times.zone, times.zone, times.allDay, null, null, null, null, null, null, null, null, false, 0); }
        boolean matches(Event event) {
            return event != null && !event.deleted && !Objects.equals(event.status, Events.STATUS_CANCELED) && event.ordinary()
                    && calendarId == event.calendarId && Objects.equals(title, event.title) && times.start == event.start
                    && Objects.equals(Long.valueOf(times.end), event.end) && times.allDay == event.allDay && times.zone.equals(event.zone);
        }
    }
    interface Store {
        List<CalendarRow> calendars(LocalAgentRunner.Cancellation cancel) throws Exception;
        CalendarRow calendar(long id, LocalAgentRunner.Cancellation cancel) throws Exception;
        List<Occurrence> instances(long calendar, long from, long to, Key after, int limit, LocalAgentRunner.Cancellation cancel) throws Exception;
        Event event(long id, LocalAgentRunner.Cancellation cancel) throws Exception;
        long insert(Values values) throws Exception;
        int update(Event expected, Values values) throws Exception;
    }

    /** Uses only the ordinary app CalendarContract URIs and parameterized selections; never a sync adapter. */
    static final class AndroidStore implements Store {
        private final ContentResolver resolver;
        private static final String[] CAL = {Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_TIME_ZONE, Calendars.CALENDAR_ACCESS_LEVEL};
        private static final String[] EVENT = {Events._ID, Events.CALENDAR_ID, Events.TITLE, Events.DTSTART, Events.DTEND, Events.EVENT_TIMEZONE,
                Events.EVENT_END_TIMEZONE, Events.ALL_DAY, Events.RRULE, Events.RDATE, Events.EXRULE, Events.EXDATE, Events.ORIGINAL_ID,
                Events.ORIGINAL_SYNC_ID, Events.ORIGINAL_INSTANCE_TIME, Events.DURATION, Events.DELETED, Events.STATUS};
        AndroidStore(ContentResolver resolver) { this.resolver = resolver; }
        private Cursor query(Uri uri, String[] columns, String selection, String[] args, String order, LocalAgentRunner.Cancellation cancel) throws Exception {
            CancellationSignal signal = new CancellationSignal(); cancel.onCancel(signal::cancel);
            try {
                cancel.throwIfCancelled();
                Cursor result = resolver.query(uri, columns, selection, args, order, signal);
                if (result == null) throw new IOException("系统日历没有返回数据游标。");
                return result;
            } finally { cancel.onCancel(null); }
        }
        public List<CalendarRow> calendars(LocalAgentRunner.Cancellation cancel) throws Exception {
            List<CalendarRow> result = new ArrayList<>();
            try (Cursor c = query(Calendars.CONTENT_URI, CAL, Calendars.CALENDAR_ACCESS_LEVEL + ">=?", new String[]{Integer.toString(Calendars.CAL_ACCESS_READ)}, Calendars._ID + " ASC", cancel)) {
                while (result.size() < 65 && c.moveToNext()) { cancel.throwIfCancelled(); result.add(calendar(c)); }
            }
            return result;
        }
        public CalendarRow calendar(long id, LocalAgentRunner.Cancellation cancel) throws Exception {
            try (Cursor c = query(ContentUris.withAppendedId(Calendars.CONTENT_URI, id), CAL, null, null, null, cancel)) { return c.moveToFirst() ? calendar(c) : null; }
        }
        private static CalendarRow calendar(Cursor c) { return new CalendarRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5)); }
        public List<Occurrence> instances(long calendar, long from, long to, Key after, int limit, LocalAgentRunner.Cancellation cancel) throws Exception {
            String[] columns = EVENT.clone(); columns[0] = Instances.EVENT_ID;
            String[] projection = new String[columns.length + 2]; System.arraycopy(columns, 0, projection, 0, columns.length);
            projection[columns.length] = Instances.BEGIN; projection[columns.length + 1] = Instances.END;
            Uri.Builder uri = Instances.CONTENT_URI.buildUpon(); ContentUris.appendId(uri, from); ContentUris.appendId(uri, to);
            String selection = Events.CALENDAR_ID + "=? AND " + Events.DELETED + "=0";
            List<String> args = new ArrayList<>(); args.add(Long.toString(calendar));
            if (after != null) {
                selection += " AND (" + Instances.BEGIN + ">? OR (" + Instances.BEGIN + "=? AND " + Instances.EVENT_ID + ">?) OR ("
                        + Instances.BEGIN + "=? AND " + Instances.EVENT_ID + "=? AND " + Instances.END + ">?))";
                args.add(Long.toString(after.begin)); args.add(Long.toString(after.begin)); args.add(Long.toString(after.event));
                args.add(Long.toString(after.begin)); args.add(Long.toString(after.event)); args.add(Long.toString(after.end));
            }
            List<Occurrence> result = new ArrayList<>();
            String order = Instances.BEGIN + " ASC," + Instances.EVENT_ID + " ASC," + Instances.END + " ASC";
            try (Cursor c = query(uri.build(), projection, selection, args.toArray(new String[0]), order, cancel)) {
                while (result.size() < limit && c.moveToNext()) { cancel.throwIfCancelled(); result.add(new Occurrence(event(c), c.getLong(columns.length), c.getLong(columns.length + 1))); }
            }
            return result;
        }
        public Event event(long id, LocalAgentRunner.Cancellation cancel) throws Exception {
            try (Cursor c = query(ContentUris.withAppendedId(Events.CONTENT_URI, id), EVENT, null, null, null, cancel)) { return c.moveToFirst() ? event(c) : null; }
        }
        private static Long number(Cursor c, int column) { return c.isNull(column) ? null : Long.valueOf(c.getLong(column)); }
        private static Integer integer(Cursor c, int column) { return c.isNull(column) ? null : Integer.valueOf(c.getInt(column)); }
        private static Event event(Cursor c) {
            return new Event(c.getLong(0), c.getLong(1), c.getString(2), c.getLong(3), number(c, 4), c.getString(5), c.getString(6), integer(c, 7),
                    c.getString(8), c.getString(9), c.getString(10), c.getString(11), number(c, 12), c.getString(13), number(c, 14), c.getString(15), integer(c, 16), integer(c, 17));
        }
        private static ContentValues values(Values event, boolean create) {
            ContentValues values = new ContentValues();
            if (create) { values.put(Events.CALENDAR_ID, event.calendarId); values.put(Events.TITLE, event.title); }
            values.put(Events.DTSTART, event.times.start); values.put(Events.DTEND, event.times.end);
            values.put(Events.EVENT_TIMEZONE, event.times.zone); values.put(Events.EVENT_END_TIMEZONE, event.times.zone); values.put(Events.ALL_DAY, event.times.allDay ? 1 : 0);
            return values;
        }
        public long insert(Values event) throws Exception {
            Uri inserted = resolver.insert(Events.CONTENT_URI, values(event, true));
            if (inserted == null || !Events.CONTENT_URI.getAuthority().equals(inserted.getAuthority())
                    || inserted.getPathSegments().size() != 2 || !"events".equals(inserted.getPathSegments().get(0))) return -1;
            return ContentUris.parseId(inserted);
        }
        public int update(Event expected, Values values) {
            StringBuilder where = new StringBuilder(); List<String> args = new ArrayList<>();
            Object[] snapshot = {expected.id, expected.calendarId, expected.title, expected.start, expected.end, expected.zone, expected.endZone,
                    expected.allDayValue, expected.rrule, expected.rdate, expected.exrule, expected.exdate, expected.originalId,
                    expected.originalSyncId, expected.originalTime, expected.duration, expected.deletedValue, expected.status};
            for (int i = 0; i < EVENT.length; i++) {
                if (i > 0) where.append(" AND ");
                where.append(EVENT[i]);
                if (snapshot[i] == null) where.append(" IS NULL");
                else { where.append("=?"); args.add(snapshot[i].toString()); }
            }
            return resolver.update(Events.CONTENT_URI, values(values, false), where.toString(), args.toArray(new String[0]));
        }
    }
}
