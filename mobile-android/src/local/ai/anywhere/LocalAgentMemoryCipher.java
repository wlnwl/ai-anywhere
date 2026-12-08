package local.ai.anywhere;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Dedicated memory key, independent from model credentials and every external Mika credential. */
final class LocalAgentMemoryCipher implements LocalAgentMemory.Codec {
    private static final String ALIAS = "ai-anywhere.local-agent-private-memory.v1";
    private static final byte[] AAD = ALIAS.getBytes(StandardCharsets.UTF_8);
    private static final byte[] HEADER = "AAMEM1\n".getBytes(StandardCharsets.US_ASCII);
    @Override public byte[] encrypt(byte[] plain) throws IOException, GeneralSecurityException { return seal(plain, key(true)); }
    @Override public byte[] decrypt(byte[] encrypted) throws IOException, GeneralSecurityException { return open(encrypted, key(false)); }
    @Override public void clearKey() throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); store.deleteEntry(ALIAS);
    }
    static byte[] seal(byte[] plain, SecretKey key) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key); cipher.updateAAD(AAD);
        byte[] iv = cipher.getIV(), encrypted = cipher.doFinal(plain);
        if (iv.length != 12) throw new GeneralSecurityException("记忆加密参数无效");
        byte[] result = new byte[HEADER.length + iv.length + encrypted.length];
        System.arraycopy(HEADER, 0, result, 0, HEADER.length);
        System.arraycopy(iv, 0, result, HEADER.length, iv.length);
        System.arraycopy(encrypted, 0, result, HEADER.length + iv.length, encrypted.length);
        return result;
    }
    static byte[] open(byte[] encrypted, SecretKey key) throws GeneralSecurityException {
        if (encrypted == null || encrypted.length < HEADER.length + 12 + 16
                || !Arrays.equals(HEADER, Arrays.copyOf(encrypted, HEADER.length))) throw new GeneralSecurityException("记忆密文格式无效");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, encrypted, HEADER.length, 12));
        cipher.updateAAD(AAD);
        return cipher.doFinal(encrypted, HEADER.length + 12, encrypted.length - HEADER.length - 12);
    }
    private static SecretKey key(boolean create) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("记忆密钥不可用");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
