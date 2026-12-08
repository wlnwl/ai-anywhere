package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Real encrypted files and separate killed JVMs prove claims do not return to PENDING after a crash. */
public final class LocalAgentQueueTest {
    private static int checks;
    private static final LocalAgentRunner.Config CONFIG = LocalAgentCheckpointTest.CONFIG;
    private static final List<String> NONE = Collections.emptyList();
    interface Checked { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--crash-worker")) { crashWorker(args); return; }
        File root = Files.createTempDirectory("local-agent-queue-").toFile();
        SecretKey key = KeyGenerator.getInstance("AES").generateKey();
        try {
            basic(new File(root, "basic"), key);
            concurrency(new File(root, "concurrency"), key);
            failedWrite(new File(root, "failure"), key);
            interruptedCommit(new File(root, "pause"), key);
            killedProcess(new File(root, "crash-before-chat"), key, false);
            killedProcess(new File(root, "crash-after-chat"), key, true);
            inventory(new File(root, "inventory"), key);
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root.toPath())) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
        System.out.println("LocalAgentQueueTest: " + checks + " checks passed (real encrypted files, atomic claims, killed child JVMs)");
    }
    private static void basic(File directory, SecretKey key) throws Exception {
        LocalAgentQueue queue = new LocalAgentQueue(directory, codec(key));
        check(queue.list("chat").isEmpty(), "listing new queue performs no persistence or dispatch");
        LocalAgentQueue.Item a = queue.enqueue("chat", "A", CONFIG, Arrays.asList("builtin:mika:documents"), Arrays.asList("memory-id"));
        queue.enqueue("chat", "B", CONFIG, NONE, NONE); queue.enqueue("chat", "C", CONFIG, NONE, NONE);
        check(texts(queue.list("chat")).equals("ABC"), "new items retain FIFO order");
        expect(IOException.class, () -> queue.remove(a));
        queue.move(queue.list("chat").get(2), 1);
        check(texts(queue.list("chat")).equals("ACB"), "pending task can be moved explicitly");
        LocalAgentQueue.Item latestA = queue.list("chat").get(0);
        check(latestA.skillIds.equals(Arrays.asList("builtin:mika:documents")) && latestA.memoryIds.equals(Arrays.asList("memory-id")), "only chosen context IDs are frozen with item");
        String bytes = new String(Files.readAllBytes(new File(directory, "chat.bin").toPath()), StandardCharsets.UTF_8);
        check(!bytes.contains("builtin:mika:documents") && !bytes.contains(CONFIG.apiKey), "queue file has no plaintext context or credentials");
        String plain = new String(LocalAgentQueue.decrypt(Files.readAllBytes(new File(directory, "chat.bin").toPath()), key, "chat"), StandardCharsets.UTF_8);
        check(!plain.contains("apiKey") && !plain.contains(CONFIG.apiKey) && !plain.contains("armed"), "decrypted queue has identity but no key or persisted execution authorization");
        expect(java.security.GeneralSecurityException.class, () -> LocalAgentQueue.decrypt(Files.readAllBytes(new File(directory, "chat.bin").toPath()), key, "another-chat"));
        expect(IllegalArgumentException.class, () -> queue.enqueue("chat", " ", CONFIG, NONE, NONE));
        expect(IllegalArgumentException.class, () -> queue.enqueue("chat", "x", CONFIG, Arrays.asList("private body with spaces"), NONE));
        expect(IOException.class, () -> queue.list("../escape"));
        LocalAgentQueue.Permit permit = queue.start("chat");
        check(queue.isArmed(permit), "explicit start creates a live RAM permit");
        expect(IOException.class, () -> queue.start("chat"));
        LocalAgentQueue.Claim first = queue.claimNext(permit, CONFIG);
        check(first.item.text.equals("A") && first.item.state == LocalAgentQueue.State.CLAIMED && !first.receipt.isEmpty(), "head claim is durable before work is returned");
        check(new LocalAgentQueue(directory, codec(key)).list("chat").get(0).claimId.equals(first.item.claimId), "another instance observes exact durable claim identity");
        expect(IOException.class, () -> queue.remove(queue.list("chat").get(0)));
        expect(IOException.class, () -> queue.move(queue.list("chat").get(1), 0));
        queue.pause(permit);
        check(!queue.isArmed(permit), "pause revokes continuation without changing started item");
        expect(IOException.class, () -> queue.claimNext(permit, CONFIG));
        queue.complete(first);
        check(texts(queue.list("chat")).equals("CB") && !queue.isArmed(permit), "known completion after pause removes only its item and does not restart queue");
        queue.complete(first);
        check(texts(queue.list("chat")).equals("CB"), "duplicate late completion cannot delete a newer queue item");
        LocalAgentQueue.Permit wrong = queue.start("chat");
        expect(IOException.class, () -> queue.claimNext(wrong, new LocalAgentRunner.Config("https://other.invalid", CONFIG.model, "key")));
        check(!queue.isArmed(wrong) && queue.list("chat").get(0).state == LocalAgentQueue.State.PENDING, "provider identity mismatch pauses without claiming");
        LocalAgentQueue.Permit resumed = queue.start("chat");
        LocalAgentQueue.Claim second = queue.claimNext(resumed, new LocalAgentRunner.Config(CONFIG.endpoint, CONFIG.model, "rotated-key"));
        queue.block(second, LocalAgentQueue.Reason.FAILED);
        check(queue.list("chat").get(0).state == LocalAgentQueue.State.BLOCKED && !queue.isArmed(resumed), "failed task remains blocked and pauses FIFO");
        expect(IOException.class, () -> queue.start("chat"));
        queue.remove(queue.list("chat").get(0));
        LocalAgentQueue.Permit finalPermit = queue.start("chat"); LocalAgentQueue.Claim last = queue.claimNext(finalPermit, CONFIG); queue.complete(last);
        check(queue.claimNext(finalPermit, CONFIG) == null && !queue.isArmed(finalPermit), "empty queue ends permission without polling or automatic work");
        LocalAgentQueue.Item local = queue.enqueue("local", "/手机 内存", null, NONE, NONE);
        LocalAgentQueue.Item named = queue.enqueue("profile-test", "named task", CONFIG.withProfile("work-account"), NONE, NONE);
        check(named.matches(CONFIG.withProfile("work-account")) && !named.matches(CONFIG.withProfile("personal-account")),
                "queued task stays with its original account when two profiles use the same route");
        LocalAgentQueue.Item legacy = queue.enqueue("older-queue", "legacy task", CONFIG, NONE, NONE);
        check(legacy.matches(CONFIG.withProfile("legacy-model")) && !legacy.matches(CONFIG.withProfile("work-account")),
                "pre-profile queue entry remains usable only with migrated credentials");
        check(local.provider.equals("LOCAL") && local.matches(null) && local.matches(CONFIG), "deterministic local sampling needs no model identity");

        LocalAgentCheckpoint checkpoints = new LocalAgentCheckpoint(new File(directory, "checkpoints"), LocalAgentCheckpointTest.codec(key));
        LocalAgentQueue.Permit localPermit = queue.start("local"); LocalAgentQueue.Claim localClaim = queue.claimNext(localPermit, null);
        JSONObject user = new JSONObject().put("role", "user").put("content", localClaim.item.text); localClaim.attach(user);
        JSONArray history = new JSONArray().put(user);
        LocalAgentCheckpoint.Snapshot saved = checkpoints.begin("local", localClaim.item.text, CONFIG);
        saved = checkpoints.save(saved, history, "READY", "", "", 1, 0, 0, "");
        saved = checkpoints.save(saved, history, "COMPLETE", "", "", 1, 0, 0, "done");
        check(LocalAgentQueue.matchesCheckpoint(localClaim.item, saved), "queue receipt is tied to this checkpoint's original user message");
        JSONObject ordinary = new JSONObject().put("role", "user").put("content", localClaim.item.text);
        saved = checkpoints.save(saved, new JSONArray().put(ordinary).put(user), "COMPLETE", "", "", 1, 0, 0, "different task");
        check(!LocalAgentQueue.matchesCheckpoint(localClaim.item, saved), "matching receipt elsewhere in chat history cannot acknowledge an unrelated current checkpoint");
        queue.block(localClaim, LocalAgentQueue.Reason.CANCELLED);
    }

    private static void concurrency(File folder, SecretKey key) throws Exception {
        LocalAgentQueue queue = new LocalAgentQueue(folder, codec(key)), second = new LocalAgentQueue(folder, codec(key));
        queue.enqueue("same", "once", CONFIG, NONE, NONE); LocalAgentQueue.Permit permit = queue.start("same");
        CountDownLatch start = new CountDownLatch(1); AtomicInteger claimed = new AtomicInteger(), rejected = new AtomicInteger();
        AtomicReference<LocalAgentQueue.Claim> winner = new AtomicReference<>();
        Runnable claim = () -> {
            try { start.await(); winner.set(second.claimNext(permit, CONFIG)); claimed.incrementAndGet(); }
            catch (IOException expected) { rejected.incrementAndGet(); }
            catch (InterruptedException unexpected) { Thread.currentThread().interrupt(); }
        };
        Thread one = new Thread(claim), two = new Thread(claim); one.start(); two.start(); start.countDown(); one.join(3000); two.join(3000);
        check(claimed.get() == 1 && rejected.get() == 1, "concurrent foreground consumers can obtain only one durable claim");
        check(!queue.isArmed(permit), "repeated advance while a task is in flight safely pauses");
        queue.complete(winner.get()); check(queue.list("same").isEmpty(), "winning receipt acknowledges only the actually claimed item");
    }
    private static void failedWrite(File folder, SecretKey key) throws Exception {
        AtomicBoolean fail = new AtomicBoolean(); LocalAgentQueue.Codec real = codec(key);
        LocalAgentQueue queue = new LocalAgentQueue(folder, new LocalAgentQueue.Codec() {
            public byte[] seal(byte[] plain, String id) throws Exception { if (fail.get()) throw new IOException("fixture full storage"); return real.seal(plain, id); }
            public byte[] open(byte[] bytes, String id) throws Exception { return real.open(bytes, id); }
        });
        queue.enqueue("chat", "never started", CONFIG, NONE, NONE); LocalAgentQueue.Permit permit = queue.start("chat"); fail.set(true);
        expect(IOException.class, () -> queue.claimNext(permit, CONFIG));
        check(!queue.isArmed(permit) && queue.list("chat").get(0).state == LocalAgentQueue.State.PENDING, "failed claim commit returns no executable item and leaves pending state intact");
        fail.set(false); LocalAgentQueue.Permit retry = queue.start("chat"); LocalAgentQueue.Claim claim = queue.claimNext(retry, CONFIG); fail.set(true);
        expect(IOException.class, () -> queue.complete(claim));
        check(queue.list("chat").get(0).state == LocalAgentQueue.State.CLAIMED && !queue.isArmed(retry), "failed acknowledgement never restores PENDING or advances next task");
        fail.set(false); queue.reconcile("chat", Collections.singleton(claim.receipt));
        check(queue.list("chat").isEmpty(), "persisted chat receipt repairs acknowledgement failure without reexecution");
    }
    private static void interruptedCommit(File folder, SecretKey key) throws Exception {
        AtomicBoolean hold = new AtomicBoolean(); CountDownLatch writing = new CountDownLatch(1), release = new CountDownLatch(1); LocalAgentQueue.Codec real = codec(key);
        LocalAgentQueue queue = new LocalAgentQueue(folder, new LocalAgentQueue.Codec() {
            public byte[] seal(byte[] plain, String id) throws Exception { if (hold.get()) { writing.countDown(); release.await(); } return real.seal(plain, id); }
            public byte[] open(byte[] bytes, String id) throws Exception { return real.open(bytes, id); }
        });
        queue.enqueue("chat", "wait", CONFIG, NONE, NONE); LocalAgentQueue.Permit permit = queue.start("chat"); hold.set(true);
        AtomicReference<LocalAgentQueue.Claim> claim = new AtomicReference<>(); AtomicReference<Throwable> error = new AtomicReference<>();
        Thread worker = new Thread(() -> { try { claim.set(queue.claimNext(permit, CONFIG)); } catch (Throwable failure) { error.set(failure); } }); worker.start();
        check(writing.await(3, TimeUnit.SECONDS), "claim is in durable write before foreground loss");
        long began = System.nanoTime(); queue.pause(permit);
        check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began) < 100 && !queue.isArmed(permit), "foreground pause does not wait for disk or Keystore");
        release.countDown(); worker.join(3000);
        check(error.get() == null && claim.get() != null && !queue.isArmed(permit), "late durable claim cannot restore revoked foreground permission");
        queue.block(claim.get(), LocalAgentQueue.Reason.CANCELLED);
    }
    private static void killedProcess(File directory, SecretKey key, boolean chatCommitted) throws Exception {
        LocalAgentQueue queue = new LocalAgentQueue(directory, codec(key));
        queue.enqueue("restart", "first task", CONFIG, NONE, NONE); queue.enqueue("restart", "next task", CONFIG, NONE, NONE);
        String javaExecutable = new File(new File(System.getProperty("java.home"), "bin"), System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").getPath();
        Process child = new ProcessBuilder(javaExecutable, "-cp", System.getProperty("java.class.path"), LocalAgentQueueTest.class.getName(), "--crash-worker", directory.getAbsolutePath(), java.util.Base64.getEncoder().encodeToString(key.getEncoded()), Boolean.toString(chatCommitted)).redirectErrorStream(true).start();
        File marker = new File(directory, "started.marker");
        try {
            for (int i = 0; i < 100 && !marker.exists() && child.isAlive(); i++) Thread.sleep(30);
            check(marker.exists(), "separate process reached durable claim before forced termination");
        } finally { child.destroyForcibly(); check(child.waitFor(5, TimeUnit.SECONDS), "child process was actually killed"); }
        LocalAgentQueue restarted = new LocalAgentQueue(directory, codec(key));
        List<LocalAgentQueue.Item> items = restarted.list("restart");
        check(items.size() == 2 && items.get(0).state == LocalAgentQueue.State.CLAIMED && items.get(1).state == LocalAgentQueue.State.PENDING, "crash preserves started head and unstarted tail exactly");
        expect(IOException.class, () -> restarted.start("restart"));
        restarted.reconcile("restart", Collections.singleton("wrong-receipt"));
        check(restarted.list("restart").size() == 2, "unrelated chat receipt cannot consume unknown work");
        check(new String(Files.readAllBytes(new File(directory, "effect.log").toPath()), StandardCharsets.UTF_8).equals("one actual dispatch"), "load and attempted restart do not repeat prior dispatch");
        if (chatCommitted) {
            JSONObject chat = new JSONObject(new String(Files.readAllBytes(new File(directory, "chat.json").toPath()), StandardCharsets.UTF_8));
            restarted.reconcile("restart", Collections.singleton(chat.getString("queueReceipt")));
            check(restarted.list("restart").size() == 1 && restarted.list("restart").get(0).text.equals("next task"), "chat commit before crash reconciles only completed head");
        } else {
            restarted.remove(restarted.list("restart").get(0));
            check(restarted.list("restart").size() == 1, "unknown cross-process claim requires explicit item removal before next work");
        }
        LocalAgentQueue.Permit explicit = restarted.start("restart"); LocalAgentQueue.Claim next = restarted.claimNext(explicit, CONFIG);
        check(next.item.text.equals("next task"), "only another explicit start can claim the remaining FIFO item"); restarted.complete(next); restarted.pause(explicit);
    }
    private static void crashWorker(String[] args) throws Exception {
        File directory = new File(args[1]); SecretKey key = new SecretKeySpec(java.util.Base64.getDecoder().decode(args[2]), "AES");
        LocalAgentQueue queue = new LocalAgentQueue(directory, codec(key)); LocalAgentQueue.Permit permit = queue.start("restart"); LocalAgentQueue.Claim claimed = queue.claimNext(permit, CONFIG);
        Files.write(new File(directory, "effect.log").toPath(), "one actual dispatch".getBytes(StandardCharsets.UTF_8));
        if (Boolean.parseBoolean(args[3])) Files.write(new File(directory, "chat.json").toPath(), new JSONObject().put("queueReceipt", claimed.receipt).toString().getBytes(StandardCharsets.UTF_8));
        Files.write(new File(directory, "started.marker").toPath(), new byte[]{1}); Thread.sleep(60000);
    }
    private static void inventory(File root, SecretKey key) throws Exception {
        LocalAgentQueue queue = new LocalAgentQueue(new File(root, "queue"), codec(key));
        LocalAgentCheckpoint checkpoints = new LocalAgentCheckpoint(new File(root, "checkpoint"), LocalAgentCheckpointTest.codec(key));
        queue.enqueue("pending-only", "find me", CONFIG, NONE, NONE); queue.enqueue("missing-chat", "orphan", CONFIG, NONE, NONE);
        Files.write(new File(new File(root, "queue"), "corrupt.bin").toPath(), new byte[]{1, 2});
        Map<String, String> chats = new HashMap<>(); chats.put("pending-only", "Queued conversation"); chats.put("corrupt", "Corrupt queue");
        List<LocalAgentTaskCenter.Entry> rows = new LocalAgentTaskCenter(checkpoints, queue).list(chats);
        check(rows.size() == 3, "task center includes queue-only chats and isolates a corrupt queue");
        for (LocalAgentTaskCenter.Entry row : rows) {
            if (row.sessionId.equals("pending-only")) check(row.state == LocalAgentTaskCenter.State.QUEUED && row.pendingCount == 1 && row.canOpenChat() && !row.canDiscard(), "pending-only row opens existing chat without pretending to be a checkpoint");
            if (row.sessionId.equals("missing-chat")) check(row.state == LocalAgentTaskCenter.State.ORPHAN && !row.canOpenChat(), "queue-only orphan does not recreate a chat");
            if (row.sessionId.equals("corrupt")) check(row.state == LocalAgentTaskCenter.State.UNAVAILABLE, "bad queue has an isolated unavailable state");
        }
    }
    static LocalAgentQueue.Codec codec(SecretKey key) {
        return new LocalAgentQueue.Codec() {
            public byte[] seal(byte[] plain, String id) throws Exception { return LocalAgentQueue.encrypt(plain, key, id); }
            public byte[] open(byte[] encrypted, String id) throws Exception { return LocalAgentQueue.decrypt(encrypted, key, id); }
        };
    }
    private static String texts(List<LocalAgentQueue.Item> items) { StringBuilder text = new StringBuilder(); for (LocalAgentQueue.Item item : items) text.append(item.text); return text.toString(); }
    private static void expect(Class<? extends Throwable> type, Checked action) throws Exception {
        try { action.run(); } catch (Throwable error) { if (type.isInstance(error)) { checks++; return; } throw error; }
        throw new AssertionError("Expected " + type.getSimpleName());
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); checks++; }
}
