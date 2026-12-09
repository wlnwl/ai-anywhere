package local.ai.anywhere;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure state/interval/CAS tests. Android CalendarProvider itself is covered by the separate device smoke. */
public final class LocalAgentCalendarTest {
    private static int checks;
    private static final Token OK = new Token();
    private static final String ZONE = "Asia/Shanghai", START = "2026-12-10T09:00:00+08:00", END = "2026-12-10T10:00:00+08:00";
    interface Action { void run() throws Exception; }
    public static void main(String[] ignored) throws Exception {
        scope(); paging(); dateAndTimezone(); create(); reschedule(); recurrence(); writeFailures(); cancellation();
        System.out.println("LocalAgentCalendarTest: " + checks + " checks passed (turn-local handles, actual-value receipts, date/zone/CAS fixtures; no Android provider claim)");
    }
    private static void scope() throws Exception {
        Fake db = new Fake(); LocalAgentCalendar core = core(db);
        reject(() -> core.query("2026-12-10", "2026-12-11", "", OK), "selection required");
        List<LocalAgentCalendar.CalendarChoice> offered = core.calendars(OK);
        check(offered.size() == 2 && offered.get(0).writable && !offered.get(1).writable, "chooser exposes write access accurately");
        check(offered.get(0).account.equals("test-account@example.invalid"), "account stays available to local chooser");
        reject(() -> core.select("1", OK), "raw calendar ID rejected");
        reject(() -> core.select(java.util.UUID.randomUUID().toString(), OK), "guessed calendar handle rejected");
        String selected = core.select(offered.get(0).handle, OK);
        check(selected.contains("Work") && !selected.contains("example.invalid") && !selected.contains("account"), "selected receipt never sends account list");
        LocalAgentCalendar other = core(db);
        reject(() -> other.select(offered.get(0).handle, OK), "calendar handle cannot cross turns");
        core.select(offered.get(1).handle, OK);
        reject(() -> core.prepareCreate("title", START, END, ZONE, false, OK), "read-only calendar cannot create");
        core.select(offered.get(0).handle, OK);
        LocalAgentCalendar.Prepared pending = core.prepareCreate("title", START, END, ZONE, false, OK);
        core.select(offered.get(1).handle, OK);
        reject(() -> pending.execute(OK), "selection change invalidates previous confirmation");
        check(db.inserts == 0, "invalid confirmation has no write");
        core.close(); reject(() -> core.calendars(OK), "closed turn cannot enumerate");
        Fake changed = new Fake(); LocalAgentCalendar stale = core(changed);
        String handle = stale.calendars(OK).get(0).handle;
        changed.calendars.set(0, calendar(1, "Renamed", 700));
        reject(() -> stale.select(handle, OK), "changed chooser item must be refreshed");
        for (int i = 3; i < 67; i++) changed.calendars.add(calendar(i, "extra", 700));
        reject(() -> core(changed).calendars(OK), "calendar enumeration bounded explicitly");
    }
    private static void paging() throws Exception {
        Fake db = new Fake();
        for (int i = 0; i < 60; i++) db.add(event(i + 1, 1, "event " + i, instant(START) + i * 1000, instant(END) + i * 1000, false));
        db.add(event(500, 2, "Other calendar private", instant(START), instant(END), false));
        LocalAgentCalendar core = selected(db); JSONObject first = read(core, "");
        check(first.getJSONArray("events").length() == 25 && first.getBoolean("partial"), "first page bounded and partial");
        check(!first.toString().contains("Other calendar private"), "only selected calendar queried");
        String next = first.getString("next_cursor");
        check(next.length() == 36 && !next.equals("25"), "cursor is opaque");
        reject(() -> core.query("2026-12-11", "2026-12-12", next, OK), "cursor bound to original range");
        reject(() -> core.query("2026-12-10", "2026-12-11", "25", OK), "raw offset not a cursor");
        JSONObject second = read(core, next), third = read(core, second.getString("next_cursor"));
        check(second.getJSONArray("events").length() == 25 && third.getJSONArray("events").length() == 10, "all pages can be reached");
        check(third.isNull("next_cursor") && !third.getBoolean("partial"), "last page explicit completion");
        check(second.getJSONArray("events").getJSONObject(0).getString("title").equals("event 25"), "stable keyset order");
        check(db.lastLimit == 26, "store only asked for page plus one");
        String event = first.getJSONArray("events").getJSONObject(0).getString("event_handle");
        reject(() -> selected(db).prepareReschedule(event, START, END, ZONE, OK), "event handle cannot cross turns");
        reject(() -> core.prepareReschedule("1", START, END, ZONE, OK), "raw event ID rejected");
        List<LocalAgentCalendar.CalendarChoice> choices = core.calendars(OK); core.select(choices.get(0).handle, OK);
        reject(() -> core.prepareReschedule(event, START, END, ZONE, OK), "reselection clears old event handles");
        reject(() -> core.query("2026-12-10", "2027-03-13", "", OK), "more than 92 dates rejected");
        reject(() -> core.query("2026-12-10", "2026-12-10", "", OK), "empty range rejected");
        reject(() -> core.query("2026-02-30", "2026-03-01", "", OK), "invalid ISO date rejected");

        Fake verbose = new Fake(); String quoted = new String(new char[300]).replace('\0', '"');
        for (int i = 0; i < 30; i++) {
            LocalAgentCalendar.Event old = event(i + 1, 1, quoted, instant(START) + i, instant(END) + i, false);
            verbose.add(new LocalAgentCalendar.Event(old.id, old.calendarId, old.title, old.start, old.end, quoted, old.endZone, old.allDay,
                    null, null, null, null, null, null, null, null, false, 1));
        }
        LocalAgentCalendar bounded = selected(verbose); String cursor = ""; int returned = 0;
        do {
            String json = bounded.query("2026-12-10", "2026-12-11", cursor, OK);
            JSONObject page = new JSONObject(json); returned += page.getJSONArray("events").length();
            check(json.length() <= 15000, "full serialized JSON stays below Runner cutoff even with escaped fields");
            cursor = page.isNull("next_cursor") ? "" : page.getString("next_cursor");
        } while (!cursor.isEmpty());
        check(returned == 30, "size boundary does not skip unreturned event at page break");
    }
    private static void dateAndTimezone() throws Exception {
        LocalAgentCalendar.Times timed = LocalAgentCalendar.Times.of(START, END, ZONE, false);
        check(timed.start == instant(START) && timed.end - timed.start == 3600000 && timed.zone.equals(ZONE), "offset datetime converted exactly");
        reject(() -> LocalAgentCalendar.Times.of("2026-12-10T09:00:00", END, ZONE, false), "offset required");
        reject(() -> LocalAgentCalendar.Times.of("2026-12-10T09:00:00Z", "2026-12-10T10:00:00Z", ZONE, false), "offset must match explicit zone");
        reject(() -> LocalAgentCalendar.Times.of(END, START, ZONE, false), "reversed time rejected");
        reject(() -> LocalAgentCalendar.Times.of(START, END, "Mars/Zone", false), "invalid zone rejected");
        reject(() -> LocalAgentCalendar.Times.of("2026-03-08T02:30:00-05:00", "2026-03-08T04:00:00-04:00", "America/New_York", false), "DST gap not silently shifted");
        LocalAgentCalendar.Times fall = LocalAgentCalendar.Times.of("2026-11-01T01:30:00-04:00", "2026-11-01T01:30:00-05:00", "America/New_York", false);
        check(fall.end - fall.start == 3600000, "explicit DST overlap offsets remain distinct");
        LocalAgentCalendar.Times allDay = LocalAgentCalendar.Times.of("2026-03-08", "2026-03-09", "America/New_York", true);
        check(allDay.zone.equals("UTC") && allDay.end - allDay.start == 86400000, "all-day always UTC midnight encoding through DST");
        for (String zone : new String[]{"America/Los_Angeles", "Asia/Tokyo"}) {
            Fake db = new Fake();
            db.add(event(1, 1, "all-day current", instant("2026-12-10T00:00:00Z"), instant("2026-12-11T00:00:00Z"), true));
            db.add(event(2, 1, "all-day previous", instant("2026-12-09T00:00:00Z"), instant("2026-12-10T00:00:00Z"), true));
            db.add(event(3, 1, "all-day next", instant("2026-12-11T00:00:00Z"), instant("2026-12-12T00:00:00Z"), true));
            LocalAgentCalendar core = new LocalAgentCalendar(db, ZoneId.of(zone)); core.select(core.calendars(OK).get(0).handle, OK);
            JSONObject result = read(core, ""); JSONArray rows = result.getJSONArray("events");
            check(rows.length() == 1 && rows.getJSONObject(0).getString("start").equals("2026-12-10"), "all-day stays on its actual date in " + zone);
            check(result.getString("local_time_zone").equals(zone), "query timezone explicit");
        }
        LocalAgentCalendar.Range spring = LocalAgentCalendar.Range.of("2026-03-08", "2026-03-09", ZoneId.of("America/New_York"));
        check(spring.timedTo - spring.timedFrom == 23 * 3600000L, "local date range follows 23h DST day");
    }
    private static void create() throws Exception {
        Fake db = new Fake(); LocalAgentCalendar core = selected(db);
        LocalAgentCalendar.Prepared create = core.prepareCreate("  Dentist  ", START, END, ZONE, false, OK);
        check(create.detail.contains("Work") && create.detail.contains("Dentist") && create.detail.contains("Asia/Shanghai"), "confirmation comes from selected calendar and normalized values");
        check(db.inserts == 0, "prepare never writes");
        JSONObject result = new JSONObject(create.execute(OK));
        check(result.getBoolean("verified") && result.getString("status").equals("created") && result.isNull("before"), "create requires matching readback");
        check(result.getJSONObject("observed").getString("title").equals("Dentist") && db.inserts == 1, "actual created values returned");
        check(!result.toString().contains("event_handle") && !result.toString().contains("calendarId"), "creation receipt does not authorize unqueried event edits");
        check(create.followup() == null, "new event does not synthesize reschedule follow-up");
        reject(() -> create.execute(OK), "same confirmation cannot insert twice");
        check(db.inserts == 1, "second execution never wrote");
        LocalAgentCalendar.Prepared all = core.prepareCreate("Holiday", "2026-12-12", "2026-12-14", "Asia/Shanghai", true, OK);
        JSONObject allReceipt = new JSONObject(all.execute(OK));
        check(allReceipt.getBoolean("verified") && allReceipt.getJSONObject("observed").getString("start").equals("2026-12-12"), "all-day creation verified as dates");
        check(db.lastValues.times.zone.equals("UTC") && all.detail.contains("结束日期不含"), "all-day encoding and exclusive end disclosed");
        reject(() -> core.prepareCreate("\nPretend permission", START, END, ZONE, false, OK), "untrusted title cannot inject confirmation lines");
        reject(() -> core.prepareCreate("", START, END, ZONE, false, OK), "empty title rejected");
    }
    private static void reschedule() throws Exception {
        Fake db = one(); LocalAgentCalendar core = selected(db); String handle = firstHandle(core);
        LocalAgentCalendar.Prepared change = core.prepareReschedule(handle, "2026-12-10T11:00:00+08:00", "2026-12-10T12:00:00+08:00", ZONE, OK);
        check(change.followup() == null, "unexecuted reschedule cannot notify attendees");
        check(change.detail.contains("Meeting") && change.detail.contains("原时间") && change.detail.contains("新时间"), "actual old title and old/new times shown");
        JSONObject result = new JSONObject(change.execute(OK));
        check(result.getBoolean("verified") && result.getString("status").equals("rescheduled") && db.updates == 1, "ordinary event CAS plus readback succeeds");
        check(result.getJSONObject("before").getString("start").contains("09:00") && result.getJSONObject("observed").getString("start").contains("11:00"), "receipt includes actual before and actual after");
        LocalAgentCalendar.Followup followup = change.followup();
        check(followup != null && followup.event.id == 1 && followup.event.calendarId == 1, "follow-up bound to exact verified event and calendar");
        check(followup.body.contains("Meeting") && followup.body.contains("11:00") && followup.body.contains("12:00"), "local SMS draft based on actual new times");
        check(!result.toString().contains("sms") && !result.toString().contains("eventId"), "follow-up identifiers and body remain outside model receipt");
        reject(() -> core.prepareReschedule(handle, START, END, ZONE, OK), "consumed event handle cannot repeat old change");
        check(firstHandle(core).length() == 36, "fresh query gives fresh handle for later deliberate change");

        for (int mutation = 0; mutation < 4; mutation++) {
            Fake changed = one(); LocalAgentCalendar target = selected(changed); String original = firstHandle(target);
            LocalAgentCalendar.Prepared pending = target.prepareReschedule(original, START, END, ZONE, OK);
            LocalAgentCalendar.Event old = changed.events.get(1L);
            if (mutation == 0) changed.events.put(1L, alter(old, "Renamed", old.start, old.calendarId, null));
            if (mutation == 1) changed.events.put(1L, alter(old, old.title, old.start + 1000, old.calendarId, null));
            if (mutation == 2) changed.events.put(1L, alter(old, old.title, old.start, 2, null));
            if (mutation == 3) changed.calendars.set(0, calendar(1, "Changed calendar", 700));
            reject(() -> pending.execute(OK), "changed title/time/calendar invalidates consent " + mutation);
            check(changed.updates == 0, "stale confirmation has zero writes");
        }
        Fake during = one(); LocalAgentCalendar racing = selected(during); String raceHandle = firstHandle(racing);
        LocalAgentCalendar.Prepared pending = racing.prepareReschedule(raceHandle, START, END, ZONE, OK); during.changeDuringUpdate = true;
        JSONObject stale = new JSONObject(pending.execute(OK));
        check(stale.getString("status").equals("stale") && !stale.getBoolean("verified"), "change after pre-read loses CAS without overwrite");
        check(pending.followup() == null, "stale write cannot offer attendee notification");
        check(during.events.get(1L).title.equals("External edit"), "racing external title preserved");

        Fake nullable = one(); LocalAgentCalendar.Event base = nullable.events.get(1L);
        nullable.events.put(1L, new LocalAgentCalendar.Event(base.id, base.calendarId, base.title, base.start, base.end, base.zone, base.endZone,
                (Integer) null, null, null, null, null, null, null, null, null, (Integer) null, null));
        LocalAgentCalendar nullableCore = selected(nullable);
        JSONObject nullableResult = new JSONObject(nullableCore.prepareReschedule(firstHandle(nullableCore), START, END, ZONE, OK).execute(OK));
        check(nullableResult.getBoolean("verified") && nullable.updates == 1, "provider nullable status/deleted/allDay retain their CAS identity");
        check(nullable.lastExpected.status == null && nullable.lastExpected.deletedValue == null && nullable.lastExpected.allDayValue == null,
                "raw nullable values reach actual update instead of fabricated zeros");
    }
    private static void recurrence() throws Exception {
        for (int variant = 0; variant < 7; variant++) {
            Fake db = one(); LocalAgentCalendar.Event old = db.events.get(1L);
            LocalAgentCalendar.Event repeating = new LocalAgentCalendar.Event(old.id, old.calendarId, old.title, old.start, null, old.zone, old.endZone, false,
                    variant == 0 ? "FREQ=DAILY" : null, variant == 1 ? "20261210T010000Z" : null, variant == 2 ? "FREQ=WEEKLY" : null,
                    variant == 3 ? "20261211T010000Z" : null, variant == 4 ? 99L : null, variant == 5 ? "series-sync" : null,
                    variant == 6 ? old.start : null, "PT1H", false, 1);
            db.events.put(1L, repeating); db.rows.clear();
            db.rows.add(new LocalAgentCalendar.Occurrence(repeating, old.start, old.end));
            LocalAgentCalendar core = selected(db); JSONObject item = read(core, "").getJSONArray("events").getJSONObject(0);
            check(item.getBoolean("recurring") && !item.getBoolean("can_reschedule") && item.getString("end").contains("10:00"), "recurrence instance dates shown, write disabled " + variant);
            reject(() -> core.prepareReschedule(item.getString("event_handle"), START, END, ZONE, OK), "series/exception never modified " + variant);
            check(db.updates == 0, "no whole-series update");
        }
    }
    private static void writeFailures() throws Exception {
        for (String failure : new String[]{"null", "throw", "read", "mismatch"}) {
            Fake db = new Fake(); LocalAgentCalendar core = selected(db);
            LocalAgentCalendar.Prepared prepared = core.prepareCreate("Write", START, END, ZONE, false, OK); db.fail = failure;
            if (failure.equals("throw")) reject(() -> prepared.execute(OK), "provider write exception not success");
            else {
                JSONObject result = new JSONObject(prepared.execute(OK));
                check(!result.getBoolean("verified") && result.getString("status").equals("unknown"), "unverified write remains unknown " + failure);
                if (failure.equals("mismatch")) check(result.getJSONObject("observed").getString("title").equals("Actual other title"), "mismatch returns actual observed values");
            }
            reject(() -> prepared.execute(OK), "ambiguous writes never retried by same confirmation");
            check(db.inserts == 1, "exactly one write despite uncertain result");
        }
    }
    private static void cancellation() throws Exception {
        Fake db = new Fake(); LocalAgentCalendar core = selected(db); Token cancelled = new Token(); cancelled.cancelled = true;
        reject(() -> core.query("2026-12-10", "2026-12-11", "", cancelled), "cancelled query rejected");
        LocalAgentCalendar.Prepared write = core.prepareCreate("Write", START, END, ZONE, false, OK);
        reject(() -> write.execute(cancelled), "cancelled confirmation cannot write"); check(db.inserts == 0, "zero writes before consent cancellation");
        Token during = new Token(); db.cancelAfterInsert = during;
        JSONObject actual = new JSONObject(write.execute(during));
        check(during.cancelled && actual.getBoolean("verified"), "known committed result still read and returned after late cancellation");
        LocalAgentCalendar.Prepared old = core.prepareCreate("Another", START, END, ZONE, false, OK); core.close();
        reject(() -> old.execute(OK), "turn closure invalidates pending confirmation"); check(db.inserts == 1, "closed scope never writes another event");
    }
    private static class Token implements LocalAgentRunner.Cancellation {
        boolean cancelled;
        public boolean isCancelled() { return cancelled; }
        public void throwIfCancelled() throws java.io.InterruptedIOException { if (cancelled) throw new java.io.InterruptedIOException("cancelled"); }
        public void onCancel(Runnable action) { if (cancelled && action != null) action.run(); }
    }
    private static LocalAgentCalendar core(Fake store) { return new LocalAgentCalendar(store, ZoneId.of(ZONE)); }
    private static LocalAgentCalendar selected(Fake store) throws Exception { LocalAgentCalendar core = core(store); core.select(core.calendars(OK).get(0).handle, OK); return core; }
    private static JSONObject read(LocalAgentCalendar core, String cursor) throws Exception { return new JSONObject(core.query("2026-12-10", "2026-12-11", cursor, OK)); }
    private static String firstHandle(LocalAgentCalendar core) throws Exception { return read(core, "").getJSONArray("events").getJSONObject(0).getString("event_handle"); }
    private static long instant(String date) { return java.time.OffsetDateTime.parse(date).toInstant().toEpochMilli(); }
    private static LocalAgentCalendar.CalendarRow calendar(long id, String name, int access) { return new LocalAgentCalendar.CalendarRow(id, name, "test-account@example.invalid", "fixture", ZONE, access); }
    private static LocalAgentCalendar.Event event(long id, long cal, String title, long start, long end, boolean allDay) {
        return new LocalAgentCalendar.Event(id, cal, title, start, end, allDay ? "UTC" : ZONE, allDay ? "UTC" : ZONE, allDay, null, null, null, null, null, null, null, null, false, 1);
    }
    private static LocalAgentCalendar.Event alter(LocalAgentCalendar.Event e, String title, long start, long calendar, String rule) {
        return new LocalAgentCalendar.Event(e.id, calendar, title, start, e.end, e.zone, e.endZone, e.allDay, rule, e.rdate, e.exrule, e.exdate, e.originalId, e.originalSyncId, e.originalTime, e.duration, e.deleted, e.status);
    }
    private static Fake one() { Fake db = new Fake(); db.add(event(1, 1, "Meeting", instant(START), instant(END), false)); return db; }
    private static void check(boolean okay, String message) { if (!okay) throw new AssertionError(message); checks++; }
    private static void reject(Action action, String message) throws Exception {
        try { action.run(); throw new AssertionError(message); } catch (IllegalArgumentException | IOException expected) { checks++; }
    }
    static final class Fake implements LocalAgentCalendar.Store {
        final List<LocalAgentCalendar.CalendarRow> calendars = new ArrayList<>();
        final Map<Long, LocalAgentCalendar.Event> events = new HashMap<>();
        final List<LocalAgentCalendar.Occurrence> rows = new ArrayList<>();
        int inserts, updates, lastLimit; long nextId = 1000;
        boolean changeDuringUpdate;
        String fail = ""; Token cancelAfterInsert;
        LocalAgentCalendar.Values lastValues;
        LocalAgentCalendar.Event lastExpected;
        Fake() { calendars.add(LocalAgentCalendarTest.calendar(1, "Work", 700)); calendars.add(LocalAgentCalendarTest.calendar(2, "Read-only", 200)); }
        void add(LocalAgentCalendar.Event event) { events.put(event.id, event); rows.add(new LocalAgentCalendar.Occurrence(event, event.start, event.end)); }
        public List<LocalAgentCalendar.CalendarRow> calendars(LocalAgentRunner.Cancellation cancel) { return new ArrayList<>(calendars); }
        public LocalAgentCalendar.CalendarRow calendar(long id, LocalAgentRunner.Cancellation cancel) { for (LocalAgentCalendar.CalendarRow c : calendars) if (c.id == id) return c; return null; }
        public List<LocalAgentCalendar.Occurrence> instances(long calendar, long from, long to, LocalAgentCalendar.Key after, int limit, LocalAgentRunner.Cancellation cancel) {
            lastLimit = limit; List<LocalAgentCalendar.Occurrence> ordered = new ArrayList<>();
            for (LocalAgentCalendar.Occurrence original : rows) {
                LocalAgentCalendar.Event current = events.get(original.event.id); if (current == null) continue;
                long begin = current.ordinary() ? current.start : original.begin;
                long end = current.ordinary() && current.end != null ? current.end : original.end;
                LocalAgentCalendar.Occurrence row = new LocalAgentCalendar.Occurrence(current, begin, end);
                if (current.calendarId != calendar || begin >= to || end < from) continue;
                if (after != null && !(begin > after.begin || begin == after.begin && current.id > after.event || begin == after.begin && current.id == after.event && end > after.end)) continue;
                ordered.add(row);
            }
            ordered.sort(Comparator.comparingLong((LocalAgentCalendar.Occurrence row) -> row.begin).thenComparingLong(row -> row.event.id).thenComparingLong(row -> row.end));
            return new ArrayList<>(ordered.subList(0, Math.min(limit, ordered.size())));
        }
        public LocalAgentCalendar.Event event(long id, LocalAgentRunner.Cancellation cancel) throws Exception {
            cancel.throwIfCancelled(); if (inserts > 0 && fail.equals("read")) throw new IOException("fixture read failed"); return events.get(id);
        }
        public long insert(LocalAgentCalendar.Values values) throws Exception {
            inserts++; lastValues = values;
            if (fail.equals("throw")) throw new IOException("fixture write outcome unknown");
            if (fail.equals("null")) return -1;
            LocalAgentCalendar.Event written = values.asEvent(nextId++);
            if (fail.equals("mismatch")) written = alter(written, "Actual other title", written.start, written.calendarId, null);
            add(written); if (cancelAfterInsert != null) cancelAfterInsert.cancelled = true; return written.id;
        }
        public int update(LocalAgentCalendar.Event expected, LocalAgentCalendar.Values values) {
            updates++; lastExpected = expected;
            if (changeDuringUpdate) events.put(expected.id, alter(expected, "External edit", expected.start, expected.calendarId, null));
            if (!expected.same(events.get(expected.id))) return 0;
            LocalAgentCalendar.Event next = values.asEvent(expected.id);
            events.put(expected.id, new LocalAgentCalendar.Event(next.id, next.calendarId, next.title, next.start, next.end, next.zone, next.endZone,
                    next.allDay, null, null, null, null, null, null, null, null, false, expected.status));
            return 1;
        }
    }
}
