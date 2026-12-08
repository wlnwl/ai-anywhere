package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.AccessDeniedException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Real-disk aggregate, local calendar, partial-value and persistence regression tests. */
public final class LocalAgentUsageLedgerTest {
    private static int checks;
    private static final LocalAgentRunner.Provider OPENAI = LocalAgentRunner.Provider.OPENAI_COMPATIBLE;
    private static final LocalAgentUsageLedger.Range ALL = LocalAgentUsageLedger.Range.ALL;
    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("local-agent-usage-test-").toFile();
        aggregates(new File(base, "aggregate"));
        calendar(new File(base, "calendar"));
        malformed(new File(base, "malformed"));
        concurrent(new File(base, "concurrent"));
        failedWrite(new File(base, "failed-write"));
        interruption(new File(base, "interruption"));
        chatQueries(new File(base, "chat-query"));
        System.out.println("LocalAgentUsageLedgerTest: " + checks + " checks passed (real private-directory fixture; no network/device).");
    }
    private static LocalAgentUsageLedger ledger(File dir, String instant, String zone) {
        return new LocalAgentUsageLedger(dir, Clock.fixed(Instant.parse(instant), ZoneId.of(zone)));
    }
    private static LocalAgentTokenUsage usage(String content) throws Exception { return LocalAgentTokenUsage.parse(OPENAI, new JSONObject(content)); }
    private static File saved(File dir) { return new File(dir, "local-agent-usage/counts.json"); }
    private static void aggregates(File dir) throws Exception {
        LocalAgentUsageLedger store = ledger(dir, "2026-12-09T10:00:00Z", "Asia/Singapore");
        LocalAgentUsageLedger.Report empty = store.report(ALL);
        eq(0L, empty.total.requests, "fresh ledger empty");
        check(!saved(dir).exists(), "query does not create store");
        check(LocalAgentUsageUi.describe(empty.total).contains("未提供"), "empty fields not zero");
        record(dir, store, OPENAI, "model-a", usage("{usage:{prompt_tokens:100,completion_tokens:20,total_tokens:120,prompt_tokens_details:{cached_tokens:40,cache_write_tokens:10},completion_tokens_details:{reasoning_tokens:5}}}"));
        record(dir, store, OPENAI, "model-a", usage("{usage:{prompt_tokens:0,completion_tokens:0}}"));
        record(dir, store, OPENAI, "model-a", usage("{usage:{completion_tokens:7}}"));
        record(dir, store, OPENAI, "model-a", LocalAgentTokenUsage.missing());
        record(dir, store, OPENAI, "model-a", usage("{usage:{prompt_tokens:-1,completion_tokens:'bad'}}"));
        LocalAgentUsageLedger.Report report = new LocalAgentUsageLedger(dir).report(ALL);
        LocalAgentUsageLedger.Counts c = report.total;
        eq(5L, c.requests, "five actual callbacks"); eq(2L, c.reported, "two complete reports incl zero");
        eq(1L, c.partial, "partial"); eq(1L, c.missing, "missing"); eq(1L, c.invalid, "invalid");
        eq(3L, c.withAnyUsage(), "with usage"); eq(2L, c.withoutReliableUsage(), "without usage");
        eq(100L, c.sum(LocalAgentUsageLedger.INPUT), "cached/write not counted twice");
        eq(27L, c.sum(LocalAgentUsageLedger.OUTPUT), "reasoning not counted twice");
        eq(40L, c.sum(LocalAgentUsageLedger.CACHED), "cache reads"); eq(10L, c.sum(LocalAgentUsageLedger.CACHE_WRITE), "cache writes");
        eq(5L, c.sum(LocalAgentUsageLedger.REASONING), "reasoning"); eq(120L, c.sum(LocalAgentUsageLedger.TOTAL), "reported total independent");
        eq(2L, c.coverage(LocalAgentUsageLedger.INPUT), "input present incl real zero");
        eq(3L, c.coverage(LocalAgentUsageLedger.OUTPUT), "partial output included");
        eq(1L, c.coverage(LocalAgentUsageLedger.TOTAL), "never invent total");
        eq(1, report.models.size(), "one model group"); eq(1, report.days.size(), "one local day");
        String text = LocalAgentUsageUi.describe(c);
        check(text.contains("输入 100 token（2/5 次请求提供）"), "display coverage");
        check(text.contains("无可靠用量 2 次"), "missing and invalid separate from provided");
        check(text.contains("服务报告总量 120 token（1/5 次请求提供）"), "reported total displayed separately");
        LocalAgentTokenUsage totalOnly = usage("{usage:{total_tokens:30}}");
        record(dir, store, OPENAI, "total-only", totalOnly);
        String totalText = LocalAgentUsageUi.describe(LocalAgentUsageLedger.Counts.of(totalOnly));
        check(totalText.contains("输入 未提供") && totalText.contains("输出 未提供"), "total-only never fills missing components");
        record(dir, store, LocalAgentRunner.Provider.ANTHROPIC, "model-a", LocalAgentTokenUsage.parse(LocalAgentRunner.Provider.ANTHROPIC,
                new JSONObject("{usage:{input_tokens:10,output_tokens:4,cache_read_input_tokens:5,cache_creation_input_tokens:2}}")));
        record(dir, store, LocalAgentRunner.Provider.OPENAI_RESPONSES, "model-a", LocalAgentTokenUsage.parse(LocalAgentRunner.Provider.OPENAI_RESPONSES,
                new JSONObject("{usage:{input_tokens:12,output_tokens:6,total_tokens:18}}")));
        record(dir, store, LocalAgentRunner.Provider.GEMINI, "model-a", LocalAgentTokenUsage.parse(LocalAgentRunner.Provider.GEMINI,
                new JSONObject("{usageMetadata:{promptTokenCount:8,candidatesTokenCount:3,thoughtsTokenCount:2,totalTokenCount:13}}")));
        report = store.report(ALL);
        eq(5, report.models.size(), "protocol/model pairs distinct");
        eq(9L, report.total.requests, "all groups counted");
        eq(137L, report.total.sum(LocalAgentUsageLedger.INPUT), "normalized provider inputs");
        eq(42L, report.total.sum(LocalAgentUsageLedger.OUTPUT), "normalized provider outputs");
        JSONObject disk = new JSONObject(new String(Files.readAllBytes(saved(dir).toPath()), StandardCharsets.UTF_8));
        eq(2, disk.length(), "root schema only format/rows");
        JSONArray rows = disk.getJSONArray("rows");
        eq(5, rows.length(), "aggregate persistence, not per-call history");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            eq(6, row.length(), "only date/protocol/model/status/counts/coverage");
            check(!row.has("endpoint") && !row.has("key") && !row.has("prompt") && !row.has("thread") && !row.has("requestId"), "no sensitive request content");
        }
        check(!new File(saved(dir).getParentFile(), "counts.tmp").exists(), "no temporary retained");
        byte[] before = Files.readAllBytes(saved(dir).toPath());
        store.report(LocalAgentUsageLedger.Range.TODAY); store.report(LocalAgentUsageLedger.Range.LAST_7_DAYS); store.report(ALL);
        check(java.util.Arrays.equals(before, Files.readAllBytes(saved(dir).toPath())), "refresh and range queries do not mutate or recount");
    }
    private static void calendar(File dir) throws Exception {
        String zone = "America/New_York";
        LocalAgentTokenUsage missing = LocalAgentTokenUsage.missing();
        record(dir, ledger(dir, "2026-03-07T04:59:59Z", zone), OPENAI, "m", missing); // March 6
        record(dir, ledger(dir, "2026-03-07T05:00:00Z", zone), OPENAI, "m", missing); // March 7
        record(dir, ledger(dir, "2026-03-08T06:59:59Z", zone), OPENAI, "m", missing); // DST day, before jump
        record(dir, ledger(dir, "2026-03-08T07:00:00Z", zone), OPENAI, "m", missing); // Same day, after jump
        record(dir, ledger(dir, "2026-03-13T03:59:59Z", zone), OPENAI, "m", missing); // March 12
        LocalAgentUsageLedger current = ledger(dir, "2026-03-13T04:00:00Z", zone); // March 13 midnight
        record(dir, current, OPENAI, "m", missing);
        eq(1L, current.report(LocalAgentUsageLedger.Range.TODAY).total.requests, "local midnight exact");
        eq(5L, current.report(LocalAgentUsageLedger.Range.LAST_7_DAYS).total.requests, "seven calendar dates across 23h day");
        eq(6L, current.report(ALL).total.requests, "older date retained in all");
        eq(2L, current.report(ALL).days.get(LocalDate.parse("2026-03-08")).requests, "DST jump groups same day");
        record(dir, ledger(dir, "2026-11-01T05:30:00Z", zone), OPENAI, "m", missing);
        record(dir, ledger(dir, "2026-11-01T06:30:00Z", zone), OPENAI, "m", missing);
        eq(2L, current.report(ALL).days.get(LocalDate.parse("2026-11-01")).requests, "DST fold has one natural date");
        record(dir, ledger(dir, "2028-02-29T04:00:00Z", "Asia/Singapore"), OPENAI, "m", missing);
        check(current.report(ALL).days.containsKey(LocalDate.parse("2028-02-29")), "leap day persists");
        eq(5L, current.report(LocalAgentUsageLedger.Range.LAST_7_DAYS).total.requests, "future dates excluded from bounded query");
        eq(9L, current.report(ALL).total.requests, "all includes retained dates after clock changes");
    }
    private static void malformed(File dir) throws Exception {
        LocalAgentUsageLedger store = new LocalAgentUsageLedger(dir); saved(dir).getParentFile().mkdirs();
        String[] bad = { "broken", "{version:4,rows:[]}",
                "{version:1,rows:[{day:'bad',protocol:'OPENAI_COMPATIBLE',model:'m',status:[0,0,1,0],sums:[0,0,0,0,0,0],coverage:[0,0,0,0,0,0]}]}",
                "{version:1,rows:[{day:'2026-01-01',protocol:'OPENAI_COMPATIBLE',model:'m',status:[-1,0,0,0],sums:[0,0,0,0,0,0],coverage:[0,0,0,0,0,0]}]}" };
        for (String raw : bad) {
            Files.write(saved(dir).toPath(), raw.getBytes(StandardCharsets.UTF_8));
            try { store.report(ALL); throw new AssertionError("corrupt read allowed"); } catch (IOException expected) { checks++; }
            try { store.record(OPENAI, "m", LocalAgentTokenUsage.missing()); throw new AssertionError("corrupt overwrite allowed"); } catch (IOException expected) { checks++; }
            eq(raw, new String(Files.readAllBytes(saved(dir).toPath()), StandardCharsets.UTF_8), "bad record preserved");
        }
    }
    private static void concurrent(File dir) throws Exception {
        List<Thread> workers = new ArrayList<>(); AtomicReference<Throwable> failure = new AtomicReference<>();
        for (int n = 0; n < 4; n++) {
            Thread worker = new Thread(() -> {
                try { LocalAgentUsageLedger store = new LocalAgentUsageLedger(dir);
                    store.record(OPENAI, "shared", LocalAgentTokenUsage.missing());
                } catch (Throwable error) { failure.set(error); }
            }); workers.add(worker); worker.start();
        }
        for (Thread worker : workers) worker.join();
        if (failure.get() != null) throw new AssertionError(failure.get());
        eq(4L, new LocalAgentUsageLedger(dir).report(ALL).total.requests, "multiple instances serialize write without losing callbacks");
    }
    private static void failedWrite(File dir) throws Exception {
        LocalAgentUsageLedger store = new LocalAgentUsageLedger(dir); record(dir, store, OPENAI, "m", LocalAgentTokenUsage.missing());
        byte[] before = Files.readAllBytes(saved(dir).toPath());
        File blocked = new File(saved(dir).getParentFile(), "counts.tmp"); blocked.mkdir();
        Files.write(new File(blocked, "blocker").toPath(), new byte[]{1});
        try { store.record(OPENAI, "m", LocalAgentTokenUsage.missing()); throw new AssertionError("write should fail"); }
        catch (IOException expected) { checks++; }
        check(java.util.Arrays.equals(before, Files.readAllBytes(saved(dir).toPath())), "failed atomic write preserves previous counts");
        eq(1L, store.report(ALL).total.requests, "failed write not falsely counted");
    }
    private static void interruption(File dir) throws Exception {
        record(dir, new LocalAgentUsageLedger(dir), OPENAI, "m", LocalAgentTokenUsage.missing());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> { try { Thread.currentThread().interrupt(); new LocalAgentUsageLedger(dir).record(OPENAI, "m", LocalAgentTokenUsage.missing()); }
            catch (Throwable error) { failure.set(error); } });
        thread.start(); thread.join();
        if (failure.get() != null) throw new AssertionError("usage commit on cancelled worker failed", failure.get());
        eq(2L, new LocalAgentUsageLedger(dir).report(ALL).total.requests, "already received response persists even if worker was cancelled");
    }
    private static void chatQueries(File dir) throws Exception {
        String[] today = { "/用量", "/用量 今天", "/用量 今日", "今天本机模型用量", "今天的本机模型用量是多少？",
                "查看今天本机模型的用量", "请帮我查看一下今天的本地模型用量。", "帮我看看本机模型今天的用量", "本机模型用量", "查询一下本机 Agent 今天的用量", "今天本机模型用了多少 Token？", "告诉我今天本机模型用量" };
        for (String query : today) check(LocalAgentUsageLedger.chatRange(query) == LocalAgentUsageLedger.Range.TODAY, "today query: " + query);
        String[] week = { "/用量 近7天", "/用量 最近七天", "/用量 近 7 日", "查看近7天本机模型用量", "最近七天的本地模型用了多少token？", "本机模型近7日的用量", "请查询本机Agent最近7天的用量", "帮我看看手机 Agent 近七天用量" };
        for (String query : week) check(LocalAgentUsageLedger.chatRange(query) == LocalAgentUsageLedger.Range.LAST_7_DAYS, "week query: " + query);
        String[] all = { "/用量 全部", "/用量 所有", "/用量 累计", "查询全部本机模型用量", "本机模型累计用量", "查看本地模型所有用量", "请统计全部的手机Agent用量" };
        for (String query : all) check(LocalAgentUsageLedger.chatRange(query) == ALL, "all query: " + query);
        String[] rejected = { null, "", "用量", "今天用了多少token", "今天模型用量", "查看最近7天的用量", "/用量 本周", "/用量 昨天", "/用量 近30天", "/用量 全部 帮我分析", "/用量 Codex", "/用量 agy",
                "今天Codex用量", "Codex剩余额度", "agy额度还有多少", "查看Antigravity全部用量", "本机模型剩余额度", "本机模型今天的余额", "本机模型还有多少额度", "本机模型用量是什么意思", "解释一下今天本机模型用量的计费规则", "本机模型用量的优化方案", "不要查询今天本机模型用量", "今天本机模型用量，顺便删除聊天", "‘今天本机模型用量’是什么意思", "查询今天本机模型和Codex用量", "这个接口支持查询本机模型用量吗", "分析我的用量报告", "近7天手机电量", "本机模型今天和全部用量" };
        for (String query : rejected) check(LocalAgentUsageLedger.chatRange(query) == null, "unrelated/ambiguous query stays in normal chat: " + query);
        LocalAgentUsageLedger store = ledger(dir, "2026-12-09T10:00:00Z", "Asia/Singapore");
        String empty = store.chatReport(LocalAgentUsageLedger.Range.TODAY);
        check(empty.contains("今天（2026-12-09）") && empty.contains("请求 0 次"), "empty local dated report");
        check(empty.contains("输入 未提供") && empty.contains("旧聊天不会补算"), "empty report no fake counters");
        check(!saved(dir).exists(), "chat query never creates store");
        record(dir, ledger(dir, "2026-12-01T10:00:00Z", "Asia/Singapore"), OPENAI, "older-model", usage("{usage:{prompt_tokens:1000,completion_tokens:500}}"));
        record(dir, ledger(dir, "2026-12-03T10:00:00Z", "Asia/Singapore"), OPENAI, "week-model", usage("{usage:{prompt_tokens:10,completion_tokens:5}}"));
        record(dir, store, OPENAI, "today-model", usage("{usage:{prompt_tokens:100,completion_tokens:20,total_tokens:120}}"));
        record(dir, store, OPENAI, "today-model", LocalAgentTokenUsage.missing());
        byte[] before = Files.readAllBytes(saved(dir).toPath());
        String day = store.chatReport(LocalAgentUsageLedger.Range.TODAY), weekText = store.chatReport(LocalAgentUsageLedger.Range.LAST_7_DAYS), allText = store.chatReport(ALL);
        check(day.contains("请求 2 次") && day.contains("有可靠用量 1 次 · 无可靠用量 1 次"), "chat returned/missing request columns");
        check(day.contains("输入 100 token（1/2 次请求提供）") && day.contains("输出 20 token（1/2 次请求提供）"), "chat accurate partial coverage");
        check(weekText.contains("2026-12-03 至 2026-12-09，含今天") && weekText.contains("请求 3 次") && weekText.contains("输入 110 token"), "chat seven local dates");
        check(allText.contains("全部已保存记录") && allText.contains("请求 4 次") && allText.contains("输入 1,110 token"), "chat all history totals");
        check(day.contains(LocalAgentUsageUi.describe(store.report(LocalAgentUsageLedger.Range.TODAY).total)), "native UI and chat reuse same text formatter");
        check(day.contains("HTTP 成功响应") && day.contains("不含 HTTP 失败尝试") && day.contains("不估算费用"), "chat scope and no cost guesses");
        check(day.length() < 1200 && weekText.length() < 1200 && allText.length() < 1200, "chat summaries bounded without per-model/history dump");
        check(!allText.contains("older-model") && !allText.contains("today-model"), "chat summary does not dump per-model details");
        check(java.util.Arrays.equals(before, Files.readAllBytes(saved(dir).toPath())), "chat queries never add usage or rewrite file");
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
    private static void eq(Object expected, Object actual, String message) { check(expected.equals(actual), message + ": expected=" + expected + ", actual=" + actual); }
    private static void record(File dir, LocalAgentUsageLedger ledger, LocalAgentRunner.Provider provider,
                               String model, LocalAgentTokenUsage usage) throws Exception {
        byte[] previous = saved(dir).isFile() ? Files.readAllBytes(saved(dir).toPath()) : null;
        for (int attempt = 0; ; attempt++) {
            try { ledger.record(provider, model, usage); return; }
            catch (AccessDeniedException temporaryWindowsLock) {
                // Observed on this Windows host: unchanged destination and intact temporary bytes;
                // the identical atomic move succeeds 50 ms later. No production Android retry.
                if (!System.getProperty("os.name", "").startsWith("Windows") || attempt >= 3) throw temporaryWindowsLock;
                byte[] current = saved(dir).isFile() ? Files.readAllBytes(saved(dir).toPath()) : null;
                if (!java.util.Arrays.equals(previous, current)) throw temporaryWindowsLock;
                System.out.println("Windows fixture: AccessDenied during atomic replacement; old bytes unchanged; bounded retry " + (attempt + 1));
                Thread.sleep(50);
            }
        }
    }
}
