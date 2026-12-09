package local.ai.anywhere;

import android.content.Context;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class GithubThemes {
    private static List<Theme> presets;
    private static List<Theme> graphite;

    static final class Theme {
        final String id, name, source;
        final boolean day;
        final int background, sidebar, panel, border, text, muted, accent, secondary;
        final JSONObject data;

        Theme(JSONObject json) throws JSONException {
            data = json;
            id = json.optString("id", AppPalette.PRESET_IMPORTED);
            name = json.getString("name");
            source = json.optString("source");
            String appearance = json.getString("appearance");
            if (!"day".equals(appearance) && !"night".equals(appearance)) throw new JSONException("Invalid theme appearance");
            day = "day".equals(appearance);
            JSONObject colors = json.getJSONObject("colors");
            background = color(colors, "background");
            sidebar = color(colors, "sidebar");
            panel = color(colors, "panel");
            border = color(colors, "border");
            text = color(colors, "text");
            muted = color(colors, "muted");
            accent = color(colors, "accent");
            secondary = color(colors, "secondaryAccent");
        }

        private static int color(JSONObject colors, String key) throws JSONException {
            String value = colors.getString(key);
            if (!value.matches("#[0-9a-fA-F]{6}")) throw new JSONException("Invalid theme color");
            return 0xff000000 | Integer.parseInt(value.substring(1), 16);
        }
    }

    static List<Theme> list(Context context) {
        if (presets == null) presets = load(context, "github-themes.json");
        return presets;
    }

    static List<Theme> graphite(Context context) {
        if (graphite == null) graphite = load(context, "graphite-themes.json");
        return graphite;
    }

    private static List<Theme> load(Context context, String filename) {
        ArrayList<Theme> loaded = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(assetText(context, filename));
            for (int i = 0; i < data.length(); i++) loaded.add(new Theme(data.getJSONObject(i)));
        } catch (IOException | JSONException error) {
            Log.e("AIAnywhere", "Could not load " + filename, error);
        }
        return Collections.unmodifiableList(loaded);
    }

    static Theme find(Context context, String id) {
        for (Theme item : graphite(context)) if (item.id.equals(id)) return item;
        for (Theme item : list(context)) if (item.id.equals(id)) return item;
        return null;
    }

    static String assetText(Context context, String asset) throws IOException {
        try (InputStream input = context.getAssets().open(asset)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
