package local.ai.anywhere;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The complete model configuration is encrypted locally; the AES key never leaves Android Keystore. */
final class LocalAgentCredentials {
    private static final String ALIAS = "ai-anywhere.local-agent-model.v1";
    private static final byte[] AAD = ALIAS.getBytes(StandardCharsets.UTF_8);
    private final SharedPreferences prefs;

    LocalAgentCredentials(Context context) { prefs = context.getSharedPreferences("local_agent_model", Context.MODE_PRIVATE); }

    LocalAgentRunner.Config load() throws IOException, GeneralSecurityException {
        String saved = prefs.getString("configuration", "");
        if (saved.isEmpty()) return null;
        return open(saved, key(false));
    }

    void save(LocalAgentRunner.Config config) throws IOException, GeneralSecurityException {
        if (config == null) throw new IllegalArgumentException("请先填写模型配置。");
        String encrypted = seal(config, key(true));
        if (!prefs.edit().putString("configuration", encrypted).commit()) throw new IOException("模型配置未能保存。");
    }

    void clear() throws IOException, GeneralSecurityException {
        if (!prefs.edit().clear().commit()) throw new IOException("模型配置未能清除。");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        store.deleteEntry(ALIAS);
    }

    static String seal(LocalAgentRunner.Config config, SecretKey key) throws GeneralSecurityException {
        try {
            String plain = new JSONObject().put("provider", config.provider.name()).put("endpoint", config.endpoint)
                    .put("model", config.model).put("apiKey", config.apiKey).toString();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            cipher.updateAAD(AAD);
            return Base64.getEncoder().encodeToString(cipher.getIV()) + ":"
                    + Base64.getEncoder().encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (JSONException invalid) { throw new GeneralSecurityException("模型配置无法加密。"); }
    }

    static LocalAgentRunner.Config open(String encoded, SecretKey key) throws GeneralSecurityException {
        try {
            String[] pieces = encoded.split(":", -1);
            if (pieces.length != 2) throw new GeneralSecurityException("已保存的模型配置无效。");
            byte[] iv = Base64.getDecoder().decode(pieces[0]);
            if (iv.length != 12) throw new GeneralSecurityException("已保存的模型配置无效。");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            JSONObject plain = new JSONObject(new String(cipher.doFinal(Base64.getDecoder().decode(pieces[1])), StandardCharsets.UTF_8));
            LocalAgentRunner.Provider provider = LocalAgentRunner.Provider.valueOf(plain.optString("provider", "OPENAI_COMPATIBLE"));
            return new LocalAgentRunner.Config(provider, plain.getString("endpoint"), plain.getString("model"), plain.getString("apiKey"));
        } catch (JSONException | IllegalArgumentException invalid) { throw new GeneralSecurityException("已保存的模型配置无效，请重新填写。"); }
    }

    private static SecretKey key(boolean create) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("模型密钥已失效，请重新填写配置。");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
