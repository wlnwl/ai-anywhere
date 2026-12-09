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
    final boolean isObsidianMist;
    final int canvasStart, canvasEnd, text, muted, hint, tertiary, iconTint, accent, secondaryAccent, onAccent;
    final int glow, glowHalo, glowRim;
    final int panelSurface, panelStrongSurface, rim, divider, well, track;
    final int primaryCtaFill, primaryCtaInk, userText, userMeta;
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
        this.isObsidianMist = !warm && !alabaster;

        if (crystal) {
            // Obsidian Mist — Light ("Mist") derivative from DesignTokens / DESIGN.md
            canvasStart = DesignTokens.LIGHT_CANVAS_HAZE_TOP;
            canvasEnd = DesignTokens.LIGHT_CANVAS;
            panelSurface = DesignTokens.LIGHT_PANEL;
            panelStrongSurface = DesignTokens.LIGHT_PANEL_STRONG;
            rim = DesignTokens.LIGHT_RIM_OUTLINE;
            divider = DesignTokens.LIGHT_DIVIDER;
            well = DesignTokens.LIGHT_WELL;
            track = DesignTokens.LIGHT_TRACK;
            text = DesignTokens.LIGHT_INK;
            muted = DesignTokens.LIGHT_SECONDARY;
            hint = DesignTokens.LIGHT_TERTIARY;
            tertiary = DesignTokens.LIGHT_TERTIARY;
            iconTint = DesignTokens.LIGHT_ICON;
            accent = DesignTokens.LIGHT_GLOW;
            secondaryAccent = DesignTokens.LIGHT_POSITIVE;
            glow = DesignTokens.LIGHT_GLOW;
            glowHalo = DesignTokens.LIGHT_GLOW_HALO;
            glowRim = DesignTokens.LIGHT_GLOW_RIM;
            onAccent = DesignTokens.DARK_INK;
            primaryCtaFill = DesignTokens.LIGHT_INK;
            primaryCtaInk = DesignTokens.DARK_INK;
            userBubble = DesignTokens.LIGHT_PANEL_STRONG;
            userText = DesignTokens.LIGHT_INK;
            userMeta = DesignTokens.LIGHT_SECONDARY;
            assistantBubble = DesignTokens.LIGHT_PANEL;
            border = DesignTokens.LIGHT_RIM_OUTLINE;
            softBorder = DesignTokens.LIGHT_DIVIDER;
            statusSurface = DesignTokens.LIGHT_PANEL;
            buttonSurface = DesignTokens.LIGHT_PANEL_STRONG;
            headerButtonSurface = DesignTokens.LIGHT_PANEL;
            headerButtonBorder = DesignTokens.LIGHT_RIM_OUTLINE;
            inputSurface = DesignTokens.LIGHT_PANEL;
            focusedSurface = DesignTokens.LIGHT_PANEL_STRONG;
            cardSurface = DesignTokens.LIGHT_PANEL_STRONG;
            selectedSurface = DesignTokens.LIGHT_WELL;
            selectedMuted = DesignTokens.LIGHT_INK;
            dialogStart = DesignTokens.LIGHT_SHEET_TOP;
            dialogEnd = DesignTokens.LIGHT_SHEET_BOTTOM;
            sidebarSurface = DesignTokens.LIGHT_SIDEBAR;
            indicatorOutline = DesignTokens.LIGHT_TERTIARY;
            ripple = 0x1a101214;
            highlight = 0x334f86b0;
            error = DesignTokens.LIGHT_NEGATIVE;
            errorSurface = DesignTokens.LIGHT_NEGATIVE_SURFACE;
            errorBorder = DesignTokens.LIGHT_NEGATIVE_BORDER;
            online = DesignTokens.LIGHT_POSITIVE;
            connecting = DesignTokens.LIGHT_AMBER;
        } else if (alabaster) {
            canvasStart = 0xffebe6dc; canvasEnd = 0xfff6f4ee;
            text = 0xff24211c; muted = 0xff6f685d; hint = 0xff948c7e; tertiary = hint; iconTint = text;
            accent = 0xff1d5fd6; secondaryAccent = 0xff923a71; onAccent = 0xffffffff;
            glow = accent; glowHalo = 0x331d5fd6; glowRim = accent;
            primaryCtaFill = accent; primaryCtaInk = onAccent;
            userBubble = 0xff1d5fd6; userText = onAccent; userMeta = 0xd9ffffff;
            assistantBubble = 0xfffbf9f4;
            border = 0x243a3022; softBorder = 0x143a3022; rim = border; divider = softBorder;
            panelSurface = 0xfffbf9f4; panelStrongSurface = 0xffffffff; well = 0x1a1d5fd6; track = 0x223a3022;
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
            text = 0xfff3efe6; muted = 0xffa69e90; hint = 0xff6b655c; tertiary = hint; iconTint = text;
            accent = 0xffe5a043; secondaryAccent = 0xfff5a8a0; onAccent = 0xff19140c;
            glow = accent; glowHalo = 0x40e5a043; glowRim = accent;
            primaryCtaFill = accent; primaryCtaInk = onAccent;
            userBubble = 0xffc77e22; userText = onAccent; userMeta = 0xd919140c;
            assistantBubble = 0xff1d1b18;
            border = 0x28f3efe6; softBorder = 0x16f3efe6; rim = border; divider = softBorder;
            panelSurface = 0xff1d1b18; panelStrongSurface = 0xff26231e; well = 0x29e5a043; track = 0x20f3efe6;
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
            // Obsidian Mist — Dark (primary) from DesignTokens / DESIGN.md
            canvasStart = DesignTokens.DARK_CANVAS_HAZE_TOP;
            canvasEnd = DesignTokens.DARK_CANVAS;
            panelSurface = DesignTokens.DARK_PANEL;
            panelStrongSurface = DesignTokens.DARK_PANEL_STRONG;
            rim = DesignTokens.DARK_RIM;
            divider = DesignTokens.DARK_DIVIDER;
            well = DesignTokens.DARK_WELL;
            track = DesignTokens.DARK_TRACK;
            text = DesignTokens.DARK_INK;
            muted = DesignTokens.DARK_SECONDARY;
            hint = DesignTokens.DARK_TERTIARY;
            tertiary = DesignTokens.DARK_TERTIARY;
            iconTint = DesignTokens.DARK_ICON;
            accent = DesignTokens.DARK_GLOW;
            secondaryAccent = DesignTokens.DARK_POSITIVE;
            glow = DesignTokens.DARK_GLOW;
            glowHalo = DesignTokens.DARK_GLOW_HALO;
            glowRim = DesignTokens.DARK_GLOW_RIM;
            onAccent = DesignTokens.DARK_CANVAS;
            primaryCtaFill = DesignTokens.DARK_INK;
            primaryCtaInk = DesignTokens.DARK_CANVAS;
            userBubble = DesignTokens.DARK_WELL;
            userText = DesignTokens.DARK_INK;
            userMeta = DesignTokens.DARK_SECONDARY;
            assistantBubble = DesignTokens.DARK_PANEL;
            border = DesignTokens.DARK_RIM;
            softBorder = DesignTokens.DARK_DIVIDER;
            statusSurface = DesignTokens.DARK_PANEL;
            buttonSurface = DesignTokens.DARK_PANEL_STRONG;
            headerButtonSurface = DesignTokens.DARK_PANEL;
            headerButtonBorder = DesignTokens.DARK_RIM;
            inputSurface = DesignTokens.DARK_PANEL;
            focusedSurface = DesignTokens.DARK_PANEL_STRONG;
            cardSurface = DesignTokens.DARK_PANEL_STRONG;
            selectedSurface = DesignTokens.DARK_WELL;
            selectedMuted = DesignTokens.DARK_INK;
            dialogStart = DesignTokens.DARK_SHEET_TOP;
            dialogEnd = DesignTokens.DARK_SHEET_BOTTOM;
            sidebarSurface = DesignTokens.DARK_SIDEBAR;
            indicatorOutline = DesignTokens.DARK_TERTIARY;
            ripple = 0x24f4f7fa;
            highlight = 0x389dc5e3;
            error = DesignTokens.DARK_NEGATIVE;
            errorSurface = DesignTokens.DARK_NEGATIVE_SURFACE;
            errorBorder = DesignTokens.DARK_NEGATIVE_BORDER;
            online = DesignTokens.DARK_POSITIVE;
            connecting = DesignTokens.DARK_AMBER;
        }
    }

    private AppPalette(GithubThemes.Theme theme, boolean compact) {
        this.theme = theme;
        this.compact = compact;
        this.isObsidianMist = false;
        preset = theme.id;
        day = theme.day;
        AppPalette base = day ? DAY : NIGHT;
        canvasStart = theme.background;
        canvasEnd = ReplyColors.mix(theme.background, theme.panel, .48);
        sidebarSurface = theme.sidebar;
        cardSurface = theme.panel;
        panelSurface = theme.panel;
        panelStrongSurface = ReplyColors.mix(theme.panel, theme.text, .06);
        assistantBubble = ReplyColors.mix(theme.background, theme.panel, .45);
        text = theme.text;
        muted = theme.muted;
        hint = ReplyColors.readable(theme.muted, cardSurface);
        tertiary = hint;
        iconTint = text;
        accent = ReplyColors.readable(theme.accent, cardSurface);
        glow = accent;
        glowHalo = (accent & 0x00ffffff) | 0x40000000;
        glowRim = accent;
        secondaryAccent = theme.secondary;
        onAccent = ReplyColors.readable(theme.background, accent);
        primaryCtaFill = accent;
        primaryCtaInk = onAccent;
        userBubble = accent;
        userText = onAccent;
        userMeta = (onAccent & 0x00ffffff) | 0xcc000000;
        border = ReplyColors.mix(theme.border, text, .30);
        softBorder = ReplyColors.mix(theme.border, theme.panel, .35);
        rim = border;
        divider = softBorder;
        statusSurface = ReplyColors.mix(theme.panel, text, .08);
        buttonSurface = statusSurface;
        well = ReplyColors.mix(cardSurface, accent, .14);
        track = ReplyColors.mix(theme.panel, text, .12);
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
        if (PRESET_CRYSTAL.equals(preset)) return "冰川浅雾";
        if (PRESET_ALABASTER.equals(preset)) return "暖玉素笺";
        return "黑曜冷雾";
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
        GithubThemes.Theme saved = PRESET_IMPORTED.equals(id) ? importedTheme(context) : GithubThemes.find(context, id);
        if (saved != null) return new AppPalette(saved, compact);
        return (fallbackDay ? DAY : NIGHT).withDensity(compact).withPreset(id == null || PRESET_IMPORTED.equals(id)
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
