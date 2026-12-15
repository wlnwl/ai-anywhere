package local.ai.anywhere;

import java.security.GeneralSecurityException;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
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
        profiles(generator, key, config);
        relaySelection(config);
        roles(key, config);
        roleMigrationAndInvalidData(key, config);
        System.out.println("LocalAgentCredentialsTest: " + checks + " checks passed (AES-GCM envelope; no Android Keystore claim)");
    }
    private static void relaySelection(LocalAgentRunner.Config original) throws Exception {
        MemoryPreferences prefs = new MemoryPreferences();
        TestKeys keys = new TestKeys();
        LocalAgentCredentials store = new LocalAgentCredentials(prefs, keys);
        String name = "电脑 · model";
        LocalAgentCredentials.Profile api = store.saveProfile(null, name, original, true);
        store.setVision(LocalAgentCredentials.VisionMode.PROFILE, api.id);
        LocalAgentRunner.Config pc = LocalAgentRunner.Config.forRelay(LocalAgentRunner.Provider.OPENAI_COMPATIBLE,
                "https://example.test", "pc-model:office", "model");
        int reads = keys.reads, writes = prefs.commits;
        LocalAgentCredentials.Snapshot first = store.selectRelay(pc, name);
        check(keys.reads == reads + 1 && prefs.commits == writes + 1, "one encrypted read and commit for a new choice");
        check(first.profiles.size() == 2 && first.active().name.equals(name + " 2"), "same display name never replaces the API profile");
        check(first.visionProfileId.equals(api.id) && first.vision() == first.active(), "computer sees images without erasing explicit vision");
        String id = first.activeId;
        store.selectRelay(pc, name);
        check(prefs.commits == writes + 1, "selecting the same relay model is a no-op");
        check(store.select(api.id).vision().id.equals(api.id), "returning to API restores assigned vision");
        reads = keys.reads;
        check(store.selectRelay(pc, "new display name").activeId.equals(id) && keys.reads == reads + 1,
                "select by origin, channel and model in a single read");
        LocalAgentRunner.Config other = LocalAgentRunner.Config.forRelay(pc.provider, "https://other.test", "pc-model:office", pc.model);
        prefs.failCommit = true;
        reject(IOException.class, () -> store.selectRelay(other, name), "failed save is not reported as selected");
        prefs.failCommit = false;
        check(store.snapshot().activeId.equals(id) && store.snapshot().profiles.size() == 2, "failed selection retains prior profile");
        LocalAgentCredentials.Snapshot next = store.selectRelay(other, name);
        check(!next.activeId.equals(id) && next.profiles.size() == 3, "different origins keep separate profiles");
        reject(IllegalArgumentException.class, () -> store.selectRelay(original, name), "API key cannot enter relay picker");
    }
    private static void profiles(KeyGenerator generator, SecretKey originalKey, LocalAgentRunner.Config original) throws Exception {
        MemoryPreferences prefs = new MemoryPreferences(); TestKeys keys = new TestKeys(); keys.value = originalKey;
        prefs.values.put("configuration", LocalAgentCredentials.seal(original, originalKey));
        LocalAgentCredentials store = new LocalAgentCredentials(prefs, keys);
        LocalAgentRunner.Config migrated = store.load();
        check(migrated.profileId.equals("legacy-model") && migrated.apiKey.equals(original.apiKey), "old single configuration transparently migrates to stable legacy identity");
        check(prefs.contains("profiles") && !prefs.contains("configuration") && prefs.commits == 1, "one preference commit installs collection and removes legacy envelope");
        check(store.snapshot().active().name.equals("原有模型") && store.snapshot().profiles.size() == 1, "migrated profile is named and selected");
        String encrypted = prefs.getString("profiles", "");
        check(!encrypted.contains("原有模型") && !encrypted.contains("legacy-model") && !encrypted.contains(original.apiKey) && !encrypted.contains(original.endpoint), "name, selected ID, model and key are encrypted together");
        check(store.load().profileId.equals(migrated.profileId) && prefs.getString("profiles", "").equals(encrypted) && prefs.commits == 1, "repeat loads do not duplicate or rewrite migration");
        LocalAgentCredentials recreated = new LocalAgentCredentials(prefs, keys);
        check(recreated.load().apiKey.equals(original.apiKey) && recreated.load().profileId.equals("legacy-model"), "selection and credential survive instance recreation");
        LocalAgentRunner.Config sameModelOtherAccount = new LocalAgentRunner.Config(original.provider, original.endpoint, original.model, "fictional-account-B-key");
        LocalAgentCredentials.Profile b = store.saveProfile(null, " Work ", sameModelOtherAccount, false);
        check(b.name.equals("Work") && !b.id.equals(migrated.profileId) && !b.id.isEmpty(), "new profile receives independent stable identity and trimmed name");
        check(store.load().profileId.equals("legacy-model") && store.load(b.id).apiKey.equals(sameModelOtherAccount.apiKey), "saving inactive profile does not change active key");
        check(!store.load(b.id).matchesSavedProfile(migrated.profileId) && !store.load(b.id).matchesSavedProfile(""), "same address/model account does not match old checkpoint identity");
        store.select(b.id);
        check(store.load().profileId.equals(b.id) && store.load().apiKey.equals(sameModelOtherAccount.apiKey), "explicit selection reads exactly the selected account key");
        check(migrated.apiKey.equals(original.apiKey) && migrated.profileId.equals("legacy-model"), "already captured running configuration is immutable after switching");
        reject(IllegalArgumentException.class, () -> store.save(migrated), "stale bound active config cannot overwrite another selected account");
        reject(IllegalArgumentException.class, () -> store.saveProfile(b.id, "Work", migrated, false), "a bound account cannot be written into a different profile ID");
        reject(IllegalArgumentException.class, () -> store.saveProfile(null, "work", original, true), "case-insensitive duplicate name is rejected without overwriting");
        reject(IllegalArgumentException.class, () -> store.saveProfile(null, " ", original, true), "empty profile name rejected");
        reject(IllegalArgumentException.class, () -> store.saveProfile(null, "bad\nname", original, true), "control character in profile name rejected");
        reject(IllegalArgumentException.class, () -> store.saveProfile(null, repeat('n', 41), original, true), "profile name bound enforced");
        LocalAgentRunner.Config rotated = new LocalAgentRunner.Config(original.endpoint, original.model, "fictional-account-B-rotated-key");
        store.save(rotated);
        check(store.load().profileId.equals(b.id) && store.load().apiKey.equals(rotated.apiKey), "legacy save updates only selected stable ID");
        check(store.load("legacy-model").apiKey.equals(original.apiKey), "rotating selected key never changes another same-service account");
        store.saveProfile("legacy-model", "原有模型已改名", new LocalAgentRunner.Config(original.endpoint, original.model, "fictional-account-A-rotated"), false);
        check(store.load().profileId.equals(b.id) && store.load().apiKey.equals(rotated.apiKey), "editing and renaming inactive profile leaves active config unchanged");
        LocalAgentRunner.Config responses = new LocalAgentRunner.Config(LocalAgentRunner.Provider.OPENAI_RESPONSES, "https://responses.invalid", "fixture", "fictional-response-key");
        LocalAgentCredentials.Profile c = store.saveProfile(null, "Responses", responses, false);
        store.delete("legacy-model");
        check(store.load().profileId.equals(b.id) && store.load("legacy-model") == null, "deleting inactive profile preserves active account");
        reject(IllegalArgumentException.class, () -> store.saveProfile("legacy-model", "恢复旧编辑", original, true), "deleted profile cannot be resurrected by stale editor");
        store.clear();
        check(store.load() == null && store.snapshot().profiles.size() == 1 && store.load(c.id).apiKey.equals(responses.apiKey), "clear removes only active profile and never chooses another account");
        check(keys.cleared == 0 && prefs.contains("profiles"), "deleting one account preserves the remaining encrypted credentials and key");
        store.clear();
        check(store.snapshot().profiles.size() == 1, "clear with no selection is a no-op for other saved profiles");
        reject(IllegalArgumentException.class, () -> store.select(b.id), "deleted ID cannot be selected");
        store.select(c.id);
        check(store.load().provider == LocalAgentRunner.Provider.OPENAI_RESPONSES && store.load().apiKey.equals(responses.apiKey), "switch across protocols preserves protocol/key association");
        store.delete(c.id);
        check(store.load() == null && !prefs.contains("profiles") && keys.value == null && keys.cleared == 1, "deleting last profile removes vault and dedicated encryption key");
        store.save(original);
        check(store.snapshot().profiles.size() == 1 && !store.load().profileId.isEmpty() && !store.load().profileId.equals("legacy-model") && keys.created == 1, "first legacy save after clear creates a fresh selected profile and key");
        String before = prefs.getString("profiles", "");
        prefs.failCommit = true;
        reject(IOException.class, () -> store.saveProfile(null, "保存失败", responses, true), "uncommitted new profile reports failure");
        check(prefs.getString("profiles", "").equals(before) && store.snapshot().profiles.size() == 1, "failed disk transaction preserves previous committed collection");
        prefs.failCommit = false;
        for (int i = 1; i < LocalAgentCredentials.MAX_PROFILES; i++) store.saveProfile(null, "模型 " + i, original, false);
        reject(IllegalArgumentException.class, () -> store.saveProfile(null, "超出数量", original, false), "bounded profile collection");
        check(store.snapshot().profiles.size() == LocalAgentCredentials.MAX_PROFILES, "capacity failure preserves every existing profile");
        reject(UnsupportedOperationException.class, () -> store.snapshot().profiles.clear(), "callers cannot mutate snapshot list");
        SecretKey correct = keys.value;
        keys.value = null; before = prefs.getString("profiles", "");
        reject(GeneralSecurityException.class, store::load, "missing existing key cannot load collection");
        reject(GeneralSecurityException.class, () -> store.save(original), "missing existing key does not silently overwrite profiles with a new key");
        check(keys.value == null && prefs.getString("profiles", "").equals(before), "missing key preserves original ciphertext");
        keys.value = correct;
        MemoryPreferences legacyPrefs = new MemoryPreferences(); TestKeys legacyKeys = new TestKeys(); legacyKeys.value = originalKey;
        String noProvider = new JSONObject().put("endpoint", original.endpoint).put("model", original.model).put("apiKey", original.apiKey).toString();
        String legacyCipher = legacyEnvelope(noProvider, originalKey); legacyPrefs.values.put("configuration", legacyCipher);
        LocalAgentCredentials old = new LocalAgentCredentials(legacyPrefs, legacyKeys);
        legacyPrefs.failCommit = true;
        reject(IOException.class, old::load, "migration commit failure is surfaced");
        check(legacyPrefs.getString("configuration", "").equals(legacyCipher) && !legacyPrefs.contains("profiles"), "failed migration keeps the original envelope");
        legacyPrefs.failCommit = false;
        check(old.load().provider == LocalAgentRunner.Provider.OPENAI_COMPATIBLE && old.load().profileId.equals("legacy-model"), "pre-provider configuration also migrates once with legacy identity");
        legacyPrefs.values.put("profiles", "corrupt"); legacyPrefs.values.put("configuration", legacyCipher);
        reject(GeneralSecurityException.class, old::load, "corrupt collection never silently falls back to stale legacy credentials");
        check(legacyPrefs.getString("profiles", "").equals("corrupt") && legacyPrefs.getString("configuration", "").equals(legacyCipher), "read failure leaves both stored records untouched");
        LocalAgentCredentials.Snapshot snapshot = store.snapshot();
        String sealed = LocalAgentCredentials.sealProfiles(snapshot, correct);
        String[] split = sealed.split(":"); byte[] changed = Base64.getDecoder().decode(split[1]); changed[changed.length-1] ^= 1;
        reject(GeneralSecurityException.class, () -> LocalAgentCredentials.openProfiles(split[0]+":"+Base64.getEncoder().encodeToString(changed), correct), "collection GCM authentication detects tampering");
        JSONObject malformed = new JSONObject().put("version", 2).put("active", "unknown").put("profiles", new org.json.JSONArray());
        reject(GeneralSecurityException.class, () -> LocalAgentCredentials.openProfiles(legacyEnvelope(malformed.toString(), correct), correct), "active ID must belong to the encrypted collection");
        malformed.put("version", 99);
        reject(GeneralSecurityException.class, () -> LocalAgentCredentials.openProfiles(legacyEnvelope(malformed.toString(), correct), correct), "future unknown schema is rejected without repair or overwrite");
    }
    private static final class TestKeys implements LocalAgentCredentials.Keys {
        int reads;
        SecretKey value; int created, cleared;
        public SecretKey get(boolean create) throws GeneralSecurityException {
            if (!create) reads++;
            if (value == null && create) { KeyGenerator generator = KeyGenerator.getInstance("AES"); generator.init(256); value=generator.generateKey(); created++; }
            if (value == null) throw new GeneralSecurityException("fixture key missing"); return value;
        }
        public void clear() { value=null;cleared++; }
    }

    private static void roles(SecretKey key, LocalAgentRunner.Config original) throws Exception {
        LocalAgentCredentials.Profile pc = new LocalAgentCredentials.Profile("pc", "desktop", LocalAgentRunner.Config.forRelay(
                LocalAgentRunner.Provider.OPENAI_COMPATIBLE, "https://example.test", "pc-model:my-computer", "test-model"));
        LocalAgentCredentials.Profile api = new LocalAgentCredentials.Profile("api", "api", original);
        java.util.List<LocalAgentCredentials.Profile> profiles = java.util.Arrays.asList(pc, api);
        check(new LocalAgentCredentials.Snapshot(profiles, pc.id, LocalAgentCredentials.VisionMode.PROFILE, api.id).vision() == pc,
                "explicitly chosen computer receives its own attachments even with a saved API vision profile");
        check(new LocalAgentCredentials.Snapshot(profiles, pc.id, LocalAgentCredentials.VisionMode.OFF, "").vision() == null,
                "explicitly disabling images still prevents sending them to a computer");
        MemoryPreferences prefs = new MemoryPreferences(); TestKeys keys = new TestKeys(); keys.value = key;
        LocalAgentCredentials store = new LocalAgentCredentials(prefs, keys);
        check(store.snapshot().visionMode == LocalAgentCredentials.VisionMode.FOLLOW_MAIN && store.loadVision() == null, "new empty store defaults to follow main with no selected model");
        LocalAgentCredentials.Profile main = store.saveProfile(null, "Main", original, true);
        LocalAgentRunner.Config another = new LocalAgentRunner.Config(original.provider, original.endpoint, original.model, "another-account-key");
        LocalAgentCredentials.Profile vision = store.saveProfile(null, "Vision", another, false);
        LocalAgentCredentials.Profile unused = store.saveProfile(null, "Unused", original, false);
        check(store.loadVision().profileId.equals(main.id), "old-style saving follows selected main by default");
        int writes = prefs.commits;
        store.setVision(LocalAgentCredentials.VisionMode.PROFILE, vision.id);
        check(prefs.commits == writes + 1 && prefs.values.size() == 1, "vision plus accounts stored in one preference commit and one encrypted field");
        String encrypted = prefs.getString("profiles", ""); JSONObject plain = plaintext(encrypted, key);
        check(plain.getInt("version") == 3 && plain.getJSONObject("vision").getString("mode").equals("PROFILE")
                && plain.getJSONObject("vision").getString("profileId").equals(vision.id), "typed encrypted role schema");
        check(!encrypted.contains(vision.id) && !encrypted.contains("PROFILE") && !encrypted.contains(another.apiKey), "no plaintext role or credentials");
        check(store.load().profileId.equals(main.id) && store.loadVision().profileId.equals(vision.id) && store.loadVision().apiKey.equals(another.apiKey), "vision never changes main or same-model account key");
        LocalAgentCredentials.Snapshot assigned = store.snapshot();
        LocalAgentCredentials recreated = new LocalAgentCredentials(prefs, keys);
        check(recreated.snapshot().visionMode == LocalAgentCredentials.VisionMode.PROFILE
                && recreated.loadVision().profileId.equals(vision.id), "explicit role survives recreation");
        check(!assigned.active().config.matchesSavedProfile(vision.id) && !assigned.active().config.matchesSavedProfile(unused.id),
                "assigning vision does not let current main match another profile's checkpoint identity");

        store.select(unused.id);
        check(store.load().profileId.equals(unused.id) && store.loadVision().profileId.equals(vision.id), "main selection preserves independently assigned vision");
        store.saveProfile(vision.id, "Vision renamed", new LocalAgentRunner.Config(original.endpoint, original.model, "rotated-vision-key"), false);
        check(store.loadVision().profileId.equals(vision.id) && store.loadVision().apiKey.equals("rotated-vision-key") && store.load().profileId.equals(unused.id), "rename/key edit preserves role identity and main");
        check(assigned.vision().config.apiKey.equals(another.apiKey), "captured running config remains immutable");
        store.setVision(LocalAgentCredentials.VisionMode.FOLLOW_MAIN, "");
        check(store.loadVision().profileId.equals(unused.id), "explicit follow resolves current main");
        store.select(main.id);
        check(store.loadVision().profileId.equals(main.id), "follow tracks later main change");
        writes = prefs.commits;
        store.setRoles(unused.id, LocalAgentCredentials.VisionMode.PROFILE, vision.id);
        check(prefs.commits == writes + 1 && store.load().profileId.equals(unused.id) && store.loadVision().profileId.equals(vision.id), "changing two roles is one atomic commit");
        writes = prefs.commits;
        store.setRoles(unused.id, LocalAgentCredentials.VisionMode.PROFILE, vision.id);
        check(prefs.commits == writes, "unchanged assignment is not rewritten");
        store.setRoles("", LocalAgentCredentials.VisionMode.PROFILE, vision.id);
        check(store.load() == null && store.loadVision().profileId.equals(vision.id), "vision role can exist without a main model");
        store.select(main.id); store.delete(main.id);
        check(store.load() == null && store.loadVision().profileId.equals(vision.id), "deleting main does not fall back and independent vision stays usable");
        store.select(unused.id);
        writes = prefs.commits; store.delete(vision.id);
        check(prefs.commits == writes + 1 && store.snapshot().visionMode == LocalAgentCredentials.VisionMode.OFF
                && store.snapshot().visionProfileId.isEmpty() && store.loadVision() == null, "deleting assigned vision turns it off in the same commit");
        check(store.load().profileId.equals(unused.id) && !store.load().matchesSavedProfile(vision.id), "deleted visual account never routes to remaining same-service model");
        check(new LocalAgentCredentials(prefs, keys).loadVision() == null, "deleted vision stays off after restart");
        LocalAgentCredentials.Profile replacement = store.saveProfile(null, "Replacement", another, false);
        check(store.loadVision() == null, "adding a new account does not silently enable images");
        store.delete(replacement.id); store.delete(unused.id);
        check(store.snapshot().profiles.isEmpty() && store.load() == null && store.loadVision() == null
                && store.snapshot().visionMode == LocalAgentCredentials.VisionMode.OFF, "deleting last profile preserves explicit OFF");
        check(prefs.contains("profiles") && keys.value != null && plaintext(prefs.getString("profiles", ""), key).getJSONArray("profiles").length() == 0,
                "empty OFF preference remains encrypted without account credentials");
        store = new LocalAgentCredentials(prefs, keys); store.save(original);
        check(store.load() != null && store.loadVision() == null, "new main after empty OFF restart does not receive images");
        store.setVision(LocalAgentCredentials.VisionMode.PROFILE, store.load().profileId);
        store.clear();
        check(store.snapshot().profiles.isEmpty() && store.snapshot().visionMode == LocalAgentCredentials.VisionMode.OFF, "clear of final profile shared by both roles disables images");
        store.setVision(LocalAgentCredentials.VisionMode.FOLLOW_MAIN, "");
        check(!prefs.contains("profiles") && keys.value == null && keys.cleared == 1, "returning empty roles to default deletes vault and dedicated key");
        store.setVision(LocalAgentCredentials.VisionMode.OFF, "");
        check(store.snapshot().visionMode == LocalAgentCredentials.VisionMode.OFF && store.snapshot().profiles.isEmpty(), "OFF can be configured before adding any model");
    }

    private static void roleMigrationAndInvalidData(SecretKey key, LocalAgentRunner.Config original) throws Exception {
        JSONObject config = new JSONObject().put("provider", original.provider.name()).put("endpoint", original.endpoint).put("model", original.model).put("apiKey", original.apiKey);
        JSONObject row = new JSONObject().put("id", "legacy-model").put("name", "Old model").put("config", config);
        JSONObject v2 = new JSONObject().put("version", 2).put("active", "legacy-model").put("profiles", new org.json.JSONArray().put(row));
        MemoryPreferences prefs = new MemoryPreferences(); TestKeys keys = new TestKeys(); keys.value = key;
        String oldCipher = legacyEnvelope(v2.toString(), key); prefs.values.put("profiles", oldCipher);
        LocalAgentCredentials store = new LocalAgentCredentials(prefs, keys);
        check(store.snapshot().visionMode == LocalAgentCredentials.VisionMode.FOLLOW_MAIN && store.loadVision().profileId.equals("legacy-model"), "v2 collection defaults to follow main");
        check(prefs.commits == 0 && prefs.getString("profiles", "").equals(oldCipher), "reading legacy roles does not rewrite valid v2 data");
        check(store.load().matchesSavedProfile(original.profileId), "pre-profile checkpoint retains legacy main identity compatibility");
        store.setVision(LocalAgentCredentials.VisionMode.OFF, "");
        check(prefs.commits == 1 && plaintext(prefs.getString("profiles", ""), key).getInt("version") == 3, "first role change upgrades v2 in same commit");
        check(new LocalAgentCredentials(prefs, keys).loadVision() == null, "v3 off persists after migration");
        String before = prefs.getString("profiles", ""); int writes = prefs.commits;
        reject(IllegalArgumentException.class, () -> store.setVision(null, ""), "null mode rejected");
        reject(IllegalArgumentException.class, () -> store.setVision(LocalAgentCredentials.VisionMode.PROFILE, "deleted"), "missing visual profile rejected");
        reject(IllegalArgumentException.class, () -> store.setVision(LocalAgentCredentials.VisionMode.PROFILE, ""), "explicit profile cannot be empty");
        reject(IllegalArgumentException.class, () -> store.setVision(LocalAgentCredentials.VisionMode.OFF, "legacy-model"), "OFF cannot retain a hidden target");
        reject(IllegalArgumentException.class, () -> store.setVision(LocalAgentCredentials.VisionMode.FOLLOW_MAIN, "legacy-model"), "FOLLOW cannot carry another target");
        reject(IllegalArgumentException.class, () -> store.setRoles("deleted", LocalAgentCredentials.VisionMode.OFF, ""), "invalid main assignment rejected");
        check(prefs.commits == writes && prefs.getString("profiles", "").equals(before), "invalid assignments do not replace encrypted state");
        prefs.failCommit = true;
        reject(IOException.class, () -> store.setRoles("", LocalAgentCredentials.VisionMode.PROFILE, "legacy-model"), "role commit failure surfaced");
        check(prefs.getString("profiles", "").equals(before) && store.load().profileId.equals("legacy-model") && store.loadVision() == null, "failed role commit preserves committed main/off configuration");
        prefs.failCommit = false;
        MemoryPreferences v1prefs = new MemoryPreferences(); TestKeys v1keys = new TestKeys(); v1keys.value = key;
        v1prefs.values.put("configuration", LocalAgentCredentials.seal(original, key));
        LocalAgentCredentials v1 = new LocalAgentCredentials(v1prefs, v1keys);
        check(v1.loadVision().profileId.equals("legacy-model") && v1.snapshot().visionMode == LocalAgentCredentials.VisionMode.FOLLOW_MAIN,
                "single-config v1 also follows main");
        check(v1prefs.commits == 1 && !v1prefs.contains("configuration") && plaintext(v1prefs.getString("profiles", ""), key).getInt("version") == 3,
                "v1 migration saves role and profiles together once");

        JSONObject valid = plaintext(before, key);
        Object[] malformedRoles = {JSONObject.NULL, "OFF", new JSONObject(), new JSONObject().put("mode", "AUTO").put("profileId", ""),
                new JSONObject().put("mode", true).put("profileId", ""), new JSONObject().put("mode", "PROFILE").put("profileId", "deleted"),
                new JSONObject().put("mode", "PROFILE").put("profileId", JSONObject.NULL),
                new JSONObject().put("mode", "OFF").put("profileId", "legacy-model"),
                new JSONObject().put("mode", "FOLLOW_MAIN").put("profileId", "legacy-model")};
        for (Object value : malformedRoles) {
            MemoryPreferences invalidPrefs = new MemoryPreferences(); TestKeys invalidKeys = new TestKeys(); invalidKeys.value = key;
            String encrypted = legacyEnvelope(new JSONObject(valid.toString()).put("vision", value).toString(), key);
            invalidPrefs.values.put("profiles", encrypted); LocalAgentCredentials invalid = new LocalAgentCredentials(invalidPrefs, invalidKeys);
            reject(GeneralSecurityException.class, invalid::loadVision, "malformed v3 role rejected");
            reject(GeneralSecurityException.class, () -> invalid.save(original), "saving over malformed role must not reset it to follow main");
            reject(GeneralSecurityException.class, () -> invalid.setVision(LocalAgentCredentials.VisionMode.OFF, ""), "role edit cannot repair corrupt ciphertext implicitly");
            check(invalidPrefs.commits == 0 && invalidPrefs.getString("profiles", "").equals(encrypted), "malformed encrypted role preserved");
        }
        JSONObject missing = new JSONObject(valid.toString()); missing.remove("vision");
        reject(GeneralSecurityException.class, () -> LocalAgentCredentials.openProfiles(legacyEnvelope(missing.toString(), key), key), "v3 missing roles is corruption, not v2 default");
        reject(GeneralSecurityException.class, () -> LocalAgentCredentials.openProfiles(legacyEnvelope(new JSONObject(valid.toString()).put("version", "3").toString(), key), key), "schema version numeric type is strict");
        reject(GeneralSecurityException.class, () -> LocalAgentCredentials.openProfiles(legacyEnvelope(new JSONObject(valid.toString()).put("active", JSONObject.NULL).toString(), key), key), "main ID must remain a string");
    }

    private static JSONObject plaintext(String encoded, SecretKey key) throws Exception {
        String[] pieces = encoded.split(":", -1); Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.getDecoder().decode(pieces[0])));
        cipher.updateAAD("ai-anywhere.local-agent-model.v1".getBytes(StandardCharsets.UTF_8));
        return new JSONObject(new String(cipher.doFinal(Base64.getDecoder().decode(pieces[1])), StandardCharsets.UTF_8));
    }
    private static final class MemoryPreferences implements SharedPreferences {
        final Map<String,Object> values=new HashMap<>(); boolean failCommit; int commits;
        public Map<String,?> getAll(){return new HashMap<>(values);}
        public String getString(String key,String fallback){return values.containsKey(key)?(String)values.get(key):fallback;}
        public Set<String> getStringSet(String key,Set<String> fallback){return fallback;}
        public int getInt(String key,int fallback){return fallback;}
        public long getLong(String key,long fallback){return fallback;}
        public float getFloat(String key,float fallback){return fallback;}
        public boolean getBoolean(String key,boolean fallback){return fallback;}
        public boolean contains(String key){return values.containsKey(key);}
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener){}
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener){}
        public Editor edit(){return new Editor(){
            final Map<String,Object> writes=new HashMap<>();final Set<String> deleted=new HashSet<>();boolean clear;
            public Editor putString(String key,String value){writes.put(key,value);return this;}
            public Editor putStringSet(String key,Set<String> value){writes.put(key,value);return this;}
            public Editor putInt(String key,int value){writes.put(key,value);return this;}
            public Editor putLong(String key,long value){writes.put(key,value);return this;}
            public Editor putFloat(String key,float value){writes.put(key,value);return this;}
            public Editor putBoolean(String key,boolean value){writes.put(key,value);return this;}
            public Editor remove(String key){deleted.add(key);return this;}
            public Editor clear(){clear=true;return this;}
            public boolean commit(){if(failCommit)return false;if(clear)values.clear();for(String key:deleted)values.remove(key);values.putAll(writes);commits++;return true;}
            public void apply(){commit();}
        };}
    }
    private interface Action { void run() throws Exception; }
    private static void reject(Class<?> expected,Action action,String description) throws Exception {
        try { action.run(); } catch (Exception error) { check(expected.isInstance(error),description);return; }
        throw new AssertionError(description);
    }
    private static String repeat(char value,int count){char[] chars=new char[count];java.util.Arrays.fill(chars,value);return new String(chars);}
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
