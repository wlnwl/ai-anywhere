package local.ai.anywhere;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Permission to send Mika task data to one exact named model configuration; no credentials/data. */
final class MikaTaskConsent {
    interface Store { String read(); boolean write(String json); }
    private static final Object LOCK = new Object();
    private final Store store;

    MikaTaskConsent(Context context) {
        SharedPreferences preferences = context.getApplicationContext().getSharedPreferences("mika_model_read_consent", Context.MODE_PRIVATE);
        store = new Store() {
            public String read() { return preferences.getString("grants", "[]"); }
            public boolean write(String json) {
                String previous = read();
                boolean committed = preferences.edit().putString("grants", json).commit();
                // A failed commit still changes SharedPreferences' in-memory view.
                if (!committed) preferences.edit().putString("grants", previous).commit();
                return committed;
            }
        };
    }
    MikaTaskConsent(Store store) { this.store = store; }

    static final class Grant {
        final String id, label, provider, model, endpoint;
        Grant(JSONObject value) throws Exception {
            id = value.getString("id"); label = value.getString("label"); provider = value.getString("provider");
            model = value.getString("model"); endpoint = value.getString("endpoint");
            if (!id.matches("[A-Za-z0-9+/]{43}=") || label.length() > 240 || model.length() > 200 || endpoint.length() > 2048)
                throw new IOException("授权记录无效。");
            LocalAgentRunner.Provider.valueOf(provider);
        }
    }
    boolean allows(LocalAgentRunner.Config config) {
        if (config == null || config.profileId.isEmpty()) return false;
        synchronized (LOCK) {
            try { for (Grant item : list()) if (item.id.equals(config.historyOwner())) return true; }
            catch (IOException unreadable) { return false; }
            return false;
        }
    }
    List<Grant> list() throws IOException {
        synchronized (LOCK) {
            try {
                String saved = store.read();
                if (saved == null || saved.length() > 512000) throw new IOException("授权记录无法读取。");
                JSONArray values = new JSONArray(saved); List<Grant> grants = new ArrayList<>();
                for (int i = 0; i < values.length(); i++) grants.add(new Grant(values.getJSONObject(i)));
                return grants;
            } catch (Exception invalid) { throw new IOException("模型读取授权记录无法读取，未采用或覆盖。", invalid); }
        }
    }
    void remember(LocalAgentRunner.Config config, String label) throws IOException {
        if (config == null || config.profileId.isEmpty()) throw new IOException("请先保存命名模型配置，再记住授权。");
        synchronized (LOCK) {
            try {
                JSONArray values = new JSONArray();
                for (Grant grant : list()) if (!grant.id.equals(config.historyOwner())) values.put(json(grant));
                values.put(new JSONObject().put("id", config.historyOwner()).put("label", clip(label, 240))
                        .put("provider", config.provider.name()).put("model", config.model).put("endpoint", config.endpoint));
                if (values.toString().length() > 512000 || !store.write(values.toString())) throw new IOException("授权未能保存，请重试。");
            } catch (org.json.JSONException impossible) { throw new IOException("授权未能保存。", impossible); }
        }
    }
    void revoke(String id) throws IOException {
        synchronized (LOCK) {
            try {
                JSONArray values = new JSONArray();
                for (Grant grant : list()) if (!grant.id.equals(id)) values.put(json(grant));
                if (!store.write(values.toString())) throw new IOException("授权未能撤销，请重试。");
            } catch (org.json.JSONException impossible) { throw new IOException("授权未能撤销。", impossible); }
        }
    }
    private static JSONObject json(Grant g) throws org.json.JSONException {
        return new JSONObject().put("id", g.id).put("label", g.label).put("provider", g.provider).put("model", g.model).put("endpoint", g.endpoint);
    }
    private static String clip(String value, int max) { return value == null ? "当前模型" : value.substring(0, Math.min(max, value.length())); }
}
