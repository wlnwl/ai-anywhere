package local.ai.anywhere;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Only a user-pasted Mika token is stored, encrypted with this app's Android Keystore key. */
final class MikaCredentials {
    private static final String ALIAS = "ai-anywhere.mika-token.v1";
    private final SharedPreferences prefs;

    MikaCredentials(Context context) { prefs = context.getSharedPreferences("mika_app_control", Context.MODE_PRIVATE); }
    int port() { return prefs.getInt("port", MikaTaskApi.DEFAULT_PORT); }
    String packageName() { return prefs.getBoolean("development", false) ? "com.wangzan101.mika.dev" : "com.wangzan101.mika"; }

    String token() throws Exception {
        String saved = prefs.getString("token", "");
        if (saved.isEmpty()) return "";
        String[] pieces = saved.split(":", -1);
        if (pieces.length != 2) throw new GeneralSecurityException("Invalid saved token");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    void save(int port, String token, boolean development) throws Exception {
        new MikaTaskApi(port, token);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        String encrypted = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(cipher.doFinal(token.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!prefs.edit().putInt("port", port).putBoolean("development", development)
                .putString("token", encrypted).commit()) {
            throw new IOException("未能将 Mika 连接写入本机配置");
        }
    }

    void clear() throws Exception {
        // On immediate process termination the old ciphertext must not outlive its key.
        if (!prefs.edit().clear().commit()) throw new IOException("未能清除 Mika 本机连接配置");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        store.deleteEntry(ALIAS);
    }

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
