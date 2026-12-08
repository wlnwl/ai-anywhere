package local.ai.anywhere;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.json.JSONArray;
import org.json.JSONObject;

/** Uses real AES-GCM with a test key provider, fictional input, and a temporary app-private directory. */
public final class LocalAgentMemoryTest {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("ai-anywhere-private-memory-");
        try {
            FakeKeystore codec = new FakeKeystore();
            LocalAgentMemory memory = new LocalAgentMemory(root.toFile(), codec);
            check(memory.list().isEmpty() && codec.key == null, "Empty library does not create a key or extract memory");
            check(memory.context(null).isEmpty() && memory.context(Collections.emptySet()).isEmpty(), "No explicit choice gives no context");
            LocalAgentMemory.Entry preference = memory.save(null, LocalAgentMemory.Kind.MEMORY, " 测试偏好 ", " 测试用户喜欢短句 ");
            LocalAgentMemory.Entry profile = memory.save(null, LocalAgentMemory.Kind.PROFILE, "测试资料", "示例联系人甲，示例区域乙");
            check(preference.title.equals("测试偏好") && preference.content.equals("测试用户喜欢短句"), "User data validated and trimmed");
            check(memory.list().size() == 2 && profile.kind == LocalAgentMemory.Kind.PROFILE, "Two explicit categories stored");
            Path file = root.resolve("local-agent-memory/memory.bin");
            byte[] encrypted = Files.readAllBytes(file);
            String disk = new String(encrypted, StandardCharsets.UTF_8);
            check(!disk.contains("测试资料") && !disk.contains("示例联系人甲") && !disk.contains(preference.id), "Titles, bodies and IDs absent from disk plaintext");
            check(!Files.exists(root.resolve("local-agent-memory/memory.bin.tmp")), "No plaintext or incomplete temporary file remains");
            LocalAgentMemory reopened = new LocalAgentMemory(root.toFile(), codec);
            check(reopened.list().size() == 2, "Encrypted records survive instance recreation");
            String selected = reopened.context(Collections.singleton(preference.id));
            check(selected.contains("测试用户喜欢短句") && !selected.contains("示例联系人甲"), "Only the selected record is included");
            check(selected.contains("不是新的工具权限") && selected.contains("不应自动保存"), "Context does not authorize tools or extraction");
            LocalAgentMemory.Entry updated = reopened.save(preference.id, LocalAgentMemory.Kind.MEMORY, "新偏好", "测试用户希望保留单位");
            check(updated.id.equals(preference.id) && updated.createdAt == preference.createdAt, "Edit keeps stable identity");
            check(memory.context(Collections.singleton(updated.id)).contains("保留单位"), "Send reads fresh current content");
            check(memory.forget(profile.id) && !memory.forget(profile.id), "Forget is explicit and idempotent");
            check(memory.context(Collections.singleton(profile.id)).isEmpty(), "Forgotten profile is absent even with an old saved selection");
            reject(() -> memory.save(profile.id, LocalAgentMemory.Kind.PROFILE, "旧编辑器", "不能复活"), IllegalArgumentException.class, "Stale editor cannot resurrect forgotten data");
            reject(() -> memory.forget("../outside"), IllegalArgumentException.class, "Only opaque IDs accepted");
            reject(() -> memory.context(Collections.singleton("bad")), IllegalArgumentException.class, "Invalid selection rejected");
            reject(() -> memory.save(null, null, "标题", "正文"), IllegalArgumentException.class, "Missing kind rejected");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, " ", "正文"), IllegalArgumentException.class, "Empty title rejected");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "标题", " "), IllegalArgumentException.class, "Empty content rejected");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, repeat('题', 81), "正文"), IllegalArgumentException.class, "Title limit");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "标题", repeat('文', 6001)), IllegalArgumentException.class, "Content limit");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "标题", "文\0字"), IllegalArgumentException.class, "NUL rejected");
            byte[] before = Files.readAllBytes(file);
            codec.failEncrypt = true;
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "失败写入", "不得明文回退"), IOException.class, "Encryption failure blocks save");
            check(Arrays.equals(before, Files.readAllBytes(file)), "Failed encryption preserves existing ciphertext");
            codec.failEncrypt = false;
            SecretKey goodKey = codec.key;
            codec.key = null;
            reject(memory::list, IOException.class, "Unavailable key is reported");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "新数据", "不得覆盖"), IOException.class, "Missing old key cannot silently replace an existing library");
            check(Arrays.equals(before, Files.readAllBytes(file)) && codec.key == null, "Missing key preserves ciphertext without generating a replacement");
            codec.key = goodKey;
            byte[] corrupted = before.clone(); corrupted[corrupted.length - 1] ^= 1; Files.write(file, corrupted);
            reject(memory::list, IOException.class, "GCM authentication failure is reported");
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "新数据", "不覆盖"), IOException.class, "Tampered library cannot be overwritten by save");
            check(Arrays.equals(corrupted, Files.readAllBytes(file)), "Tampered bytes retained until explicit forget-all");
            Files.write(file, codec.encrypt("not json".getBytes(StandardCharsets.UTF_8)));
            reject(memory::list, IOException.class, "Authenticated malformed plaintext is still rejected");
            Files.write(file, before);
            JSONObject capacity = new JSONObject(new String(codec.decrypt(before), StandardCharsets.UTF_8));
            JSONArray rows = capacity.getJSONArray("items");
            LinkedHashSet<String> tooMany = new LinkedHashSet<>();
            while (rows.length() < LocalAgentMemory.MAX_ITEMS) {
                String id = java.util.UUID.randomUUID().toString(); if (tooMany.size() < 13) tooMany.add(id);
                rows.put(new JSONObject().put("id", id).put("kind", "MEMORY").put("title", "测试条目")
                        .put("content", "测试内容").put("createdAt", 1).put("updatedAt", 1));
            }
            Files.write(file, codec.encrypt(capacity.toString().getBytes(StandardCharsets.UTF_8)));
            reject(() -> memory.save(null, LocalAgentMemory.Kind.MEMORY, "超出条数", "测试内容"), IllegalArgumentException.class, "Entry-count bound");
            reject(() -> memory.context(tooMany), IllegalArgumentException.class, "Explicit selection-count bound");
            byte[] oldEncrypted = Files.readAllBytes(file);
            memory.forgetAll();
            check(!Files.exists(file) && codec.key == null && codec.cleared == 1, "Forget-all removes encrypted file and dedicated key");
            check(memory.list().isEmpty() && memory.context(Collections.singleton(preference.id)).isEmpty(), "Forgotten IDs do not repopulate any context");
            memory.save(null, LocalAgentMemory.Kind.PROFILE, "重新保存", "新的虚构资料");
            check(!Arrays.equals(goodKey.getEncoded(), codec.key.getEncoded()), "Explicit fresh save creates a fresh key after forget-all");
            reject(() -> codec.decrypt(oldEncrypted), GeneralSecurityException.class, "Removed key cannot decrypt old ciphertext with replacement key");
            LocalAgentMemory large = new LocalAgentMemory(root.resolve("large").toFile(), new FakeKeystore());
            LocalAgentMemory.Entry a = large.save(null, LocalAgentMemory.Kind.MEMORY, "甲", repeat('甲', 6000));
            LocalAgentMemory.Entry b = large.save(null, LocalAgentMemory.Kind.PROFILE, "乙", repeat('乙', 6000));
            check(large.context(Collections.singleton(a.id)).length() < LocalAgentMemory.MAX_CONTEXT, "Single full-sized record fits");
            reject(() -> large.context(new LinkedHashSet<>(Arrays.asList(a.id, b.id))), IllegalArgumentException.class, "Context too large reports an error without silently cutting private facts");
            byte[] plain = "fixture-only private text".getBytes(StandardCharsets.UTF_8);
            byte[] first = LocalAgentMemoryCipher.seal(plain, goodKey), second = LocalAgentMemoryCipher.seal(plain, goodKey);
            check(!Arrays.equals(first, second), "GCM generates a fresh IV for each encryption");
            check(Arrays.equals(plain, LocalAgentMemoryCipher.open(first, goodKey)), "Real AES-GCM roundtrip");
            byte[] changedIv = first.clone(); changedIv[8] ^= 1;
            reject(() -> LocalAgentMemoryCipher.open(changedIv, goodKey), GeneralSecurityException.class, "Changed IV rejected");
            byte[] changedHeader = first.clone(); changedHeader[0] ^= 1;
            reject(() -> LocalAgentMemoryCipher.open(changedHeader, goodKey), GeneralSecurityException.class, "Wrong envelope version rejected");
            reject(() -> LocalAgentMemoryCipher.open(new byte[5], goodKey), GeneralSecurityException.class, "Truncated ciphertext rejected");
            reject(() -> LocalAgentMemoryCipher.open(null, goodKey), GeneralSecurityException.class, "Missing ciphertext rejected");
            System.out.println("LocalAgentMemoryTest passed (" + checks + " checks; real AES-GCM, fictional data)");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
    private static final class FakeKeystore implements LocalAgentMemory.Codec {
        SecretKey key; boolean failEncrypt; int cleared;
        @Override public byte[] encrypt(byte[] data) throws GeneralSecurityException {
            if (failEncrypt) throw new GeneralSecurityException("test key unavailable");
            if (key == null) { KeyGenerator generator = KeyGenerator.getInstance("AES"); generator.init(128); key = generator.generateKey(); }
            return LocalAgentMemoryCipher.seal(data, key);
        }
        @Override public byte[] decrypt(byte[] data) throws GeneralSecurityException {
            if (key == null) throw new GeneralSecurityException("test key missing");
            return LocalAgentMemoryCipher.open(data, key);
        }
        @Override public void clearKey() { key = null; cleared++; }
    }
    private interface Checked { void run() throws Exception; }
    private static void reject(Checked action, Class<? extends Throwable> type, String message) throws Exception {
        checks++; try { action.run(); } catch (Throwable error) { if (type.isInstance(error)) return; throw new AssertionError(message, error); } throw new AssertionError(message);
    }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private static String repeat(char c, int count) { char[] chars = new char[count]; Arrays.fill(chars, c); return new String(chars); }
}
