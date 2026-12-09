package local.ai.anywhere;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Fixed price conditions. A successful condition is claimed on disk before one notification. */
final class RoutineStore {
  private static final Object LOCK = new Object();
  private final File file;

  static final class Entry {
    final String id, url, name, currency, baseline, lastPrice, error, mode, drop;
    final int percent, minutes, revision;
    final boolean enabled, alerted, strict;
    final long checkedAt, nextAt;

    Entry(JSONObject obj) throws JSONException {
      id = obj.getString("id");
      url = obj.getString("url");
      name = obj.getString("name");
      currency = obj.getString("currency");
      baseline = obj.getString("baseline");
      mode = obj.optString("mode", "percent");
      drop = obj.has("drop") ? obj.getString("drop") : String.valueOf(obj.getInt("percent"));
      strict = obj.has("strict") && obj.getBoolean("strict");
      percent = "percent".equals(mode) ? Integer.parseInt(drop) : 0;
      minutes = obj.getInt("minutes");
      revision = obj.getInt("revision");
      enabled = obj.getBoolean("enabled");
      alerted = obj.getBoolean("alerted");
      checkedAt = obj.getLong("checkedAt");
      nextAt = obj.getLong("nextAt");
      lastPrice = obj.getString("lastPrice");
      error = obj.getString("error");
      if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("id");
      PricePageReader.address(url);
      new PricePageReader.Price(name, currency, baseline);
      limits(mode, drop, baseline, minutes);
      if (revision < 1 || checkedAt < 0 || nextAt < 0 || error.length() > 500)
        throw new IllegalArgumentException("state");
    }

    String threshold() {
      if ("amount".equals(mode))
        return new BigDecimal(baseline)
            .subtract(new BigDecimal(drop))
            .stripTrailingZeros()
            .toPlainString();
      return new BigDecimal(baseline)
          .multiply(BigDecimal.valueOf(100 - percent))
          .movePointLeft(2)
          .stripTrailingZeros()
          .toPlainString();
    }

    String condition() {
      return (strict ? "下降超过 " : "下降至少 ")
          + ("amount".equals(mode) ? currency + " " + drop : drop + "%");
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("id", id)
          .put("url", url)
          .put("name", name)
          .put("currency", currency)
          .put("baseline", baseline)
          .put("percent", percent)
          .put("mode", mode)
          .put("drop", drop)
          .put("strict", strict)
          .put("minutes", minutes)
          .put("revision", revision)
          .put("enabled", enabled)
          .put("alerted", alerted)
          .put("checkedAt", checkedAt)
          .put("nextAt", nextAt)
          .put("lastPrice", lastPrice)
          .put("error", error);
    }
  }

  static final class Observation {
    final boolean saved, notify;
    final Entry entry;

    Observation(boolean saved, boolean notify, Entry entry) {
      this.saved = saved;
      this.notify = notify;
      this.entry = entry;
    }
  }

  RoutineStore(File noBackupDir) {
    file = new File(new File(noBackupDir, "local-routines"), "prices.json");
  }

  List<Entry> list() throws IOException {
    synchronized (LOCK) {
      return Collections.unmodifiableList(read());
    }
  }

  Entry get(String id) throws IOException {
    synchronized (LOCK) {
      return find(read(), id);
    }
  }

  Entry create(String url, PricePageReader.Price price, int percent, int minutes, long now)
      throws IOException {
    return create(url, price, "percent", String.valueOf(percent), minutes, now);
  }

  Entry create(
      String url, PricePageReader.Price price, String mode, String drop, int minutes, long now)
      throws IOException {
    return create(url, price, mode, drop, false, minutes, now);
  }

  Entry create(
      String url,
      PricePageReader.Price price,
      String mode,
      String drop,
      boolean strict,
      int minutes,
      long now)
      throws IOException {
    url = PricePageReader.address(url).toASCIIString();
    limits(mode, drop, price.amount.toPlainString(), minutes);
    drop = new BigDecimal(drop).stripTrailingZeros().toPlainString();
    synchronized (LOCK) {
      List<Entry> all = read();
      if (all.size() >= 20) throw new IllegalArgumentException("最多保存 20 项价格提醒。");
      try {
        Entry entry =
            new Entry(
                new JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("url", url)
                    .put("name", price.name)
                    .put("currency", price.currency)
                    .put("baseline", price.amount.toPlainString())
                    .put("percent", "percent".equals(mode) ? Integer.parseInt(drop) : 0)
                    .put("mode", mode)
                    .put("drop", drop)
                    .put("strict", strict)
                    .put("minutes", minutes)
                    .put("revision", 1)
                    .put("enabled", true)
                    .put("alerted", false)
                    .put("checkedAt", now)
                    .put("nextAt", now + minutes * 60_000L)
                    .put("lastPrice", price.amount.toPlainString())
                    .put("error", ""));
        all.add(entry);
        write(all);
        return entry;
      } catch (JSONException e) {
        throw new IOException("无法保存价格提醒。", e);
      }
    }
  }

  Entry enable(String id, boolean enabled, long now) throws IOException {
    synchronized (LOCK) {
      List<Entry> all = read();
      Entry old = find(all, id);
      if (old == null) throw new IllegalArgumentException("价格提醒已不存在。");
      try {
        Entry updated =
            new Entry(
                old.json()
                    .put("enabled", enabled)
                    .put("alerted", false)
                    .put("revision", old.revision + 1)
                    .put("nextAt", now));
        all.set(all.indexOf(old), updated);
        write(all);
        return updated;
      } catch (JSONException e) {
        throw new IOException("无法更新价格提醒。", e);
      }
    }
  }

  boolean remove(String id) throws IOException {
    synchronized (LOCK) {
      List<Entry> all = read();
      Entry old = find(all, id);
      if (old == null) return false;
      all.remove(old);
      write(all);
      return true;
    }
  }

  Observation observe(Entry expected, PricePageReader.Price price, String failure, long now)
      throws IOException {
    synchronized (LOCK) {
      List<Entry> all = read();
      Entry current = find(all, expected.id);
      if (current == null || !current.enabled || current.revision != expected.revision)
        return new Observation(false, false, current);
      String error = failure == null ? "" : failure;
      if (price != null
          && (!current.currency.equals(price.currency) || !current.name.equals(price.name))) {
        price = null;
        error = "页面商品名称或币种已变化，未与旧价格比较。";
      }
      if (error.length() > 500) error = error.substring(0, 500);
      boolean trigger =
          price != null
              && (current.strict
                  ? price.amount.compareTo(new BigDecimal(current.threshold())) < 0
                  : price.amount.compareTo(new BigDecimal(current.threshold())) <= 0);
      try {
        JSONObject obj =
            current
                .json()
                .put("checkedAt", now)
                .put("nextAt", now + current.minutes * 60_000L)
                .put("error", error)
                .put("revision", current.revision + 1);
        if (price != null) obj.put("lastPrice", price.amount.toPlainString());
        if (trigger) obj.put("enabled", false).put("alerted", true);
        Entry updated = new Entry(obj);
        all.set(all.indexOf(current), updated);
        write(all);
        return new Observation(true, trigger, updated);
      } catch (JSONException e) {
        throw new IOException("无法保存价格检查结果。", e);
      }
    }
  }

  private static void limits(String mode, String drop, String baseline, int minutes) {
    if ("percent".equals(mode)) {
      if (drop == null || !drop.matches("[0-9]{1,2}") || Integer.parseInt(drop) < 1)
        throw new IllegalArgumentException("降幅需为 1 至 99% 的整数。");
    } else if ("amount".equals(mode)) {
      if (drop == null
          || !drop.matches("[0-9]{1,12}(?:\\.[0-9]{1,4})?")
          || new BigDecimal(drop).signum() <= 0
          || new BigDecimal(drop).compareTo(new BigDecimal(baseline)) >= 0)
        throw new IllegalArgumentException("下降金额须大于零且小于本次基准价，最多四位小数。");
    } else throw new IllegalArgumentException("请选择按百分比或金额比较。");
    if (minutes < 15 || minutes > 10080)
      throw new IllegalArgumentException("检查间隔需为 15 至 10080 分钟；系统可能延迟。");
  }

  private static Entry find(List<Entry> all, String id) {
    for (Entry e : all) if (e.id.equals(id)) return e;
    return null;
  }

  private List<Entry> read() throws IOException {
    JSONObject root = WorkspaceFiles.read(file, 128_000);
    List<Entry> all = new ArrayList<>();
    if (!file.exists()) return all;
    try {
      if (root.getInt("version") != 1 && root.getInt("version") != 2)
        throw new JSONException("version");
      JSONArray rows = root.getJSONArray("entries");
      if (rows.length() > 20) throw new JSONException("limit");
      java.util.Set<String> ids = new java.util.HashSet<>();
      for (int i = 0; i < rows.length(); i++) {
        Entry e = new Entry(rows.getJSONObject(i));
        if (!ids.add(e.id)) throw new JSONException("id");
        all.add(e);
      }
      return all;
    } catch (JSONException | IllegalArgumentException e) {
      throw new IOException("价格提醒资料无法读取，原文件已保留。", e);
    }
  }

  private void write(List<Entry> all) throws IOException {
    try {
      JSONArray rows = new JSONArray();
      for (Entry e : all) rows.put(e.json());
      WorkspaceFiles.write(file, new JSONObject().put("version", 2).put("entries", rows), 128_000);
    } catch (JSONException e) {
      throw new IOException("无法保存价格提醒。", e);
    }
  }
}
