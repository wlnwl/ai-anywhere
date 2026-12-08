package local.ai.anywhere;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Local text queue. Durable claim precedes dispatch; explicit foreground authorization stays in RAM. */
final class LocalAgentQueue {
    static final int MAX_ITEMS = 32, MAX_TEXT = 16000;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String ALIAS = "ai-anywhere.local-agent-queue.v1";
    private static final String MARKER = "_localQueueReceipt";
    private static final Object LOCK = new Object();
    private static final Map<String, Permit> ARMED = new HashMap<>();
    private static final Map<String, Claim> LIVE = new HashMap<>();
    private final File directory;
    private final String scope;
    private final Codec codec;

    interface Codec {
        byte[] seal(byte[] plain, String sessionId) throws Exception;
        byte[] open(byte[] encrypted, String sessionId) throws Exception;
    }
    enum State { PENDING, CLAIMED, BLOCKED }
    enum Reason { FAILED, CANCELLED }

    LocalAgentQueue(Context context) {
        this(new File(context.getNoBackupFilesDir(), "local-agent-queue"), new Codec() {
            public byte[] seal(byte[] plain, String id) throws Exception { return encrypt(plain, key(true), id); }
            public byte[] open(byte[] encrypted, String id) throws Exception { return decrypt(encrypted, key(false), id); }
        });
    }
    LocalAgentQueue(File directory, Codec codec) { this.directory = directory; this.scope = directory.getAbsolutePath(); this.codec = codec; }

    static final class Item {
        final String sessionId, id, text, claimId, provider, endpoint, model, profileId, reason;
        final State state;
        final long createdAt, startedAt;
        final List<String> skillIds, memoryIds;
        private final String scope, revision;
        private Item(String scope, String session, String revision, JSONObject data) throws JSONException {
            this.scope = scope; this.sessionId = session; this.revision = revision;
            id = data.getString("id"); text = data.getString("text"); claimId = data.getString("claimId");
            provider = data.getString("provider"); endpoint = data.getString("endpoint"); model = data.getString("model");
            profileId = data.optString("profileId");
            reason = data.optString("reason"); state = State.valueOf(data.getString("state"));
            createdAt = data.getLong("createdAt"); startedAt = data.optLong("startedAt");
            skillIds = readIds(data.getJSONArray("skillIds")); memoryIds = readIds(data.getJSONArray("memoryIds"));
            if (!validId(id) || text.trim().isEmpty() || text.length() > MAX_TEXT
                    || (state == State.PENDING ? !claimId.isEmpty() : !validId(claimId))) throw new JSONException("Invalid queue item");
            if (!provider.equals("LOCAL")) {
                // Validate provider identity without storing or reconstituting an actual credential.
                LocalAgentRunner.Config identity = new LocalAgentRunner.Config(LocalAgentRunner.Provider.valueOf(provider), endpoint, model, "queue-identity-only");
                if (!identity.endpoint.equals(endpoint) || !identity.model.equals(model)) throw new JSONException("Invalid model identity");
            } else if (!endpoint.isEmpty() || !model.isEmpty()) throw new JSONException("Invalid local identity");
        }
        boolean matches(LocalAgentRunner.Config config) {
            return provider.equals("LOCAL") || (config != null && config.matchesSavedProfile(profileId)
                    && provider.equals(config.provider.name()) && endpoint.equals(config.endpoint) && model.equals(config.model));
        }
    }
    static final class Permit {
        final String sessionId;
        private final String scope;
        private volatile boolean armed = true;
        private Permit(String scope, String id) { this.scope = scope; this.sessionId = id; }
    }
    static final class Claim {
        final Item item;
        final String receipt;
        private final Permit permit;
        private Claim(Item item, Permit permit) { this.item = item; this.permit = permit; this.receipt = receipt(item); }
        void attach(JSONObject userMessage) throws JSONException {
            if (!"user".equals(userMessage.optString("role")) || !item.text.equals(userMessage.optString("content"))) throw new IllegalArgumentException("队列领取内容与本次消息不一致。");
            userMessage.put(MARKER, receipt);
        }
    }
    static final class Summary {
        final String sessionId, nextText, error;
        final int pending, blocked;
        final long updatedAt;
        private Summary(String id, String text, int pending, int blocked, long updatedAt, String error) {
            sessionId = id; nextText = text; this.pending = pending; this.blocked = blocked; this.updatedAt = updatedAt; this.error = error;
        }
    }
    private static final class Record {
        final String sessionId;
        String revision;
        long updatedAt;
        final List<JSONObject> items = new ArrayList<>();
        Record(String id) { sessionId = id; revision = UUID.randomUUID().toString(); }
    }

    List<Item> list(String sessionId) throws IOException {
        synchronized (LOCK) { return items(read(sessionId)); }
    }
    Item enqueue(String sessionId, String text, LocalAgentRunner.Config config, List<String> skillIds, List<String> memoryIds) throws IOException {
        if (text == null || text.trim().isEmpty() || text.length() > MAX_TEXT) throw new IllegalArgumentException("队列任务须为 1–16000 字的纯文字。");
        JSONArray skills = ids(skillIds), memories = ids(memoryIds);
        synchronized (LOCK) {
            Record record = read(sessionId);
            if (record.items.size() >= MAX_ITEMS) throw new IOException("本对话队列最多保存 32 项，请先完成或移除部分任务。");
            try {
                JSONObject data = new JSONObject().put("id", UUID.randomUUID().toString()).put("text", text)
                        .put("state", State.PENDING.name()).put("claimId", "").put("createdAt", System.currentTimeMillis()).put("startedAt", 0)
                        .put("provider", config == null ? "LOCAL" : config.provider.name()).put("endpoint", config == null ? "" : config.endpoint)
                        .put("profileId", config == null ? "" : config.profileId)
                        .put("model", config == null ? "" : config.model).put("skillIds", skills).put("memoryIds", memories);
                record.items.add(data); write(record);
                return item(record, record.items.size() - 1);
            } catch (JSONException invalid) { throw new IOException("队列任务无法保存。", invalid); }
        }
    }
    void move(Item expected, int newIndex) throws IOException {
        synchronized (LOCK) {
            Record record = expected(expected); int index = index(record, expected.id);
            if (expected.state != State.PENDING || newIndex < 0 || newIndex >= record.items.size()
                    || !record.items.get(newIndex).optString("state").equals(State.PENDING.name())) throw new IOException("只能调整尚未开始的任务，不能越过已领取的任务。");
            JSONObject row = record.items.remove(index); record.items.add(newIndex, row); write(record);
        }
    }
    void remove(Item expected) throws IOException {
        synchronized (LOCK) {
            Record record = expected(expected);
            if (live(expected)) throw new IOException("这项任务仍在执行或停止收尾，请稍后再移除。");
            record.items.remove(index(record, expected.id)); write(record);
        }
    }

    /** The caller invokes this only for an explicit foreground user action. It never persists armed. */
    Permit start(String sessionId) throws IOException {
        synchronized (LOCK) {
            Record record = read(sessionId);
            if (record.items.isEmpty()) throw new IOException("当前对话的队列为空。");
            ensurePending(record);
            Permit existing = ARMED.get(key(sessionId));
            if (existing != null && existing.armed) throw new IOException("当前队列已启动，请先暂停或刷新。");
            Permit permit = new Permit(scope, sessionId); ARMED.put(key(sessionId), permit); return permit;
        }
    }
    boolean isArmed(Permit permit) { return permit != null && scope.equals(permit.scope) && permit.armed; }
    void pause(Permit permit) {
        // Foreground loss must revoke permission immediately, even while another thread commits disk state.
        if (permit != null && scope.equals(permit.scope)) permit.armed = false;
    }
    Claim claimNext(Permit permit, LocalAgentRunner.Config current) throws IOException {
        synchronized (LOCK) {
            if (!authorized(permit)) throw new IOException("队列已暂停，请在前台手动开始。");
            try {
                Record record = read(permit.sessionId);
                if (record.items.isEmpty()) { pause(permit); return null; }
                ensurePending(record);
                Item next = item(record, 0);
                if (!next.matches(current)) throw new IOException("队列已暂停。请切回入队时使用的模型配置，再开始队列。");
                JSONObject data = record.items.get(0);
                data.put("state", State.CLAIMED.name()).put("claimId", UUID.randomUUID().toString()).put("startedAt", System.currentTimeMillis());
                write(record); // Must commit before the caller can see executable work.
                Claim claim = new Claim(item(record, 0), permit); LIVE.put(liveKey(claim.item), claim); return claim;
            } catch (IOException error) { pause(permit); throw error; }
            catch (JSONException invalid) { pause(permit); throw new IOException("队列领取失败，未开始执行。", invalid); }
        }
    }

    /** Acknowledgement is allowed only after the caller durably commits the answer and receipt to its chat. */
    void complete(Claim claim) throws IOException {
        synchronized (LOCK) {
            checkClaim(claim);
            try {
                Record record = read(claim.item.sessionId); int position = indexOrAbsent(record, claim.item.id);
                if (position >= 0) {
                    if (!record.items.get(position).optString("claimId").equals(claim.item.claimId)) throw new IOException("队列领取标识已变化，未确认其他任务。");
                    record.items.remove(position); write(record);
                }
            } catch (IOException error) { pause(claim.permit); throw error; }
            finally { release(claim); }
        }
    }
    /** Called at the real terminal callback, never merely because a stop signal was sent. */
    void block(Claim claim, Reason reason) throws IOException {
        if (reason == null) throw new IllegalArgumentException("需要停止原因。");
        synchronized (LOCK) {
            checkClaim(claim); pause(claim.permit);
            try {
                Record record = read(claim.item.sessionId); int position = indexOrAbsent(record, claim.item.id);
                if (position >= 0) {
                    JSONObject row = record.items.get(position);
                    if (!row.optString("claimId").equals(claim.item.claimId)) throw new IOException("队列领取标识已变化，未更改其他任务。");
                    row.put("state", State.BLOCKED.name()).put("reason", reason.name()); write(record);
                }
            } catch (JSONException invalid) { throw new IOException("任务暂停状态未能保存，原领取记录已保留。", invalid); }
            finally { release(claim); }
        }
    }

    /** Recovers the chat-commit/queue-ack window. Receipts come from this exact chat's committed metadata. */
    void reconcile(String sessionId, Set<String> committedReceipts) throws IOException {
        if (committedReceipts == null) throw new IllegalArgumentException("需要当前对话的完成回执。");
        synchronized (LOCK) {
            Record record = read(sessionId); boolean changed = false;
            for (int i = record.items.size() - 1; i >= 0; i--) {
                Item row = item(record, i);
                if (row.state != State.PENDING && committedReceipts.contains(receipt(row)) && !live(row)) { record.items.remove(i); changed = true; }
            }
            if (changed) write(record);
        }
    }
    static String receipt(Item item) { return item == null || item.claimId.isEmpty() ? "" : item.id + ":" + item.claimId; }
    static boolean matchesCheckpoint(Item item, LocalAgentCheckpoint.Snapshot snapshot) {
        if (item == null || snapshot == null || !item.sessionId.equals(snapshot.sessionId) || receipt(item).isEmpty()) return false;
        try {
            JSONArray history = snapshot.messages(); int original = snapshot.baseMessages() - 1;
            if (original < 0 || original >= history.length()) return false;
            JSONObject user = history.getJSONObject(original);
            return "user".equals(user.optString("role")) && receipt(item).equals(user.optString(MARKER)) && item.text.equals(user.optString("content"));
        } catch (JSONException invalid) { return false; }
    }

    List<Summary> summaries() throws IOException {
        synchronized (LOCK) {
            if (!directory.exists()) return Collections.emptyList();
            File[] files = directory.listFiles(); if (files == null) throw new IOException("无法读取本机任务队列目录。");
            List<Summary> summaries = new ArrayList<>();
            for (File file : files) {
                String name = file.getName();
                if (!file.isFile() || !name.matches("[A-Za-z0-9_-]{1,100}\\.bin")) continue;
                String id = name.substring(0, name.length() - 4);
                try {
                    Record record = read(id); if (record.items.isEmpty()) continue;
                    int pending = 0, blocked = 0;
                    for (Item row : items(record)) { if (row.state == State.PENDING) pending++; else blocked++; }
                    summaries.add(new Summary(id, record.items.get(0).optString("text"), pending, blocked, record.updatedAt, null));
                } catch (IOException invalid) { summaries.add(new Summary(id, "", 0, 0, 0, "本对话的队列无法读取，原记录保留。")); }
            }
            return Collections.unmodifiableList(summaries);
        }
    }

    private Record expected(Item expected) throws IOException {
        if (expected == null || !scope.equals(expected.scope)) throw new IOException("队列条目不属于当前本机存储。");
        Record current = read(expected.sessionId);
        if (!current.revision.equals(expected.revision) || indexOrAbsent(current, expected.id) < 0) throw new IOException("队列已变化，请刷新后重新选择。");
        return current;
    }
    private void checkClaim(Claim claim) throws IOException {
        if (claim == null || !scope.equals(claim.item.scope) || !claim.item.sessionId.equals(claim.permit.sessionId)) throw new IOException("队列领取标识不属于当前对话。");
    }
    private void release(Claim claim) { if (LIVE.get(liveKey(claim.item)) == claim) LIVE.remove(liveKey(claim.item)); }
    private boolean live(Item item) { return LIVE.containsKey(liveKey(item)); }
    private String liveKey(Item item) { return key(item.sessionId) + ":" + receipt(item); }
    private String key(String sessionId) { return scope + File.separator + sessionId; }
    private boolean authorized(Permit permit) { return isArmed(permit) && ARMED.get(key(permit.sessionId)) == permit; }
    private static void ensurePending(Record record) throws IOException {
        for (JSONObject row : record.items) if (!row.optString("state").equals(State.PENDING.name())) throw new IOException("上一项已开始但尚未确认完成。请先核对恢复任务，或明确移除该项；不会重新执行。");
    }
    private int index(Record record, String id) throws IOException { int index = indexOrAbsent(record, id); if (index < 0) throw new IOException("这项队列任务已不存在。"); return index; }
    private static int indexOrAbsent(Record record, String id) { for (int i = 0; i < record.items.size(); i++) if (id.equals(record.items.get(i).optString("id"))) return i; return -1; }
    private Item item(Record record, int index) throws IOException {
        try { return new Item(scope, record.sessionId, record.revision, new JSONObject(record.items.get(index).toString())); }
        catch (JSONException | IllegalArgumentException invalid) { throw new IOException("队列记录无效，原文件已保留。", invalid); }
    }
    private List<Item> items(Record record) throws IOException {
        List<Item> result = new ArrayList<>(); for (int i = 0; i < record.items.size(); i++) result.add(item(record, i)); return Collections.unmodifiableList(result);
    }
    private static JSONArray ids(List<String> ids) {
        if (ids == null || ids.size() > 32) throw new IllegalArgumentException("每项任务最多保存 32 个已选资料编号。");
        JSONArray values = new JSONArray(); Set<String> unique = new HashSet<>();
        for (String id : ids) {
            if (id == null || id.isEmpty() || id.length() > 128 || !id.matches("[A-Za-z0-9_.:/-]+") || !unique.add(id)) throw new IllegalArgumentException("资料编号无效。");
            values.put(id);
        }
        return values;
    }
    private static List<String> readIds(JSONArray values) throws JSONException {
        List<String> result = new ArrayList<>(); for (int i = 0; i < values.length(); i++) result.add(values.getString(i)); ids(result); return Collections.unmodifiableList(result);
    }
    private static boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,100}"); }
    private File file(String sessionId) throws IOException { if (!validId(sessionId)) throw new IOException("本机对话标识无效。"); return new File(directory, sessionId + ".bin"); }
    private Record read(String sessionId) throws IOException {
        File file = file(sessionId); if (!file.exists()) return new Record(sessionId);
        try {
            if (file.length() > MAX_BYTES) throw new IOException("队列文件过长。");
            JSONObject data = new JSONObject(new String(codec.open(Files.readAllBytes(file.toPath()), sessionId), StandardCharsets.UTF_8));
            if (data.getInt("version") != 1 || !sessionId.equals(data.getString("sessionId"))) throw new JSONException("Invalid queue owner");
            Record record = new Record(sessionId); record.revision = data.getString("revision"); record.updatedAt = data.getLong("updatedAt");
            if (!validId(record.revision)) throw new JSONException("Invalid revision");
            JSONArray rows = data.getJSONArray("items"); if (rows.length() > MAX_ITEMS) throw new JSONException("Too many queue items");
            Set<String> known = new HashSet<>(); int started = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i); record.items.add(row); Item checked = item(record, i);
                if (!known.add(checked.id) || (checked.state != State.PENDING && ++started > 1)) throw new JSONException("Invalid queue sequence");
            }
            return record;
        } catch (Exception invalid) { throw new IOException("本对话队列无法解密或读取，原记录保留；没有启动任务。", invalid); }
    }
    private void write(Record record) throws IOException {
        try {
            String revision = UUID.randomUUID().toString(); long now = System.currentTimeMillis();
            byte[] plain = new JSONObject().put("version", 1).put("sessionId", record.sessionId).put("revision", revision)
                    .put("updatedAt", now).put("items", new JSONArray(record.items)).toString().getBytes(StandardCharsets.UTF_8);
            if (plain.length > MAX_BYTES - 64) throw new IOException("队列内容过长，未保存本次变更。");
            byte[] bytes = codec.seal(plain, record.sessionId);
            if (bytes.length > MAX_BYTES) throw new IOException("队列内容过长。");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建本机队列目录。");
            File temp = new File(directory, record.sessionId + ".tmp");
            try {
                try (FileOutputStream out = new FileOutputStream(temp)) { out.write(bytes); out.getFD().sync(); }
                Files.move(temp.toPath(), file(record.sessionId).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp.toPath()); }
            record.revision = revision; record.updatedAt = now;
        } catch (IOException failed) { throw failed; }
        catch (Exception invalid) { throw new IOException("队列未能安全保存，没有继续执行。", invalid); }
    }
    static byte[] encrypt(byte[] plain, SecretKey key, String id) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD((ALIAS + ":" + id).getBytes(StandardCharsets.UTF_8));
        byte[] body = cipher.doFinal(plain), result = new byte[13 + body.length]; result[0] = 1;
        System.arraycopy(cipher.getIV(), 0, result, 1, 12); System.arraycopy(body, 0, result, 13, body.length); return result;
    }
    static byte[] decrypt(byte[] data, SecretKey key, String id) throws GeneralSecurityException {
        if (data.length < 30 || data[0] != 1) throw new GeneralSecurityException("Invalid queue envelope");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 1, 12));
        cipher.updateAAD((ALIAS + ":" + id).getBytes(StandardCharsets.UTF_8)); return cipher.doFinal(data, 13, data.length - 13);
    }
    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null); if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("Queue key missing");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); return generator.generateKey();
    }
}
