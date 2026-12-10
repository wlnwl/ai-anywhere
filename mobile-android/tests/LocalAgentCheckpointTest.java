package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Uses real files and authenticated encryption; Android Keystore itself is covered on device. */
public final class LocalAgentCheckpointTest {
    private static int checks;
    static final LocalAgentRunner.Config CONFIG = new LocalAgentRunner.Config("https://fixture.invalid", "model", "fixture-secret");
    public static void main(String[] args) throws Exception {
        SecretKey secret = KeyGenerator.getInstance("AES").generateKey();
        LocalAgentCheckpoint.Codec codec = codec(secret);
        File folder = Files.createTempDirectory("local-agent-checkpoints-").toFile();
        try {
            LocalAgentCheckpoint store = new LocalAgentCheckpoint(folder, codec);
            JSONArray messages = new JSONArray().put(new JSONObject().put("role", "system").put("content", "temporary-private-memory"))
                    .put(new JSONObject().put("role", "user").put("content", "user question"));
            LocalAgentCheckpoint.Snapshot initial = store.begin("chat-one", "user question", CONFIG);
            initial = store.save(initial, messages, "READY", "", "", 1, 0, 0, "");
            check(store.load("chat-one") == null, "first network failure does not block ordinary draft retry");
            initial = store.save(initial, messages, "TOOL_RUNNING", "save_text_document", "call-one", 1, 1, 0, "");
            LocalAgentCheckpoint.Snapshot loaded = new LocalAgentCheckpoint(folder, codec).load("chat-one");
            check(loaded != null && loaded.stage.equals("TOOL_RUNNING") && loaded.completedTools == 0, "new process store sees durable before-tool marker");
            check(loaded.matches(CONFIG) && loaded.canResume(), "same model can manually resume");
            check(loaded.matches(new LocalAgentRunner.Config(CONFIG.endpoint, CONFIG.model, "rotated-key")), "credential rotation does not change task model identity");
            JSONObject oldData = loaded.copy();
            oldData.remove("profileId");
            LocalAgentCheckpoint.Snapshot oldTask = new LocalAgentCheckpoint.Snapshot(oldData);
            check(oldTask.matches(CONFIG.withProfile("legacy-model")), "pre-upgrade task can continue with the migrated credential");
            check(!oldTask.matches(CONFIG.withProfile("another-account")), "old checkpoint cannot switch to a newly added account with the same route");
            LocalAgentCheckpoint.Snapshot namedTask = store.begin("profile-test", "profile task", CONFIG.withProfile("work-account"));
            check(namedTask.matches(CONFIG.withProfile("work-account")) && !namedTask.matches(CONFIG.withProfile("personal-account")),
                    "same provider, address and model still require the original profile");
            check(!loaded.matches(new LocalAgentRunner.Config(CONFIG.endpoint, "other", CONFIG.apiKey)), "different model rejected");
            check(!loaded.matches(new LocalAgentRunner.Config("https://other.invalid", CONFIG.model, CONFIG.apiKey)), "different endpoint rejected");
            check(!loaded.matches(new LocalAgentRunner.Config(LocalAgentRunner.Provider.ANTHROPIC, "https://fixture.invalid", CONFIG.model, CONFIG.apiKey)), "different provider rejected");
            check(loaded.contextOmitted && !loaded.messages().toString().contains("temporary-private-memory"), "private system context omitted from encrypted task as well");
            String disk = new String(Files.readAllBytes(new File(folder, "chat-one.bin").toPath()), StandardCharsets.UTF_8);
            check(!disk.contains("user question") && !disk.contains("fixture-secret") && !disk.contains("save_text_document"), "actual disk has no plaintext task or key");
            String decrypted = new String(codec.open(Files.readAllBytes(new File(folder, "chat-one.bin").toPath()), "chat-one"), StandardCharsets.UTF_8);
            check(!decrypted.contains("apiKey") && !decrypted.contains("fixture-secret"), "checkpoint has no credential even after decrypt");
            check(loaded.notice().contains("未知") && loaded.notice().contains("临时记忆"), "unknown execution and missing context explained");
            check(!new File(folder, "chat-one.tmp").exists(), "atomic save cleans temporary file");
            byte[] cipher = Files.readAllBytes(new File(folder, "chat-one.bin").toPath());
            try { codec.open(cipher, "other-chat"); throw new AssertionError("AAD substitution accepted"); } catch (GeneralSecurityException expected) { checks++; }
            byte[] changed = cipher.clone(); changed[changed.length - 1] ^= 1;
            try { codec.open(changed, "chat-one"); throw new AssertionError("tampering accepted"); } catch (GeneralSecurityException expected) { checks++; }
            LocalAgentCheckpoint restarted = new LocalAgentCheckpoint(folder, codec);
            LocalAgentCheckpoint.Snapshot claimed = restarted.claim(loaded);
            try { store.save(initial, messages, "TOOL_DONE", "", "", 1, 1, 1, ""); throw new AssertionError("prior Activity worker overwrote claimed recovery"); } catch (IOException expected) { checks++; }
            restarted.discard("chat-one");
            try { restarted.save(claimed, messages, "TOOL_DONE", "", "", 1, 1, 1, ""); throw new AssertionError("abandoned task resurrected"); } catch (IOException expected) { checks++; }
            check(restarted.load("chat-one") == null, "discard removes record and revokes late worker writes");
            LocalAgentCheckpoint.Snapshot image = store.begin("image-chat", "look", CONFIG);
            JSONObject user = new JSONObject().put("role", "user").put("content", "look").put("_localImage", new JSONObject().put("data", "SECRET_IMAGE_BYTES"));
            JSONObject assistant = new JSONObject().put("role", "assistant").put("content", "x")
                    .put("_localGemini", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("thoughtSignature", "opaque-image-state"))));
            image = store.save(image, new JSONArray().put(user).put(assistant), "TOOL_DONE", "", "", 1, 1, 1, "");
            check(image.mediaOmitted && !image.canResume() && image.notice().contains("重新选择附件"), "interrupted media cannot silently become text-only task");
            check(!image.messages().toString().contains("SECRET_IMAGE_BYTES") && !image.messages().toString().contains("opaque-image-state"), "media and opaque provider state are absent from stored task");
            image = store.save(image, new JSONArray().put(user), "COMPLETE", "", "", 2, 1, 1, "finished result");
            check(image.canResume() && image.finalText().equals("finished result"), "complete image task can restore final local result");
            LocalAgentCheckpoint.Snapshot budget = store.begin("budget", "q", CONFIG);
            budget = store.save(budget, messages, "READY", "", "", LocalAgentRunner.MAX_ROUNDS, 1, 1, "");
            check(!budget.canResume(), "manual resume never resets total model round limit");
            check(LocalAgentCheckpoint.operation("save", new JSONObject("{\"b\":2,\"a\":1}"))
                    .equals(LocalAgentCheckpoint.operation("save", new JSONObject("{\"a\":1,\"b\":2}"))), "parameter order cannot evade operation duplicate detection");
            check(!LocalAgentCheckpoint.readOnly("save_text_document") && !LocalAgentCheckpoint.readOnly("new_future_tool"), "new or unknown tool defaults to side-effect classification");
            check(LocalAgentCheckpoint.readOnly("read_device_status"), "known reads may be requested again as fresh observations");
            check(LocalAgentCheckpoint.readOnly("search_installed_apps") && !LocalAgentCheckpoint.readOnly("open_app_package")
                    && !LocalAgentCheckpoint.readOnly("share_text_to_app"), "recovery may search again but must not replay app handoffs");
            check(LocalAgentCheckpoint.readOnly("search_profile_apps") && LocalAgentCheckpoint.readOnly("list_app_entries") && LocalAgentCheckpoint.readOnly("read_app_status") && !LocalAgentCheckpoint.readOnly("open_profile_app")
                    && !LocalAgentCheckpoint.readOnly("open_app_details"), "profile navigation and app settings are never replayed");
            check(LocalAgentCheckpoint.readOnly("use_clock_tab", new JSONObject().put("action", "list"))
                    && !LocalAgentCheckpoint.readOnly("use_clock_tab", new JSONObject().put("action", "alarms")), "clock list can refresh while navigation remains classified as an action");
            try { store.load("../escape"); throw new AssertionError("path traversal accepted"); } catch (IOException expected) { checks++; }
            Files.write(new File(folder, "corrupt.bin").toPath(), new byte[]{1, 2, 3});
            try { store.load("corrupt"); throw new AssertionError("corrupt record accepted"); } catch (IOException expected) { checks++; }
            check(new File(folder, "corrupt.bin").exists(), "load failure never silently overwrites existing record");
        } finally { for (File file : folder.listFiles()) Files.delete(file.toPath()); Files.delete(folder.toPath()); }
        System.out.println("LocalAgentCheckpointTest: " + checks + " checks passed (real files + AES-GCM; no Keystore simulation claim)");
    }
    static LocalAgentCheckpoint.Codec codec(SecretKey key) {
        return new LocalAgentCheckpoint.Codec() {
            public byte[] seal(byte[] plain, String id) throws Exception { return LocalAgentCheckpoint.encrypt(plain, key, id); }
            public byte[] open(byte[] encrypted, String id) throws Exception { return LocalAgentCheckpoint.decrypt(encrypted, key, id); }
        };
    }
    private static void check(boolean success, String message) { if (!success) throw new AssertionError(message); checks++; }
}
