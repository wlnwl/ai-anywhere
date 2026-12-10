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
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One encrypted, atomically replaced foreground task record per local conversation. */
final class LocalAgentCheckpoint {
    private static final String ALIAS = "ai-anywhere.local-agent-checkpoint.v1";
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    interface Codec {
        byte[] seal(byte[] plain, String sessionId) throws Exception;
        byte[] open(byte[] encrypted, String sessionId) throws Exception;
    }
    interface Replacement { void move(File source, File target) throws IOException; }
    private final File directory;
    private final Codec codec;
    private final Replacement replacement;
    // Activity recreation can leave a cancelled worker alive briefly; ownership spans store instances.
    private static final java.util.Map<String, String> LEASES = new java.util.HashMap<>();

    LocalAgentCheckpoint(Context context) {
        this(new File(context.getNoBackupFilesDir(), "local-agent-tasks"), new Codec() {
            public byte[] seal(byte[] plain, String id) throws Exception { return encrypt(plain, key(true), id); }
            public byte[] open(byte[] encrypted, String id) throws Exception { return decrypt(encrypted, key(false), id); }
        });
    }
    /** Actual disk + cipher seam for JVM process-restart tests. */
    LocalAgentCheckpoint(File directory, Codec codec) {
        this(directory, codec, (source, target) -> Files.move(source.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }
    /** Host-only file-system seam; Android always uses the single atomic replacement above. */
    LocalAgentCheckpoint(File directory, Codec codec, Replacement replacement) {
        this.directory = directory; this.codec = codec; this.replacement = replacement;
    }

    static final class Snapshot {
        final String sessionId, taskId, userText, stage, toolName;
        final int completedTools, rounds, executedTools;
        final long updatedAt;
        final boolean mediaOmitted, contextOmitted;
        private final JSONObject data;
        private String lease = UUID.randomUUID().toString();
        Snapshot(JSONObject data) throws JSONException {
            this.data = data;
            sessionId = data.getString("sessionId"); taskId = data.getString("taskId");
            userText = data.getString("userText"); stage = data.getString("stage"); toolName = data.optString("toolName");
            completedTools = data.getInt("completedTools"); rounds = data.getInt("rounds"); executedTools = data.getInt("executedTools");
            updatedAt = data.getLong("updatedAt"); mediaOmitted = data.optBoolean("mediaOmitted"); contextOmitted = data.optBoolean("contextOmitted");
            if (data.getInt("version") != 1 || !sessionId.matches("[A-Za-z0-9_-]{1,100}")
                    || !taskId.matches("[A-Za-z0-9_-]{1,100}") || userText.length() > 64000
                    || !(stage.equals("READY") || stage.equals("TOOL_RUNNING") || stage.equals("TOOL_DONE") || stage.equals("COMPLETE"))
                    || completedTools < 0 || executedTools < completedTools || executedTools > LocalAgentRunner.MAX_TOOLS
                    || rounds < 0 || rounds > LocalAgentRunner.MAX_ROUNDS || data.getJSONArray("messages").length() > LocalAgentContext.MAX_LOCAL_MESSAGES + 64) {
                throw new JSONException("Invalid task checkpoint");
            }
        }
        boolean matches(LocalAgentRunner.Config config) {
            return config != null && config.matchesSavedProfile(data.optString("profileId")) && config.provider.name().equals(data.optString("provider"))
                    && config.endpoint.equals(data.optString("endpoint")) && config.model.equals(data.optString("model"));
        }
        boolean canResume() { return stage.equals("COMPLETE") || (!mediaOmitted && rounds < LocalAgentRunner.MAX_ROUNDS); }
        String notice() {
            if (stage.equals("COMPLETE")) return "任务已完成，点击继续可恢复本机结果，不会再次请求模型或执行工具。";
            if (mediaOmitted) return "附件没有保存在恢复点中。请先放弃此恢复点，再重新选择附件发起任务；已经执行的操作不会撤销。";
            if (rounds >= LocalAgentRunner.MAX_ROUNDS) return "任务已达到模型轮数上限，不能继续执行。可复制原问题并根据已有结果另开任务。";
            String text = "已保存 " + completedTools + " 个工具回执。继续后使用同一模型，不重放已执行的操作。";
            if (stage.equals("TOOL_RUNNING")) text += " 上次工具“" + toolName + "”的结果未知，请先核对手机上的实际状态；该工具不会自动重试。";
            if (contextOmitted) text += " 临时记忆和技能上下文未保存；缺少资料时会要求重新提供。";
            return text;
        }
        JSONArray messages() throws JSONException { return new JSONArray(data.getJSONArray("messages").toString()); }
        String finalText() { return data.optString("finalText"); }
        JSONObject copy() throws JSONException { return new JSONObject(data.toString()); }
        int baseMessages() { return data.optInt("baseMessages", 0); }
    }

    synchronized Snapshot load(String sessionId) throws IOException {
        Snapshot record = read(sessionId);
        // Ordinary first-request failures remain retryable from the existing text/image draft.
        return record != null && (record.executedTools > 0 || record.stage.equals("COMPLETE")) ? record : null;
    }

    /** Enumerates only this app's committed task files; loading each item is a separate operation. */
    synchronized List<String> sessionIds() throws IOException {
        if (!directory.exists()) return Collections.emptyList();
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("无法读取本机任务目录，请稍后重试。");
        List<String> result = new ArrayList<>();
        for (File entry : files) {
            String name = entry.getName();
            if (entry.isFile() && name.matches("[A-Za-z0-9_-]{1,100}\\.bin")) result.add(name.substring(0, name.length() - 4));
        }
        Collections.sort(result);
        return result;
    }
    String scopeKey() { return directory.getAbsolutePath(); }

    static final class Listed {
        final Snapshot snapshot;
        final String version, error;
        private Listed(Snapshot snapshot, String version, String error) { this.snapshot = snapshot; this.version = version; this.error = error; }
    }
    /** A displayed summary and its opaque version always come from the same encrypted bytes. */
    synchronized Listed inspect(String sessionId) throws IOException {
        File target = file(sessionId);
        if (!target.exists()) return new Listed(null, "", null);
        byte[] bytes;
        try { bytes = readBytes(target); }
        catch (IOException unreadable) { return new Listed(null, "", "这项恢复记录无法读取。请稍后刷新；没有执行任何操作。"); }
        String version = version(bytes);
        try {
            Snapshot snapshot = decode(bytes, sessionId);
            if (snapshot.executedTools == 0 && !snapshot.stage.equals("COMPLETE")) snapshot = null;
            return new Listed(snapshot, version, null);
        } catch (Exception invalid) {
            return new Listed(null, version, "这项恢复记录无法解密或读取。其他任务不受影响；没有执行任何操作。");
        }
    }
    /** No decryption is performed by conditional deletion. Newer records are never deleted by old UI. */
    synchronized void discardIfVersion(String sessionId, String expectedVersion) throws IOException {
        synchronized (LEASES) {
            File target = file(sessionId);
            if (expectedVersion == null || expectedVersion.isEmpty() || !target.exists()
                    || !expectedVersion.equals(version(readBytes(target)))) {
                throw new IOException("这项任务记录已变化或不存在，请刷新列表后重新选择；没有删除新记录。");
            }
            discard(sessionId);
        }
    }
    synchronized void discard(String sessionId) throws IOException {
        synchronized (LEASES) {
            LEASES.remove(leaseKey(sessionId));
            File target = file(sessionId), temp = new File(directory, sessionId + ".tmp");
            Files.deleteIfExists(target.toPath()); Files.deleteIfExists(temp.toPath());
        }
    }

    synchronized Snapshot begin(String sessionId, String userText, LocalAgentRunner.Config config) throws IOException {
        synchronized (LEASES) {
            if (load(sessionId) != null) throw new IOException("当前对话有尚未处理的恢复点。");
            try {
                Snapshot next = new Snapshot(new JSONObject().put("version", 1).put("sessionId", sessionId).put("taskId", UUID.randomUUID().toString())
                        .put("userText", userText).put("provider", config.provider.name()).put("endpoint", config.endpoint).put("model", config.model)
                        .put("profileId", config.profileId)
                        .put("stage", "READY").put("rounds", 0).put("executedTools", 0).put("completedTools", 0)
                        .put("updatedAt", System.currentTimeMillis()).put("messages", new JSONArray()));
                LEASES.put(leaseKey(sessionId), next.lease);
                return next;
            } catch (JSONException invalid) { throw new IOException("恢复点格式无效。", invalid); }
        }
    }

    synchronized Snapshot claim(Snapshot selected) throws IOException {
        synchronized (LEASES) {
            Snapshot current = read(selected.sessionId);
            if (current == null || !current.data.toString().equals(selected.data.toString())) throw new IOException("恢复点已变化，请刷新后再继续。");
            LEASES.put(leaseKey(current.sessionId), current.lease);
            return current;
        }
    }

    synchronized Snapshot save(Snapshot previous, JSONArray history, String stage, String toolName, String toolId,
                               int rounds, int executed, int completed, String finalText) throws IOException {
        synchronized (LEASES) {
            try {
                if (!previous.lease.equals(LEASES.get(leaseKey(previous.sessionId)))) throw new IOException("任务已停止或恢复点已被放弃。");
                Snapshot current = read(previous.sessionId);
                if (current != null && !current.taskId.equals(previous.taskId) && current.executedTools > 0) {
                    throw new IOException("恢复点已被另一任务替换。");
                }
                JSONObject record = previous.copy();
                JSONArray selected = new JSONArray();
                boolean media = previous.mediaOmitted, context = previous.contextOmitted;
                for (int i = 0; i < history.length(); i++) {
                    JSONObject message = history.getJSONObject(i);
                    if ("system".equals(message.optString("role"))) { context = true; continue; }
                    if (message.has("_localImage") || message.has("_localDocumentCaption")) media = true;
                    selected.put(new JSONObject(message.toString()));
                }
                selected = LocalAgentImage.forStorage(selected);
                if (!record.has("baseMessages")) record.put("baseMessages", selected.length());
                // Opaque provider signatures may carry image-derived state; never persist them for image tasks.
                if (media) for (int i = 0; i < selected.length(); i++) {
                    JSONObject message = selected.getJSONObject(i);
                    message.remove("_localAnthropic"); message.remove("_localGemini"); message.remove("_localResponses");
                }
                record.put("messages", selected).put("mediaOmitted", media).put("contextOmitted", context)
                        .put("stage", stage).put("toolName", toolName).put("toolId", toolId)
                        .put("rounds", rounds).put("executedTools", executed).put("completedTools", completed)
                        .put("updatedAt", System.currentTimeMillis()).put("finalText", finalText);
                Snapshot next = new Snapshot(record);
                next.lease = previous.lease;
                byte[] encoded = codec.seal(record.toString().getBytes(StandardCharsets.UTF_8), previous.sessionId);
                if (encoded.length > MAX_BYTES) throw new IOException("恢复点内容过长，已停止执行。");
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建恢复点目录。");
                File temp = new File(directory, previous.sessionId + ".tmp");
                try {
                    try (FileOutputStream output = new FileOutputStream(temp)) { output.write(encoded); output.getFD().sync(); }
                    replacement.move(temp, file(previous.sessionId));
                } finally { Files.deleteIfExists(temp.toPath()); }
                return next;
            } catch (IOException error) { throw error; }
            catch (Exception invalid) { throw new IOException("任务恢复点未能安全保存，已停止执行。", invalid); }
        }
    }

    /** Complete missing tool replies without dispatching any of the interrupted batch. */
    static JSONArray resumeMessages(Snapshot snapshot) throws JSONException {
        JSONArray history = snapshot.messages();
        java.util.Set<String> answered = new java.util.HashSet<>();
        for (int i = 0; i < history.length(); i++) if ("tool".equals(history.getJSONObject(i).optString("role"))) answered.add(history.getJSONObject(i).optString("tool_call_id"));
        int originalLength = history.length();
        for (int i = 0; i < originalLength; i++) {
            JSONArray calls = history.getJSONObject(i).optJSONArray("tool_calls");
            if (calls == null) continue;
            for (int j = 0; j < calls.length(); j++) {
                JSONObject item = calls.getJSONObject(j);
                if (answered.contains(item.getString("id"))) continue;
                boolean unknown = snapshot.stage.equals("TOOL_RUNNING") && item.getString("id").equals(snapshot.data.optString("toolId"));
                history.put(new JSONObject().put("role", "tool").put("tool_call_id", item.getString("id"))
                        .put("_localCheckpointState", unknown ? "unknown" : "unstarted")
                        .put("content", unknown ? "[恢复记录] 工具曾启动但没有持久回执，实际结果未知。不得声称成功，不得再次执行该操作；请用户核对实际状态。"
                                : "[恢复记录] 此工具尚未执行，任务中断后未自动重放。"));
            }
        }
        history.put(new JSONObject().put("role", "user").put("content", "[用户手动继续本机任务] 请依据已有实际工具回执继续；已经执行或结果未知的操作不可重复。"
                + (snapshot.contextOmitted ? " 临时记忆及技能正文未保存，如任务需要其中的信息，请要求用户重新提供，不要猜测。" : "")));
        return history;
    }

    static boolean readOnly(String name) { return MikaTaskScope.tool(name) || name.equals("history_read") || name.equals("read_agent_readiness") || name.equals("read_device_status") || name.equals("read_performance_trend") || name.equals("read_clock") || name.equals("read_media_status") || name.equals("read_diagnostic_query") || name.equals("list_reminders") || name.equals("choose_document_folder") || name.equals("list_folder_entries") || name.equals("read_folder_text") || name.equals("search_folder_text") || name.equals("select_system_calendar") || name.equals("read_calendar_events") || name.equals("search_installed_apps") || name.equals("search_profile_apps") || name.equals("list_app_entries") || name.equals("read_app_status"); }
    static boolean readOnly(String name, JSONObject arguments) { return readOnly(name) || (name.equals("use_clock_tab") && arguments.optString("action").equals("list")); }
    static String operation(String name, JSONObject arguments) throws JSONException { return name + ":" + canonical(arguments); }
    private static String canonical(Object value) throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value; List<String> keys = new ArrayList<>();
            Iterator<?> iterator = object.keys(); while (iterator.hasNext()) keys.add((String) iterator.next()); Collections.sort(keys);
            StringBuilder out = new StringBuilder("{");
            for (String key : keys) { if (out.length() > 1) out.append(','); out.append(JSONObject.quote(key)).append(':').append(canonical(object.get(key))); }
            return out.append('}').toString();
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value; StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < array.length(); i++) { if (i > 0) out.append(','); out.append(canonical(array.get(i))); }
            return out.append(']').toString();
        }
        return value instanceof String ? JSONObject.quote((String) value) : String.valueOf(value);
    }

    private Snapshot read(String sessionId) throws IOException {
        File target = file(sessionId);
        if (!target.exists()) return null;
        try {
            return decode(readBytes(target), sessionId);
        } catch (Exception invalid) { throw new IOException("任务恢复点无法解密或已损坏，请放弃此恢复点；没有执行任何操作。", invalid); }
    }
    private Snapshot decode(byte[] bytes, String sessionId) throws Exception {
        Snapshot saved = new Snapshot(new JSONObject(new String(codec.open(bytes, sessionId), StandardCharsets.UTF_8)));
        if (!sessionId.equals(saved.sessionId)) throw new IOException("任务恢复点与当前对话不符。");
        return saved;
    }
    private static byte[] readBytes(File target) throws IOException {
        if (target.length() > MAX_BYTES) throw new IOException("任务恢复点过长，未读取内容。");
        return Files.readAllBytes(target.toPath());
    }
    private static String version(byte[] bytes) {
        try { return java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private File file(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,100}")) throw new IOException("本机对话标识无效。");
        return new File(directory, id + ".bin");
    }
    private String leaseKey(String id) { return directory.getAbsolutePath() + File.separator + id; }
    static byte[] encrypt(byte[] plain, SecretKey key, String id) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD((ALIAS + ":" + id).getBytes(StandardCharsets.UTF_8));
        byte[] body = cipher.doFinal(plain), iv = cipher.getIV(), result = new byte[1 + iv.length + body.length];
        result[0] = 1; System.arraycopy(iv, 0, result, 1, iv.length); System.arraycopy(body, 0, result, 13, body.length); return result;
    }
    static byte[] decrypt(byte[] data, SecretKey key, String id) throws GeneralSecurityException {
        if (data.length < 30 || data[0] != 1) throw new GeneralSecurityException("Invalid checkpoint envelope");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 1, 12));
        cipher.updateAAD((ALIAS + ":" + id).getBytes(StandardCharsets.UTF_8)); return cipher.doFinal(data, 13, data.length - 13);
    }
    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        SecretKey saved = (SecretKey) store.getKey(ALIAS, null); if (saved != null) return saved;
        if (!create) throw new GeneralSecurityException("Checkpoint key missing");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); return generator.generateKey();
    }
}
