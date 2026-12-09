package local.ai.anywhere;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONException;
import org.json.JSONObject;
import android.view.View;
import android.view.Window;

/** Shared optical themes and compact layout preference for the native app. */
final class AppPalette {
    static final String PRESET_OBSIDIAN = "obsidian";
    static final String PRESET_WARM = "warm";
    static final String PRESET_CRYSTAL = "crystal";
    static final String PRESET_ALABASTER = "alabaster";
    static final String PRESET_IMPORTED = "imported";

    static final AppPalette OBSIDIAN = new AppPalette(PRESET_OBSIDIAN, false);
    static final AppPalette WARM = new AppPalette(PRESET_WARM, false);
    static final AppPalette CRYSTAL = new AppPalette(PRESET_CRYSTAL, false);
    static final AppPalette ALABASTER = new AppPalette(PRESET_ALABASTER, false);
    static final AppPalette DAY = CRYSTAL;
    static final AppPalette NIGHT = OBSIDIAN;
    private static final String PREFERENCES = "appearance";
    private static final String DAY_MODE = "day_mode";
    private static final String PRESET_KEY = "palette_preset";
    private static final String COMPACT_KEY = "density_compact";
    private static final String IMPORT_KEY = "github_theme_import";

    final String preset;
    private final GithubThemes.Theme theme;
    final boolean day;
    final boolean compact;
    final int canvasStart, canvasEnd, text, muted, hint, accent, secondaryAccent, onAccent;
    final int userBubble, assistantBubble;
    final int border, softBorder, statusSurface, buttonSurface;
    final int headerButtonSurface, headerButtonBorder;
    final int inputSurface, focusedSurface, cardSurface, selectedSurface, selectedMuted;
    final int dialogStart, dialogEnd, sidebarSurface, indicatorOutline;
    final int ripple, highlight, error, errorSurface, errorBorder;
    final int online, connecting;

    private AppPalette(String preset, boolean compact) {
        this.preset = preset;
        this.theme = null;
        this.compact = compact;
        boolean warm = PRESET_WARM.equals(preset);
        boolean crystal = PRESET_CRYSTAL.equals(preset);
        boolean alabaster = PRESET_ALABASTER.equals(preset);
        this.day = crystal || alabaster;
        secondaryAccent = crystal ? 0xff78378e : alabaster ? 0xff923a71 : warm ? 0xfff5a8a0 : 0xffd6bbfb;

        if (crystal) {
            canvasStart = 0xffe8eef6; canvasEnd = 0xfff4f7fb;
            text = 0xff16202c; muted = 0xff5d6b7d; hint = 0xff8391a2;
            accent = 0xff007aff; onAccent = 0xffffffff;
            userBubble = 0xff007aff; assistantBubble = 0xffffffff;
            border = 0x22162a4a; softBorder = 0x12162a4a;
            statusSurface = 0xffdde6f2; buttonSurface = 0xffdde6f2;
            headerButtonSurface = 0xffffffff; headerButtonBorder = 0x1a162a4a;
            inputSurface = 0xfff7faff; focusedSurface = 0xffffffff; cardSurface = 0xffffffff;
            selectedSurface = 0x1a007aff; selectedMuted = 0xff0062cc;
            dialogStart = 0xfff9fbff; dialogEnd = 0xffeef3fa; sidebarSurface = 0xffe8eef6;
            indicatorOutline = 0xff9fb0c4;
            ripple = 0x1f007aff; highlight = 0x33007aff;
            error = 0xffd70015; errorSurface = 0xfffff2f1; errorBorder = 0x40ff3b30;
            online = 0xff248a3d; connecting = 0xffc93400;
        } else if (alabaster) {
            canvasStart = 0xffebe6dc; canvasEnd = 0xfff6f4ee;
            text = 0xff24211c; muted = 0xff6f685d; hint = 0xff948c7e;
            accent = 0xff1d5fd6; onAccent = 0xffffffff;
            userBubble = 0xff1d5fd6; assistantBubble = 0xfffbf9f4;
            border = 0x243a3022; softBorder = 0x143a3022;
            statusSurface = 0xffe2dcd0; buttonSurface = 0xffe2dcd0;
            headerButtonSurface = 0xfffdfcf9; headerButtonBorder = 0x1c3a3022;
            inputSurface = 0xfffdfcf9; focusedSurface = 0xffffffff; cardSurface = 0xfffbf9f4;
            selectedSurface = 0x1a1d5fd6; selectedMuted = 0xff184eb2;
            dialogStart = 0xfffdfbf7; dialogEnd = 0xfff2eee5; sidebarSurface = 0xffebe6dc;
            indicatorOutline = 0xffa89f90;
            ripple = 0x1f1d5fd6; highlight = 0x331d5fd6;
            error = 0xffc92519; errorSurface = 0xfffff1ef; errorBorder = 0x40d93829;
            online = 0xff248a3d; connecting = 0xffc93400;
        } else if (warm) {
            canvasStart = 0xff10100f; canvasEnd = 0xff141311;
            text = 0xfff3efe6; muted = 0xffa69e90; hint = 0xff6b655c;
            accent = 0xffe5a043; onAccent = 0xff19140c;
            userBubble = 0xffc77e22; assistantBubble = 0xff1d1b18;
            border = 0x28f3efe6; softBorder = 0x16f3efe6;
            statusSurface = 0xff1d1b18; buttonSurface = 0xff2a2723;
            headerButtonSurface = 0xff1d1b18; headerButtonBorder = 0x22f3efe6;
            inputSurface = 0xff1d1b18; focusedSurface = 0xff26231e; cardSurface = 0xff1d1b18;
            selectedSurface = 0x29e5a043; selectedMuted = 0xfff2c078;
            dialogStart = 0xff1f1d19; dialogEnd = 0xff161512; sidebarSurface = 0xff12110f;
            indicatorOutline = 0xff595349;
            ripple = 0x29e5a043; highlight = 0x40e5a043;
            error = 0xffff6961; errorSurface = 0x2eff6961; errorBorder = 0x52ff6961;
            online = 0xff4cd964; connecting = 0xffffb340;
        } else {
            canvasStart = 0xff000000; canvasEnd = 0xff0b0b0d;
            text = 0xfff5f5f7; muted = 0xff98989d; hint = 0xff636366;
            accent = 0xff0a84ff; onAccent = 0xffffffff;
            userBubble = 0xff0a84ff; assistantBubble = 0xff1c1c1e;
            border = 0x26ffffff; softBorder = 0x16ffffff;
            statusSurface = 0xff1c1c1e; buttonSurface = 0xff2c2c2e;
            headerButtonSurface = 0xff1c1c1e; headerButtonBorder = 0x1fffffff;
            inputSurface = 0xff1c1c1e; focusedSurface = 0xff242426; cardSurface = 0xff1c1c1e;
            selectedSurface = 0x290a84ff; selectedMuted = 0xff64d2ff;
            dialogStart = 0xff1c1c1e; dialogEnd = 0xff161618; sidebarSurface = 0xff141416;
            indicatorOutline = 0xff48484a;
            ripple = 0x290a84ff; highlight = 0x400a84ff;
            error = 0xffff453a; errorSurface = 0x2eff453a; errorBorder = 0x52ff453a;
            online = 0xff30d158; connecting = 0xffff9f0a;
        }
    }

    private AppPalette(GithubThemes.Theme theme, boolean compact) {
        this.theme = theme;
        this.compact = compact;
        preset = theme.id;
        day = theme.day;
        AppPalette base = day ? DAY : NIGHT;
        canvasStart = theme.background;
        canvasEnd = ReplyColors.mix(theme.background, theme.panel, .48);
        sidebarSurface = theme.sidebar;
        cardSurface = theme.panel;
        assistantBubble = ReplyColors.mix(theme.background, theme.panel, .45);
        text = theme.text;
        muted = theme.muted;
        hint = ReplyColors.readable(theme.muted, cardSurface);
        accent = ReplyColors.readable(theme.accent, cardSurface);
        secondaryAccent = theme.secondary;
        onAccent = ReplyColors.readable(theme.background, accent);
        userBubble = accent;
        border = ReplyColors.mix(theme.border, text, .30);
        softBorder = ReplyColors.mix(theme.border, theme.panel, .35);
        statusSurface = ReplyColors.mix(theme.panel, text, .08);
        buttonSurface = statusSurface;
        headerButtonSurface = cardSurface;
        headerButtonBorder = border;
        inputSurface = ReplyColors.mix(theme.background, theme.panel, .75);
        focusedSurface = cardSurface;
        selectedSurface = ReplyColors.mix(cardSurface, accent, .12);
        selectedMuted = ReplyColors.readable(accent, selectedSurface);
        dialogStart = cardSurface;
        dialogEnd = canvasEnd;
        indicatorOutline = border;
        ripple = (accent & 0x00ffffff) | 0x29000000;
        highlight = (accent & 0x00ffffff) | 0x40000000;
        error = ReplyColors.readable(base.error, cardSurface);
        errorSurface = base.errorSurface;
        errorBorder = base.errorBorder;
        online = ReplyColors.readable(base.online, statusSurface);
        connecting = ReplyColors.readable(base.connecting, statusSurface);
    }

    String label() {
        if (theme != null) return theme.name;
        if (PRESET_WARM.equals(preset)) return "暖炭柔暗";
        if (PRESET_CRYSTAL.equals(preset)) return "晴空冰晶";
        if (PRESET_ALABASTER.equals(preset)) return "暖玉素笺";
        return "黑曜深邃";
    }

    AppPalette withDensity(boolean nextCompact) {
        return nextCompact == compact ? this : theme != null
                ? new AppPalette(theme, nextCompact) : new AppPalette(preset, nextCompact);
    }

    AppPalette withPreset(String nextPreset) {
        String normalized = PRESET_WARM.equals(nextPreset) || PRESET_CRYSTAL.equals(nextPreset) || PRESET_ALABASTER.equals(nextPreset)
                ? nextPreset : PRESET_OBSIDIAN;
        return new AppPalette(normalized, compact);
    }

    AppPalette withGithubTheme(GithubThemes.Theme next) {
        return new AppPalette(next, compact);
    }

    AppPalette withMode(Context context, boolean nextDay) {
        if (day == nextDay) return this;
        SharedPreferences prefs = preferences(context);
        // Preserve the previously selected palette on the first toggle after an upgrade.
        prefs.edit().putString(modeKey(day), preset).apply();
        String id = prefs.getString(modeKey(nextDay), null);
        AppPalette choice = resolve(context, id, nextDay, compact);
        return choice.day == nextDay ? choice : (nextDay ? DAY : NIGHT).withDensity(compact);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static String modeKey(boolean day) { return PRESET_KEY + (day ? "_day" : "_night"); }

    static GithubThemes.Theme importedTheme(Context context) {
        String data = preferences(context).getString(IMPORT_KEY, null);
        if (data == null) return null;
        try { return new GithubThemes.Theme(new JSONObject(data)); }
        catch (JSONException error) { return null; }
    }

    static void removeImportedTheme(Context context) {
        preferences(context).edit().remove(IMPORT_KEY).apply();
    }

    private static AppPalette resolve(Context context, String id, boolean fallbackDay, boolean compact) {
        if (id == null) id = fallbackDay ? "graphite-day" : "graphite-night";
        GithubThemes.Theme saved = PRESET_IMPORTED.equals(id) ? importedTheme(context) : GithubThemes.find(context, id);
        if (saved != null) return new AppPalette(saved, compact);
        return (fallbackDay ? DAY : NIGHT).withDensity(compact).withPreset(PRESET_IMPORTED.equals(id)
                ? (fallbackDay ? PRESET_CRYSTAL : PRESET_OBSIDIAN) : id);
    }

    static AppPalette read(Context context) {
        SharedPreferences prefs = preferences(context);
        return resolve(context, prefs.getString(PRESET_KEY, null), prefs.getBoolean(DAY_MODE, false),
                prefs.getBoolean(COMPACT_KEY, false));
    }

    void save(Context context) {
        SharedPreferences.Editor editor = preferences(context).edit()
                .putString(PRESET_KEY, preset)
                .putString(modeKey(day), preset)
                .putBoolean(DAY_MODE, day)
                .putBoolean(COMPACT_KEY, compact);
        if (PRESET_IMPORTED.equals(preset)) editor.putString(IMPORT_KEY, theme.data.toString());
        editor.apply();
    }

    @SuppressWarnings("deprecation")
    void applySystemBars(Window window) {
        window.setStatusBarColor(canvasStart);
        window.setNavigationBarColor(canvasEnd);
        View decor = window.getDecorView();
        int lightBars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int flags = decor.getSystemUiVisibility() & ~lightBars;
        decor.setSystemUiVisibility(day ? flags | lightBars : flags);
    }
}
