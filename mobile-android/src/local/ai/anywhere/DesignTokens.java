package local.ai.anywhere;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Centralized Obsidian Mist design tokens derived strictly from DESIGN.md.
 * Single source of truth for native Android colors, typography, radii, spacing,
 * atmospheric canvas mist, and frosted glass surfaces.
 */
final class DesignTokens {
    private DesignTokens() {}

    // --- Dark mode ("Obsidian Mist" primary) ---
    static final int DARK_CANVAS = 0xFF0B0C0E;
    static final int DARK_CANVAS_HAZE_TOP = 0xFF1B1D20;
    static final int DARK_CANVAS_HAZE_EDGE = 0xFF445664;
    static final int DARK_PANEL = 0x0FFFFFFF;          // white 6%
    static final int DARK_PANEL_STRONG = 0x1AFFFFFF;   // white 10%
    static final int DARK_RIM = 0x1FFFFFFF;            // white 12%
    static final int DARK_DIVIDER = 0x14FFFFFF;        // white 8%
    static final int DARK_WELL = 0x24FFFFFF;           // white 14%
    static final int DARK_TRACK = 0x1AFFFFFF;          // white 10%
    static final int DARK_INK = 0xFFF4F7FA;
    static final int DARK_SECONDARY = 0xFFA9B4BE;
    static final int DARK_TERTIARY = 0xFF6C7780;
    static final int DARK_ICON = 0xCCF4F7FA;           // white 80%
    static final int DARK_GLOW = 0xFF9DC5E3;
    static final int DARK_GLOW_HALO = 0x599DC5E3;
    static final int DARK_GLOW_RIM = 0x809DC5E3;
    static final int DARK_POSITIVE = 0xFF8FD3A6;
    static final int DARK_NEGATIVE = 0xFFE8948A;
    static final int DARK_NEGATIVE_SURFACE = 0x24E8948A;
    static final int DARK_NEGATIVE_BORDER = 0x52E8948A;
    static final int DARK_AMBER = 0xFFF0A93B;
    // Frosted dark modal & drawer backing (smoked blue-black over black glass, never opaque muddy grey)
    static final int DARK_SHEET_TOP = 0xF2191E24;
    static final int DARK_SHEET_BOTTOM = 0xF5101318;
    static final int DARK_SIDEBAR = 0xF511151B;

    // --- Light mode ("Mist" derivative) ---
    static final int LIGHT_CANVAS = 0xFFDCE9F2;
    static final int LIGHT_CANVAS_HAZE_TOP = 0xFFEEF4F8;
    static final int LIGHT_CANVAS_HAZE_EDGE = 0xFFB9CCDA;
    static final int LIGHT_PANEL = 0xB3FFFFFF;         // white 70%
    static final int LIGHT_PANEL_STRONG = 0xD9FFFFFF;  // white 85%
    static final int LIGHT_RIM = 0xCCFFFFFF;           // white 80%
    static final int LIGHT_RIM_OUTLINE = 0x24101214;   // subtle crisp edge on bright glass
    static final int LIGHT_DIVIDER = 0x1A101214;       // 10% ink hairline
    static final int LIGHT_WELL = 0x14101214;          // 8% ink well
    static final int LIGHT_TRACK = 0x1F101214;         // 12% ink track
    static final int LIGHT_INK = 0xFF101214;
    static final int LIGHT_SECONDARY = 0xFF4A5560;
    static final int LIGHT_TERTIARY = 0xFF8593A0;
    static final int LIGHT_ICON = 0xCC101214;
    static final int LIGHT_GLOW = 0xFF4F86B0;
    static final int LIGHT_GLOW_HALO = 0x669DC5E3;
    static final int LIGHT_GLOW_RIM = 0x804F86B0;
    static final int LIGHT_POSITIVE = 0xFF2F8A55;
    static final int LIGHT_NEGATIVE = 0xFFC2493E;
    static final int LIGHT_NEGATIVE_SURFACE = 0x1EC2493E;
    static final int LIGHT_NEGATIVE_BORDER = 0x4AC2493E;
    static final int LIGHT_AMBER = 0xFFC98418;
    static final int LIGHT_SHEET_TOP = 0xF5F2F7FB;
    static final int LIGHT_SHEET_BOTTOM = 0xF5E3EEF6;
    static final int LIGHT_SIDEBAR = 0xF5E5EFF7;

    // --- Typography scale (sp) ---
    static final float TYPE_HERO_FIGURE = 44f;
    static final float TYPE_FIGURE = 36f;
    static final float TYPE_HEADLINE = 24f;
    static final float TYPE_STAT_VALUE = 17f;
    static final float TYPE_ROW_TITLE = 15f;
    static final float TYPE_VALUE = 15f;
    static final float TYPE_BODY = 14.5f;
    static final float TYPE_DELTA = 12f;
    static final float TYPE_META = 12f;
    static final float TYPE_MICRO_LABEL = 10.5f;
    static final float TYPE_TAB = 10f;

    // --- Tracking (em) ---
    static final float TRACKING_HEADLINE = -0.014f;
    static final float TRACKING_ROW_TITLE = -0.01f;
    static final float TRACKING_BODY = -0.006f;
    static final float TRACKING_MICRO_CJK = 0.04f;
    static final float TRACKING_MICRO_LATIN = 0.08f;

    // --- Radii (dp) ---
    static final int RADIUS_BAR = 2;
    static final int RADIUS_ICON_TILE = 14;
    static final int RADIUS_PANEL = 24;
    static final int RADIUS_PANEL_HERO = 28;
    static final int RADIUS_PILL = 999;

    // --- Spacing & sizes (dp) ---
    static final int SPACE_MARGIN = 16;
    static final int SPACE_MARGIN_COMPACT = 10;
    static final int SPACE_PANEL_PADDING = 16;
    static final int SPACE_PANEL_GAP = 14;
    static final int SPACE_SECTION_GAP = 24;
    static final int SIZE_ROW_HEIGHT = 50;
    static final int SIZE_ICON_TILE = 48;
    static final int SIZE_GLYPH_BUTTON = 44;
    static final int SIZE_TOUCH_MIN = 48;
    static final int SIZE_TAB_HEIGHT = 60;
    static final int STROKE_RIM_DP = 1;
    static final float ICON_STROKE_PX = 1.55f;

    // --- Interactive motion ---
    static final float PRESS_SCALE = 0.98f;
    static final long PRESS_DURATION_MS = 120L;
    static final PathInterpolator SPRING_OUT = new PathInterpolator(0.23f, 1f, 0.32f, 1f);
    static final PathInterpolator SHEET_EASE = new PathInterpolator(0.32f, 0.72f, 0f, 1f);

    static Drawable canvasBackground(AppPalette palette) {
        if (palette.isObsidianMist) return new MistCanvasDrawable(palette.day);
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{palette.canvasStart, palette.canvasEnd});
    }

    static GradientDrawable sheetSurface(AppPalette palette, int radiusPx) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{palette.dialogStart, palette.dialogEnd});
        shape.setCornerRadius(radiusPx);
        shape.setStroke(Math.max(1, radiusPx > 0 ? Math.round(radiusPx / (float) RADIUS_PANEL_HERO) : 1), palette.rim);
        return shape;
    }

    static GradientDrawable hairlineDivider(AppPalette palette) {
        GradientDrawable line = new GradientDrawable();
        line.setColor(palette.divider);
        return line;
    }

    static void attachPressScale(View view) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setStateListAnimator(null);
            return;
        }
        StateListAnimator animator = new StateListAnimator();
        animator.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled},
                scaleAnimator(view, PRESS_SCALE));
        animator.addState(new int[]{}, scaleAnimator(view, 1f));
        view.setStateListAnimator(animator);
    }

    private static ObjectAnimator scaleAnimator(View view, float scale) {
        ObjectAnimator motion = ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, scale));
        motion.setDuration(PRESS_DURATION_MS);
        motion.setInterpolator(SPRING_OUT);
        return motion;
    }

    /**
     * Multi-layer Obsidian Mist atmospheric canvas: near-black lifted to cool top haze
     * with glacier blue-grey mist breathing softly along the edges (or cool Mist in light mode).
     */
    private static final class MistCanvasDrawable extends Drawable {
        private final boolean light;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shader baseShader;
        private Shader topRightMist;
        private Shader bottomLeftMist;
        private int lastWidth = -1;
        private int lastHeight = -1;

        MistCanvasDrawable(boolean light) {
            this.light = light;
        }

        private void ensureShaders(Rect bounds) {
            int w = Math.max(1, bounds.width());
            int h = Math.max(1, bounds.height());
            if (w == lastWidth && h == lastHeight && baseShader != null) return;
            lastWidth = w;
            lastHeight = h;

            if (light) {
                baseShader = new LinearGradient(0f, 0f, 0f, h,
                        new int[]{LIGHT_CANVAS_HAZE_TOP, LIGHT_CANVAS, LIGHT_CANVAS_HAZE_EDGE},
                        new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP);
                topRightMist = new RadialGradient(w * 0.92f, h * 0.14f, Math.max(w, h) * 0.72f,
                        new int[]{0x7AB9CCDA, 0x2AB9CCDA, Color.TRANSPARENT},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
                bottomLeftMist = new RadialGradient(w * 0.08f, h * 0.88f, Math.max(w, h) * 0.68f,
                        new int[]{0x66FFFFFF, 0x1EFFFFFF, Color.TRANSPARENT},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            } else {
                baseShader = new LinearGradient(0f, 0f, 0f, h,
                        new int[]{DARK_CANVAS_HAZE_TOP, DARK_CANVAS, 0xFF10161C},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
                topRightMist = new RadialGradient(w * 0.96f, h * 0.18f, Math.max(w, h) * 0.66f,
                        new int[]{0x5C445664, 0x22445664, Color.TRANSPARENT},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
                bottomLeftMist = new RadialGradient(w * 0.04f, h * 0.84f, Math.max(w, h) * 0.64f,
                        new int[]{0x52445664, 0x1E445664, Color.TRANSPARENT},
                        new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);
            }
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            ensureShaders(bounds);
            paint.setShader(baseShader);
            canvas.drawRect(bounds, paint);
            paint.setShader(topRightMist);
            canvas.drawRect(bounds, paint);
            paint.setShader(bottomLeftMist);
            canvas.drawRect(bounds, paint);
            paint.setShader(null);
        }

        @Override public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }
}
