package local.ai.anywhere;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
            searchAndSelection(root.resolve("search"));
            System.out.println("LocalAgentMemoryTest passed (" + checks + " checks; real AES-GCM, fictional data)");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
    private static void searchAndSelection(Path root) throws Exception {
        FakeKeystore codec = new FakeKeystore();
        LocalAgentMemory memory = new LocalAgentMemory(root.toFile(), codec);
        LocalAgentMemory.Entry food = memory.save(null, LocalAgentMemory.Kind.MEMORY, "午餐偏好", "虚构用户喜欢无辣清淡，常喝 Indigo Tea。",
                LocalAgentMemory.parseKeywords("，餐饮,清淡 INDIGO;餐饮 indigo"));
        LocalAgentMemory.Entry profile = memory.save(null, LocalAgentMemory.Kind.PROFILE, "虚构资料", "示例居住地位于河西。", LocalAgentMemory.parseKeywords("出行，常住地"));
        LocalAgentMemory.Entry tasks = memory.save(null, LocalAgentMemory.Kind.MEMORY, "工作偏好", "虚构用户偏好先给结论。", Collections.emptyList());
        List<LocalAgentMemory.Entry> entries = memory.list();
        Set<String> selected = new LinkedHashSet<>(Arrays.asList(food.id, profile.id));
        Set<String> selectedBefore = new LinkedHashSet<>(selected);
        Path file = root.resolve("local-agent-memory/memory.bin");
        byte[] encrypted = Files.readAllBytes(file);
        check(food.keywords.equals(Arrays.asList("餐饮", "清淡", "INDIGO")), "Tags split comma/whitespace and de-duplicate case-insensitively");
        check(LocalAgentMemory.parseKeywords(" , ； ").isEmpty(), "Optional empty tag delimiters mean no tags");
        check(new LocalAgentMemory(root.toFile(), codec).list().stream().filter(e -> e.id.equals(food.id)).findFirst().get().keywords.equals(food.keywords), "Tags survive encrypted storage reload");
        check(!new String(encrypted, StandardCharsets.UTF_8).contains("餐饮") && !new String(encrypted, StandardCharsets.UTF_8).contains("INDIGO"), "Tag plaintext is absent from stored file");
        check(LocalAgentMemory.filter(entries, "", null, selected, false).equals(entries), "Empty search restores all in original recent-update order");
        check(ids(LocalAgentMemory.filter(entries, "午餐", null, selected, false)).equals(Collections.singleton(food.id)), "Title substring search");
        check(ids(LocalAgentMemory.filter(entries, "无辣", null, selected, false)).equals(Collections.singleton(food.id)), "Chinese body substring search");
        check(ids(LocalAgentMemory.filter(entries, "iNdIgO tea", null, selected, false)).equals(Collections.singleton(food.id)), "Body search ignores English case and accepts multiple terms");
        check(ids(LocalAgentMemory.filter(entries, "午餐 tea", null, selected, false)).equals(Collections.singleton(food.id)), "All whitespace terms may match across title and body");
        check(ids(LocalAgentMemory.filter(entries, "餐饮 tea", null, selected, false)).equals(Collections.singleton(food.id)), "Local tags participate in search");
        check(LocalAgentMemory.filter(entries, "餐饮 河西", null, selected, false).isEmpty(), "Terms must all match the same entry");
        check(LocalAgentMemory.filter(entries, "no-such-fictional-record", null, selected, false).isEmpty(), "No matching entry does not fall back to every memory");
        check(ids(LocalAgentMemory.filter(entries, "", LocalAgentMemory.Kind.PROFILE, selected, false)).equals(Collections.singleton(profile.id)), "Profile type filter");
        check(ids(LocalAgentMemory.filter(entries, "", LocalAgentMemory.Kind.MEMORY, selected, false)).equals(new LinkedHashSet<>(Arrays.asList(food.id, tasks.id))), "Memory type filter");
        check(ids(LocalAgentMemory.filter(entries, "", null, selected, true)).equals(selected), "Only-selected uses exact IDs across types");
        check(ids(LocalAgentMemory.filter(entries, "常住地", LocalAgentMemory.Kind.PROFILE, selected, true)).equals(Collections.singleton(profile.id)), "Text, type and selected filters combine");
        check(LocalAgentMemory.filter(entries, "", null, Collections.emptySet(), true).isEmpty(), "Selected-only with no choice is empty");
        check(selected.equals(selectedBefore), "Changing search and filters never mutates current choice");
        check(Arrays.equals(encrypted, Files.readAllBytes(file)), "Search does not rewrite private storage or create an index");
        try (java.util.stream.Stream<Path> files = Files.list(file.getParent())) { check(files.count() == 1, "No plaintext index, search history or sidecar is written"); }
        Locale previous = Locale.getDefault();
        try { Locale.setDefault(new Locale("tr", "TR")); check(!LocalAgentMemory.filter(entries, "INDIGO", null, selected, false).isEmpty(), "Search lowercasing is stable across device locale"); }
        finally { Locale.setDefault(previous); }
        reject(() -> LocalAgentMemory.filter(entries, "", null, selected, false).clear(), UnsupportedOperationException.class, "Search results cannot mutate storage snapshot");
        reject(() -> food.keywords.add("mutate"), UnsupportedOperationException.class, "Tag lists are immutable");
        reject(() -> LocalAgentMemory.parseKeywords(repeat('签', 25)), IllegalArgumentException.class, "Per-tag limit");
        reject(() -> LocalAgentMemory.parseKeywords("1 2 3 4 5 6 7 8 9"), IllegalArgumentException.class, "Tag-count limit");
        reject(() -> LocalAgentMemory.parseKeywords("bad\0tag"), IllegalArgumentException.class, "Invalid tag character rejected");
        LocalAgentMemory.Entry updated = memory.save(food.id, food.kind, "午餐新偏好", "虚构用户现在喜欢面条。");
        check(updated.keywords.equals(food.keywords), "Legacy four-argument editor preserves existing tags");
        check(LocalAgentMemory.filter(memory.list(), "tea", null, selected, false).isEmpty(), "Edited body no longer matches old text after refresh");
        check(memory.context(selected).contains("喜欢面条") && !memory.context(selected).contains("Indigo Tea"), "Selected ID reads the edited current content at send time");
        memory.save(food.id, food.kind, updated.title, updated.content, Collections.emptyList());
        check(LocalAgentMemory.filter(memory.list(), "餐饮", null, selected, false).isEmpty(), "Explicitly clearing tags removes old tag search match");
        memory.forget(profile.id);
        check(ids(LocalAgentMemory.filter(memory.list(), "", null, selected, true)).equals(Collections.singleton(food.id)), "Deleted selected item is absent from refreshed selected results");
        check(!memory.context(selected).contains("河西"), "A deleted ID never sends stale private content");
        JSONObject legacy = new JSONObject(new String(codec.decrypt(Files.readAllBytes(file)), StandardCharsets.UTF_8));
        JSONArray rows = legacy.getJSONArray("items");
        for (int i = 0; i < rows.length(); i++) rows.getJSONObject(i).remove("keywords");
        Files.write(file, codec.encrypt(legacy.toString().getBytes(StandardCharsets.UTF_8)));
        check(memory.list().size() == 2 && memory.list().stream().allMatch(e -> e.keywords.isEmpty()), "Existing version-one encrypted files without tags remain readable");
        check(!LocalAgentMemory.filter(memory.list(), "面条", null, selected, false).isEmpty(), "Legacy records are searchable without migration or rewrite");
        memory.forgetAll();
        check(LocalAgentMemory.filter(memory.list(), "", null, selected, true).isEmpty(), "Forget-all leaves no search or selected cache after refresh");
    }
    private static Set<String> ids(List<LocalAgentMemory.Entry> entries) {
        Set<String> ids = new LinkedHashSet<>(); for (LocalAgentMemory.Entry entry : entries) ids.add(entry.id); return ids;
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
