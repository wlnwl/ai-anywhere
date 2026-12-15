package local.ai.anywhere;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The complete model configuration is encrypted locally; the AES key never leaves Android Keystore. */
final class LocalAgentCredentials {
    static final String LEGACY_PROFILE_ID = LocalAgentRunner.Config.LEGACY_PROFILE_ID;
    static final int MAX_PROFILES = 16, MAX_NAME = 40;
    private static final String ALIAS = "ai-anywhere.local-agent-model.v1";
    private static final byte[] AAD = ALIAS.getBytes(StandardCharsets.UTF_8);
    private static final Object LOCK = new Object();
    private final SharedPreferences prefs;
    private final Keys keys;
    interface Keys {
        SecretKey get(boolean create) throws IOException, GeneralSecurityException;
        void clear() throws IOException, GeneralSecurityException;
    }
    enum VisionMode { FOLLOW_MAIN, PROFILE, OFF }
    static final class Profile {
        final String id, name;
        final LocalAgentRunner.Config config;
        Profile(String id, String name, LocalAgentRunner.Config config) {
            this.id = id; this.name = name; this.config = config.withProfile(id);
        }
    }
    static final class Snapshot {
        final List<Profile> profiles;
        final String activeId;
        final VisionMode visionMode;
        final String visionProfileId;
        Snapshot(List<Profile> profiles, String activeId) {
            this(profiles, activeId, VisionMode.FOLLOW_MAIN, "");
        }
        Snapshot(List<Profile> profiles, String activeId, VisionMode visionMode, String visionProfileId) {
            this.profiles = Collections.unmodifiableList(new ArrayList<>(profiles)); this.activeId = activeId;
            if (activeId == null || !activeId.isEmpty() && find(activeId) == null) throw new IllegalArgumentException("主模型配置已不存在。");
            if (visionMode == null || visionProfileId == null
                    || (visionMode == VisionMode.PROFILE ? find(visionProfileId) == null : !visionProfileId.isEmpty()))
                throw new IllegalArgumentException("请选择现存的视觉模型配置，或选择跟随主模型、关闭图片。");
            this.visionMode = visionMode; this.visionProfileId = visionProfileId;
        }
        Profile active() { return find(activeId); }
        Profile find(String id) { for (Profile p : profiles) if (p.id.equals(id)) return p; return null; }
        Profile vision() {
            if (visionMode == VisionMode.OFF) return null;
            Profile main = active();
            if (visionMode == VisionMode.FOLLOW_MAIN || main != null && main.config.isComputerModel()) return main;
            return find(visionProfileId);
        }
    }

    LocalAgentCredentials(Context context) {
        this(context.getSharedPreferences("local_agent_model", Context.MODE_PRIVATE), new Keys() {
            public SecretKey get(boolean create) throws IOException, GeneralSecurityException { return key(create); }
            public void clear() throws IOException, GeneralSecurityException {
                KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); store.deleteEntry(ALIAS);
            }
        });
    }
    /** Test seam uses the same atomic preference transaction and real encryption methods. */
    LocalAgentCredentials(SharedPreferences prefs, Keys keys) { this.prefs = prefs; this.keys = keys; }

    LocalAgentRunner.Config load() throws IOException, GeneralSecurityException {
        synchronized (LOCK) { Profile active = read().active(); return active == null ? null : active.config; }
    }
    Snapshot snapshot() throws IOException, GeneralSecurityException { synchronized (LOCK) { return read(); } }
    LocalAgentRunner.Config load(String id) throws IOException, GeneralSecurityException {
        synchronized (LOCK) { Profile found = read().find(id); return found == null ? null : found.config; }
    }
    LocalAgentRunner.Config loadVision() throws IOException, GeneralSecurityException {
        synchronized (LOCK) { Profile vision = read().vision(); return vision == null ? null : vision.config; }
    }
    void setVision(VisionMode mode, String profileId) throws IOException, GeneralSecurityException {
        synchronized (LOCK) { Snapshot old = read(); setRoles(old, old.activeId, mode, profileId); }
    }
    /** Main and vision assignments are committed with the encrypted profile collection in one transaction. */
    void setRoles(String activeId, VisionMode mode, String visionProfileId) throws IOException, GeneralSecurityException {
        synchronized (LOCK) { setRoles(read(), activeId, mode, visionProfileId); }
    }
    private void setRoles(Snapshot old, String activeId, VisionMode mode, String visionProfileId) throws IOException, GeneralSecurityException {
        Snapshot next = new Snapshot(old.profiles, activeId, mode, visionProfileId);
        if (!old.activeId.equals(next.activeId) || old.visionMode != mode || !old.visionProfileId.equals(visionProfileId)) write(next);
    }
    /** Legacy callers still replace only the active configuration. Existing other profiles remain intact. */
    void save(LocalAgentRunner.Config config) throws IOException, GeneralSecurityException {
        if (config == null) throw new IllegalArgumentException("请先填写模型配置。");
        synchronized (LOCK) {
            Snapshot old = read(); Profile active = old.active();
            if (!config.profileId.isEmpty() && (active == null || !active.id.equals(config.profileId)))
                throw new IllegalArgumentException("当前配置已变化，请重新打开模型设置。");
            save(old, active == null ? null : active.id, active == null ? unusedName(old) : active.name, config, true);
        }
    }
    Profile saveProfile(String id, String name, LocalAgentRunner.Config config, boolean activate) throws IOException, GeneralSecurityException {
        synchronized (LOCK) {
            Snapshot updated = save(read(), id, name, config, activate);
            return id == null || id.isEmpty() ? updated.profiles.get(updated.profiles.size() - 1) : updated.find(id);
        }
    }
    Snapshot select(String id) throws IOException, GeneralSecurityException {
        synchronized (LOCK) { return select(read(), id); }
    }
    private Snapshot select(Snapshot old, String id) throws IOException, GeneralSecurityException {
        if (old.find(id) == null) throw new IllegalArgumentException("这项模型配置已不存在。");
        if (old.activeId.equals(id)) return old;
        Snapshot next = new Snapshot(old.profiles, id, old.visionMode, old.visionProfileId);
        write(next);
        return next;
    }
    // Match and persist against a single decrypted collection, including the existing vision assignment.
    Snapshot selectRelay(LocalAgentRunner.Config config, String baseName) throws IOException, GeneralSecurityException {
        if (!config.isRelay()) throw new IllegalArgumentException("请选择 AI Anywhere 模型通道。");
        synchronized (LOCK) {
            Snapshot old = read();
            for (Profile profile : old.profiles) {
                LocalAgentRunner.Config item = profile.config;
                if (item.isRelay() && item.endpoint.equals(config.endpoint)
                        && item.model.equals(config.model) && item.provider == config.provider)
                    return select(old, profile.id);
            }
            return save(old, null, uniqueProfileName(old, baseName), config, true);
        }
    }
    void delete(String id) throws IOException, GeneralSecurityException {
        synchronized (LOCK) { remove(read(), id); }
    }
    /** Clear means the currently selected profile, never a silent switch to a different account. */
    void clear() throws IOException, GeneralSecurityException {
        synchronized (LOCK) { Snapshot old = read(); if (old.active() != null) remove(old, old.activeId); }
    }
    private void remove(Snapshot old, String id) throws IOException, GeneralSecurityException {
        if (old.find(id) == null) throw new IllegalArgumentException("这项模型配置已不存在。");
        List<Profile> next = new ArrayList<>(); for (Profile p : old.profiles) if (!p.id.equals(id)) next.add(p);
        boolean removedVision = old.visionMode == VisionMode.PROFILE && old.visionProfileId.equals(id);
        write(new Snapshot(next, old.activeId.equals(id) ? "" : old.activeId,
                removedVision ? VisionMode.OFF : old.visionMode, removedVision ? "" : old.visionProfileId));
    }
    private Snapshot save(Snapshot old, String id, String name, LocalAgentRunner.Config config, boolean activate) throws IOException, GeneralSecurityException {
        if (config == null) throw new IllegalArgumentException("请先填写模型配置。");
        name = checkedName(name);
        Profile previous = id == null || id.isEmpty() ? null : old.find(id);
        if (previous == null && id != null && !id.isEmpty()) throw new IllegalArgumentException("这项配置已被删除，请重新添加。");
        if (previous == null && old.profiles.size() >= MAX_PROFILES) throw new IllegalArgumentException("最多保存 " + MAX_PROFILES + " 项模型配置。");
        if (!config.profileId.isEmpty() && (previous == null || !config.profileId.equals(previous.id))) throw new IllegalArgumentException("配置与所属账号不一致，请重新打开编辑器。");
        for (Profile p : old.profiles) if (p.name.equalsIgnoreCase(name) && p != previous) throw new IllegalArgumentException("这个配置名称已使用，请换一个名称。");
        Profile saved = new Profile(previous == null ? UUID.randomUUID().toString() : previous.id, name, config);
        List<Profile> next = new ArrayList<>();
        for (Profile p : old.profiles) next.add(p == previous ? saved : p);
        if (previous == null) next.add(saved);
        Snapshot result = new Snapshot(next, activate ? saved.id : old.activeId, old.visionMode, old.visionProfileId);
        write(result);
        return result;
    }
    private Snapshot read() throws IOException, GeneralSecurityException {
        if (prefs.contains("profiles")) return openProfiles(prefs.getString("profiles", ""), keys.get(false));
        String legacy = prefs.getString("configuration", "");
        if (legacy.isEmpty()) return new Snapshot(Collections.emptyList(), "");
        Profile migrated = new Profile(LEGACY_PROFILE_ID, "原有模型", open(legacy, keys.get(false)));
        Snapshot result = new Snapshot(Collections.singletonList(migrated), migrated.id);
        // One commit installs the encrypted collection and removes the old envelope together.
        write(result); return result;
    }
    private void write(Snapshot snapshot) throws IOException, GeneralSecurityException {
        if (snapshot.profiles.isEmpty() && snapshot.visionMode == VisionMode.FOLLOW_MAIN) {
            if (!prefs.edit().remove("profiles").remove("configuration").commit()) throw new IOException("模型配置未能清除。");
            keys.clear(); return;
        }
        // An empty OFF vault keeps the user's no-image choice encrypted even after the last account is deleted.
        String encrypted = sealProfiles(snapshot, keys.get(true));
        if (!prefs.edit().putString("profiles", encrypted).remove("configuration").commit()) throw new IOException("模型配置尚未确认保存，请重试。");
    }
    private static String uniqueProfileName(Snapshot state, String raw) {
        String base = raw.trim();
        if (base.isEmpty()) base = "AI Anywhere";
        if (base.length() > MAX_NAME) base = base.substring(0, MAX_NAME).trim();
        Set<String> used = new HashSet<>();
        for (Profile profile : state.profiles) used.add(profile.name.toLowerCase(Locale.ROOT));
        String candidate = base;
        for (int n = 2; used.contains(candidate.toLowerCase(Locale.ROOT)); n++) {
            String suffix = " " + n;
            candidate = base.substring(0, Math.min(base.length(), MAX_NAME - suffix.length())).trim() + suffix;
        }
        return candidate;
    }
    private static String unusedName(Snapshot snapshot) {
        Set<String> used = new HashSet<>(); for (Profile p : snapshot.profiles) used.add(p.name.toLowerCase(Locale.ROOT));
        for (int i = 1; ; i++) { String name = i == 1 ? "我的模型" : "我的模型 " + i; if (!used.contains(name.toLowerCase(Locale.ROOT))) return name; }
    }
    private static String checkedName(String value) {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty() || name.length() > MAX_NAME) throw new IllegalArgumentException("配置名称须为1至" + MAX_NAME + "字符。");
        for (int i = 0; i < name.length(); i++) if (Character.isISOControl(name.charAt(i))) throw new IllegalArgumentException("配置名称不能包含控制字符。");
        return name;
    }
    static String sealProfiles(Snapshot snapshot, SecretKey key) throws GeneralSecurityException {
        try {
            JSONArray profiles = new JSONArray();
            for (Profile p : snapshot.profiles) profiles.put(new JSONObject().put("id", p.id).put("name", p.name).put("config", configJson(p.config)));
            JSONObject vision = new JSONObject().put("mode", snapshot.visionMode.name()).put("profileId", snapshot.visionProfileId);
            return sealJson(new JSONObject().put("version", 3).put("active", snapshot.activeId).put("profiles", profiles).put("vision", vision).toString(), key);
        } catch (JSONException invalid) { throw new GeneralSecurityException("模型配置无法加密。"); }
    }
    static Snapshot openProfiles(String encoded, SecretKey key) throws GeneralSecurityException {
        try {
            JSONObject root = openJson(encoded, key);
            Object version = root.opt("version");
            if (!(version instanceof Integer) || (Integer) version != 2 && (Integer) version != 3)
                throw new GeneralSecurityException("已保存的模型配置版本暂不支持。");
            String active = string(root, "active"); JSONArray rows = root.getJSONArray("profiles");
            if (rows.length() > MAX_PROFILES) throw new GeneralSecurityException("已保存的模型配置数量无效。");
            List<Profile> profiles = new ArrayList<>(); Set<String> ids = new HashSet<>(), names = new HashSet<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i); String id = string(row, "id"), name = checkedName(string(row, "name"));
                if (!id.matches("[A-Za-z0-9_-]{1,100}") || !ids.add(id) || !names.add(name.toLowerCase(Locale.ROOT))) throw new GeneralSecurityException("已保存的模型配置标识重复或无效。");
                profiles.add(new Profile(id, name, config(row.getJSONObject("config"))));
            }
            if (!active.isEmpty() && !ids.contains(active)) throw new GeneralSecurityException("当前模型配置不存在，原数据已保留。");
            if ((Integer) version == 2) return new Snapshot(profiles, active);
            JSONObject vision = root.getJSONObject("vision");
            return new Snapshot(profiles, active, VisionMode.valueOf(string(vision, "mode")), string(vision, "profileId"));
        } catch (JSONException | IllegalArgumentException invalid) { throw new GeneralSecurityException("已保存的模型配置无效，原数据已保留。"); }
    }

    private static String string(JSONObject object, String name) throws JSONException {
        Object value = object.opt(name);
        if (!(value instanceof String)) throw new JSONException("Invalid configuration field");
        return (String) value;
    }

    static String seal(LocalAgentRunner.Config config, SecretKey key) throws GeneralSecurityException {
        try {
            return sealJson(configJson(config).toString(), key);
        } catch (JSONException invalid) { throw new GeneralSecurityException("模型配置无法加密。"); }
    }
    private static JSONObject configJson(LocalAgentRunner.Config config) throws JSONException {
        return new JSONObject().put("provider", config.provider.name()).put("endpoint", config.endpoint)
                .put("model", config.model).put("apiKey", config.apiKey);
    }
    private static String sealJson(String plain, SecretKey key) throws GeneralSecurityException {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            cipher.updateAAD(AAD);
            return Base64.getEncoder().encodeToString(cipher.getIV()) + ":"
                    + Base64.getEncoder().encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
    }

    static LocalAgentRunner.Config open(String encoded, SecretKey key) throws GeneralSecurityException {
        try { return config(openJson(encoded, key)); }
        catch (JSONException | IllegalArgumentException invalid) { throw new GeneralSecurityException("已保存的模型配置无效，请重新填写。"); }
    }
    private static LocalAgentRunner.Config config(JSONObject plain) throws JSONException {
        LocalAgentRunner.Provider provider = LocalAgentRunner.Provider.valueOf(plain.optString("provider", "OPENAI_COMPATIBLE"));
        return new LocalAgentRunner.Config(provider, plain.getString("endpoint"), plain.getString("model"), plain.getString("apiKey"));
    }
    private static JSONObject openJson(String encoded, SecretKey key) throws GeneralSecurityException {
        try {
            if (encoded == null || encoded.length() > 500000) throw new GeneralSecurityException("已保存的模型配置大小无效。");
            String[] pieces = encoded.split(":", -1);
            if (pieces.length != 2) throw new GeneralSecurityException("已保存的模型配置无效。");
            byte[] iv = Base64.getDecoder().decode(pieces[0]);
            if (iv.length != 12) throw new GeneralSecurityException("已保存的模型配置无效。");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            return new JSONObject(new String(cipher.doFinal(Base64.getDecoder().decode(pieces[1])), StandardCharsets.UTF_8));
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
