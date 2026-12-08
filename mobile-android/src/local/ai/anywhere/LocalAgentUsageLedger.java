package local.ai.anywhere;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local aggregates only: date, protocol, model and reported counts. No conversation or credentials. */
final class LocalAgentUsageLedger {
    private static final Object LOCK = new Object();
    private static final int FORMAT = 1;
    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;
    static final int INPUT = 0, OUTPUT = 1, CACHED = 2, CACHE_WRITE = 3, REASONING = 4, TOTAL = 5;
    private static final int FIELDS = 6;
    enum Range { TODAY, LAST_7_DAYS, ALL }
    private static final String CHAT_RANGE = "今天|今日|(?:近|最近)(?:7|七)(?:天|日)|全部|所有|累计";
    private static final String CHAT_PREFIX = "(?:(?:请(?:帮我)?|帮我|麻烦你?|我想)?(?:查看|查询|统计|显示|看看|查查|看|查|告诉我)?(?:一下|下)?)";
    private static final String CHAT_SUBJECT = "(?:(?:本机|本地)(?:的)?(?:模型|agent)|手机(?:的)?agent)";
    private static final String CHAT_USAGE = "(?:用量|token用量|token消耗|token使用量|(?:用|使用|消耗)了?多少(?:token|令牌))";
    private static final String CHAT_END = "(?:是多少|有多少|情况|统计|吗|怎么样)?";
    private static final Pattern RANGE_FIRST = Pattern.compile(CHAT_PREFIX + "(" + CHAT_RANGE + ")?的?" + CHAT_SUBJECT + "的?" + CHAT_USAGE + CHAT_END);
    private static final Pattern SUBJECT_FIRST = Pattern.compile(CHAT_PREFIX + CHAT_SUBJECT + "的?(" + CHAT_RANGE + ")?的?" + CHAT_USAGE + CHAT_END);
    private final File file;
    private final Clock clock;

    LocalAgentUsageLedger(Context context) { this(context.getNoBackupFilesDir(), null); }
    LocalAgentUsageLedger(File noBackupDirectory) { this(noBackupDirectory, null); }
    /** Clock is injected only for deterministic local-day / DST tests; production uses the current device zone. */
    LocalAgentUsageLedger(File noBackupDirectory, Clock clock) {
        file = new File(new File(noBackupDirectory, "local-agent-usage"), "counts.json");
        this.clock = clock;
    }

    static final class Counts {
        final long requests, reported, partial, missing, invalid;
        private final long[] sums, coverage;
        Counts(long requests, long reported, long partial, long missing, long invalid, long[] sums, long[] coverage) {
            this.requests = requests; this.reported = reported; this.partial = partial;
            this.missing = missing; this.invalid = invalid;
            this.sums = sums.clone(); this.coverage = coverage.clone();
        }
        long sum(int field) { return sums[field]; }
        long coverage(int field) { return coverage[field]; }
        long withAnyUsage() { return reported + partial; }
        long withoutReliableUsage() { return missing + invalid; }
        static Counts empty() { return new Counts(0, 0, 0, 0, 0, new long[FIELDS], new long[FIELDS]); }
        Counts plus(Counts other) {
            long[] total = new long[FIELDS], known = new long[FIELDS];
            for (int i = 0; i < FIELDS; i++) { total[i] = Math.addExact(sums[i], other.sums[i]); known[i] = Math.addExact(coverage[i], other.coverage[i]); }
            return new Counts(Math.addExact(requests, other.requests), Math.addExact(reported, other.reported),
                    Math.addExact(partial, other.partial), Math.addExact(missing, other.missing), Math.addExact(invalid, other.invalid), total, known);
        }
        static Counts of(LocalAgentTokenUsage usage) {
            Long[] values = { usage.inputTokens, usage.outputTokens, usage.cachedInputTokens, usage.cacheWriteInputTokens, usage.reasoningTokens, usage.reportedTotalTokens };
            long[] sums = new long[FIELDS], coverage = new long[FIELDS];
            for (int i = 0; i < values.length; i++) if (values[i] != null) { sums[i] = values[i]; coverage[i] = 1; }
            return new Counts(1, usage.status == LocalAgentTokenUsage.Status.REPORTED ? 1 : 0,
                    usage.status == LocalAgentTokenUsage.Status.PARTIAL ? 1 : 0,
                    usage.status == LocalAgentTokenUsage.Status.MISSING ? 1 : 0,
                    usage.status == LocalAgentTokenUsage.Status.INVALID ? 1 : 0, sums, coverage);
        }
    }

    static final class Row {
        final LocalDate day;
        final LocalAgentRunner.Provider provider;
        final String model;
        final Counts counts;
        Row(LocalDate day, LocalAgentRunner.Provider provider, String model, Counts counts) {
            this.day = day; this.provider = provider; this.model = model; this.counts = counts;
        }
    }
    static final class Model {
        final LocalAgentRunner.Provider provider;
        final String name;
        final Counts counts;
        Model(LocalAgentRunner.Provider provider, String name, Counts counts) { this.provider = provider; this.name = name; this.counts = counts; }
    }
    static final class Report {
        final Range range;
        final LocalDate today;
        final Counts total;
        final Map<LocalDate, Counts> days;
        final List<Model> models;
        Report(Range range, LocalDate today, Counts total, Map<LocalDate, Counts> days, List<Model> models) {
            this.range = range; this.today = today; this.total = total;
            this.days = Collections.unmodifiableMap(days); this.models = Collections.unmodifiableList(models);
        }
    }

    /** Called once by Runner for each completed HTTP-success response, including absent/invalid usage. */
    void record(LocalAgentRunner.Provider provider, String model, LocalAgentTokenUsage usage) throws IOException {
        // Provider/model and immutable usage have already been validated at the Runner boundary.
        LocalDate day = today();
        synchronized (LOCK) {
            List<Row> rows = read();
            Counts addition = Counts.of(usage);
            boolean found = false;
            try {
                for (int i = 0; i < rows.size(); i++) {
                    Row row = rows.get(i);
                    if (row.day.equals(day) && row.provider == provider && row.model.equals(model)) {
                        rows.set(i, new Row(day, provider, model, row.counts.plus(addition))); found = true; break;
                    }
                }
            } catch (ArithmeticException overflow) { throw new IOException("本机用量累计超过计数范围，已有统计保留。", overflow); }
            if (!found) rows.add(new Row(day, provider, model, addition));
            write(rows);
        }
    }

    Report report(Range range) throws IOException { return report(range, today()); }
    Report report(Range range, LocalDate today) throws IOException {
        List<Row> rows;
        synchronized (LOCK) { rows = read(); }
        rows.sort(Comparator.comparing((Row row) -> row.day).reversed());
        Counts total = Counts.empty();
        Map<LocalDate, Counts> days = new LinkedHashMap<>();
        Map<String, Model> models = new LinkedHashMap<>();
        LocalDate from = range == Range.TODAY ? today : range == Range.LAST_7_DAYS ? today.minusDays(6) : null;
        for (Row row : rows) {
            if (range != Range.ALL && (row.day.isBefore(from) || row.day.isAfter(today))) continue;
            total = total.plus(row.counts);
            days.put(row.day, days.getOrDefault(row.day, Counts.empty()).plus(row.counts));
            String key = row.provider.name() + "\n" + row.model;
            Model old = models.get(key);
            models.put(key, new Model(row.provider, row.model, old == null ? row.counts : old.counts.plus(row.counts)));
        }
        List<Model> ordered = new ArrayList<>(models.values());
        ordered.sort(Comparator.comparingLong((Model model) -> model.counts.requests).reversed()
                .thenComparing(model -> model.provider.name()).thenComparing(model -> model.name));
        return new Report(range, today, total, days, ordered);
    }
    private LocalDate today() { return clock == null ? LocalDate.now() : LocalDate.now(clock); }

    /** Explicit local-accounting queries only; unrelated quota questions stay in the regular chat path. */
    static Range chatRange(String text) {
        if (text == null || text.length() > 160) return null;
        String query = text.trim().toLowerCase(Locale.ROOT).replaceAll("[\\s\\u3000]+", "").replaceAll("[？?。！!]+$", "");
        if (query.startsWith("/用量")) return rangeName(query.substring(3));
        for (Pattern pattern : new Pattern[]{ RANGE_FIRST, SUBJECT_FIRST }) {
            Matcher match = pattern.matcher(query);
            if (match.matches()) return rangeName(match.group(1));
        }
        return null;
    }
    private static Range rangeName(String name) {
        if (name == null || name.isEmpty() || name.equals("今天") || name.equals("今日")) return Range.TODAY;
        if (name.matches("(?:近|最近)(?:7|七)(?:天|日)")) return Range.LAST_7_DAYS;
        if (name.equals("全部") || name.equals("所有") || name.equals("累计")) return Range.ALL;
        return null;
    }
    String chatReport(Range range) throws IOException {
        Report snapshot;
        try { snapshot = report(range); }
        catch (ArithmeticException invalidTotal) { throw new IOException("本机用量累计超过计数范围，无法显示本次汇总。", invalidTotal); }
        String period = range == Range.TODAY ? "今天（" + snapshot.today + "）"
                : range == Range.LAST_7_DAYS ? "近 7 日（" + snapshot.today.minusDays(6) + " 至 " + snapshot.today + "，含今天）" : "全部已保存记录";
        return "本机模型用量 · " + period + "\n" + describe(snapshot.total)
                + (snapshot.total.requests == 0 ? "\n这个范围还没有记录，旧聊天不会补算。" : "")
                + "\n仅统计本机 Agent 已收到 HTTP 成功响应的模型请求；不含 HTTP 失败尝试。"
                + "字段缺失不按零计算。缓存、推理为子项，服务报告总量独立列示，不重复相加。不估算费用。";
    }
    /** Shared plain-text accounting format for the native sheet and local chat response. */
    static String describe(Counts counts) {
        return "请求 " + number(counts.requests) + " 次 · 有可靠用量 " + number(counts.withAnyUsage()) + " 次 · 无可靠用量 " + number(counts.withoutReliableUsage()) + " 次"
                + "\n完整 " + number(counts.reported) + " · 部分 " + number(counts.partial) + " · 未返回 " + number(counts.missing) + " · 无效 " + number(counts.invalid)
                + "\n输入 " + metric(counts, INPUT) + "\n输出 " + metric(counts, OUTPUT)
                + "\n其中缓存读取 " + metric(counts, CACHED) + "\n其中缓存写入 " + metric(counts, CACHE_WRITE)
                + "\n其中推理 " + metric(counts, REASONING) + "\n服务报告总量 " + metric(counts, TOTAL);
    }
    private static String metric(Counts counts, int field) {
        long coverage = counts.coverage(field);
        if (coverage == 0) return "未提供";
        return number(counts.sum(field)) + " token" + (coverage == counts.requests ? "" : "（" + number(coverage) + "/" + number(counts.requests) + " 次请求提供）");
    }
    private static String number(long value) { return NumberFormat.getIntegerInstance(Locale.CHINA).format(value); }

    private List<Row> read() throws IOException {
        List<Row> rows = new ArrayList<>();
        if (!file.exists()) return rows;
        if (!file.isFile() || file.length() > MAX_FILE_BYTES) throw unreadable(null);
        try {
            byte[] bytes;
            // Runner may already be cancelled after receiving usage. Ordinary stream I/O preserves
            // this completed response without an interrupted NIO channel discarding the update.
            try (FileInputStream input = new FileInputStream(file); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                bytes = output.toByteArray();
            }
            JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            if (root.getInt("version") != FORMAT) throw new JSONException("Unknown usage format");
            JSONArray saved = root.getJSONArray("rows");
            for (int n = 0; n < saved.length(); n++) {
                JSONObject row = saved.getJSONObject(n);
                LocalDate day = LocalDate.parse(row.getString("day"));
                LocalAgentRunner.Provider provider = LocalAgentRunner.Provider.valueOf(row.getString("protocol"));
                String model = row.getString("model");
                JSONArray state = row.getJSONArray("status"), totals = row.getJSONArray("sums"), coverage = row.getJSONArray("coverage");
                if (state.length() != 4 || totals.length() != FIELDS || coverage.length() != FIELDS) throw new JSONException("Invalid counters");
                long requests = 0;
                long[] statuses = new long[4], sums = new long[FIELDS], known = new long[FIELDS];
                for (int i = 0; i < 4; i++) { statuses[i] = nonnegative(state.get(i)); requests = Math.addExact(requests, statuses[i]); }
                for (int i = 0; i < FIELDS; i++) {
                    sums[i] = nonnegative(totals.get(i)); known[i] = nonnegative(coverage.get(i));
                    if (known[i] > requests || (known[i] == 0 && sums[i] != 0)) throw new JSONException("Invalid coverage");
                }
                rows.add(new Row(day, provider, model, new Counts(requests, statuses[0], statuses[1], statuses[2], statuses[3], sums, known)));
            }
            return rows;
        } catch (JSONException | IllegalArgumentException | ArithmeticException | DateTimeException error) { throw unreadable(error); }
    }
    private static long nonnegative(Object value) throws JSONException {
        if (!(value instanceof Integer || value instanceof Long) || ((Number) value).longValue() < 0) throw new JSONException("Invalid counter");
        return ((Number) value).longValue();
    }
    private static IOException unreadable(Exception cause) { return new IOException("本机用量记录无法读取，原数据已保留。", cause); }
    private void write(List<Row> rows) throws IOException {
        byte[] data;
        try {
            JSONArray all = new JSONArray();
            for (Row row : rows) {
                Counts c = row.counts;
                JSONArray sums = new JSONArray(), coverage = new JSONArray();
                for (int i = 0; i < FIELDS; i++) { sums.put(c.sum(i)); coverage.put(c.coverage(i)); }
                all.put(new JSONObject().put("day", row.day.toString()).put("protocol", row.provider.name()).put("model", row.model)
                        .put("status", new JSONArray().put(c.reported).put(c.partial).put(c.missing).put(c.invalid))
                        .put("sums", sums).put("coverage", coverage));
            }
            data = new JSONObject().put("version", FORMAT).put("rows", all).toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException error) { throw new IOException("未能保存本机用量记录。", error); }
        if (data.length > MAX_FILE_BYTES) throw new IOException("本机用量记录已达到存储上限，已有统计保留。");
        File directory = file.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建本机用量目录。");
        File temporary = new File(directory, "counts.tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(temporary)) { stream.write(data); stream.getFD().sync(); }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { if (temporary.exists()) temporary.delete(); }
    }
}
