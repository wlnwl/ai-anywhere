package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.KeyGenerator;

/** Real encrypted checkpoint files + process identities, without a model connection or device action. */
public final class LocalAgentTaskCenterTest {
    private static int checks;
    private static final LocalAgentRunner.Config CONFIG = LocalAgentCheckpointTest.CONFIG;
    public static void main(String[] args) throws Exception {
        File folder = Files.createTempDirectory("local-task-center-").toFile();
        LocalAgentCheckpoint.Codec codec = LocalAgentCheckpointTest.codec(KeyGenerator.getInstance("AES").generateKey());
        LocalAgentCheckpoint checkpoints = new LocalAgentCheckpoint(folder, codec);
        LocalAgentTaskCenter center = new LocalAgentTaskCenter(checkpoints);
        Map<String, String> chats = new HashMap<>();
        try {
            check(center.list(chats).isEmpty(), "empty inventory does not manufacture chats or jobs");
            put(checkpoints, "resume-chat", "TOOL_DONE", 1, 1);
            put(checkpoints, "unknown-chat", "TOOL_RUNNING", 1, 0);
            put(checkpoints, "complete-chat", "COMPLETE", 1, 1);
            put(checkpoints, "orphan-chat", "TOOL_DONE", 1, 1);
            put(checkpoints, "first-http-failure", "READY", 0, 0);
            Files.write(new File(folder, "corrupt-chat.bin").toPath(), new byte[]{1, 2, 3});
            Files.write(new File(folder, "uncommitted.tmp").toPath(), new byte[]{1, 2, 3});
            Files.write(new File(folder, "unexpected.name.bin").toPath(), new byte[]{1, 2, 3});
            Files.createDirectory(new File(folder, "directory.bin").toPath());
            for (String id : new String[]{"resume-chat", "unknown-chat", "complete-chat", "corrupt-chat", "first-http-failure"}) chats.put(id, "chat title: " + id);
            List<LocalAgentTaskCenter.Entry> entries = center.list(chats);
            check(entries.size() == 5, "inventory includes committed recoveries and corrupt item while ignoring drafts, tmp, bad names and directories");
            check(find(entries, "resume-chat").state == LocalAgentTaskCenter.State.RESUMABLE, "done tool record is manually resumable");
            check(find(entries, "unknown-chat").state == LocalAgentTaskCenter.State.NEEDS_REVIEW && !center.isRunning("unknown-chat"), "persisted TOOL_RUNNING means uncertain result, never a live task");
            check(find(entries, "complete-chat").state == LocalAgentTaskCenter.State.COMPLETE, "completed result awaiting chat commit is distinct");
            LocalAgentTaskCenter.Entry corrupt = find(entries, "corrupt-chat");
            check(corrupt.state == LocalAgentTaskCenter.State.UNAVAILABLE && corrupt.canDiscard() && corrupt.canOpenChat(), "one unreadable record stays actionable without hiding other tasks");
            LocalAgentTaskCenter.Entry orphan = find(entries, "orphan-chat");
            check(orphan.state == LocalAgentTaskCenter.State.ORPHAN && !orphan.canOpenChat() && orphan.canDiscard(), "missing original chat never silently creates a replacement");
            check(orphan.title.equals("question for orphan-chat") && orphan.taskId.length() > 0, "orphan gets bounded task title and stable stored identity");
            check(find(entries, "resume-chat").title.equals("chat title: resume-chat") && find(entries, "resume-chat").completedTools == 1, "existing chat title and actual progress reused");
            long modified = new File(folder, "resume-chat.bin").lastModified();
            check(new LocalAgentTaskCenter(new LocalAgentCheckpoint(folder, codec)).list(chats).size() == 5, "new UI model discovers every existing chat recovery");
            check(new File(folder, "resume-chat.bin").lastModified() == modified && new File(folder, "corrupt-chat.bin").exists(), "refresh neither writes nor deletes or repairs records");

            LocalAgentTaskCenter otherUi = new LocalAgentTaskCenter(new LocalAgentCheckpoint(folder, codec));
            LocalAgentTaskCenter.Running current = center.startSampling("sampling-chat", "read phone");
            chats.put("sampling-chat", "Current native read");
            check(otherUi.isRunning("sampling-chat"), "active identity is shared across UI instances");
            LocalAgentTaskCenter.Entry active = find(otherUi.list(chats), "sampling-chat");
            check(active.state == LocalAgentTaskCenter.State.RUNNING && !active.canDiscard() && active.runId.equals(current.runId), "live task without checkpoint appears with exact current run identity");
            check(otherUi.list(chats).get(0).sessionId.equals("sampling-chat"), "live task sorts ahead of recovery records");
            center.update(current, "waiting for device");
            check(find(otherUi.list(chats), "sampling-chat").detail.equals("waiting for device"), "visible progress is read from actual current token");
            try { otherUi.startSampling("sampling-chat", "duplicate"); throw new AssertionError("concurrent same-chat start accepted"); } catch (IllegalStateException expected) { checks++; }
            try { otherUi.discard("sampling-chat"); throw new AssertionError("running task discarded"); } catch (IOException expected) { checks++; }
            otherUi.finish(current);
            check(!center.isRunning("sampling-chat") && center.list(chats).size() == 5, "finished native read removes ephemeral row without persisting new task data");
            LocalAgentTaskCenter.Running next = otherUi.startSampling("sampling-chat", "second read");
            center.finish(current); center.update(current, "stale status");
            check(center.isRunning("sampling-chat") && !find(center.list(chats), "sampling-chat").detail.equals("stale status"), "old completion and progress cannot alter a newer same-chat run");
            center.finish(next);

            LocalAgentTaskCenter.Running resumed = center.start("resume-chat", "continue", "running next step");
            check(find(otherUi.list(chats), "resume-chat").state == LocalAgentTaskCenter.State.RUNNING, "current activity takes precedence over old durable stage");
            try { otherUi.discard("resume-chat"); throw new AssertionError("active recovery deleted"); } catch (IOException expected) { checks++; }
            check(checkpoints.load("resume-chat") != null, "rejected discard leaves checkpoint intact");
            center.finish(resumed);
            LocalAgentTaskCenter.Entry oldTask = find(center.list(chats), "resume-chat");
            checkpoints.discard("resume-chat"); put(checkpoints, "resume-chat", "TOOL_DONE", 1, 1);
            try { otherUi.discard(oldTask); throw new AssertionError("old details deleted replacement task"); } catch (IOException expected) { checks++; }
            check(checkpoints.load("resume-chat") != null && !checkpoints.load("resume-chat").taskId.equals(oldTask.taskId), "stale detail confirmation preserves newer same-chat task");
            long corruptStamp = new File(folder, "corrupt-chat.bin").lastModified();
            Files.write(new File(folder, "corrupt-chat.bin").toPath(), new byte[]{7, 8, 9});
            Files.setLastModifiedTime(new File(folder, "corrupt-chat.bin").toPath(), java.nio.file.attribute.FileTime.fromMillis(corruptStamp));
            try { otherUi.discard(corrupt); throw new AssertionError("old damaged file details deleted replacement"); } catch (IOException expected) { checks++; }
            check(Files.readAllBytes(new File(folder, "corrupt-chat.bin").toPath())[0] == 7, "damaged record version binds ciphertext even when length and mtime are unchanged");
            java.util.concurrent.atomic.AtomicInteger decryptions = new java.util.concurrent.atomic.AtomicInteger();
            LocalAgentCheckpoint.Codec observed = new LocalAgentCheckpoint.Codec() {
                public byte[] seal(byte[] plain, String id) throws Exception { return codec.seal(plain, id); }
                public byte[] open(byte[] encrypted, String id) throws Exception { decryptions.incrementAndGet(); return codec.open(encrypted, id); }
            };
            LocalAgentTaskCenter deletion = new LocalAgentTaskCenter(new LocalAgentCheckpoint(folder, observed));
            LocalAgentTaskCenter.Entry currentCorrupt = find(deletion.list(chats), "corrupt-chat");
            int decryptionsBefore = decryptions.get(); deletion.discard(currentCorrupt);
            check(decryptions.get() == decryptionsBefore, "conditional discard performs no decryption");
            otherUi.discard(orphan);
            try { otherUi.discard(orphan); throw new AssertionError("already removed details silently succeeded"); } catch (IOException expected) { checks++; }
            check(center.list(chats).size() == 3 && checkpoints.load("resume-chat") != null, "explicit item discard affects only selected orphan/corrupt entry");
            check(chats.containsKey("corrupt-chat"), "discard does not delete existing chat or draft");

            CountDownLatch firstStarted = new CountDownLatch(1), finished = new CountDownLatch(1);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    LocalAgentTaskCenter.Running token = otherUi.startSampling("thread-chat", "q");
                    firstStarted.countDown(); finished.await(); otherUi.finish(token);
                } catch (Throwable failure) { error.set(failure); }
            }); worker.start();
            try {
                check(firstStarted.await(2, TimeUnit.SECONDS) && center.isRunning("thread-chat"), "cross-thread run registration is visible");
                try { center.startSampling("thread-chat", "overlap"); throw new AssertionError("overlapping thread accepted"); } catch (IllegalStateException expected) { checks++; }
            } finally { finished.countDown(); worker.join(3000); }
            check(error.get() == null && !center.isRunning("thread-chat"), "matching completion clears running state across threads");

            File notDirectory = new File(folder, "not-directory"); Files.write(notDirectory.toPath(), new byte[]{0});
            LocalAgentTaskCenter inaccessible = new LocalAgentTaskCenter(new LocalAgentCheckpoint(notDirectory, codec));
            try { inaccessible.list(chats); throw new AssertionError("directory failure hidden as empty"); } catch (IOException expected) { checks++; }
            check(center.list(chats).size() == 3, "another store's directory error does not affect this store");
            check(new LocalAgentTaskCenter(new LocalAgentCheckpoint(new File(folder, "different-store"), codec)).list(chats).isEmpty(), "task inventory and live registry are scoped to their own local store");
        } finally { for (File file : folder.listFiles()) Files.delete(file.toPath()); Files.delete(folder.toPath()); }
        System.out.println("LocalAgentTaskCenterTest: " + checks + " checks passed (local inventory, failure isolation, actual process identities)");
    }
    private static void put(LocalAgentCheckpoint store, String id, String stage, int executed, int completed) throws Exception {
        LocalAgentCheckpoint.Snapshot initial = store.begin(id, "question for " + id, CONFIG);
        JSONArray history = new JSONArray().put(new JSONObject().put("role", "user").put("content", "question for " + id));
        store.save(initial, history, stage, stage.equals("TOOL_RUNNING") ? "open_phone_screen" : "", "fixture-call", 1, executed, completed, stage.equals("COMPLETE") ? "finished answer" : "");
    }
    private static LocalAgentTaskCenter.Entry find(List<LocalAgentTaskCenter.Entry> entries, String id) {
        for (LocalAgentTaskCenter.Entry entry : entries) if (entry.sessionId.equals(id)) return entry;
        throw new AssertionError("Missing task: " + id);
    }
    private static void check(boolean success, String message) { if (!success) throw new AssertionError(message); checks++; }
}
