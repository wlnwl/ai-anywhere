package local.ai.anywhere;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** User-defined forms and their own records; no HTML, SQL, JavaScript, shell or network. */
final class MiniAppsStore {
  static final String WATER = "water";
  static final int MAX_APPS = 24, MAX_FIELDS = 8, MAX_RECORDS = 2000;
  private static final int MAX_BYTES = 4_000_000;
  private static final Object LOCK = new Object();
  private final File file;

  enum Type {
    TEXT,
    NUMBER,
    BOOLEAN
  }

  static final class Field {
    final String name;
    final Type type;

    Field(String name, Type type) {
      this.name = WorkspaceFiles.text(name, 40, "字段名");
      if (type == null) throw new IllegalArgumentException("请选择字段类型。");
      this.type = type;
    }
  }

  static final class App {
    final String id, name;
    final List<Field> fields;
    final List<Record> records;
    final List<Schedule> schedules;

    App(String id, String name, List<Field> fields, List<Record> records) {
      this(id, name, fields, records, new ArrayList<>());
    }

    App(String id, String name, List<Field> fields, List<Record> records, List<Schedule> schedules) {
      this.id = id;
      this.name = name;
      this.fields = Collections.unmodifiableList(fields);
      this.records = Collections.unmodifiableList(records);
      this.schedules = Collections.unmodifiableList(schedules);
    }
  }

  static final class Record {
    final String id;
    final long at;
    final String source;
    final long scheduledAt;
    private final String values;

    Record(String id, long at, JSONObject values) {
      this(id, at, values, "manual", 0);
    }

    Record(String id, long at, JSONObject values, String source, long scheduledAt) {
      this.id = id;
      this.at = at;
      this.values = values.toString();
      this.source = source;
      this.scheduledAt = scheduledAt;
    }

    JSONObject values() {
      try {
        return new JSONObject(values);
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  static final class Schedule {
    final String id, state;
    final long at;
    private final String values;
    Schedule(String id, long at, String state, JSONObject values) {
      this.id = id; this.at = at; this.state = state; this.values = values.toString();
    }
    JSONObject values() {
      try { return new JSONObject(values); } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
  }

  MiniAppsStore(File noBackupDir) {
    file = new File(new File(noBackupDir, "mini-apps"), "workspace.json");
  }

  List<App> list() throws IOException {
    synchronized (LOCK) {
      return Collections.unmodifiableList(read());
    }
  }

  App get(String id) throws IOException {
    synchronized (LOCK) {
      return find(read(), id);
    }
  }

  App create(String name, List<Field> fields) throws IOException {
    name = WorkspaceFiles.text(name, 60, "小工具名称");
    if (fields == null || fields.isEmpty() || fields.size() > MAX_FIELDS)
      throw new IllegalArgumentException("请定义 1 至 8 个字段。");
    java.util.Set<String> names = new java.util.HashSet<>();
    for (Field f : fields)
      if (f == null || !names.add(f.name)) throw new IllegalArgumentException("字段名称不能重复。");
    synchronized (LOCK) {
      List<App> all = read();
      if (all.size() >= MAX_APPS) throw new IllegalArgumentException("最多保存 24 个小工具。");
      App app =
          new App(UUID.randomUUID().toString(), name, new ArrayList<>(fields), new ArrayList<>());
      all.add(app);
      write(all);
      return app;
    }
  }

  Record append(String appId, JSONObject values, long at) throws IOException {
    synchronized (LOCK) {
      List<App> all = read();
      App app = find(all, appId);
      if (app.records.size() >= MAX_RECORDS)
        throw new IllegalArgumentException("此小工具已达 2000 条记录，请先清理。");
      JSONObject checked = validate(app.fields, values);
      if (WATER.equals(appId)) {
        BigDecimal amount = new BigDecimal(checked.optString("毫升"));
        if (amount.scale() > 0
            || amount.compareTo(BigDecimal.ONE) < 0
            || amount.compareTo(new BigDecimal("5000")) > 0)
          throw new IllegalArgumentException("单次喝水量应为 1 至 5000 毫升的整数。");
      }
      if (at <= 0) throw new IllegalArgumentException("记录时间无效。");
      Record record = new Record(UUID.randomUUID().toString(), at, checked);
      List<Record> records = new ArrayList<>(app.records);
      records.add(record);
      all.set(all.indexOf(app), new App(app.id, app.name, new ArrayList<>(app.fields), records, new ArrayList<>(app.schedules)));
      write(all);
      return record;
    }
  }

  boolean undo(String appId, String expectedLastId) throws IOException {
    synchronized (LOCK) {
      List<App> all = read();
      App app = find(all, appId);
      if (app.records.isEmpty()) return false;
      Record last = app.records.get(app.records.size() - 1);
      if (!last.id.equals(expectedLastId))
        throw new IllegalArgumentException("最后一条记录已变化，请重新查看后撤消。");
      List<Record> records = new ArrayList<>(app.records);
      records.remove(records.size() - 1);
      all.set(all.indexOf(app), new App(app.id, app.name, new ArrayList<>(app.fields), records, new ArrayList<>(app.schedules)));
      write(all);
      return true;
    }
  }

  boolean delete(String id) throws IOException {
    if (WATER.equals(id)) throw new IllegalArgumentException("喝水记录为内置小工具，可逐条撤消记录。");
    synchronized (LOCK) {
      List<App> all = read();
      boolean removed = all.remove(find(all, id));
      write(all);
      return removed;
    }
  }

  Schedule schedule(String appId, JSONObject values, long at, long now) throws IOException {
    if (at <= now || at - now > 366L * 86400000L) throw new IllegalArgumentException("请选择未来一年内的时间。");
    synchronized (LOCK) {
      List<App> all = read(); App app = find(all, appId);
      if (app.schedules.size() >= 64) throw new IllegalArgumentException("每个小工具最多保留 64 项定时记录。");
      JSONObject checked = validate(app.fields, values);
      if (WATER.equals(appId)) {
        String amount = checked.optString("毫升");
        if (!amount.matches("[0-9]{1,4}") || Integer.parseInt(amount) < 1 || Integer.parseInt(amount) > 5000)
          throw new IllegalArgumentException("计划喝水量应为 1 至 5000 毫升的整数，不计入实际喝水量。");
      }
      Schedule schedule = new Schedule(UUID.randomUUID().toString(), at, "pending", checked);
      List<Schedule> schedules = new ArrayList<>(app.schedules); schedules.add(schedule);
      all.set(all.indexOf(app), new App(app.id, app.name, new ArrayList<>(app.fields), new ArrayList<>(app.records), schedules));
      write(all); return schedule;
    }
  }

  boolean cancelSchedule(String appId, String id) throws IOException {
    synchronized (LOCK) {
      List<App> all = read(); App app = find(all, appId);
      List<Schedule> schedules = new ArrayList<>(app.schedules);
      for (int i = 0; i < schedules.size(); i++) {
        Schedule old = schedules.get(i);
        if (!old.id.equals(id)) continue;
        if (!"pending".equals(old.state)) return false;
        schedules.set(i, new Schedule(old.id, old.at, "cancelled", old.values()));
        all.set(all.indexOf(app), new App(app.id, app.name, new ArrayList<>(app.fields), new ArrayList<>(app.records), schedules));
        write(all); return true;
      }
      return false;
    }
  }

  /** Record and terminal schedule state share one atomic write; no callback can append twice. */
  int fireDue(long now) throws IOException {
    synchronized (LOCK) {
      List<App> all = read(); int fired = 0; boolean changed = false;
      for (int index = 0; index < all.size(); index++) {
        App app = all.get(index);
        List<Record> records = new ArrayList<>(app.records);
        List<Schedule> schedules = new ArrayList<>(app.schedules);
        for (int i = 0; i < schedules.size(); i++) {
          Schedule item = schedules.get(i);
          if (!"pending".equals(item.state) || item.at > now) continue;
          boolean full = records.size() >= MAX_RECORDS;
          schedules.set(i, new Schedule(item.id, item.at, full ? "full" : "fired", item.values()));
          changed = true;
          if (!full) { records.add(new Record(item.id, now, item.values(), "reminder", item.at)); fired++; }
        }
        all.set(index, new App(app.id, app.name, new ArrayList<>(app.fields), records, schedules));
      }
      if (changed) write(all);
      return fired;
    }
  }

  long nextScheduledAt() throws IOException {
    synchronized (LOCK) {
      long next = Long.MAX_VALUE;
      for (App app : read()) for (Schedule item : app.schedules)
        if ("pending".equals(item.state)) next = Math.min(next, item.at);
      return next == Long.MAX_VALUE ? 0 : next;
    }
  }

  String waterReport(long now, ZoneId zone) throws IOException {
    return waterReport(get(WATER), now, zone);
  }

  String waterWeekReport(long now, ZoneId zone) throws IOException {
    App water = get(WATER);
    LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
    LocalDate monday =
        today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
    int count = 0;
    long total = 0;
    for (Record record : water.records) {
      if (!"manual".equals(record.source)) continue;
      LocalDate date = Instant.ofEpochMilli(record.at).atZone(zone).toLocalDate();
      if (!date.isBefore(monday) && !date.isAfter(today)) {
        count++;
        total += Long.parseLong(record.values().optString("毫升"));
      }
    }
    return "喝水记录 · 本周（"
        + monday
        + " 至 "
        + today
        + "）\n已记录 "
        + count
        + " 次，共 "
        + total
        + " 毫升。\n按本机时区的周一开始统计，只包含你主动保存的记录。";
  }

  static String waterReport(App water, long now, ZoneId zone) {
    LocalDate date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
    int count = 0;
    long total = 0;
    int manualTotal = 0;
    for (Record r : water.records) {
      if (!"manual".equals(r.source)) continue;
      manualTotal++;
      if (Instant.ofEpochMilli(r.at).atZone(zone).toLocalDate().equals(date)) {
        count++;
        total += Long.parseLong(r.values().optString("毫升"));
      }
    }
    return "喝水记录 · "
        + date
        + "\n今天已记录 "
        + count
        + " 次，共 "
        + total
        + " 毫升。\n全部共有 "
        + manualTotal
        + " 条记录。只统计你在此小工具主动保存的记录。";
  }

  private static JSONObject validate(List<Field> fields, JSONObject values) {
    if (values == null || values.length() != fields.size())
      throw new IllegalArgumentException("请填写全部定义字段，不接受额外字段。");
    JSONObject result = new JSONObject();
    try {
      for (Field f : fields) {
        Object raw = values.get(f.name);
        switch (f.type) {
          case TEXT:
            if (!(raw instanceof String)) throw new IllegalArgumentException(f.name + "需要文字。");
            result.put(f.name, WorkspaceFiles.text((String) raw, 1000, f.name));
            break;
          case BOOLEAN:
            if (!(raw instanceof Boolean)) throw new IllegalArgumentException(f.name + "需要是或否。");
            result.put(f.name, raw);
            break;
          case NUMBER:
            String text = String.valueOf(raw);
            if (!(raw instanceof String || raw instanceof Number)
                || !text.matches("-?[0-9]{1,12}(?:\\.[0-9]{1,4})?"))
              throw new IllegalArgumentException(f.name + "需要普通十进制数（最多4位小数）。");
            result.put(f.name, new BigDecimal(text).stripTrailingZeros().toPlainString());
            break;
        }
      }
      return result;
    } catch (JSONException e) {
      throw new IllegalArgumentException("请填写全部定义字段。", e);
    }
  }

  private static App find(List<App> all, String id) {
    for (App app : all) if (app.id.equals(id)) return app;
    throw new IllegalArgumentException("这个小工具已不存在。");
  }

  private List<App> read() throws IOException {
    JSONObject root = WorkspaceFiles.read(file, MAX_BYTES);
    List<App> all = new ArrayList<>();
    if (root.length() == 0 && !file.exists()) {
      all.add(
          new App(
              WATER,
              "喝水记录",
              Collections.singletonList(new Field("毫升", Type.NUMBER)),
              new ArrayList<>()));
      return all;
    }
    try {
      if (root.getInt("version") != 1) throw new JSONException("version");
      JSONArray apps = root.getJSONArray("apps");
      if (apps.length() > MAX_APPS) throw new JSONException("limit");
      java.util.Set<String> ids = new java.util.HashSet<>();
      for (int i = 0; i < apps.length(); i++) {
        JSONObject obj = apps.getJSONObject(i);
        String id = obj.getString("id");
        if (!(WATER.equals(id) || UUID.fromString(id).toString().equals(id)) || !ids.add(id))
          throw new JSONException("id");
        List<Field> fields = new ArrayList<>();
        JSONArray fs = obj.getJSONArray("fields");
        if (fs.length() < 1 || fs.length() > MAX_FIELDS) throw new JSONException("fields");
        for (int j = 0; j < fs.length(); j++)
          fields.add(
              new Field(
                  fs.getJSONObject(j).getString("name"),
                  Type.valueOf(fs.getJSONObject(j).getString("type"))));
        List<Record> records = new ArrayList<>();
        JSONArray rs = obj.getJSONArray("records");
        if (rs.length() > MAX_RECORDS) throw new JSONException("records");
        for (int j = 0; j < rs.length(); j++) {
          JSONObject r = rs.getJSONObject(j);
          if (r.getLong("at") <= 0) throw new JSONException("time");
          String source = r.optString("source", "manual");
          long scheduledAt = r.optLong("scheduled_at", 0);
          if (!("manual".equals(source) && scheduledAt == 0 || "reminder".equals(source) && scheduledAt > 0))
            throw new JSONException("record source");
          records.add(
              new Record(
                  UUID.fromString(r.getString("id")).toString(),
                  r.getLong("at"),
                  validate(fields, r.getJSONObject("values")), source, scheduledAt));
        }
        if (WATER.equals(id)) {
          if (fields.size() != 1
              || !fields.get(0).name.equals("毫升")
              || fields.get(0).type != Type.NUMBER) throw new JSONException("water schema");
          for (Record record : records) {
            String amount = record.values().getString("毫升");
            if (!amount.matches("[0-9]{1,4}")
                || Integer.parseInt(amount) < 1
                || Integer.parseInt(amount) > 5000) throw new JSONException("water amount");
          }
        }
        List<Schedule> schedules = new ArrayList<>();
        JSONArray savedSchedules = obj.optJSONArray("schedules");
        java.util.Set<String> scheduleIds = new java.util.HashSet<>();
        if (savedSchedules != null) {
          if (savedSchedules.length() > 64) throw new JSONException("schedules");
          for (int j = 0; j < savedSchedules.length(); j++) {
            JSONObject item = savedSchedules.getJSONObject(j);
            String scheduleId = UUID.fromString(item.getString("id")).toString(), state = item.getString("state");
            long at = item.getLong("at");
            if (!scheduleIds.add(scheduleId) || at <= 0 || !(state.equals("pending") || state.equals("cancelled") || state.equals("fired") || state.equals("full")))
              throw new JSONException("schedule");
            schedules.add(new Schedule(scheduleId, at, state, validate(fields, item.getJSONObject("values"))));
          }
        }
        all.add(new App(id, WorkspaceFiles.text(obj.getString("name"), 60, "名称"), fields, records, schedules));
      }
      if (!ids.contains(WATER)) throw new JSONException("water");
      return all;
    } catch (JSONException | IllegalArgumentException e) {
      throw new IOException("小工具资料格式无法读取，原文件已保留。", e);
    }
  }

  private void write(List<App> all) throws IOException {
    try {
      JSONArray apps = new JSONArray();
      for (App app : all) {
        JSONArray fields = new JSONArray(), records = new JSONArray(), schedules = new JSONArray();
        for (Field f : app.fields)
          fields.put(new JSONObject().put("name", f.name).put("type", f.type.name()));
        for (Record r : app.records)
          records.put(new JSONObject().put("id", r.id).put("at", r.at).put("values", r.values()).put("source", r.source).put("scheduled_at", r.scheduledAt));
        for (Schedule item : app.schedules)
          schedules.put(new JSONObject().put("id", item.id).put("at", item.at).put("state", item.state).put("values", item.values()));
        apps.put(
            new JSONObject()
                .put("id", app.id)
                .put("name", app.name)
                .put("fields", fields)
                .put("records", records)
                .put("schedules", schedules));
      }
      WorkspaceFiles.write(file, new JSONObject().put("version", 1).put("apps", apps), MAX_BYTES);
    } catch (JSONException e) {
      throw new IOException("无法保存小工具。", e);
    }
  }
}
