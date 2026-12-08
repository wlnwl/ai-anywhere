package local.ai.anywhere;

import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.Cipher;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Tests the exact persisted AES-GCM envelope; Android Keystore ownership is verified on Android. */
public final class LocalAgentCredentialsTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES"); generator.init(256);
        SecretKey key = generator.generateKey();
        LocalAgentRunner.Config config = new LocalAgentRunner.Config("https://fixture.invalid/v1", "中文-model", "fixture-secret-key");
        String first = LocalAgentCredentials.seal(config, key), second = LocalAgentCredentials.seal(config, key);
        check(!first.equals(second), "each save has a fresh GCM nonce");
        check(!first.contains(config.apiKey) && !first.contains(config.model) && !first.contains("fixture.invalid"), "whole configuration encrypted");
        LocalAgentRunner.Config restored = LocalAgentCredentials.open(first, key);
        check(restored.endpoint.equals(config.endpoint) && restored.model.equals(config.model) && restored.apiKey.equals(config.apiKey), "actual encryption round trip preserves Unicode and key");
        String[] parts = first.split(":"); byte[] ciphertext = Base64.getDecoder().decode(parts[1]); ciphertext[ciphertext.length - 1] ^= 1;
        rejects(parts[0] + ":" + Base64.getEncoder().encodeToString(ciphertext), key);
        rejects(first, generator.generateKey());
        rejects("invalid", key); rejects("bad:bad", key);
        LocalAgentRunner.Config nativeConfig = new LocalAgentRunner.Config(LocalAgentRunner.Provider.ANTHROPIC, "https://native.invalid", "claude", "native-key");
        LocalAgentRunner.Config nativeRestored = LocalAgentCredentials.open(LocalAgentCredentials.seal(nativeConfig, key), key);
        check(nativeRestored.provider == LocalAgentRunner.Provider.ANTHROPIC && nativeRestored.endpoint.equals(nativeConfig.endpoint), "native provider explicitly persists in encrypted configuration");
        LocalAgentRunner.Config gemini = new LocalAgentRunner.Config(LocalAgentRunner.Provider.GEMINI, "https://gemini.invalid", "gemini-fixture", "google-key");
        LocalAgentRunner.Config restoredGemini = LocalAgentCredentials.open(LocalAgentCredentials.seal(gemini, key), key);
        check(restoredGemini.provider == LocalAgentRunner.Provider.GEMINI && restoredGemini.endpoint.equals(gemini.endpoint) && restoredGemini.apiKey.equals(gemini.apiKey), "Gemini typed provider and native endpoint persist encrypted");
        LocalAgentRunner.Config responses = new LocalAgentRunner.Config(LocalAgentRunner.Provider.OPENAI_RESPONSES, "https://responses.invalid", "responses-model", "responses-key");
        check(LocalAgentCredentials.open(LocalAgentCredentials.seal(responses, key), key).provider == LocalAgentRunner.Provider.OPENAI_RESPONSES, "Responses explicit provider persists encrypted");
        String legacy = new JSONObject().put("endpoint", config.endpoint).put("model", config.model).put("apiKey", config.apiKey).toString();
        LocalAgentRunner.Config migrated = LocalAgentCredentials.open(legacyEnvelope(legacy, key), key);
        check(migrated.provider == LocalAgentRunner.Provider.OPENAI_COMPATIBLE && migrated.apiKey.equals(config.apiKey), "pre-provider encrypted record remains OpenAI compatible");
        rejects(legacyEnvelope(new JSONObject(legacy).put("provider", "GUESS_FROM_FAILURE").toString(), key), key);
        System.out.println("LocalAgentCredentialsTest: " + checks + " checks passed (AES-GCM envelope; no Android Keystore claim)");
    }
    private static String legacyEnvelope(String text, SecretKey key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD("ai-anywhere.local-agent-model.v1".getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(cipher.getIV()) + ":" + Base64.getEncoder().encodeToString(cipher.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    }
    private static void rejects(String encrypted, SecretKey key) throws Exception {
        try { LocalAgentCredentials.open(encrypted, key); throw new AssertionError("Tampered configuration accepted"); }
        catch (GeneralSecurityException expected) { checks++; }
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
}
