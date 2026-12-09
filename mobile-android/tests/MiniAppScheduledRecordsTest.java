package local.ai.anywhere;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

public final class MiniAppScheduledRecordsTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("mini-schedule-tests-");
        try {
            exercise(root); time();
            System.out.println("MiniAppScheduledRecordsTest: " + checks + " checks passed");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
    private static void exercise(Path root) throws Exception {
        long now = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli(), due = now + 60000;
        MiniAppsStore store = new MiniAppsStore(root.toFile());
        store.append("water", new JSONObject().put("毫升", "250"), now);
        MiniAppsStore.Schedule water = store.schedule("water", new JSONObject().put("毫升", "500"), due, now);
        check(store.nextScheduledAt() == due, "saved exact due time");
        check(store.get("water").records.size() == 1, "scheduling never claims a drink occurred");
        check(store.fireDue(due - 1) == 0, "not before due time");
        MiniAppsStore reloaded = new MiniAppsStore(root.toFile());
        check(reloaded.get("water").schedules.get(0).id.equals(water.id), "pending schedule survives reconstruction");
        check(reloaded.fireDue(due + 30000) == 1, "delayed callback appends one reminder");
        MiniAppsStore.Record event = reloaded.get("water").records.get(1);
        check(event.source.equals("reminder") && event.id.equals(water.id), "record source and id identify occurrence");
        check(event.scheduledAt == due && event.at == due + 30000, "planned and actual trigger times distinct");
        check(event.values().getString("毫升").equals("500"), "explicit planned value retained");
        check(reloaded.waterReport(due, ZoneId.of("UTC")).contains("已记录 1 次，共 250 毫升"), "scheduled plan excluded from actual daily water");
        check(reloaded.waterWeekReport(due, ZoneId.of("UTC")).contains("已记录 1 次，共 250 毫升"), "scheduled plan excluded from actual weekly water");
        check(new MiniAppsStore(root.toFile()).fireDue(due + 90000) == 0, "restart does not repeat fired occurrence");
        check(store.undo("water", event.id), "user can remove reminder record");
        check(store.fireDue(due + 100000) == 0 && store.get("water").records.size() == 1, "removing record never rearms old occurrence");
        check(store.nextScheduledAt() == 0, "fired schedule not rearmed");
        check(!store.cancelSchedule("water", water.id), "completed record not falsely reported cancelled");
        MiniAppsStore.App app = store.create("测试表", Arrays.asList(new MiniAppsStore.Field("计划", MiniAppsStore.Type.TEXT), new MiniAppsStore.Field("数量", MiniAppsStore.Type.NUMBER), new MiniAppsStore.Field("完成", MiniAppsStore.Type.BOOLEAN)));
        JSONObject values = new JSONObject().put("计划", "提醒核对，并非已完成").put("数量", "2.50").put("完成", false);
        MiniAppsStore.Schedule cancelled = store.schedule(app.id, values, due, now);
        check(store.cancelSchedule(app.id, cancelled.id), "pending schedule can be cancelled");
        check(!store.cancelSchedule(app.id, cancelled.id), "duplicate cancel is harmless");
        check(store.get(app.id).schedules.get(0).state.equals("cancelled"), "cancelled state visible after reload");
        check(store.fireDue(due + 1) == 0 && store.get(app.id).records.isEmpty(), "cancelled callback does not append");
        MiniAppsStore.Schedule concurrent = store.schedule(app.id, values, due, now);
        MiniAppsStore.Record manual = store.append(app.id, values, now);
        check(store.get(app.id).schedules.size() == 2, "manual record preserves schedules");
        store.undo(app.id, manual.id);
        check(store.get(app.id).schedules.size() == 2, "undo preserves cancelled and pending schedules");
        CountDownLatch start = new CountDownLatch(1); AtomicInteger count = new AtomicInteger(); AtomicReference<Throwable> error = new AtomicReference<>();
        Thread[] threads = new Thread[4];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> { try { start.await(); count.addAndGet(new MiniAppsStore(root.toFile()).fireDue(due)); } catch (Throwable failure) { error.set(failure); } }); threads[i].start();
        }
        start.countDown(); for (Thread thread : threads) thread.join(5000);
        if (error.get() != null) throw new AssertionError(error.get());
        check(count.get() == 1 && store.get(app.id).records.size() == 1, "concurrent broadcasts commit only one record");
        check(store.get(app.id).records.get(0).id.equals(concurrent.id), "correct task recorded");
        check(store.get(app.id).records.get(0).values().getString("数量").equals("2.5"), "planned number canonicalized");
        check(!store.get(app.id).records.get(0).values().getBoolean("完成"), "planned false not changed to actual completion");
        store.schedule(app.id, values, due + 60000, now);
        check(store.delete(app.id), "delete custom app removes its pending schedule");
        check(store.fireDue(due + 90000) == 0 && store.nextScheduledAt() == 0, "no orphan task recreates deleted app");
        reject(() -> store.schedule("water", new JSONObject().put("毫升", "0"), due, now));
        reject(() -> store.schedule("water", new JSONObject().put("毫升", "500"), now, now));
        reject(() -> store.schedule("water", new JSONObject().put("毫升", "500"), now + 367L * 86400000L, now));
        JSONObject saved = WorkspaceFiles.read(root.resolve("mini-apps/workspace.json").toFile(), 4000000);
        JSONObject waterJson = saved.getJSONArray("apps").getJSONObject(0);
        waterJson.remove("schedules");
        waterJson.getJSONArray("records").getJSONObject(0).remove("source");
        waterJson.getJSONArray("records").getJSONObject(0).remove("scheduled_at");
        WorkspaceFiles.write(root.resolve("mini-apps/workspace.json").toFile(), saved, 4000000);
        check(store.get("water").records.get(0).source.equals("manual") && store.get("water").schedules.isEmpty(), "legacy workspace records remain manual");
    }
    private static void time() throws Exception {
        long now = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli();
        check(MiniAppRecordScheduler.time("2026-12-10 08:00", ZoneId.of("Asia/Shanghai"), now) == Instant.parse("2026-12-10T00:00:00Z").toEpochMilli(), "explicit local time converted to actual instant");
        reject(() -> MiniAppRecordScheduler.time("2026-02-30 08:00", ZoneId.of("UTC"), now));
        reject(() -> MiniAppRecordScheduler.time("2026-12-09 09:00", ZoneId.of("UTC"), now));
        reject(() -> MiniAppRecordScheduler.time("2027-03-14 02:30", ZoneId.of("America/New_York"), now));
        reject(() -> MiniAppRecordScheduler.time("2027-11-07 01:30", ZoneId.of("America/New_York"), now));
    }
    private interface Action { void run() throws Exception; }
    private static void reject(Action action) throws Exception { boolean caught = false; try { action.run(); } catch (IllegalArgumentException expected) { caught = true; } check(caught, "invalid schedule rejected"); }
    private static void check(boolean value, String label) { checks++; if (!value) throw new AssertionError(label); }
}
