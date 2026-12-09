package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;

/** Actual private-directory file IO and deterministic public-page/rule fixtures. */
public final class LocalWorkspacesTest {
  private static int assertions;

  public static void main(String[] args) throws Exception {
    Path root = Files.createTempDirectory("local-workspaces-");
    try {
      mini(root);
      requests();
      prices(root);
      pages();
      System.out.println("LocalWorkspacesTest: " + assertions + " checks passed");
    } finally {
      try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
        for (Path p : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator)
          Files.delete(p);
      }
    }
  }

  private static void mini(Path root) throws Exception {
    MiniAppsStore store = new MiniAppsStore(root.toFile());
    check(store.list().size() == 1, "built-in water is a real independent form");
    long time = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli();
    MiniAppsStore.Record first = store.append("water", new JSONObject().put("毫升", "250"), time);
    MiniAppsStore.Record second =
        store.append("water", new JSONObject().put("毫升", 300), time + 1000);
    MiniAppsStore reloaded = new MiniAppsStore(root.toFile());
    check(reloaded.get("water").records.size() == 2, "records survive new process instance");
    check(
        reloaded.waterReport(time, ZoneId.of("Asia/Shanghai")).contains("550 毫升"),
        "sum actual saved amounts");
    check(
        reloaded.waterReport(time + 86_400_000L, ZoneId.of("Asia/Shanghai")).contains("共 0 毫升"),
        "local date query excludes other days");
    rejects(() -> store.undo("water", first.id), "stale undo does not remove later data");
    check(store.undo("water", second.id), "undo reviewed latest record");
    check(store.get("water").records.size() == 1, "undo persisted");
    check(store.waterReport(time, ZoneId.of("UTC")).contains("250 毫升"), "undo reflected in total");
    for (Object amount :
        Arrays.asList("0", "-1", "5001", "1.5", "NaN", "1e3", true, JSONObject.NULL))
      rejects(
          () -> store.append("water", new JSONObject().put("毫升", amount), time),
          "invalid water amount " + amount);
    rejects(
        () -> store.append("water", new JSONObject().put("毫升", "10").put("extra", 1), time),
        "extra field rejected");
    rejects(() -> store.delete("water"), "built-in form not accidentally deleted");
    MiniAppsStore.App own =
        store.create(
            "记录本",
            Arrays.asList(
                new MiniAppsStore.Field("内容", MiniAppsStore.Type.TEXT),
                new MiniAppsStore.Field("数量", MiniAppsStore.Type.NUMBER),
                new MiniAppsStore.Field("完成", MiniAppsStore.Type.BOOLEAN)));
    String literal = "<script>doNotRun()</script> rm -rf /";
    MiniAppsStore.Record entry =
        store.append(
            own.id, new JSONObject().put("内容", literal).put("数量", "12.50").put("完成", true), time);
    check(entry.values().getString("内容").equals(literal), "user strings stored as data, not code");
    check(
        entry.values().getString("数量").equals("12.5"),
        "decimal canonicalization does not use floating arithmetic");
    check(store.get(own.id).records.get(0).values().getBoolean("完成"), "boolean actual typed data");
    check(store.get("water").records.size() == 1, "independent app data isolated");
    JSONObject copy = entry.values();
    copy.put("内容", "changed");
    check(
        entry.values().getString("内容").equals(literal),
        "returned JSON cannot mutate persisted record");
    rejects(() -> store.create("bad", Collections.emptyList()), "at least one field");
    rejects(
        () ->
            store.create(
                "bad",
                Arrays.asList(
                    new MiniAppsStore.Field("重复", MiniAppsStore.Type.TEXT),
                    new MiniAppsStore.Field("重复", MiniAppsStore.Type.NUMBER))),
        "duplicate fields rejected");
    rejects(
        () ->
            store.append(
                own.id, new JSONObject().put("内容", "x").put("数量", "1").put("完成", "true"), time),
        "boolean string rejected");
    check(store.delete(own.id), "delete custom app and its records");
    rejects(() -> store.get(own.id), "deleted app is unavailable");
    Path file = root.resolve("mini-apps/workspace.json");
    check(Files.exists(file), "fixed app-private path");
    check(!Files.exists(root.resolve("mini-apps/workspace.json.tmp")), "atomic temp removed");
    byte[] original = Files.readAllBytes(file);
    Files.write(file, "broken".getBytes(StandardCharsets.UTF_8));
    rejects(() -> store.list(), "corrupt data surfaced");
    check(
        new String(Files.readAllBytes(file), StandardCharsets.UTF_8).equals("broken"),
        "corruption not silently overwritten");
    Files.write(file, original);
    long before = Instant.parse("2026-03-08T06:59:59Z").toEpochMilli();
    store.append("water", new JSONObject().put("毫升", "100"), before);
    store.append("water", new JSONObject().put("毫升", "200"), before + 2000);
    check(
        store.waterReport(before, ZoneId.of("America/New_York")).contains("300 毫升"),
        "DST transition same natural day");
    store.append(
        "water",
        new JSONObject().put("毫升", "100"),
        Instant.parse("2026-12-07T10:00:00Z").toEpochMilli());
    store.append(
        "water",
        new JSONObject().put("毫升", "1000"),
        Instant.parse("2026-12-06T10:00:00Z").toEpochMilli());
    store.append(
        "water",
        new JSONObject().put("毫升", "2000"),
        Instant.parse("2026-12-14T10:00:00Z").toEpochMilli());
    check(
        store.waterWeekReport(time, ZoneId.of("UTC")).contains("共 350 毫升"),
        "week begins Monday and excludes prior Sunday/future days");
    check(
        store.waterWeekReport(time, ZoneId.of("UTC")).contains("2026-12-07 至 2026-12-09"),
        "weekly report labels exact local range");
  }

  private static void requests() throws Exception {
    check(
        MiniAppsRequest.parse("给我做个喝水记录").kind == MiniAppsRequest.Kind.WATER_OPEN,
        "user original water app request");
    check(
        MiniAppsRequest.parse("这周喝了多少水？").kind == MiniAppsRequest.Kind.WEEK,
        "user original weekly query");
    check(
        MiniAppsRequest.parse("/喝水 本周").kind == MiniAppsRequest.Kind.WEEK, "explicit weekly alias");
    check(MiniAppsRequest.parse("记录喝水250毫升").amount == 250, "natural recording amount");
    MiniAppsRequest schema = MiniAppsRequest.parse("给我做个读书记录，字段是书名、页数、是否读完");
    check(
        schema.kind == MiniAppsRequest.Kind.CREATE && schema.name.equals("读书记录"),
        "natural schema is a draft");
    java.util.List<MiniAppsStore.Field> fields = MiniAppsRequest.fields(schema.definition);
    check(
        fields.size() == 3
            && fields.get(0).type == MiniAppsStore.Type.TEXT
            && fields.get(1).type == MiniAppsStore.Type.NUMBER
            && fields.get(2).type == MiniAppsStore.Type.BOOLEAN,
        "schema field semantics map to fixed supported types");
    check(
        MiniAppsRequest.parse("给我做个支出记录").definition.contains("金额:数字"),
        "simple money preset remains editable");
    MiniAppsRequest price = MiniAppsRequest.parse("监控价格 https://shop.example.com/item 下降50元提醒我");
    check(
        price.kind == MiniAppsRequest.Kind.PRICE
            && price.dropMode.equals("amount")
            && price.drop.equals("50"),
        "absolute monetary condition preview route");
    check(
        MiniAppsRequest.parse("/价格提醒 https://shop.example.com/item 下降10%")
            .dropMode
            .equals("percent"),
        "percentage condition preview route");
    MiniAppsRequest unspecified = MiniAppsRequest.parse("这件降价超过50块告诉我");
    check(
        unspecified.kind == MiniAppsRequest.Kind.PRICE
            && unspecified.url.isEmpty()
            && unspecified.strict
            && unspecified.drop.equals("50"),
        "original missing-product request opens strict monetary form, never guesses source");
    check(
        MiniAppsRequest.parse("监控价格 https://shop.example.com/item 下降超过50元提醒我").strict,
        "explicit URL strict condition");
    for (String negative :
        new String[] {
          "不要给我做个喝水记录",
          "如何给我做个喝水记录",
          "这周喝了多少水并发给好友",
          "给我做个记录并发送",
          "记录喝水250毫升然后付款",
          "为什么商品下降50元",
          "给我做个运行脚本记录"
        })
      check(
          MiniAppsRequest.parse(negative) == null,
          "non-action/mixed instructions not routed: " + negative);
    rejects(() -> MiniAppsRequest.fields("脚本:执行"), "schema cannot request executable type");
  }

  private static void prices(Path root) throws Exception {
    RoutineStore store = new RoutineStore(root.toFile());
    long now = 1_800_000_000_000L;
    PricePageReader.Price base = new PricePageReader.Price("测试商品", "CNY", "100.00");
    RoutineStore.Entry rule = store.create("https://shop.example.com/item?id=1", base, 10, 15, now);
    check(rule.threshold().equals("90"), "exact threshold");
    check(
        new RoutineStore(root.toFile()).list().size() == 1,
        "condition persists across instance restart");
    RoutineStore.Observation above =
        store.observe(rule, new PricePageReader.Price("测试商品", "CNY", "90.01"), null, now + 900000);
    check(
        above.saved && !above.notify && above.entry.enabled,
        "strict threshold does not round down");
    check(
        !store.observe(rule, new PricePageReader.Price("测试商品", "CNY", "80"), null, now + 900001)
            .saved,
        "same stale response not counted again");
    RoutineStore.Observation missing = store.observe(above.entry, null, "没有公开结构化价格", now + 1800000);
    check(
        !missing.notify
            && missing.entry.lastPrice.equals("90.01")
            && missing.entry.error.contains("没有公开"),
        "missing price not zero; prior success labelled separately");
    RoutineStore.Observation changed =
        store.observe(
            missing.entry, new PricePageReader.Price("另一个商品", "CNY", "1"), null, now + 2700000);
    check(
        !changed.notify && changed.entry.error.contains("已变化"), "different product never compared");
    RoutineStore.Observation currency =
        store.observe(
            changed.entry, new PricePageReader.Price("测试商品", "USD", "1"), null, now + 3600000);
    check(
        !currency.notify && currency.entry.error.contains("已变化"),
        "different currency never compared");
    RoutineStore.Observation equal =
        store.observe(
            currency.entry, new PricePageReader.Price("测试商品", "CNY", "90"), null, now + 4500000);
    check(
        equal.notify && !equal.entry.enabled && equal.entry.alerted,
        "threshold claims one alert and stops rule");
    check(
        !store.observe(
                equal.entry, new PricePageReader.Price("测试商品", "CNY", "80"), null, now + 5400000)
            .saved,
        "stopped rule cannot notify twice");
    RoutineStore.Entry enabled = store.enable(rule.id, true, now + 5400000);
    check(enabled.enabled && !enabled.alerted, "explicit reenable");
    store.enable(rule.id, false, now + 5400001);
    check(
        !store.observe(enabled, new PricePageReader.Price("测试商品", "CNY", "1"), null, now + 5500000)
            .saved,
        "pause invalidates in-flight check");
    RoutineStore.Entry removing = store.enable(rule.id, true, now + 5400002);
    check(store.remove(rule.id), "delete condition");
    check(
        !store.observe(removing, base, null, now + 5400003).saved,
        "delete invalidates in-flight check");
    RoutineStore.Entry money =
        store.create("https://shop.example.com/item", base, "amount", "50", 15, now);
    check(
        money.threshold().equals("50") && money.condition().equals("下降至少 CNY 50"),
        "absolute fifty-yuan drop uses exact subtraction");
    RoutineStore.Entry restored = new RoutineStore(root.toFile()).get(money.id);
    check(
        restored.mode.equals("amount") && restored.drop.equals("50"),
        "monetary condition persists as its own mode");
    RoutineStore.Observation notYet =
        store.observe(restored, new PricePageReader.Price("测试商品", "CNY", "50.01"), null, now + 1);
    check(!notYet.notify, "49.99 yuan reduction is insufficient");
    check(
        store.observe(notYet.entry, new PricePageReader.Price("测试商品", "CNY", "50"), null, now + 2)
            .notify,
        "50 yuan drop triggers once");
    store.remove(money.id);
    RoutineStore.Entry strict =
        store.create("https://shop.example.com/item", base, "amount", "50", true, 15, now);
    check(
        new RoutineStore(root.toFile()).get(strict.id).strict,
        "strict greater-than persists across restart");
    RoutineStore.Observation exact =
        store.observe(strict, new PricePageReader.Price("测试商品", "CNY", "50"), null, now + 1);
    check(!exact.notify && exact.entry.enabled, "exactly fifty is not over fifty");
    check(
        store.observe(exact.entry, new PricePageReader.Price("测试商品", "CNY", "49.99"), null, now + 2)
            .notify,
        "50.01 monetary drop is strictly over fifty");
    store.remove(strict.id);
    for (String amount : Arrays.asList("0", "-50", "100", "500", "NaN"))
      rejects(
          () -> store.create("https://shop.example.com", base, "amount", amount, 15, now),
          "invalid monetary threshold");
    RoutineStore.Entry legacy = store.create("https://shop.example.com", base, 10, 15, now);
    JSONObject row = legacy.json();
    row.remove("mode");
    row.remove("drop");
    row.remove("strict");
    Path file = root.resolve("local-routines/prices.json");
    Files.write(
        file,
        new JSONObject()
            .put("version", 1)
            .put("entries", new JSONArray().put(row))
            .toString()
            .getBytes(StandardCharsets.UTF_8));
    RoutineStore.Entry upgraded = store.get(legacy.id);
    check(
        upgraded.mode.equals("percent") && upgraded.threshold().equals("90") && !upgraded.strict,
        "old percent-only file retains meaning");
    store.enable(legacy.id, false, now + 1);
    check(
        new JSONObject(new String(Files.readAllBytes(file), StandardCharsets.UTF_8))
                .getInt("version")
            == 2,
        "next explicit write migrates storage version");
    store.remove(legacy.id);
    for (int percent : new int[] {0, 100, -1})
      rejects(
          () -> store.create("https://shop.example.com", base, percent, 15, now), "bad percentage");
    for (int interval : new int[] {0, 14, 10081})
      rejects(
          () -> store.create("https://shop.example.com", base, 10, interval, now),
          "bounded system interval");
  }

  private static void pages() throws Exception {
    String product =
        "{\"@context\":\"https://schema.org\",\"@type\":\"Product\",\"name\":\"合成商品\",\"offers\":{\"@type\":\"Offer\",\"price\":\"123.45\",\"priceCurrency\":\"CNY\"}}";
    PricePageReader.Price price =
        PricePageReader.parse(
            "<html><script type='application/ld+json'>" + product + "</script></html>");
    check(
        price.amount.equals(new BigDecimal("123.45")) && price.currency.equals("CNY"),
        "real JSON-LD Product/Offer extraction");
    check(PricePageReader.parse(product).name.equals("合成商品"), "JSON response supported");
    check(
        PricePageReader.parse("{\"@graph\":[" + product + "]}").name.equals("合成商品"),
        "graph Product supported");
    rejects(
        () -> PricePageReader.parse("<p>原价999 售价1 登录后查询</p>"),
        "arbitrary visible number not interpreted");
    rejects(
        () -> PricePageReader.parse("[" + product + "," + product + "]"),
        "multiple products rejected");
    rejects(
        () -> PricePageReader.parse(product.replace("\"Offer\"", "\"AggregateOffer\"")),
        "range offer rejected");
    rejects(
        () -> PricePageReader.parse(product.replace("123.45", "0")),
        "zero unavailable not a price");
    rejects(
        () -> PricePageReader.parse(product.replace("CNY", "")), "missing currency not guessed");
    rejects(
        () -> PricePageReader.parse(product.replace("123.45", "1e2")),
        "scientific or unclear price rejected");
    for (String uri :
        new String[] {
          "http://shop.example.com/p",
          "file:///tmp/p",
          "https://u:p@shop.example.com/p",
          "https://shop.example.com:8443/p",
          "https://shop.example.com/p#variant",
          "https://localhost/p",
          "https://shop.example.com/p?token=secret"
        }) rejects(() -> PricePageReader.address(uri), "unsafe or ambiguous source " + uri);
    check(
        PricePageReader.address("https://shop.example.com/p?sku=123")
            .getRawQuery()
            .equals("sku=123"),
        "ordinary product query preserved");
    for (String ip :
        new String[] {
          "127.0.0.1",
          "10.1.1.1",
          "192.168.1.1",
          "172.16.1.1",
          "169.254.1.1",
          "100.64.1.1",
          "0.0.0.0",
          "224.0.0.1",
          "::1",
          "fc00::1"
        })
      check(
          !PricePageReader.publicAddress(InetAddress.getByName(ip)),
          "private destination blocked " + ip);
    check(
        PricePageReader.publicAddress(InetAddress.getByName("1.1.1.1")),
        "public IP can be checked without network access");
    byte[] body = product.getBytes(StandardCharsets.UTF_8);
    String header =
        "HTTP/1.1 200 OK\r\nContent-Type: application/ld+json; charset=utf-8\r\nContent-Length: "
            + body.length
            + "\r\n\r\n";
    check(
        PricePageReader.response(input(header + product)).equals(product), "HTTP exact UTF8 body");
    String chunk =
        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n"
            + Integer.toHexString(body.length)
            + "\r\n"
            + product
            + "\r\n0\r\n\r\n";
    check(PricePageReader.response(input(chunk)).equals(product), "HTTP chunk framing");
    rejects(
        () -> PricePageReader.response(input(header + product.substring(1))),
        "truncated body rejected");
    rejects(
        () ->
            PricePageReader.response(
                input("HTTP/1.1 302 Found\r\nLocation: https://other.example/\r\n\r\n")),
        "redirect refused");
    rejects(
        () -> PricePageReader.response(input("HTTP/1.1 401 Unauthorized\r\n\r\n")),
        "login refused");
    rejects(
        () ->
            PricePageReader.response(
                input(header.replace("application/ld+json", "application/octet-stream") + product)),
        "binary response refused");
    rejects(
        () ->
            PricePageReader.response(
                input(
                    header.replace("Content-Length", "Content-Encoding: gzip\r\nContent-Length")
                        + product)),
        "unsolicited compression refused");
    rejects(
        () ->
            PricePageReader.response(
                input(
                    "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/html\r\n"
                        + "Content-Length: 2000000\r\n\r\n")),
        "size bound before allocation");
  }

  private static ByteArrayInputStream input(String s) {
    return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
  }

  private interface Action {
    void run() throws Exception;
  }

  private static void rejects(Action action, String label) throws Exception {
    try {
      action.run();
      throw new AssertionError(label);
    } catch (IOException | IllegalArgumentException expected) {
      check(true, label);
    }
  }

  private static void check(boolean okay, String label) {
    if (!okay) throw new AssertionError(label);
    assertions++;
  }
}
